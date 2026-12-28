import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;

import '../binary/bytes.dart';
import '../zip/zip_archive.dart';
import 'asn1.dart';
import 'signing_keys.dart';

// APK Signature Scheme v1 (JAR), v2 and v3 signing and verification.
//
// The v2/v3 block layout and content-digest construction follow the public
// Android APK Signature Scheme specification and were cross-checked against
// Craft Anything's `apk_sign.rs` / `verify.rs` (Apache-2.0 / MIT). See
// docs/CRAFT_ANYTHING_REUSE.md.

const int apkV2BlockId = 0x7109871A;
const int apkV3BlockId = 0xF05368C0;
const int apkV31BlockId = 0x1B93AD61;
const int _eocdSignature = 0x06054B50;
const int _chunkSize = 1024 * 1024;

const List<int> _apkSigBlockMagic = [0x41, 0x50, 0x4B, 0x20, 0x53, 0x69, 0x67, 0x20, 0x42, 0x6C, 0x6F, 0x63, 0x6B, 0x20, 0x34, 0x32];

// APK signature algorithm IDs.
class ApkSigAlgorithm {
  static const rsaPssSha256 = 0x0101;
  static const rsaPssSha512 = 0x0102;
  static const rsaPkcs1Sha256 = 0x0103;
  static const rsaPkcs1Sha512 = 0x0104;
  static const ecdsaSha256 = 0x0201;
  static const ecdsaSha512 = 0x0202;
  static const dsaSha256 = 0x0301;
  static const verityRsaSha256 = 0x0421;
  static const verityEcdsaSha256 = 0x0423;
  static const verityDsaSha256 = 0x0425;

  static String name(int id) {
    switch (id) {
      case rsaPssSha256:
        return 'RSA-PSS SHA-256';
      case rsaPssSha512:
        return 'RSA-PSS SHA-512';
      case rsaPkcs1Sha256:
        return 'RSA-PKCS1 SHA-256';
      case rsaPkcs1Sha512:
        return 'RSA-PKCS1 SHA-512';
      case ecdsaSha256:
        return 'ECDSA SHA-256';
      case ecdsaSha512:
        return 'ECDSA SHA-512';
      case dsaSha256:
        return 'DSA SHA-256';
      case verityRsaSha256:
        return 'RSA-PKCS1 SHA-256 (verity)';
      case verityEcdsaSha256:
        return 'ECDSA SHA-256 (verity)';
      case verityDsaSha256:
        return 'DSA SHA-256 (verity)';
    }
    return 'Unknown (0x${id.toRadixString(16).padLeft(4, '0')})';
  }

  static String? digestName(int id) {
    switch (id) {
      case rsaPssSha256:
      case rsaPkcs1Sha256:
      case ecdsaSha256:
      case dsaSha256:
      case verityRsaSha256:
      case verityEcdsaSha256:
      case verityDsaSha256:
        return 'SHA-256';
      case rsaPssSha512:
      case rsaPkcs1Sha512:
      case ecdsaSha512:
        return 'SHA-512';
    }
    return null;
  }

  static bool isVerity(int id) => id == verityRsaSha256 || id == verityEcdsaSha256 || id == verityDsaSha256;
}

class ApkSignException implements Exception {
  ApkSignException(this.message);
  final String message;
  @override
  String toString() => message;
}

class ApkSignOptions {
  const ApkSignOptions({
    this.v1 = true,
    this.v2 = true,
    this.v3 = true,
    this.minSdk = 24,
    int? v3MinSdk,
  }) : v3MinSdk = v3MinSdk ?? (minSdk < 28 ? 28 : minSdk);

  final bool v1;
  final bool v2;
  final bool v3;
  final int minSdk;
  final int v3MinSdk;
}

// ---------------------------------------------------------------------------
// Result models

class ApkSchemeSignerResult {
  ApkSchemeSignerResult({
    required this.scheme,
    required this.verified,
    required this.certificate,
    required this.algorithmIds,
    this.minSdk,
    this.maxSdk,
    this.signatureValid = false,
    this.contentDigestValid = false,
    this.publicKeyMatches = false,
    this.digestVerifiedAlgorithms = const [],
  });
  final String scheme;
  final bool verified;
  final KsCertificate? certificate;
  final List<int> algorithmIds;
  final int? minSdk;
  final int? maxSdk;
  final bool signatureValid;
  final bool contentDigestValid;
  final bool publicKeyMatches;
  final List<int> digestVerifiedAlgorithms;
  final List<String> errors = [];
}

class ApkV1SignerResult {
  ApkV1SignerResult({this.signerName = '', this.certificate});
  final String signerName;
  final KsCertificate? certificate;
  bool verified = false;
  String digestAlgorithm = '';
  final List<String> errors = [];
  int verifiedEntries = 0;
  int totalEntries = 0;
}

class ApkSigningBlockInfo {
  ApkSigningBlockInfo({required this.offset, required this.size, required this.entries});
  final int offset;
  final int size;
  final List<({int id, int valueSize})> entries;
}

class ApkVerifyResult {
  final List<ApkV1SignerResult> v1Signers = [];
  final List<ApkSchemeSignerResult> v2Signers = [];
  final List<ApkSchemeSignerResult> v3Signers = [];
  final List<String> errors = [];
  final List<String> warnings = [];
  ApkSigningBlockInfo? signingBlock;
  bool hasV1 = false;
  bool hasV2Block = false;
  bool hasV3Block = false;

  bool get v1Verified => v1Signers.any((s) => s.verified);
  bool get v2Verified => v2Signers.isNotEmpty && v2Signers.every((s) => s.verified);
  bool get v3Verified => v3Signers.isNotEmpty && v3Signers.every((s) => s.verified);

  /// True when at least one scheme produced a cryptographically valid signer.
  bool get verified => v1Verified || v2Verified || v3Verified;

  /// Strongest set of valid signer certificates for display.
  List<KsCertificate> get signerCertificates {
    final out = <KsCertificate>[];
    void add(KsCertificate? c) {
      if (c == null) return;
      if (!out.any((e) => e.fingerprintSha256 == c.fingerprintSha256)) out.add(c);
    }

    if (v3Verified) {
      for (final s in v3Signers) {
        add(s.certificate);
      }
    } else if (v2Verified) {
      for (final s in v2Signers) {
        add(s.certificate);
      }
    } else if (v1Verified) {
      for (final s in v1Signers.where((s) => s.verified)) {
        add(s.certificate);
      }
    }
    return out;
  }

  String get summary {
    final parts = <String>[];
    if (hasV1 || v1Signers.isNotEmpty) parts.add('v1 ${v1Verified ? 'verified' : 'invalid'}');
    if (hasV2Block) parts.add('v2 ${v2Verified ? 'verified' : 'invalid'}');
    if (hasV3Block) parts.add('v3 ${v3Verified ? 'verified' : 'invalid'}');
    if (parts.isEmpty) return 'Unsigned';
    return parts.join(' · ');
  }
}

// ---------------------------------------------------------------------------
// Little-endian helpers

int _readU32(Uint8List b, int off) {
  if (off < 0 || off + 4 > b.length) throw RangeError('u32 out of range at $off/${b.length}');
  return b[off] | (b[off + 1] << 8) | (b[off + 2] << 16) | (b[off + 3] << 24);
}

int _readU64(Uint8List b, int off) => _readU32(b, off) | (_readU32(b, off + 4) << 32);

void _writeU32(Uint8List b, int off, int v) {
  b[off] = v & 0xFF;
  b[off + 1] = (v >> 8) & 0xFF;
  b[off + 2] = (v >> 16) & 0xFF;
  b[off + 3] = (v >> 24) & 0xFF;
}

Uint8List _u32le(int v) {
  final b = Uint8List(4);
  _writeU32(b, 0, v);
  return b;
}

Uint8List _u64le(int v) {
  final b = Uint8List(8);
  for (var i = 0; i < 8; i++) {
    b[i] = (v >> (8 * i)) & 0xFF;
  }
  return b;
}

Uint8List _lp(List<int> data) => concatBytes([_u32le(data.length), data]);

/// Reads a length-prefixed slice at [pos]; returns (slice, nextPos).
(Uint8List, int) _readLp(Uint8List b, int pos) {
  if (pos < 0 || pos + 4 > b.length) throw ApkSignException('Truncated length-prefixed field');
  final len = _readU32(b, pos);
  final start = pos + 4;
  if (len < 0 || start + len > b.length) throw ApkSignException('Length-prefixed field overruns data');
  return (Uint8List.sublistView(b, start, start + len), start + len);
}

int _findEocd(Uint8List data) {
  final minStart = max(0, data.length - 22 - 0xFFFF);
  for (var i = data.length - 22; i >= minStart; i--) {
    if (_readU32(data, i) == _eocdSignature) {
      final commentLen = data[i + 20] | (data[i + 21] << 8);
      if (i + 22 + commentLen == data.length) return i;
    }
  }
  // Fall back to the last signature if trailing data exists.
  for (var i = data.length - 22; i >= minStart; i--) {
    if (_readU32(data, i) == _eocdSignature) return i;
  }
  throw ApkSignException('Not a ZIP archive: EOCD not found');
}

// ---------------------------------------------------------------------------
// Content digest

Uint8List _digestBytes(String digestName, List<int> data) {
  switch (digestName) {
    case 'SHA-256':
      return Uint8List.fromList(crypto.sha256.convert(data).bytes);
    case 'SHA-512':
      return Uint8List.fromList(crypto.sha512.convert(data).bytes);
    case 'SHA-384':
      return Uint8List.fromList(crypto.sha384.convert(data).bytes);
    case 'SHA-1':
      return Uint8List.fromList(crypto.sha1.convert(data).bytes);
    case 'MD5':
      return Uint8List.fromList(crypto.md5.convert(data).bytes);
  }
  throw ApkSignException('Unsupported digest $digestName');
}

/// Computes the APK Signature Scheme v2/v3 content digest.
///
/// [apk] must be the complete signed/unsigned APK. [blockOffset] is the offset
/// where the APK Signing Block starts (equal to the central directory offset
/// for unsigned ZIPs).
Uint8List apkContentDigest(Uint8List apk, int blockOffset, String digestName) {
  final eocd = _findEocd(apk);
  final cdOffset = _readU32(apk, eocd + 16);
  if (blockOffset < 0 || blockOffset > apk.length || cdOffset < 0 || cdOffset > eocd || blockOffset > cdOffset) {
    throw ApkSignException('Invalid ZIP layout for content digest');
  }
  final section1 = Uint8List.sublistView(apk, 0, blockOffset);
  final section3 = Uint8List.sublistView(apk, cdOffset, eocd);
  final section4 = Uint8List.fromList(apk.sublist(eocd));
  _writeU32(section4, 16, blockOffset);
  final chunkDigests = <int>[];
  var chunkCount = 0;
  for (final section in [section1, section3, section4]) {
    for (var off = 0; off < section.length; off += _chunkSize) {
      final end = min(off + _chunkSize, section.length);
      final chunk = Uint8List(5 + end - off);
      chunk[0] = 0xA5;
      _writeU32(chunk, 1, end - off);
      chunk.setRange(5, chunk.length, section, off);
      chunkDigests.addAll(_digestBytes(digestName, chunk));
      chunkCount++;
    }
  }
  final top = Uint8List(5 + chunkDigests.length);
  top[0] = 0x5A;
  _writeU32(top, 1, chunkCount);
  top.setRange(5, top.length, chunkDigests);
  return _digestBytes(digestName, top);
}

// ---------------------------------------------------------------------------
// Signing block parsing / extraction

class ParsedSigningBlock {
  ParsedSigningBlock(this.offset, this.size, this.pairs);
  final int offset;
  final int size;
  final Map<int, Uint8List> pairs;
}

ParsedSigningBlock? parseApkSigningBlock(Uint8List apk) {
  final int eocd;
  try {
    eocd = _findEocd(apk);
  } catch (_) {
    return null;
  }
  final cdOffset = _readU32(apk, eocd + 16);
  if (cdOffset < 32 || cdOffset > apk.length) return null;
  for (var i = 0; i < 16; i++) {
    if (apk[cdOffset - 16 + i] != _apkSigBlockMagic[i]) return null;
  }
  final sizeFooter = _readU64(apk, cdOffset - 24);
  if (sizeFooter < 24 || sizeFooter > cdOffset - 8) return null;
  final total = sizeFooter + 8;
  final start = cdOffset - total;
  if (_readU64(apk, start) != sizeFooter) return null;
  final pairs = <int, Uint8List>{};
  var pos = start + 8;
  final pairsEnd = cdOffset - 24;
  while (pos < pairsEnd) {
    if (pos + 8 > pairsEnd) return null;
    final len = _readU64(apk, pos);
    if (len < 4 || len > pairsEnd - pos - 8) return null;
    final id = _readU32(apk, pos + 8);
    final valueStart = pos + 12;
    final valueEnd = pos + 8 + len;
    pairs[id] = Uint8List.sublistView(apk, valueStart, valueEnd);
    pos = pos + 8 + len;
  }
  if (pos != pairsEnd) return null;
  return ParsedSigningBlock(start, total, pairs);
}

/// Removes the APK Signing Block (if any) from [apk], returning a clean ZIP.
Uint8List stripApkSigningBlock(Uint8List apk) {
  final block = parseApkSigningBlock(apk);
  if (block == null) return Uint8List.fromList(apk);
  final eocd = _findEocd(apk);
  final cdOffset = _readU32(apk, eocd + 16);
  final out = <int>[];
  out.addAll(Uint8List.sublistView(apk, 0, block.offset));
  out.addAll(Uint8List.sublistView(apk, cdOffset));
  final result = Uint8List.fromList(out);
  final newEocd = eocd - (cdOffset - block.offset);
  _writeU32(result, newEocd + 16, block.offset);
  return result;
}

// ---------------------------------------------------------------------------
// Signer block encoding

Uint8List _buildSignerBlock({
  required Uint8List signedData,
  required List<(int, Uint8List)> signatures,
  required Uint8List publicKey,
  int? minSdk,
  int? maxSdk,
}) {
  final sigRecords = <int>[];
  for (final (id, sig) in signatures) {
    sigRecords.addAll(_lp(concatBytes([_u32le(id), _lp(sig)])));
  }
  final signaturesSeq = _lp(concatBytes(sigRecords));
  final sb = BytesBuilder(copy: false);
  sb.add(_lp(signedData));
  if (minSdk != null && maxSdk != null) {
    sb.add(_u32le(minSdk));
    sb.add(_u32le(maxSdk));
  }
  sb.add(signaturesSeq);
  sb.add(_lp(publicKey));
  return sb.toBytes();
}

Uint8List _buildSignedData({
  required Uint8List contentDigest,
  required int algorithmId,
  required Uint8List certDer,
  required Uint8List spki,
  int? minSdk,
  int? maxSdk,
}) {
  final digestRecord = _lp(concatBytes([_u32le(algorithmId), _lp(contentDigest)]));
  final digests = _lp(digestRecord);
  final certificates = _lp(_lp(certDer));
  final attributes = _lp(Uint8List(0));
  return concatBytes([
    digests,
    certificates,
    if (minSdk != null && maxSdk != null) _u32le(minSdk),
    if (minSdk != null && maxSdk != null) _u32le(maxSdk),
    attributes,
  ]);
}

/// Inserts a v2 and/or v3 APK Signing Block into an already-built ZIP.
Uint8List addApkSigningBlock(
  Uint8List zipBytes,
  KsKeyPair keyPair, {
  bool v2 = true,
  bool v3 = true,
  int v3MinSdk = 28,
  int v3MaxSdk = 0x7FFFFFFF,
}) {
  if (keyPair.privateKey.rsa == null) throw ApkSignException('Only RSA signing keys are supported');
  final eocd = _findEocd(zipBytes);
  final cdOffset = _readU32(zipBytes, eocd + 16);
  if (cdOffset != eocd - 0 && _readU32(zipBytes, eocd - 22) == _eocdSignature) {
    // A ZIP64 locator would be right before EOCD; this writer never produces ZIP64.
    throw ApkSignException('ZIP64 APKs are not supported for signing');
  }
  final pairs = BytesBuilder(copy: false);
  final certDer = keyPair.certificate.der;
  final spki = keyPair.certificate.spki;
  const algId = ApkSigAlgorithm.rsaPkcs1Sha256;
  if (v2) {
    final digest = apkContentDigest(zipBytes, cdOffset, 'SHA-256');
    final signedData = _buildSignedData(contentDigest: digest, algorithmId: algId, certDer: certDer, spki: spki);
    final signature = rsaSignSha256(keyPair.privateKey.rsa!, signedData);
    final signer = _buildSignerBlock(signedData: signedData, signatures: [(algId, signature)], publicKey: spki);
    final value = _lp(_lp(signer));
    pairs.add(_u64le(4 + value.length));
    pairs.add(_u32le(apkV2BlockId));
    pairs.add(value);
  }
  if (v3) {
    final digest = apkContentDigest(zipBytes, cdOffset, 'SHA-256');
    final signedData = _buildSignedData(contentDigest: digest, algorithmId: algId, certDer: certDer, spki: spki, minSdk: v3MinSdk, maxSdk: v3MaxSdk);
    final signature = rsaSignSha256(keyPair.privateKey.rsa!, signedData);
    final signer = _buildSignerBlock(signedData: signedData, signatures: [(algId, signature)], publicKey: spki, minSdk: v3MinSdk, maxSdk: v3MaxSdk);
    final value = _lp(_lp(signer));
    pairs.add(_u64le(4 + value.length));
    pairs.add(_u32le(apkV3BlockId));
    pairs.add(value);
  }
  final pairBytes = pairs.toBytes();
  final sizeField = pairBytes.length + 24;
  final block = BytesBuilder(copy: false)
    ..add(_u64le(sizeField))
    ..add(pairBytes)
    ..add(_u64le(sizeField))
    ..add(_apkSigBlockMagic);
  final blockBytes = block.toBytes();
  final out = Uint8List(zipBytes.length + blockBytes.length);
  out.setRange(0, cdOffset, zipBytes);
  out.setRange(cdOffset, cdOffset + blockBytes.length, blockBytes);
  out.setRange(cdOffset + blockBytes.length, out.length, zipBytes, cdOffset);
  final newEocd = eocd + blockBytes.length;
  _writeU32(out, newEocd + 16, cdOffset + blockBytes.length);
  return out;
}

// ---------------------------------------------------------------------------
// Signing (v1 + v2/v3)

const Set<String> _reservedSignatureExtensions = {'.SF', '.RSA', '.DSA', '.EC'};

bool isJarSignatureMetaEntry(String name) {
  final upper = name.toUpperCase();
  if (!upper.startsWith('META-INF/')) return false;
  final rest = upper.substring('META-INF/'.length);
  if (rest.contains('/')) return false;
  if (rest == 'MANIFEST.MF') return true;
  for (final ext in _reservedSignatureExtensions) {
    if (rest.endsWith(ext) && rest.length > ext.length) return true;
  }
  return rest.startsWith('SIG-');
}

String _base64(List<int> bytes) => base64.encode(bytes);

List<int> _wrapManifestHeader(String key, String value) {
  final text = '$key: $value';
  final out = <int>[];
  var currentLen = 0;
  var first = true;
  for (final rune in text.runes) {
    final ch = String.fromCharCode(rune);
    final bytes = utf8.encode(ch);
    final limit = first ? 70 : 71; // room for CRLF (first) or leading space + CRLF
    if (currentLen + bytes.length > limit && currentLen > 0) {
      out.addAll([13, 10]);
      first = false;
      out.add(32);
      currentLen = 1;
    }
    out.addAll(bytes);
    currentLen += bytes.length;
  }
  out.addAll([13, 10]);
  return out;
}

class _JarManifestSection {
  _JarManifestSection(this.attributes, this.rawBytes, this.name);
  final Map<String, String> attributes;
  final Uint8List rawBytes;
  final String? name;
}

List<_JarManifestSection> _parseManifestSections(Uint8List bytes) {
  final sections = <_JarManifestSection>[];
  var start = 0;
  var lineStart = 0;
  var i = 0;
  void finish(int end) {
    if (end <= start) return;
    final raw = Uint8List.sublistView(bytes, start, end);
    final attrs = <String, String>{};
    String? lastName;
    final text = utf8.decode(raw, allowMalformed: true);
    for (final rawLine in text.split('\n')) {
      final line = rawLine.endsWith('\r') ? rawLine.substring(0, rawLine.length - 1) : rawLine;
      if (line.isEmpty) continue;
      if (line.startsWith(' ') && lastName != null) {
        attrs[lastName] = '${attrs[lastName]}${line.substring(1)}';
        continue;
      }
      final colon = line.indexOf(':');
      if (colon <= 0) continue;
      final key = line.substring(0, colon);
      var value = line.substring(colon + 1);
      if (value.startsWith(' ')) value = value.substring(1);
      attrs[key] = value;
      lastName = key;
    }
    sections.add(_JarManifestSection(attrs, raw, attrs['Name']));
  }

  while (i < bytes.length) {
    if (bytes[i] == 10) {
      var lineIsBlank = true;
      for (var j = lineStart; j < i; j++) {
        if (bytes[j] != 13) {
          lineIsBlank = false;
          break;
        }
      }
      if (lineIsBlank) {
        finish(i + 1);
        start = i + 1;
      }
      lineStart = i + 1;
    }
    i++;
  }
  if (start < bytes.length) finish(bytes.length);
  return sections;
}

class _PreparedJarSignature {
  _PreparedJarSignature(this.manifestBytes, this.sfBytes, this.pkcs7Bytes, this.baseName);
  final Uint8List manifestBytes;
  final Uint8List sfBytes;
  final Uint8List pkcs7Bytes;
  final String baseName;
}

String _digestKey(String alg, {bool manifest = false}) {
  final prefix = switch (alg) {
    'SHA-256' => 'SHA-256',
    'SHA-512' => 'SHA-512',
    'SHA-384' => 'SHA-384',
    'SHA-1' => 'SHA1',
    'MD5' => 'MD5',
    _ => alg,
  };
  return manifest ? '$prefix-Digest-Manifest' : '$prefix-Digest';
}

_PreparedJarSignature _createJarSignature(List<(String, Uint8List)> entries, KsKeyPair key, {required bool hasV2, required bool hasV3}) {
  final manifest = BytesBuilder(copy: false);
  final mainSection = <int>[];
  mainSection.addAll(_wrapManifestHeader('Manifest-Version', '1.0'));
  mainSection.addAll(_wrapManifestHeader('Created-By', '1.0 (KS Files)'));
  mainSection.addAll([13, 10]);
  manifest.add(mainSection);
  final mainDigest = _digestBytes('SHA-256', mainSection);
  final entrySections = <(String, Uint8List)>[];
  for (final (name, data) in entries) {
    final sec = <int>[];
    sec.addAll(_wrapManifestHeader('Name', name));
    sec.addAll(_wrapManifestHeader('SHA-256-Digest', _base64(_digestBytes('SHA-256', data))));
    sec.addAll([13, 10]);
    manifest.add(sec);
    entrySections.add((name, Uint8List.fromList(sec)));
  }
  final manifestBytes = manifest.toBytes();
  final sf = BytesBuilder(copy: false);
  sf.add(_wrapManifestHeader('Signature-Version', '1.0'));
  sf.add(_wrapManifestHeader('Created-By', '1.0 (KS Files)'));
  sf.add(_wrapManifestHeader('SHA-256-Digest-Manifest', _base64(_digestBytes('SHA-256', manifestBytes))));
  sf.add(_wrapManifestHeader('SHA-256-Digest-Manifest-Main-Attributes', _base64(mainDigest)));
  final schemes = <String>[if (hasV2) '2', if (hasV3) '3'];
  if (schemes.isNotEmpty) sf.add(_wrapManifestHeader('X-Android-APK-Signed', schemes.join(', ')));
  sf.addAll([13, 10]);
  for (final (name, sectionBytes) in entrySections) {
    sf.addAll(_wrapManifestHeader('Name', name));
    sf.addAll(_wrapManifestHeader('SHA-256-Digest', _base64(_digestBytes('SHA-256', sectionBytes))));
    sf.addAll([13, 10]);
  }
  final sfBytes = sf.toBytes();
  final pkcs7 = _buildPkcs7Detached(sfBytes, key);
  return _PreparedJarSignature(manifestBytes, sfBytes, pkcs7, 'CERT');
}

(String, Uint8List) _certIssuerAndSerial(KsCertificate cert) {
  final tbs = parseAsn1Node(cert.tbsDer, 0, cert.tbsDer.length, true);
  final fields = tbs.children;
  var i = 0;
  if (fields.isNotEmpty && fields[0].tag == 0xA0) i++;
  final serial = fields[i];
  final issuer = fields[i + 2];
  return (hexOf(issuer.raw), Uint8List.fromList(serial.value));
}

Uint8List _buildPkcs7Detached(Uint8List content, KsKeyPair key) {
  final cert = key.certificate;
  final tbs = parseAsn1Node(cert.tbsDer, 0, cert.tbsDer.length, true).children;
  var i = 0;
  if (tbs.isNotEmpty && tbs[0].tag == 0xA0) i++;
  final serialNode = tbs[i];
  final issuerNode = tbs[i + 2];
  final issuerAndSerial = derSequence([issuerNode.raw, serialNode.raw]);
  final signature = rsaSignSha256(key.privateKey.rsa!, content);
  final digestAlg = derSequence([derOid(Oids.sha256), derNull()]);
  final sigAlg = derSequence([derOid(Oids.rsaEncryption), derNull()]);
  final signerInfo = derSequence([
    derInteger(BigInt.one),
    issuerAndSerial,
    digestAlg,
    sigAlg,
    derOctetString(signature),
  ]);
  final signedData = derSequence([
    derInteger(BigInt.one),
    derSet([digestAlg]),
    derSequence([derOid(Oids.data)]),
    derTlv(0xA0, cert.der),
    derSet([signerInfo]),
  ]);
  return derSequence([
    derOid(Oids.signedData),
    derTlv(0xA0, signedData),
  ]);
}

/// Signs an APK (ZIP bytes) and returns the signed APK bytes.
///
/// The original bytes are not modified. All existing v1 signature artifacts
/// and any previous APK Signing Block are replaced. Entries are rewritten in
/// their original order with alignment suitable for Android (stored `.so`
/// aligned to 4 KiB, stored `resources.arsc`/`.dex` aligned to 4 bytes).
Uint8List signApk(Uint8List apkBytes, KsKeyPair keyPair, {ApkSignOptions options = const ApkSignOptions()}) {
  if (!options.v1 && !options.v2 && !options.v3) throw ApkSignException('Select at least one signature scheme');
  final ZipArchive archive;
  try {
    archive = ZipArchive.read(apkBytes);
  } catch (e) {
    throw ApkSignException('Input is not a readable ZIP/APK: $e');
  }
  final entries = <ZipWriteEntry>[];
  final plainForManifest = <(String, Uint8List)>[];
  for (final e in archive.entries) {
    if (e.isDirectory) {
      entries.add(ZipWriteEntry(name: e.name, data: const [], compression: ZipCompression.store));
      continue;
    }
    if (isJarSignatureMetaEntry(e.name)) continue;
    final data = archive.readEntry(e, verifyCrc: true);
    final lower = e.name.toLowerCase();
    final storeForced = lower.endsWith('.so') || lower == 'resources.arsc';
    final align = lower.endsWith('.so') ? 4096 : (lower == 'resources.arsc' || lower.endsWith('.dex') ? 4 : 1);
    entries.add(ZipWriteEntry(
      name: e.name,
      data: data,
      compression: storeForced ? ZipCompression.store : (e.isStored ? ZipCompression.store : ZipCompression.auto),
      alignment: align,
      modTime: e.modTime,
      modDate: e.modDate,
      unixMode: e.unixMode,
    ));
    plainForManifest.add((e.name, data));
  }
  if (options.v1) {
    final sig = _createJarSignature(plainForManifest, keyPair, hasV2: options.v2, hasV3: options.v3);
    entries.add(ZipWriteEntry.text('META-INF/MANIFEST.MF', utf8.decode(sig.manifestBytes), compression: ZipCompression.deflate));
    entries.add(ZipWriteEntry.text('META-INF/${sig.baseName}.SF', utf8.decode(sig.sfBytes), compression: ZipCompression.deflate));
    entries.add(ZipWriteEntry(name: 'META-INF/${sig.baseName}.RSA', data: sig.pkcs7Bytes, compression: ZipCompression.deflate));
  }
  final zip = ZipWriter.build(entries, defaultAlignment: 4);
  if (options.v2 || options.v3) {
    return addApkSigningBlock(zip, keyPair, v2: options.v2, v3: options.v3, v3MinSdk: options.v3MinSdk);
  }
  return zip;
}

// ---------------------------------------------------------------------------
// Verification: v2/v3

List<Uint8List> _lpItems(Uint8List data) {
  final out = <Uint8List>[];
  var pos = 0;
  while (pos < data.length) {
    final (item, next) = _readLp(data, pos);
    out.add(item);
    pos = next;
  }
  return out;
}

String? _signatureOidForApkAlg(int algId) {
  switch (algId) {
    case ApkSigAlgorithm.rsaPssSha256:
    case ApkSigAlgorithm.rsaPssSha512:
      return Oids.rsassaPss;
    case ApkSigAlgorithm.rsaPkcs1Sha256:
    case ApkSigAlgorithm.verityRsaSha256:
      return Oids.sha256WithRsa;
    case ApkSigAlgorithm.rsaPkcs1Sha512:
      return Oids.sha512WithRsa;
    case ApkSigAlgorithm.ecdsaSha256:
    case ApkSigAlgorithm.verityEcdsaSha256:
      return Oids.ecdsaWithSha256;
    case ApkSigAlgorithm.ecdsaSha512:
      return Oids.ecdsaWithSha512;
  }
  return null;
}

bool _verifyApkSignature(int algId, Uint8List spki, Uint8List data, Uint8List signature) {
  final oid = _signatureOidForApkAlg(algId);
  if (oid == null) return false;
  if (oid == Oids.rsassaPss) {
    final hashOid = algId == ApkSigAlgorithm.rsaPssSha512 ? Oids.sha512 : Oids.sha256;
    return verifyWithSpki(
      spkiDer: spki,
      signatureAlgorithmOid: Oids.rsassaPss,
      pssHashOid: hashOid,
      pssSaltLength: algId == ApkSigAlgorithm.rsaPssSha512 ? 64 : 32,
      data: data,
      signature: signature,
    );
  }
  return verifyWithSpki(spkiDer: spki, signatureAlgorithmOid: oid, data: data, signature: signature);
}

List<ApkSchemeSignerResult> _verifySchemeValue(Uint8List apk, int blockOffset, Uint8List value, String scheme) {
  final results = <ApkSchemeSignerResult>[];
  final List<Uint8List> signers;
  try {
    final (signersSeq, _) = _readLp(value, 0);
    signers = _lpItems(signersSeq);
  } catch (e) {
    results.add(ApkSchemeSignerResult(scheme: scheme, verified: false, certificate: null, algorithmIds: const [])..errors.add('Malformed $scheme signer sequence: $e'));
    return results;
  }
  for (final signer in signers) {
    results.add(_verifyOneSigner(apk, blockOffset, signer, scheme));
  }
  return results;
}

ApkSchemeSignerResult _verifyOneSigner(Uint8List apk, int blockOffset, Uint8List signer, String scheme) {
  final errors = <String>[];
  int? minSdk;
  int? maxSdk;
  Uint8List? certsBytes;
  Uint8List? digestsBytes;
  Uint8List? signaturesBytes;
  Uint8List? publicKey;
  Uint8List? signedData;
  final signatureAlgorithms = <int>[];
  KsCertificate? cert;
  var outerMinSdk = 0;
  var outerMaxSdk = 0;
  try {
    var pos = 0;
    final (signedDataSlice, next) = _readLp(signer, pos);
    signedData = signedDataSlice;
    pos = next;
    if (scheme != 'v2') {
      if (pos + 8 > signer.length) throw ApkSignException('missing SDK range');
      outerMinSdk = _readU32(signer, pos);
      outerMaxSdk = _readU32(signer, pos + 4);
      pos += 8;
    }
    final (sigsSlice, next2) = _readLp(signer, pos);
    signaturesBytes = sigsSlice;
    pos = next2;
    final (pkSlice, next3) = _readLp(signer, pos);
    publicKey = pkSlice;
    pos = next3;
    if (pos != signer.length) throw ApkSignException('trailing bytes in signer');

    var sp = 0;
    final (digestsSlice, sn1) = _readLp(signedData, sp);
    digestsBytes = digestsSlice;
    sp = sn1;
    final (certsSlice, sn2) = _readLp(signedData, sp);
    certsBytes = certsSlice;
    sp = sn2;
    if (scheme != 'v2') {
      if (sp + 8 > signedData.length) throw ApkSignException('missing SDK range in signed data');
      minSdk = _readU32(signedData, sp);
      maxSdk = _readU32(signedData, sp + 4);
      sp += 8;
    }
    final (attrsSlice, sn3) = _readLp(signedData, sp);
    // Validate attribute structure (each is length-prefixed, at least 4 bytes).
    for (final a in _lpItems(attrsSlice)) {
      if (a.length < 4) errors.add('Malformed additional attribute');
    }
    sp = sn3;
    if (sp != signedData.length) throw ApkSignException('trailing bytes in signed data');
    final certItems = _lpItems(certsSlice);
    if (certItems.isEmpty) throw ApkSignException('No certificates in signer');
    cert = KsCertificate.parse(certItems.first);
    for (final s in _lpItems(sigsSlice)) {
      if (s.length < 4) throw ApkSignException('Malformed signature record');
      final algId = _readU32(s, 0);
      final (sig, end) = _readLp(s, 4);
      if (end != s.length) throw ApkSignException('Trailing bytes in signature record');
      signatureAlgorithms.add(algId);
      if (sig.isEmpty) errors.add('Empty signature for ${ApkSigAlgorithm.name(algId)}');
    }
  } catch (e) {
    errors.add(e.toString());
    return ApkSchemeSignerResult(scheme: scheme, verified: false, certificate: cert, algorithmIds: signatureAlgorithms)
      ..errors.addAll(errors);
  }

  final publicKeyMatches = _bytesEqual(publicKey!, cert.spki);
  if (!publicKeyMatches) errors.add('Public key does not match the first certificate');
  if (scheme != 'v2' && (outerMinSdk != minSdk! || outerMaxSdk != maxSdk)) {
    errors.add('Outer SDK range differs from signed SDK range');
  }

  // Parse signed digests.
  final digests = <int, Uint8List>{};
  try {
    for (final d in _lpItems(digestsBytes!)) {
      if (d.length < 4) throw ApkSignException('Malformed digest record');
      final algId = _readU32(d, 0);
      final (digest, end) = _readLp(d, 4);
      if (end != d.length) throw ApkSignException('Trailing bytes in digest record');
      digests[algId] = digest;
    }
  } catch (e) {
    errors.add('Malformed digests: $e');
  }

  // Pair signatures with algorithms. The strongest supported algorithm is checked.
  final signatures = <int, Uint8List>{};
  try {
    for (final s in _lpItems(signaturesBytes!)) {
      final algId = _readU32(s, 0);
      final (sig, _) = _readLp(s, 4);
      signatures[algId] = sig;
    }
  } catch (e) {
    errors.add('Malformed signatures: $e');
  }
  if (signatures.keys.toSet().difference(digests.keys.toSet()).isNotEmpty) {
    errors.add('Signature algorithm list differs from signed digest list');
  }

  int? chosen;
  for (final id in signatures.keys) {
    if (ApkSigAlgorithm.digestName(id) != null && !ApkSigAlgorithm.isVerity(id)) {
      if (chosen == null || _algStrength(id) > _algStrength(chosen)) chosen = id;
    }
  }
  var signatureValid = false;
  var digestValid = false;
  final verifiedDigestAlgs = <int>[];
  if (chosen == null) {
    errors.add('No supported, non-verity signature algorithm present');
  } else {
    final sig = signatures[chosen]!;
    signatureValid = _verifyApkSignature(chosen, publicKey!, signedData!, sig);
    if (!signatureValid) errors.add('Signature verification failed for ${ApkSigAlgorithm.name(chosen)}');
    final storedDigest = digests[chosen];
    final digestName = ApkSigAlgorithm.digestName(chosen)!;
    if (storedDigest == null) {
      errors.add('No content digest for ${ApkSigAlgorithm.name(chosen)}');
    } else {
      try {
        final computed = apkContentDigest(apk, blockOffset, digestName);
        digestValid = _bytesEqual(computed, storedDigest);
        if (digestValid) verifiedDigestAlgs.add(chosen);
        if (!digestValid) errors.add('APK content digest mismatch (APK was modified after signing)');
      } catch (e) {
        errors.add('Could not compute APK content digest: $e');
      }
    }
  }
  // Check any additional supported non-verity signatures too, but the strongest
  // one determines digest verification.
  for (final id in signatures.keys) {
    if (id == chosen || ApkSigAlgorithm.isVerity(id) || ApkSigAlgorithm.digestName(id) == null) continue;
    if (digests[id] == null) {
      errors.add('Missing signed digest for ${ApkSigAlgorithm.name(id)}');
    }
  }
  final verified = signatureValid && digestValid && publicKeyMatches && errors.isEmpty;
  return ApkSchemeSignerResult(
    scheme: scheme,
    verified: verified,
    certificate: cert,
    algorithmIds: signatureAlgorithms,
    minSdk: minSdk,
    maxSdk: maxSdk,
    signatureValid: signatureValid,
    contentDigestValid: digestValid,
    publicKeyMatches: publicKeyMatches,
    digestVerifiedAlgorithms: verifiedDigestAlgs,
  )..errors.addAll(errors);
}

int _algStrength(int id) {
  // Prefer SHA-512 variants and PKCS#1 over PSS for our own verification order.
  var score = 0;
  if (ApkSigAlgorithm.digestName(id) == 'SHA-512') score += 10;
  if (id == ApkSigAlgorithm.rsaPkcs1Sha256 || id == ApkSigAlgorithm.rsaPkcs1Sha512) score += 2;
  return score;
}

bool _bytesEqual(List<int> a, List<int> b) {
  if (a.length != b.length) return false;
  for (var i = 0; i < a.length; i++) {
    if (a[i] != b[i]) return false;
  }
  return true;
}

// ---------------------------------------------------------------------------
// Verification: v1 (JAR)

class Pkcs7Verification {
  Pkcs7Verification({required this.valid, this.signerCertificate, this.certificates = const [], this.digestAlgorithm = '', this.signatureAlgorithm = ''});
  final bool valid;
  final KsCertificate? signerCertificate;
  final List<KsCertificate> certificates;
  final String digestAlgorithm;
  final String signatureAlgorithm;
  final List<String> errors = [];
}

Pkcs7Verification verifyPkcs7Detached(Uint8List content, Uint8List pkcs7Der) {
  final errors = <String>[];
  final certs = <KsCertificate>[];
  try {
    final ci = parseAsn1Node(pkcs7Der, 0, pkcs7Der.length, true);
    if (ci.tag != 0x30) throw Asn1Exception('ContentInfo is not a SEQUENCE');
    final ciKids = ci.children;
    if (ciKids.length < 2 || ciKids[0].asOid != Oids.signedData) throw Asn1Exception('Not a CMS SignedData ContentInfo');
    final explicit = ciKids.last;
    if (explicit.tag != 0xA0) throw Asn1Exception('Missing SignedData [0]');
    final sd = parseAsn1Node(explicit.value, 0, explicit.value.length, true);
    final sdk = sd.children;
    // version, digestAlgorithms, encapContentInfo, [0] certs?, [1] crls?, signerInfos
    var idx = 3;
    if (idx < sdk.length && sdk[idx].tag == 0xA0) {
      for (final c in sdk[idx].children) {
        try {
          certs.add(KsCertificate.parse(c.raw));
        } catch (e) {
          errors.add('Skipping unreadable certificate: $e');
        }
      }
      idx++;
    }
    if (idx < sdk.length && sdk[idx].tag == 0xA1) idx++;
    if (idx >= sdk.length || sdk[idx].tag != 0x31) throw Asn1Exception('SignerInfos missing');
    final signerInfos = sdk[idx].children;
    if (signerInfos.isEmpty) throw Asn1Exception('No SignerInfo present');
    var anyValid = false;
    KsCertificate? chosenCert;
    var digestAlgName = '';
    var sigAlgName = '';
    for (final si in signerInfos) {
      final f = si.children;
      if (f.length < 5) {
        errors.add('SignerInfo is incomplete');
        continue;
      }
      var p = 0;
      p++; // version
      final sid = f[p++];
      final digestAlgSeq = f[p++].children;
      if (digestAlgSeq.isEmpty) throw Asn1Exception('DigestAlgorithm missing');
      final digestOid = digestAlgSeq[0].asOid;
      final digestName = digestNameForOid(digestOid);
      digestAlgName = digestName.isNotEmpty ? digestName : digestOid;
      Asn1Node? signedAttrs;
      if (p < f.length && f[p].tag == 0xA0) signedAttrs = f[p++];
      final sigAlgSeq = f[p++].children;
      if (sigAlgSeq.isEmpty || p >= f.length || f[p].tag != 0x04) throw Asn1Exception('SignatureAlgorithm/Signature missing');
      final sigOid = sigAlgSeq[0].asOid;
      final signature = f[p].asOctets;
      // Locate signer cert by issuer+serial or subjectKeyIdentifier.
      KsCertificate? signerCert;
      if (sid.tag == 0x30 && sid.children.length >= 2) {
        final issuerRaw = hexOf(sid.children[0].raw);
        final serialBytes = Uint8List.fromList(sid.children[1].value);
        for (final c in certs) {
          final (issuer, serial) = _certIssuerAndSerial(c);
          if (issuer == issuerRaw && _bytesEqual(serial, serialBytes)) {
            signerCert = c;
            break;
          }
        }
      }
      signerCert ??= certs.isNotEmpty ? certs.first : null;
      if (signerCert == null) {
        errors.add('No certificate available for SignerInfo');
        continue;
      }
      Uint8List dataToVerify;
      if (signedAttrs != null) {
        final attrs = signedAttrs.children;
        Uint8List? messageDigest;
        String? contentType;
        for (final attr in attrs) {
          final ak = attr.children;
          if (ak.length < 2) continue;
          final oid = ak[0].asOid;
          final values = ak[1].children;
          if (values.isEmpty) continue;
          if (oid == Oids.messageDigest && values.first.tag == 0x04) messageDigest = values.first.asOctets;
          if (oid == Oids.contentType && values.first.tag == 0x06) contentType = values.first.asOid;
        }
        if (digestName.isEmpty) {
          errors.add('Unsupported digest algorithm in SignedAttributes verification');
          continue;
        }
        if (messageDigest == null) {
          errors.add('SignedAttributes has no messageDigest');
          continue;
        }
        final actual = _digestBytes(digestName, content);
        if (!_bytesEqual(actual, messageDigest)) {
          errors.add('messageDigest does not match signed content');
          continue;
        }
        if (contentType != null && contentType != Oids.data) {
          errors.add('Unexpected contentType in SignedAttributes');
          continue;
        }
        dataToVerify = Uint8List.fromList(signedAttrs.raw);
        dataToVerify[0] = 0x31;
      } else {
        dataToVerify = content;
      }
      String verifyOid = sigOid;
      if (sigOid == Oids.rsaEncryption) {
        switch (digestName) {
          case 'SHA-256':
            verifyOid = Oids.sha256WithRsa;
          case 'SHA-512':
            verifyOid = Oids.sha512WithRsa;
          case 'SHA-384':
            verifyOid = Oids.sha384WithRsa;
          case 'SHA-1':
            verifyOid = Oids.sha1WithRsa;
          default:
            errors.add('Unsupported digest $digestOid for RSA');
            continue;
        }
      }
      sigAlgName = oidDisplayName(sigOid);
      final valid = verifyWithSpki(spkiDer: signerCert.spki, signatureAlgorithmOid: verifyOid, data: dataToVerify, signature: signature);
      if (valid) {
        anyValid = true;
        chosenCert = signerCert;
      } else {
        errors.add('PKCS#7 signature verification failed');
      }
    }
    return Pkcs7Verification(valid: anyValid, signerCertificate: chosenCert, certificates: certs, digestAlgorithm: digestAlgName, signatureAlgorithm: sigAlgName)..errors.addAll(errors);
  } catch (e) {
    errors.add('Malformed PKCS#7: $e');
    return Pkcs7Verification(valid: false, certificates: certs)..errors.addAll(errors);
  }
}

String? _normalizeDigestAlgFromKey(String key, String suffix) {
  if (!key.endsWith(suffix)) return null;
  final prefix = key.substring(0, key.length - suffix.length);
  switch (prefix) {
    case 'SHA-256':
    case 'SHA-512':
    case 'SHA-384':
    case 'SHA1':
    case 'SHA-1':
    case 'MD5':
      return prefix == 'SHA1' ? 'SHA-1' : prefix;
  }
  return null;
}

ApkV1SignerResult _verifyV1Signer(ZipArchive archive, String sfName, String blockName) {
  final result = ApkV1SignerResult(signerName: sfName);
  try {
    final manifestEntry = archive.find('META-INF/MANIFEST.MF');
    final sfEntry = archive.find(sfName);
    final blockEntry = archive.find(blockName);
    if (manifestEntry == null || sfEntry == null || blockEntry == null) {
      result.errors.add('Missing manifest, signature file or signature block');
      return result;
    }
    final manifestBytes = archive.readEntry(manifestEntry, verifyCrc: true);
    final sfBytes = archive.readEntry(sfEntry, verifyCrc: true);
    final blockBytes = archive.readEntry(blockEntry, verifyCrc: true);
    final pkcs7 = verifyPkcs7Detached(sfBytes, blockBytes);
    result.certificate = pkcs7.signerCertificate ?? (pkcs7.certificates.isNotEmpty ? pkcs7.certificates.first : null);
    result.digestAlgorithm = pkcs7.digestAlgorithm;
    if (!pkcs7.valid) {
      result.errors.addAll(pkcs7.errors.isEmpty ? ['PKCS#7 signature invalid'] : pkcs7.errors);
    }
    final manifestSections = _parseManifestSections(manifestBytes);
    final sfSections = _parseManifestSections(sfBytes);
    if (manifestSections.isEmpty || sfSections.isEmpty) {
      result.errors.add('Empty manifest or signature file');
      return result;
    }
    final mainSf = sfSections.first.attributes;
    var sfValid = false;
    // Whole-manifest digest.
    for (final entry in mainSf.entries) {
      final alg = _normalizeDigestAlgFromKey(entry.key, '-Digest-Manifest');
      if (alg == null) continue;
      final expected = _base64(_digestBytes(alg, manifestBytes));
      if (expected == entry.value) {
        sfValid = true;
        break;
      }
      result.errors.add('${entry.key} does not match MANIFEST.MF');
    }
    // If no whole-manifest digest matched, allow verification via main attributes + section digests.
    if (!sfValid) {
      var mainOk = false;
      for (final entry in mainSf.entries) {
        final alg = _normalizeDigestAlgFromKey(entry.key, '-Digest-Manifest-Main-Attributes');
        if (alg == null) continue;
        if (entry.value == _base64(_digestBytes(alg, manifestSections.first.rawBytes))) mainOk = true;
      }
      if (!mainOk) {
        result.errors.add('No valid manifest digest in $sfName');
      }
    }
    // Verify per-section SF digests against manifest sections.
    final manifestByName = <String, _JarManifestSection>{};
    for (final s in manifestSections.skip(1)) {
      if (s.name != null) manifestByName[s.name!] = s;
    }
    for (final s in sfSections.skip(1)) {
      final name = s.name;
      if (name == null) continue;
      final ms = manifestByName[name];
      if (ms == null) {
        result.errors.add('$sfName references $name which is not in MANIFEST.MF');
        continue;
      }
      for (final entry in s.attributes.entries) {
        final alg = _normalizeDigestAlgFromKey(entry.key, '-Digest');
        if (alg == null) continue;
        if (entry.value != _base64(_digestBytes(alg, ms.rawBytes))) {
          result.errors.add('SF section digest mismatch for $name');
        }
      }
    }
    // Required manifest entries: every non-signature entry in the archive.
    final archiveByName = <String, ZipEntry>{};
    for (final e in archive.entries) {
      if (e.isDirectory) continue;
      if (isJarSignatureMetaEntry(e.name)) continue;
      archiveByName[e.name] = e;
    }
    result.totalEntries = archiveByName.length;
    if (manifestByName.isEmpty && archiveByName.isNotEmpty) {
      result.errors.add('MANIFEST.MF has no entry sections');
    }
    for (final entry in archiveByName.entries) {
      final name = entry.key;
      final ms = manifestByName[name];
      if (ms == null) {
        result.errors.add('Entry is not listed in MANIFEST.MF: $name');
        continue;
      }
      final data = archive.readEntry(entry.value, verifyCrc: true);
      var verified = false;
      for (final attr in ms.attributes.entries) {
        final alg = _normalizeDigestAlgFromKey(attr.key, '-Digest');
        if (alg == null) continue;
        final actual = _base64(_digestBytes(alg, data));
        if (actual == attr.value) {
          verified = true;
          break;
        }
      }
      if (verified) {
        result.verifiedEntries++;
      } else {
        result.errors.add('Entry digest mismatch: $name');
      }
    }
    for (final name in manifestByName.keys) {
      if (!archiveByName.containsKey(name)) result.errors.add('MANIFEST.MF lists missing entry: $name');
    }
    result.verified = pkcs7.valid && result.errors.isEmpty && result.verifiedEntries == result.totalEntries && result.errors.isEmpty;
    // Errors like a non-fatal malformed extra section should still block verification.
    if (result.errors.isNotEmpty) result.verified = false;
    return result;
  } catch (e) {
    result.errors.add(e.toString());
    return result;
  }
}

// ---------------------------------------------------------------------------
// Public verification entry point

/// Verifies all APK signature schemes found in [apkBytes].
ApkVerifyResult verifyApk(Uint8List apkBytes) {
  final result = ApkVerifyResult();
  ZipArchive archive;
  try {
    archive = ZipArchive.read(apkBytes);
  } catch (e) {
    result.errors.add('Not a readable ZIP/APK: $e');
    return result;
  }
  // --- v1
  final sfEntries = archive.entries.where((e) => !e.isDirectory && isJarSignatureMetaEntry(e.name) && e.name.toUpperCase().endsWith('.SF')).toList();
  for (final sf in sfEntries) {
    final base = sf.name.substring(0, sf.name.length - 3);
    String? blockName;
    for (final ext in ['.RSA', '.EC', '.DSA']) {
      final candidate = '$base$ext';
      final match = archive.entries.where((e) => e.name.toUpperCase() == candidate.toUpperCase()).toList();
      if (match.isNotEmpty) {
        blockName = match.first.name;
        break;
      }
    }
    if (blockName == null) {
      final r = ApkV1SignerResult(signerName: sf.name)..errors.add('No .RSA/.EC/.DSA signature block for ${sf.name}');
      result.v1Signers.add(r);
      continue;
    }
    result.v1Signers.add(_verifyV1Signer(archive, sf.name, blockName));
  }
  result.hasV1 = result.v1Signers.isNotEmpty;
  if (!result.hasV1) result.warnings.add('No v1 (JAR) signature');

  // --- v2/v3 signing block
  final block = parseApkSigningBlock(apkBytes);
  if (block != null) {
    result.signingBlock = ApkSigningBlockInfo(
      offset: block.offset,
      size: block.size,
      entries: [for (final id in block.pairs.keys) (id: id, valueSize: block.pairs[id]!.length)],
    );
    final v2Value = block.pairs[apkV2BlockId];
    if (v2Value != null) {
      result.hasV2Block = true;
      final r = _verifySchemeValue(apkBytes, block.offset, v2Value, 'v2');
      result.v2Signers.addAll(r);
      for (final s in r) {
        if (!s.verified) {
          result.errors.addAll(s.errors.map((e) => 'v2: $e'));
        }
      }
    }
    final v3Value = block.pairs[apkV3BlockId];
    if (v3Value != null) {
      result.hasV3Block = true;
      final r = _verifySchemeValue(apkBytes, block.offset, v3Value, 'v3');
      result.v3Signers.addAll(r);
      for (final s in r) {
        if (!s.verified) {
          result.errors.addAll(s.errors.map((e) => 'v3: $e'));
        }
      }
    }
    if (v2Value == null) result.warnings.add('No v2 signature block');
    if (v3Value == null) result.warnings.add('No v3 signature block');
  } else {
    result.warnings.add('No APK Signing Block (v2/v3)');
  }
  for (final s in result.v1Signers) {
    if (!s.verified) {
      result.errors.addAll(s.errors.map((e) => 'v1 (${s.signerName}): $e'));
    }
  }
  // Validate ZIP central directory offset sanity.
  try {
    final eocd = _findEocd(apkBytes);
    final cdOff = _readU32(apkBytes, eocd + 16);
    if (cdOff < 0 || cdOff > eocd) result.errors.add('Invalid ZIP central directory offset');
  } catch (e) {
    result.errors.add(e.toString());
  }
  return result;
}

/// Returns true when [bytes] starts with a ZIP local file header or EOCD marker.
bool looksLikeZip(Uint8List bytes) => bytes.length >= 4 && bytes[0] == 0x50 && bytes[1] == 0x4B && (bytes[2] == 0x03 || bytes[2] == 0x05 || bytes[2] == 0x07);

/// Convenience helper for tests/UI: formats verification errors/warnings.
String describeVerification(ApkVerifyResult r) {
  final parts = <String>[r.summary];
  if (r.errors.isNotEmpty) parts.add('${r.errors.length} issue(s)');
  return parts.join(' · ');
}

/// Unused import guard: BytesBuilder is re-exported through dart:typed_data.
// ignore: unused_element
void _keepBytesBuilder(BytesBuilder b) => b.length;
