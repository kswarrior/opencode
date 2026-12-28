import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;
import 'package:pointycastle/export.dart' as pc;

import 'asn1.dart';
import 'signing_keys.dart';

class KeystoreException implements Exception {
  KeystoreException(this.message);
  final String message;
  @override
  String toString() => message;
}

class KeystoreRecord {
  KeystoreRecord({
    required this.alias,
    required this.certificate,
    required this.encrypted,
    required this.createdAt,
    required this.path,
  });
  final String alias;
  final KsCertificate certificate;
  final bool encrypted;
  final DateTime createdAt;
  final String path;

  String get algorithm => certificate.signatureAlgorithm;
}

/// Stores signing identities as PEM material in a workspace directory.
///
/// Unencrypted entries keep the PKCS#8 private key and certificate as plain
/// PEM text in a single JSON container. Entries with a password encrypt the
/// PKCS#8 PEM with AES-256-CBC and authenticate the file with HMAC-SHA256;
/// the key is derived with PBKDF2-HMAC-SHA256 (120,000 iterations).
class KeystoreStore {
  KeystoreStore(this.directory);
  final Directory directory;

  static const int _iterations = 120000;

  File _fileFor(String alias) {
    final safe = alias.replaceAll(RegExp(r'[^A-Za-z0-9._-]'), '_');
    if (safe.isEmpty || safe == '.' || safe == '..') throw KeystoreException('Invalid key alias');
    return File('${directory.path}/$safe.kskey');
  }

  void _ensureDir() {
    if (!directory.existsSync()) directory.createSync(recursive: true);
  }

  List<KeystoreRecord> list() {
    if (!directory.existsSync()) return [];
    final out = <KeystoreRecord>[];
    for (final entity in directory.listSync()) {
      if (entity is! File || !entity.path.endsWith('.kskey')) continue;
      try {
        final map = jsonDecode(entity.readAsStringSync()) as Map<String, dynamic>;
        final alias = map['alias'] as String? ?? '';
        final certPem = map['certificatePem'] as String?;
        if (alias.isEmpty || certPem == null) continue;
        final cert = KsCertificate.parse(pemDecode(certPem).der);
        out.add(KeystoreRecord(
          alias: alias,
          certificate: cert,
          encrypted: map['encrypted'] == true,
          createdAt: DateTime.tryParse(map['createdAt'] as String? ?? '') ?? DateTime.fromMillisecondsSinceEpoch(0),
          path: entity.path,
        ));
      } catch (_) {
        // Ignore unreadable key files in listings; loading reports details.
      }
    }
    out.sort((a, b) => a.alias.toLowerCase().compareTo(b.alias.toLowerCase()));
    return out;
  }

  KeystoreRecord save(String alias, KsKeyPair pair, {String? password}) {
    _ensureDir();
    final cleanAlias = alias.trim();
    if (cleanAlias.isEmpty) throw KeystoreException('Alias cannot be empty');
    final certPem = pemEncode('CERTIFICATE', pair.certificate.der);
    final keyPem = pemEncode('PRIVATE KEY', pair.privateKey.pkcs8);
    final map = <String, dynamic>{
      'format': 'ks-files-keystore-v1',
      'alias': cleanAlias,
      'createdAt': DateTime.now().toUtc().toIso8601String(),
      'certificatePem': certPem,
      'encrypted': password != null && password.isNotEmpty,
    };
    if (password == null || password.isEmpty) {
      map['privateKeyPem'] = keyPem;
    } else {
      final salt = _randomBytes(16);
      final iv = _randomBytes(16);
      final key = _deriveKey(password, salt, _iterations, 32);
      final cipher = _aesCbcEncrypt(Uint8List.fromList(utf8.encode(keyPem)), key, iv);
      final macKey = _hmac(key, utf8.encode('ks-files-keystore-mac'));
      final macInput = Uint8List.fromList([...salt, ...iv, ...cipher]);
      map['encryptedKey'] = {
        'kdf': 'PBKDF2-HMAC-SHA256',
        'iterations': _iterations,
        'cipher': 'AES-256-CBC',
        'salt': base64.encode(salt),
        'iv': base64.encode(iv),
        'ciphertext': base64.encode(cipher),
        'hmac': base64.encode(_hmac(macKey, macInput)),
      };
    }
    final file = _fileFor(cleanAlias);
    file.writeAsStringSync(const JsonEncoder.withIndent('  ').convert(map));
    return KeystoreRecord(
      alias: cleanAlias,
      certificate: pair.certificate,
      encrypted: map['encrypted'] == true,
      createdAt: DateTime.parse(map['createdAt'] as String),
      path: file.path,
    );
  }

  KsKeyPair load(String alias, {String? password}) {
    final file = _fileFor(alias);
    if (!file.existsSync()) throw KeystoreException('No key named "$alias"');
    final Map<String, dynamic> map;
    try {
      map = jsonDecode(file.readAsStringSync()) as Map<String, dynamic>;
    } catch (e) {
      throw KeystoreException('Key file is not valid JSON: $e');
    }
    final certPem = map['certificatePem'] as String?;
    if (certPem == null) throw KeystoreException('Key file has no certificate');
    final cert = KsCertificate.parse(pemDecode(certPem).der);
    String keyPem;
    if (map['encrypted'] == true) {
      if (password == null || password.isEmpty) throw KeystoreException('This key is password protected');
      final enc = map['encryptedKey'] as Map<String, dynamic>?;
      if (enc == null) throw KeystoreException('Encrypted key data is missing');
      final salt = base64.decode(enc['salt'] as String);
      final iv = base64.decode(enc['iv'] as String);
      final cipher = base64.decode(enc['ciphertext'] as String);
      final iterations = enc['iterations'] as int? ?? _iterations;
      final key = _deriveKey(password, salt, iterations, 32);
      final macKey = _hmac(key, utf8.encode('ks-files-keystore-mac'));
      final macInput = Uint8List.fromList([...salt, ...iv, ...cipher]);
      final expected = _hmac(macKey, macInput);
      final actual = base64.decode(enc['hmac'] as String);
      if (!_constantTimeEquals(expected, actual)) throw KeystoreException('Wrong password or corrupted key file');
      try {
        keyPem = utf8.decode(_aesCbcDecrypt(cipher, key, iv));
      } catch (_) {
        throw KeystoreException('Unable to decrypt key file');
      }
    } else {
      keyPem = map['privateKeyPem'] as String? ?? '';
    }
    final priv = parsePrivateKeyPem(keyPem);
    if (priv.rsa == null) throw KeystoreException('Keystore entry is not an RSA key');
    final derivedSpki = buildRsaSpki(priv.rsaPublicKey);
    if (!_constantTimeEquals(derivedSpki, cert.spki)) {
      throw KeystoreException('Private key does not match the certificate');
    }
    return KsKeyPair(privateKey: priv, certificate: cert);
  }

  /// Imports PEM private key + PEM certificate. Either may contain extra text.
  KeystoreRecord importPem({
    required String alias,
    required String privateKeyPem,
    required String certificatePem,
    String? password,
  }) {
    final priv = parsePrivateKeyPem(privateKeyPem);
    final cert = KsCertificate.parse(pemDecode(certificatePem, label: 'CERTIFICATE').der);
    if (priv.rsa == null) throw KeystoreException('Only RSA signing keys are supported');
    if (!_constantTimeEquals(buildRsaSpki(priv.rsaPublicKey), cert.spki)) {
      throw KeystoreException('Private key does not match the certificate');
    }
    return save(alias, KsKeyPair(privateKey: priv, certificate: cert), password: password);
  }

  String exportPrivateKeyPem(String alias, {String? password}) {
    final pair = load(alias, password: password);
    return pemEncode('PRIVATE KEY', pair.privateKey.pkcs8);
  }

  String exportCertificatePem(String alias) {
    final record = list().firstWhere((r) => r.alias == alias, orElse: () => throw KeystoreException('No key named "$alias"'));
    return pemEncode('CERTIFICATE', record.certificate.der);
  }

  void delete(String alias) {
    final file = _fileFor(alias);
    if (file.existsSync()) file.deleteSync();
  }

  bool changePassword(String alias, String? oldPassword, String? newPassword) {
    final pair = load(alias, password: oldPassword);
    save(alias, pair, password: newPassword);
    return true;
  }

  static Uint8List _randomBytes(int n) {
    final rnd = Random.secure();
    return Uint8List.fromList(List<int>.generate(n, (_) => rnd.nextInt(256)));
  }

  static Uint8List _deriveKey(String password, List<int> salt, int iterations, int length) {
    final derivator = pc.PBKDF2KeyDerivator(pc.HMac(pc.SHA256Digest(), 64));
    derivator.init(pc.Pbkdf2Parameters(Uint8List.fromList(salt), iterations, length));
    return derivator.process(Uint8List.fromList(utf8.encode(password)));
  }

  static Uint8List _hmac(List<int> key, List<int> data) {
    final mac = pc.HMac(pc.SHA256Digest(), 64)..init(pc.KeyParameter(Uint8List.fromList(key)));
    return mac.process(Uint8List.fromList(data));
  }

  static Uint8List _aesCbcEncrypt(Uint8List plain, Uint8List key, Uint8List iv) {
    final padLen = 16 - (plain.length % 16);
    final padded = Uint8List.fromList([...plain, ...List<int>.filled(padLen, padLen)]);
    final cipher = pc.CBCBlockCipher(pc.AESEngine())..init(true, pc.ParametersWithIV(pc.KeyParameter(key), iv));
    final out = Uint8List(padded.length);
    for (var off = 0; off < padded.length; off += 16) {
      cipher.processBlock(padded, off, out, off);
    }
    return out;
  }

  static Uint8List _aesCbcDecrypt(Uint8List cipherBytes, Uint8List key, Uint8List iv) {
    if (cipherBytes.isEmpty || cipherBytes.length % 16 != 0) throw KeystoreException('Invalid ciphertext length');
    final cipher = pc.CBCBlockCipher(pc.AESEngine())..init(false, pc.ParametersWithIV(pc.KeyParameter(key), iv));
    final out = Uint8List(cipherBytes.length);
    for (var off = 0; off < cipherBytes.length; off += 16) {
      cipher.processBlock(cipherBytes, off, out, off);
    }
    final pad = out.last;
    if (pad == 0 || pad > 16) throw KeystoreException('Invalid padding');
    for (var i = out.length - pad; i < out.length; i++) {
      if (out[i] != pad) throw KeystoreException('Invalid padding');
    }
    return Uint8List.sublistView(out, 0, out.length - pad);
  }

  static bool _constantTimeEquals(List<int> a, List<int> b) {
    if (a.length != b.length) return false;
    var diff = 0;
    for (var i = 0; i < a.length; i++) {
      diff |= a[i] ^ b[i];
    }
    return diff == 0;
  }
}

/// Helper for UI/tests: PKCS#8 PEM export with the given key pair.
String exportKeyPairPrivatePem(KsKeyPair pair) => pemEncode('PRIVATE KEY', pair.privateKey.pkcs8);
String exportKeyPairCertificatePem(KsKeyPair pair) => pemEncode('CERTIFICATE', pair.certificate.der);

/// Unused import guard for crypto (kept for API parity checks in tests).
String sha256HexOf(List<int> bytes) => crypto.sha256.convert(bytes).toString();
