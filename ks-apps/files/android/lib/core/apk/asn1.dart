import 'dart:convert';
import 'dart:typed_data';

/// Minimal DER/BER reader and DER writer used by the pure-Dart APK signer.
///
/// Only the subset required for X.509 certificates, PKCS#8/PKCS#1 keys,
/// PKCS#7 SignedData and APK signatures is implemented, but parsing is
/// bounds-checked and rejects truncated or over-long elements.
class Asn1Exception implements Exception {
  Asn1Exception(this.message);
  final String message;
  @override
  String toString() => 'ASN.1 error: $message';
}

class Asn1Node {
  Asn1Node(this.tag, this.value, this.raw, this.start, this.end);

  /// First identifier octet (single-byte tags only).
  final int tag;

  /// Content octets.
  final Uint8List value;

  /// Complete TLV octets.
  final Uint8List raw;
  final int start;
  final int end;

  bool get isConstructed => (tag & 0x20) != 0;
  int get tagNumber => tag & 0x1F;

  List<Asn1Node> get children {
    if (!isConstructed && tag != 0x03) {
      throw Asn1Exception('Tag 0x${tag.toRadixString(16)} has no children');
    }
    var bytes = value;
    if (tag == 0x03) {
      if (bytes.isEmpty || bytes[0] != 0) throw Asn1Exception('Unsupported BIT STRING padding');
      bytes = Uint8List.sublistView(bytes, 1);
    }
    final out = <Asn1Node>[];
    var p = 0;
    while (p < bytes.length) {
      final n = parseAt(bytes, p);
      out.add(n);
      p = n.end;
    }
    return out;
  }

  BigInt get asBigInt {
    if (tag != 0x02) throw Asn1Exception('Expected INTEGER, got 0x${tag.toRadixString(16)}');
    return bytesToBigInt(value);
  }

  String get asOid {
    if (tag != 0x06) throw Asn1Exception('Expected OBJECT IDENTIFIER, got 0x${tag.toRadixString(16)}');
    return decodeOid(value);
  }

  Uint8List get asOctets {
    if (tag != 0x04) throw Asn1Exception('Expected OCTET STRING, got 0x${tag.toRadixString(16)}');
    return value;
  }

  String get asString {
    if (tag == 0x0C) return utf8.decode(value, allowMalformed: true);
    if (tag == 0x13 || tag == 0x16 || tag == 0x17 || tag == 0x18 || tag == 0x14) {
      return latin1.decode(value);
    }
    if (tag == 0x1E) {
      // BMPString
      final codes = <int>[];
      for (var i = 0; i + 1 < value.length; i += 2) {
        codes.add((value[i] << 8) | value[i + 1]);
      }
      return String.fromCharCodes(codes);
    }
    throw Asn1Exception('Unsupported string tag 0x${tag.toRadixString(16)}');
  }

  /// First child, or throws.
  Asn1Node child(int index) => children[index];
}

/// Parses a single TLV at [offset]; requires the TLV to end at [limit] only
/// when [exact] is true.
Asn1Node parseAsn1Node(Uint8List data, [int offset = 0, int? limit, bool exact = false]) {
  final end = limit ?? data.length;
  final node = parseAt(data, offset, end);
  if (exact && node.end != end) {
    throw Asn1Exception('Trailing bytes after ASN.1 value (${end - node.end})');
  }
  return node;
}

Asn1Node parseAt(Uint8List data, int offset, [int? limit]) {
  final end = limit ?? data.length;
  if (offset + 2 > end) throw Asn1Exception('Truncated ASN.1 header at $offset');
  final tag = data[offset];
  if ((tag & 0x1F) == 0x1F) throw Asn1Exception('High-tag-number form is not supported');
  var p = offset + 1;
  var len = data[p++];
  if (len == 0x80) {
    // Indefinite length: allowed in BER (some PKCS#7 producers use it).
    final children = <int>[];
    while (true) {
      if (p + 2 > end) throw Asn1Exception('Unterminated indefinite-length value');
      if (data[p] == 0 && data[p + 1] == 0) {
        p += 2;
        break;
      }
      final child = parseAt(data, p, end);
      children.addAll(data.sublist(p, child.end));
      p = child.end;
    }
    final raw = Uint8List.sublistView(data, offset, p);
    return Asn1Node(tag, Uint8List.fromList(children), raw, offset, p);
  }
  if (len == 0xFF) throw Asn1Exception('Reserved length byte');
  if (len & 0x80 != 0) {
    final count = len & 0x7F;
    if (count == 0 || count > 4) throw Asn1Exception('Unsupported length-of-length $count');
    if (p + count > end) throw Asn1Exception('Truncated ASN.1 length');
    len = 0;
    for (var i = 0; i < count; i++) {
      len = (len << 8) | data[p++];
    }
  }
  if (p + len > end) throw Asn1Exception('ASN.1 value overruns buffer ($len bytes at $p, limit $end)');
  final value = Uint8List.sublistView(data, p, p + len);
  final raw = Uint8List.sublistView(data, offset, p + len);
  return Asn1Node(tag, value, raw, offset, p + len);
}

BigInt bytesToBigInt(List<int> bytes, {bool signed = false}) {
  if (bytes.isEmpty) return BigInt.zero;
  var v = BigInt.zero;
  for (final b in bytes) {
    v = (v << 8) | BigInt.from(b & 0xFF);
  }
  if (signed && (bytes[0] & 0x80) != 0) {
    v -= BigInt.one << (bytes.length * 8);
  }
  return v;
}

Uint8List bigIntToBytes(BigInt value, {bool signed = true, int? forceLength}) {
  var v = value;
  if (v < BigInt.zero) {
    if (!signed) throw ArgumentError('Negative value for unsigned integer');
    // Two's complement for negative values.
    var byteLen = 1;
    while ((BigInt.one << (byteLen * 8)) <= -v - BigInt.one + (BigInt.one << (byteLen * 8))) {
      byteLen++;
      if (byteLen > 1024) break;
    }
    v = (BigInt.one << (byteLen * 8)) + v;
  }
  var bytes = <int>[];
  if (v == BigInt.zero) {
    bytes.add(0);
  } else {
    var x = v;
    while (x > BigInt.zero) {
      bytes.add((x & BigInt.from(0xFF)).toInt());
      x >>= 8;
    }
    bytes = bytes.reversed.toList();
  }
  if (signed) {
    if (bytes[0] & 0x80 != 0) bytes.insert(0, 0);
    // Strip redundant leading 0xFF for negative? Not needed for our encoder.
  }
  if (forceLength != null) {
    if (bytes.length > forceLength) throw ArgumentError('Integer too large for $forceLength bytes');
    while (bytes.length < forceLength) {
      bytes.insert(0, signed && value < BigInt.zero ? 0xFF : 0);
    }
  }
  return Uint8List.fromList(bytes);
}

Uint8List derLength(int len) {
  if (len < 0) throw ArgumentError('Negative DER length');
  if (len < 0x80) return Uint8List.fromList([len]);
  final bytes = <int>[];
  var v = len;
  while (v > 0) {
    bytes.insert(0, v & 0xFF);
    v >>= 8;
  }
  return Uint8List.fromList([0x80 | bytes.length, ...bytes]);
}

Uint8List concatBytes(Iterable<List<int>> parts) {
  var total = 0;
  for (final p in parts) {
    total += p.length;
  }
  final out = Uint8List(total);
  var o = 0;
  for (final p in parts) {
    out.setRange(o, o + p.length, p);
    o += p.length;
  }
  return out;
}

/// Encodes one DER TLV. Set [constructed] for SEQUENCE/SET/context tags.
Uint8List derTlv(int tag, List<int> content) => concatBytes([Uint8List.fromList([tag]), derLength(content.length), content]);
Uint8List derSequence(Iterable<List<int>> items) => derTlv(0x30, concatBytes(items));
Uint8List derSet(Iterable<List<int>> items, {bool sort = true}) {
  final list = items.map((e) => Uint8List.fromList(e)).toList();
  if (sort) list.sort(_derLexCompare);
  return derTlv(0x31, concatBytes(list));
}

int _derLexCompare(Uint8List a, Uint8List b) {
  final n = a.length < b.length ? a.length : b.length;
  for (var i = 0; i < n; i++) {
    if (a[i] != b[i]) return a[i] - b[i];
  }
  return a.length - b.length;
}

Uint8List derInteger(BigInt v) => derTlv(0x02, bigIntToBytes(v));
Uint8List derIntegerBytes(List<int> unsigned) {
  final bytes = unsigned.isNotEmpty && unsigned[0] & 0x80 != 0 ? [0, ...unsigned] : [...unsigned];
  return derTlv(0x02, bytes);
}

Uint8List derNull() => Uint8List.fromList([0x05, 0x00]);
Uint8List derOctetString(List<int> bytes) => derTlv(0x04, bytes);
Uint8List derBitString(List<int> bytes) => derTlv(0x03, [0, ...bytes]);
Uint8List derUtf8String(String s) => derTlv(0x0C, utf8.encode(s));
Uint8List derPrintableString(String s) => derTlv(0x13, ascii.encode(s));
Uint8List derUtcTime(DateTime t) {
  final u = t.toUtc();
  String two(int v) => v.toString().padLeft(2, '0');
  return derTlv(0x17, ascii.encode('${two(u.year % 100)}${two(u.month)}${two(u.day)}${two(u.hour)}${two(u.minute)}${two(u.second)}Z'));
}
Uint8List derGeneralizedTime(DateTime t) {
  final u = t.toUtc();
  String two(int v) => v.toString().padLeft(2, '0');
  return derTlv(0x18, ascii.encode('${u.year.toString().padLeft(4, '0')}${two(u.month)}${two(u.day)}${two(u.hour)}${two(u.minute)}${two(u.second)}Z'));
}

/// Context-specific tag; [constructed] selects 0xA0 vs 0x80.
Uint8List derContext(int number, List<int> content, {bool constructed = true}) =>
    derTlv((constructed ? 0xA0 : 0x80) | number, content);

Uint8List derOid(String oid) {
  final parts = oid.split('.').map(int.parse).toList();
  if (parts.length < 2) throw ArgumentError('OID needs at least two arcs');
  final out = <int>[parts[0] * 40 + parts[1]];
  for (final arc in parts.sublist(2)) {
    if (arc < 0x80) {
      out.add(arc);
    } else {
      final enc = <int>[];
      var v = arc;
      enc.add(v & 0x7F);
      v >>= 7;
      while (v > 0) {
        enc.insert(0, 0x80 | (v & 0x7F));
        v >>= 7;
      }
      out.addAll(enc);
    }
  }
  return derTlv(0x06, out);
}

Uint8List derAlgorithmIdentifier(String oid, {bool nullParams = true}) =>
    derSequence([derOid(oid), if (nullParams) derNull()]);

String decodeOid(List<int> bytes) {
  if (bytes.isEmpty) return '';
  final parts = <int>[];
  var first = bytes[0];
  parts.add(first ~/ 40);
  parts.add(first % 40);
  var value = 0;
  for (var i = 1; i < bytes.length; i++) {
    value = (value << 7) | (bytes[i] & 0x7F);
    if (bytes[i] & 0x80 == 0) {
      parts.add(value);
      value = 0;
    }
  }
  return parts.join('.');
}

String decodeAsn1String(Asn1Node n) {
  try {
    return n.asString;
  } catch (_) {
    return '#${hexOf(n.value)}';
  }
}

String hexOf(List<int> bytes) {
  final sb = StringBuffer();
  for (final b in bytes) {
    sb.write(b.toRadixString(16).padLeft(2, '0'));
  }
  return sb.toString();
}

Uint8List bytesFromHex(String hex) {
  final clean = hex.replaceAll(RegExp(r'\s+'), '');
  if (clean.length.isOdd || !RegExp(r'^[0-9a-fA-F]*$').hasMatch(clean)) {
    throw FormatException('Invalid hexadecimal string');
  }
  final out = Uint8List(clean.length ~/ 2);
  for (var i = 0; i < out.length; i++) {
    out[i] = int.parse(clean.substring(i * 2, i * 2 + 2), radix: 16);
  }
  return out;
}
