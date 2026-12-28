import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;
import 'package:pointycastle/export.dart' as pc;
import 'package:pointycastle/ecc/curves/prime256v1.dart';
import 'package:pointycastle/ecc/curves/secp384r1.dart';
import 'package:pointycastle/ecc/curves/secp521r1.dart';

import 'asn1.dart';

// ---------------------------------------------------------------------------
// OIDs

class Oids {
  static const rsaEncryption = '1.2.840.113549.1.1.1';
  static const sha1WithRsa = '1.2.840.113549.1.1.5';
  static const sha256WithRsa = '1.2.840.113549.1.1.11';
  static const sha384WithRsa = '1.2.840.113549.1.1.12';
  static const sha512WithRsa = '1.2.840.113549.1.1.13';
  static const rsassaPss = '1.2.840.113549.1.1.10';
  static const mgf1 = '1.2.840.113549.1.1.8';
  static const sha1 = '1.3.14.3.2.26';
  static const sha256 = '2.16.840.1.101.3.4.2.1';
  static const sha384 = '2.16.840.1.101.3.4.2.2';
  static const sha512 = '2.16.840.1.101.3.4.2.3';
  static const ecPublicKey = '1.2.840.10045.2.1';
  static const ecdsaWithSha256 = '1.2.840.10045.4.3.2';
  static const ecdsaWithSha384 = '1.2.840.10045.4.3.3';
  static const ecdsaWithSha512 = '1.2.840.10045.4.3.4';
  static const prime256v1 = '1.2.840.10045.3.1.7';
  static const secp384r1 = '1.3.132.0.34';
  static const secp521r1 = '1.3.132.0.35';
  static const data = '1.2.840.113549.1.7.1';
  static const signedData = '1.2.840.113549.1.7.2';
  static const contentType = '1.2.840.113549.1.9.3';
  static const messageDigest = '1.2.840.113549.1.9.4';
  static const commonName = '2.5.4.3';
  static const countryName = '2.5.4.6';
  static const localityName = '2.5.4.7';
  static const stateName = '2.5.4.8';
  static const organizationName = '2.5.4.10';
  static const organizationalUnitName = '2.5.4.11';
  static const basicConstraints = '2.5.29.19';
  static const keyUsage = '2.5.29.15';
}

const Map<String, String> kOidNames = {
  Oids.rsaEncryption: 'RSA',
  Oids.sha1WithRsa: 'SHA1withRSA',
  Oids.sha256WithRsa: 'SHA256withRSA',
  Oids.sha384WithRsa: 'SHA384withRSA',
  Oids.sha512WithRsa: 'SHA512withRSA',
  Oids.rsassaPss: 'RSASSA-PSS',
  Oids.sha1: 'SHA-1',
  Oids.sha256: 'SHA-256',
  Oids.sha384: 'SHA-384',
  Oids.sha512: 'SHA-512',
  Oids.ecPublicKey: 'EC',
  Oids.ecdsaWithSha256: 'SHA256withECDSA',
  Oids.ecdsaWithSha384: 'SHA384withECDSA',
  Oids.ecdsaWithSha512: 'SHA512withECDSA',
  Oids.prime256v1: 'prime256v1 (P-256)',
  Oids.secp384r1: 'secp384r1 (P-384)',
  Oids.secp521r1: 'secp521r1 (P-521)',
  Oids.commonName: 'CN',
  Oids.countryName: 'C',
  Oids.localityName: 'L',
  Oids.stateName: 'ST',
  Oids.organizationName: 'O',
  Oids.organizationalUnitName: 'OU',
};

String oidDisplayName(String oid) => kOidNames[oid] ?? oid;

// ---------------------------------------------------------------------------
// PEM

String pemEncode(String label, List<int> der) {
  final b64 = base64.encode(der);
  final sb = StringBuffer('-----BEGIN $label-----\n');
  for (var i = 0; i < b64.length; i += 64) {
    sb.writeln(b64.substring(i, min(i + 64, b64.length)));
  }
  sb.writeln('-----END $label-----');
  return sb.toString();
}

/// Decodes the first PEM block with [label], or any block if label is null.
({String label, Uint8List der}) pemDecode(String text, {String? label}) {
  final re = RegExp(r'-----BEGIN ([A-Z0-9 ]+)-----([\s\S]*?)-----END \1-----');
  for (final m in re.allMatches(text)) {
    final l = m.group(1)!;
    if (label != null && l != label) continue;
    final body = m.group(2)!.replaceAll(RegExp(r'\s+'), '');
    try {
      return (label: l, der: base64.decode(body));
    } catch (_) {
      throw Asn1Exception('Invalid base64 in PEM block "$l"');
    }
  }
  throw Asn1Exception(label == null ? 'No PEM block found' : 'No PEM block "$label" found');
}

// ---------------------------------------------------------------------------
// X.509 certificate model

class KsCertificate {
  KsCertificate._({
    required this.der,
    required this.tbsDer,
    required this.serialHex,
    required this.subject,
    required this.issuer,
    required this.notBefore,
    required this.notAfter,
    required this.signatureAlgorithmOid,
    required this.signatureAlgorithm,
    required this.spki,
    required this.spkiAlgorithmName,
    required this.publicKeyBits,
    required this.signatureBytes,
    required this.fingerprintSha256,
    required this.selfSigned,
    required this.signatureValid,
  });

  final Uint8List der;
  final Uint8List tbsDer;
  final String serialHex;
  final String subject;
  final String issuer;
  final DateTime? notBefore;
  final DateTime? notAfter;
  final String signatureAlgorithmOid;
  final String signatureAlgorithm;
  final Uint8List spki;
  final String spkiAlgorithmName;
  final int publicKeyBits;
  final Uint8List signatureBytes;
  final String fingerprintSha256;
  final bool selfSigned;
  final bool signatureValid;

  bool get isCurrentlyValid {
    final now = DateTime.now().toUtc();
    return (notBefore == null || !now.isBefore(notBefore!)) && (notAfter == null || !now.isAfter(notAfter!));
  }

  String get sha256FingerprintColonized {
    final h = fingerprintSha256.toUpperCase();
    final out = <String>[];
    for (var i = 0; i + 1 < h.length; i += 2) {
      out.add(h.substring(i, i + 2));
    }
    return out.join(':');
  }

  static KsCertificate parse(Uint8List der) {
    try {
      final root = parseAsn1Node(der, 0, der.length, true);
      if (root.tag != 0x30) throw Asn1Exception('Certificate is not a SEQUENCE');
      final parts = root.children;
      if (parts.length < 3) throw Asn1Exception('Certificate needs 3 fields');
      final tbs = parts[0];
      final sigAlg = parts[1];
      final sigBits = parts[2];
      final tbsFields = tbs.children;
      var i = 0;
      if (tbsFields.isNotEmpty && tbsFields[0].tag == 0xA0) i++;
      if (tbsFields.length < i + 6) throw Asn1Exception('TBSCertificate is incomplete');
      final serial = tbsFields[i++];
      final tbsSigAlg = tbsFields[i++];
      final issuer = tbsFields[i++];
      final validity = tbsFields[i++];
      final subject = tbsFields[i++];
      final spki = tbsFields[i++];
      final sigOid = tbsSigAlg.children.isNotEmpty ? tbsSigAlg.children[0].asOid : '';
      final validityKids = validity.children;
      DateTime? parseTime(Asn1Node n) => _parseAsn1Time(n);
      final notBefore = validityKids.isNotEmpty ? parseTime(validityKids[0]) : null;
      final notAfter = validityKids.length > 1 ? parseTime(validityKids[1]) : null;
      final algOidOuter = sigAlg.children.isNotEmpty ? sigAlg.children[0].asOid : '';
      if (algOidOuter.isNotEmpty && algOidOuter != sigOid) {
        throw Asn1Exception('Certificate signature algorithm mismatch');
      }
      if (sigBits.tag != 0x03 || sigBits.value.isEmpty || sigBits.value[0] != 0) {
        throw Asn1Exception('Invalid certificate signature BIT STRING');
      }
      final sigBytes = Uint8List.fromList(sigBits.value.sublist(1));
      final spkiInfo = parseSpki(spki.raw);
      final subjectStr = formatName(subject);
      final issuerStr = formatName(issuer);
      final selfSigned = subjectStr == issuerStr && _bytesEqual(subject.raw, issuer.raw);
      final valid = verifyWithSpki(
        spkiDer: spki.raw,
        signatureAlgorithmOid: sigOid,
        data: tbs.raw,
        signature: sigBytes,
      );
      return KsCertificate._(
        der: Uint8List.fromList(der),
        tbsDer: Uint8List.fromList(tbs.raw),
        serialHex: _hexSerial(serial.value),
        subject: subjectStr,
        issuer: issuerStr,
        notBefore: notBefore,
        notAfter: notAfter,
        signatureAlgorithmOid: sigOid,
        signatureAlgorithm: oidDisplayName(sigOid),
        spki: Uint8List.fromList(spki.raw),
        spkiAlgorithmName: spkiInfo.description,
        publicKeyBits: spkiInfo.bits,
        signatureBytes: sigBytes,
        fingerprintSha256: crypto.sha256.convert(der).toString(),
        selfSigned: selfSigned,
        signatureValid: valid,
      );
    } on Asn1Exception {
      rethrow;
    } catch (e) {
      throw Asn1Exception('Malformed X.509 certificate: $e');
    }
  }

  static bool _bytesEqual(List<int> a, List<int> b) {
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (a[i] != b[i]) return false;
    }
    return true;
  }

  static String _hexSerial(Uint8List v) {
    var s = hexOf(v);
    s = s.replaceFirst(RegExp(r'^0+(?=.)'), '');
    return s.isEmpty ? '00' : s;
  }

  static DateTime? _parseAsn1Time(Asn1Node n) {
    try {
      final s = latin1.decode(n.value);
      if (n.tag == 0x17 && s.length >= 12) {
        final yy = int.parse(s.substring(0, 2));
        final year = yy >= 50 ? 1900 + yy : 2000 + yy;
        return DateTime.utc(year, int.parse(s.substring(2, 4)), int.parse(s.substring(4, 6)), int.parse(s.substring(6, 8)), int.parse(s.substring(8, 10)), int.parse(s.substring(10, 12)));
      }
      if (n.tag == 0x18 && s.length >= 14) {
        return DateTime.utc(int.parse(s.substring(0, 4)), int.parse(s.substring(4, 6)), int.parse(s.substring(6, 8)), int.parse(s.substring(8, 10)), int.parse(s.substring(10, 12)), int.parse(s.substring(12, 14)));
      }
    } catch (_) {
      // Ignore malformed dates; they are shown as unknown.
    }
    return null;
  }
}

/// Formats an X.509 Name (SEQUENCE of SET of SEQUENCE(OID, value)).
String formatName(Asn1Node name) {
  if (name.tag != 0x30) return '<invalid name>';
  final parts = <String>[];
  for (final rdn in name.children) {
    if (rdn.tag != 0x31) continue;
    for (final atv in rdn.children) {
      if (atv.tag != 0x30) continue;
      final kids = atv.children;
      if (kids.length < 2) continue;
      String oid;
      try {
        oid = kids[0].asOid;
      } catch (_) {
        continue;
      }
      final label = kOidNames[oid] ?? oid;
      String value;
      try {
        value = decodeAsn1String(kids[1]);
      } catch (_) {
        value = '#${hexOf(kids[1].value)}';
      }
      if (label == 'CN' || label == 'O' || label == 'OU' || label == 'C' || label == 'L' || label == 'ST') {
        parts.add('$label=$value');
      } else {
        parts.add('$label=$value');
      }
    }
  }
  return parts.join(', ');
}

class SpkiInfo {
  SpkiInfo(this.algorithmOid, this.description, this.bits, [this.curveOid, this.rsaModulus, this.rsaExponent, this.ecPoint]);
  final String algorithmOid;
  final String description;
  final int bits;
  final String? curveOid;
  final BigInt? rsaModulus;
  final BigInt? rsaExponent;
  final Uint8List? ecPoint;
}

SpkiInfo parseSpki(Uint8List spkiDer) {
  final root = parseAsn1Node(spkiDer, 0, spkiDer.length, true);
  if (root.tag != 0x30) throw Asn1Exception('SPKI is not a SEQUENCE');
  final kids = root.children;
  if (kids.length < 2 || kids[0].tag != 0x30 || kids[1].tag != 0x03) throw Asn1Exception('SPKI is malformed');
  final algKids = kids[0].children;
  final algOid = algKids.isNotEmpty ? algKids[0].asOid : '';
  final keyBits = kids[1].value;
  if (keyBits.isEmpty || keyBits[0] != 0) throw Asn1Exception('SPKI key BIT STRING invalid');
  final keyBytes = Uint8List.sublistView(keyBits, 1);
  if (algOid == Oids.rsaEncryption) {
    final keySeq = parseAsn1Node(keyBytes, 0, keyBytes.length, true);
    if (keySeq.tag != 0x30) throw Asn1Exception('RSA public key is not a SEQUENCE');
    final n = keySeq.children[0].asBigInt;
    final e = keySeq.children[1].asBigInt;
    return SpkiInfo(algOid, 'RSA', n.bitLength, null, n, e, null);
  }
  if (algOid == Oids.ecPublicKey) {
    String? curveOid;
    if (algKids.length > 1 && algKids[1].tag == 0x06) curveOid = algKids[1].asOid;
    final bits = switch (curveOid) {
      Oids.prime256v1 => 256,
      Oids.secp384r1 => 384,
      Oids.secp521r1 => 521,
      _ => 0,
    };
    return SpkiInfo(algOid, 'EC${curveOid != null ? ' (${oidDisplayName(curveOid)})' : ''}', bits, curveOid, null, null, Uint8List.fromList(keyBytes));
  }
  return SpkiInfo(algOid, oidDisplayName(algOid), keyBytes.length * 8);
}

Uint8List buildRsaSpki(pc.RSAPublicKey key) {
  final n = key.modulus!;
  final e = key.publicExponent!;
  final rsaPub = derSequence([derInteger(n), derInteger(e)]);
  return derSequence([
    derSequence([derOid(Oids.rsaEncryption), derNull()]),
    derBitString(rsaPub),
  ]);
}

// ---------------------------------------------------------------------------
// Private keys

class KsPrivateKey {
  KsPrivateKey._(this.type, this.pkcs8, this.rsa);
  final String type;
  final Uint8List pkcs8;
  final pc.RSAPrivateKey? rsa;

  pc.RSAPublicKey get rsaPublicKey {
    final k = rsa;
    if (k == null) throw StateError('Not an RSA key');
    return pc.RSAPublicKey(k.modulus!, k.publicExponent!);
  }
}

Uint8List encodeRsaPkcs1PrivateKey(pc.RSAPrivateKey key) {
  final n = key.modulus!;
  final e = key.publicExponent!;
  final d = key.privateExponent!;
  final p = key.p!;
  final q = key.q!;
  final dp = d % (p - BigInt.one);
  final dq = d % (q - BigInt.one);
  final qi = q.modInverse(p);
  return derSequence([
    derInteger(BigInt.zero),
    derInteger(n),
    derInteger(e),
    derInteger(d),
    derInteger(p),
    derInteger(q),
    derInteger(dp),
    derInteger(dq),
    derInteger(qi),
  ]);
}

Uint8List encodeRsaPkcs8(pc.RSAPrivateKey key) {
  final pkcs1 = encodeRsaPkcs1PrivateKey(key);
  return derSequence([
    derInteger(BigInt.zero),
    derSequence([derOid(Oids.rsaEncryption), derNull()]),
    derOctetString(pkcs1),
  ]);
}

KsPrivateKey parsePrivateKeyPem(String pem) {
  final block = pemDecode(pem);
  return parsePrivateKeyDer(block.der, label: block.label);
}

KsPrivateKey parsePrivateKeyDer(Uint8List der, {String? label}) {
  final root = parseAsn1Node(der, 0, der.length, true);
  if (root.tag != 0x30) throw Asn1Exception('Private key is not a SEQUENCE');
  final kids = root.children;
  if (label == 'RSA PRIVATE KEY' || (kids.length >= 3 && kids[1].tag == 0x02 && kids[2].tag == 0x02 && kids.length >= 9)) {
    return _rsaFromPkcs1(root);
  }
  if (label == 'EC PRIVATE KEY') {
    throw Asn1Exception('EC private keys are not supported for signing; generate or import an RSA key in KS Files');
  }
  // PKCS#8 PrivateKeyInfo
  if (kids.length >= 3 && kids[1].tag == 0x30 && kids[2].tag == 0x04) {
    final algKids = kids[1].children;
    final algOid = algKids.isNotEmpty ? algKids[0].asOid : '';
    if (algOid == Oids.rsaEncryption) {
      final inner = parseAsn1Node(kids[2].value, 0, kids[2].value.length, true);
      return _rsaFromPkcs1(inner);
    }
    if (algOid == Oids.ecPublicKey) {
      throw Asn1Exception('EC private keys are not supported for signing; generate or import an RSA key in KS Files');
    }
    throw Asn1Exception('Unsupported private key algorithm $algOid');
  }
  throw Asn1Exception('Unsupported private key format (expected PKCS#8 or PKCS#1 RSA)');
}

KsPrivateKey _rsaFromPkcs1(Asn1Node seq) {
  final k = seq.children;
  if (k.length < 9) throw Asn1Exception('RSA private key is incomplete');
  // version(0), n, e, d, p, q, dp, dq, qi
  final n = k[1].asBigInt;
  final e = k[2].asBigInt;
  final d = k[3].asBigInt;
  final p = k[4].asBigInt;
  final q = k[5].asBigInt;
  final priv = pc.RSAPrivateKey(n, d, p, q, e);
  return KsPrivateKey._('RSA', encodeRsaPkcs8(priv), priv);
}

Uint8List rsaSignSha256(pc.RSAPrivateKey key, Uint8List data) {
  final signer = pc.RSASigner(pc.SHA256Digest(), '0609608648016503040201');
  signer.init(true, pc.PrivateKeyParameter<pc.RSAPrivateKey>(key));
  final sig = signer.generateSignature(data) as pc.RSASignature;
  return sig.bytes;
}

class KsKeyPair {
  KsKeyPair({required this.privateKey, required this.certificate});
  final KsPrivateKey privateKey;
  final KsCertificate certificate;

  /// Generates a 2048-bit RSA key and a self-signed SHA256withRSA certificate.
  static KsKeyPair generate({
    required String commonName,
    String organization = 'KS Files',
    String organizationalUnit = 'Self-Signed',
    int bits = 2048,
    DateTime? notBefore,
    DateTime? notAfter,
  }) {
    final seed = Uint8List.fromList(List<int>.generate(32, (_) => Random.secure().nextInt(256)));
    final random = pc.FortunaRandom()..seed(pc.KeyParameter(seed));
    final gen = pc.RSAKeyGenerator()..init(pc.ParametersWithRandom(pc.RSAKeyGeneratorParameters(BigInt.from(65537), bits, 64), random));
    final pair = gen.generateKeyPair();
    final priv = pair.privateKey as pc.RSAPrivateKey;
    final pub = pair.publicKey as pc.RSAPublicKey;
    final pkcs8 = encodeRsaPkcs8(priv);
    final cert = createSelfSignedCertificate(
      privateKey: priv,
      publicKey: pub,
      commonName: commonName,
      organization: organization,
      organizationalUnit: organizationalUnit,
      notBefore: notBefore,
      notAfter: notAfter,
    );
    return KsKeyPair(privateKey: KsPrivateKey._('RSA', pkcs8, priv), certificate: KsCertificate.parse(cert));
  }
}

Uint8List _encodeName({required String commonName, required String organization, required String organizationalUnit}) {
  Uint8List atv(String oid, String value) => derSet([derSequence([derOid(oid), derUtf8String(value)])]);
  return derSequence([
    atv(Oids.commonName, commonName),
    atv(Oids.organizationName, organization),
    atv(Oids.organizationalUnitName, organizationalUnit),
  ]);
}

Uint8List createSelfSignedCertificate({
  required pc.RSAPrivateKey privateKey,
  required pc.RSAPublicKey publicKey,
  required String commonName,
  String organization = 'KS Files',
  String organizationalUnit = 'Self-Signed',
  int serialBytes = 16,
  DateTime? notBefore,
  DateTime? notAfter,
}) {
  final rnd = Random.secure();
  final serial = Uint8List.fromList(List<int>.generate(serialBytes, (_) => rnd.nextInt(256)));
  serial[0] = (serial[0] & 0x7F) | 0x01; // positive, non-zero
  final start = (notBefore ?? DateTime.now().toUtc().subtract(const Duration(days: 1))).toUtc();
  var end = (notAfter ?? DateTime.now().toUtc().add(const Duration(days: 3650))).toUtc();
  if (end.isAfter(DateTime.utc(2049, 12, 31))) {
    // UTCTime is only unambiguous through 2049; keep the default inside that range.
    if (notAfter == null && start.isBefore(DateTime.utc(2040))) end = DateTime.utc(2049, 12, 31, 23, 59, 59);
  }
  final alg = derAlgorithmIdentifier(Oids.sha256WithRsa);
  final name = _encodeName(commonName: commonName, organization: organization, organizationalUnit: organizationalUnit);
  final spki = buildRsaSpki(publicKey);
  final basicConstraints = derSequence([]); // cA defaults to FALSE
  final keyUsage = derTlv(0x03, [0x07, 0x80]); // digitalSignature
  Uint8List ext(String oid, bool critical, List<int> value) => derSequence([
        derOid(oid),
        if (critical) derTlv(0x01, [0xFF]),
        derOctetString(value),
      ]);
  final extensions = derTlv(0xA3, derSequence([
    ext(Oids.basicConstraints, true, basicConstraints),
    ext(Oids.keyUsage, true, keyUsage),
  ]));
  final tbs = derSequence([
    derTlv(0xA0, derInteger(BigInt.from(2))), // v3
    derIntegerBytes(serial),
    alg,
    name,
    derSequence([derUtcTime(start), derUtcTime(end)]),
    name,
    spki,
    extensions,
  ]);
  final signature = rsaSignSha256(privateKey, tbs);
  return derSequence([tbs, alg, derBitString(signature)]);
}

// ---------------------------------------------------------------------------
// Signature verification

String digestNameForOid(String oid) {
  switch (oid) {
    case Oids.sha1:
      return 'SHA-1';
    case Oids.sha256:
      return 'SHA-256';
    case Oids.sha384:
      return 'SHA-384';
    case Oids.sha512:
      return 'SHA-512';
  }
  return '';
}

String _rsaDigestIdentifierHex(String digestName) {
  switch (digestName) {
    case 'SHA-1':
      return '06052b0e03021a';
    case 'SHA-256':
      return '0609608648016503040201';
    case 'SHA-384':
      return '0609608648016503040202';
    case 'SHA-512':
      return '0609608648016503040203';
  }
  throw UnsupportedError('Unsupported digest $digestName');
}

pc.Digest _pointyDigest(String digestName) {
  switch (digestName) {
    case 'SHA-1':
      return pc.SHA1Digest();
    case 'SHA-256':
      return pc.SHA256Digest();
    case 'SHA-384':
      return pc.SHA384Digest();
    case 'SHA-512':
      return pc.SHA512Digest();
  }
  throw UnsupportedError('Unsupported digest $digestName');
}

/// Verifies [signature] over [data] using a SubjectPublicKeyInfo DER, an X.509
/// signature algorithm OID (e.g. SHA256withRSA) and optional PSS parameters.
bool verifyWithSpki({
  required Uint8List spkiDer,
  required String signatureAlgorithmOid,
  required Uint8List data,
  required Uint8List signature,
  String? pssHashOid,
  int? pssSaltLength,
}) {
  try {
    final spki = parseSpki(spkiDer);
    String digestName;
    String scheme; // rsa, pss, ecdsa
    switch (signatureAlgorithmOid) {
      case Oids.sha1WithRsa:
        scheme = 'rsa';
        digestName = 'SHA-1';
      case Oids.sha256WithRsa:
        scheme = 'rsa';
        digestName = 'SHA-256';
      case Oids.sha384WithRsa:
        scheme = 'rsa';
        digestName = 'SHA-384';
      case Oids.sha512WithRsa:
        scheme = 'rsa';
        digestName = 'SHA-512';
      case Oids.ecdsaWithSha256:
        scheme = 'ecdsa';
        digestName = 'SHA-256';
      case Oids.ecdsaWithSha384:
        scheme = 'ecdsa';
        digestName = 'SHA-384';
      case Oids.ecdsaWithSha512:
        scheme = 'ecdsa';
        digestName = 'SHA-512';
      case Oids.rsassaPss:
        scheme = 'pss';
        digestName = digestNameForOid(pssHashOid ?? Oids.sha256);
      case Oids.rsaEncryption:
        // Raw PKCS#1 v1.5 with a caller-specified digest (used by APK v2 algorithms).
        scheme = 'rsa';
        digestName = digestNameForOid(pssHashOid ?? Oids.sha256);
      default:
        return false;
    }
    if (spki.algorithmOid == Oids.rsaEncryption) {
      final pub = pc.RSAPublicKey(spki.rsaModulus!, spki.rsaExponent!);
      if (scheme == 'rsa') {
        final signer = pc.RSASigner(_pointyDigest(digestName), _rsaDigestIdentifierHex(digestName));
        signer.init(false, pc.PublicKeyParameter<pc.RSAPublicKey>(pub));
        return signer.verifySignature(data, pc.RSASignature(signature));
      }
      if (scheme == 'pss') return _verifyRsaPss(pub, digestName, data, signature, pssSaltLength);
      return false;
    }
    if (spki.algorithmOid == Oids.ecPublicKey && scheme == 'ecdsa') {
      final sigNode = parseAsn1Node(signature, 0, signature.length, true);
      if (sigNode.tag != 0x30 || sigNode.children.length < 2) return false;
      final r = sigNode.children[0].asBigInt;
      final s = sigNode.children[1].asBigInt;
      final ecdsa = pc.ECDSASigner(_pointyDigest(digestName));
      final key = _ecPublicKeyFromSpki(spki);
      if (key == null) return false;
      ecdsa.init(false, pc.PublicKeyParameter<pc.ECPublicKey>(key));
      return ecdsa.verifySignature(data, pc.ECSignature(r, s));
    }
    return false;
  } catch (_) {
    return false;
  }
}

pc.ECPublicKey? _ecPublicKeyFromSpki(SpkiInfo spki) {
  pc.ECDomainParameters? curve;
  switch (spki.curveOid) {
    case Oids.prime256v1:
      curve = ECCurve_prime256v1();
    case Oids.secp384r1:
      curve = ECCurve_secp384r1();
    case Oids.secp521r1:
      curve = ECCurve_secp521r1();
  }
  if (curve == null || spki.ecPoint == null) return null;
  final q = curve.curve.decodePoint(spki.ecPoint!);
  if (q == null || !q.isValid()) return null;
  return pc.ECPublicKey(q, curve);
}

bool _verifyRsaPss(pc.RSAPublicKey pub, String digestName, Uint8List data, Uint8List signature, int? saltLength) {
  final modBits = pub.modulus!.bitLength;
  final k = (modBits + 7) ~/ 8;
  if (signature.length != k) return false;
  final engine = pc.RSAEngine()..init(false, pc.PublicKeyParameter<pc.RSAPublicKey>(pub));
  final em = engine.processBlock(signature, 0, signature.length);
  final digest = _pointyDigest(digestName);
  final hLen = digest.digestSize;
  final emBits = modBits - 1;
  final emLen = (emBits + 7) ~/ 8;
  if (em.length < emLen) return false;
  final em2 = Uint8List.sublistView(em, em.length - emLen);
  if (em2[emLen - 1] != 0xBC) return false;
  final dbLen = emLen - hLen - 1;
  if (dbLen < 0) return false;
  final maskedDB = Uint8List.sublistView(em2, 0, dbLen);
  final h = Uint8List.sublistView(em2, dbLen, dbLen + hLen);
  final unusedBits = 8 * emLen - emBits;
  if (unusedBits > 0 && (maskedDB[0] & (0xFF << (8 - unusedBits))) != 0) return false;
  final dbMask = _mgf1(h, dbLen, digestName);
  final db = Uint8List(dbLen);
  for (var i = 0; i < dbLen; i++) {
    db[i] = maskedDB[i] ^ dbMask[i];
  }
  if (unusedBits > 0) db[0] &= 0xFF >> unusedBits;
  var p = 0;
  while (p < dbLen && db[p] == 0) {
    p++;
  }
  if (p >= dbLen || db[p] != 0x01) return false;
  p++;
  final salt = Uint8List.sublistView(db, p);
  if (saltLength != null && salt.length != saltLength) return false;
  final mHash = Uint8List.fromList(digest.process(data));
  final mPrime = Uint8List(8 + hLen + salt.length);
  mPrime.setRange(8, 8 + hLen, mHash);
  mPrime.setRange(8 + hLen, mPrime.length, salt);
  final hPrime = digest.process(mPrime);
  if (hPrime.length != hLen) return false;
  var diff = 0;
  for (var i = 0; i < hLen; i++) {
    diff |= hPrime[i] ^ h[i];
  }
  return diff == 0;
}

Uint8List _mgf1(Uint8List seed, int length, String digestName) {
  final digest = _pointyDigest(digestName);
  final out = Uint8List(length);
  var generated = 0;
  var counter = 0;
  while (generated < length) {
    final input = Uint8List(seed.length + 4);
    input.setRange(0, seed.length, seed);
    input[seed.length] = (counter >> 24) & 0xFF;
    input[seed.length + 1] = (counter >> 16) & 0xFF;
    input[seed.length + 2] = (counter >> 8) & 0xFF;
    input[seed.length + 3] = counter & 0xFF;
    final block = digest.process(input);
    final take = min(block.length, length - generated);
    out.setRange(generated, generated + take, block);
    generated += take;
    counter++;
  }
  return out;
}
