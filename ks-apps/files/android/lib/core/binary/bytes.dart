import 'dart:convert';
import 'dart:typed_data';

/// Thrown when binary input is malformed, truncated or unsupported.
class BinaryFormatException implements Exception {
  BinaryFormatException(this.message, [this.offset]);

  final String message;
  final int? offset;

  @override
  String toString() =>
      offset == null ? 'BinaryFormatException: $message' : 'BinaryFormatException at 0x${offset!.toRadixString(16)}: $message';
}

/// Safe little-endian readers over a byte list. Every accessor bounds-checks.
class ByteReader {
  ByteReader(this.bytes, {this.label = 'data'}) : length = bytes.length;

  final Uint8List bytes;
  final String label;
  final int length;

  void check(int offset, int count) {
    if (offset < 0 || count < 0 || offset + count > length) {
      throw BinaryFormatException('$label: need $count bytes at 0x${offset.toRadixString(16)} (length $length)', offset);
    }
  }

  int u8(int offset) {
    check(offset, 1);
    return bytes[offset];
  }

  int i8(int offset) {
    final v = u8(offset);
    return v >= 0x80 ? v - 0x100 : v;
  }

  int u16(int offset) {
    check(offset, 2);
    return bytes[offset] | (bytes[offset + 1] << 8);
  }

  int i16(int offset) {
    final v = u16(offset);
    return v >= 0x8000 ? v - 0x10000 : v;
  }

  int u32(int offset) {
    check(offset, 4);
    return (bytes[offset] |
            (bytes[offset + 1] << 8) |
            (bytes[offset + 2] << 16) |
            (bytes[offset + 3] << 24)) &
        0xFFFFFFFF;
  }

  int i32(int offset) {
    final v = u32(offset);
    return v >= 0x80000000 ? v - 0x100000000 : v;
  }

  int u64(int offset) {
    check(offset, 8);
    final lo = u32(offset);
    final hi = u32(offset + 4);
    return lo + hi * 0x100000000;
  }

  Uint8List slice(int offset, int count) {
    check(offset, count);
    return Uint8List.sublistView(bytes, offset, offset + count);
  }

  Uint8List copy(int offset, int count) => Uint8List.fromList(slice(offset, count));

  /// Unsigned LEB128. Returns (value, next offset).
  (int, int) uleb128(int offset) {
    var result = 0;
    var shift = 0;
    var pos = offset;
    while (true) {
      final b = u8(pos++);
      result |= (b & 0x7F) << shift;
      if ((b & 0x80) == 0) return (result, pos);
      shift += 7;
      if (shift > 35) {
        throw BinaryFormatException('$label: ULEB128 value too long', offset);
      }
    }
  }

  /// Signed LEB128. Returns (value, next offset).
  (int, int) sleb128(int offset) {
    var result = 0;
    var shift = 0;
    var pos = offset;
    var last = 0;
    while (true) {
      last = u8(pos++);
      result |= (last & 0x7F) << shift;
      shift += 7;
      if ((last & 0x80) == 0) break;
      if (shift > 35) {
        throw BinaryFormatException('$label: SLEB128 value too long', offset);
      }
    }
    if (shift < 64 && (last & 0x40) != 0) {
      result |= -(1 << shift);
    }
    return (result, pos);
  }

  /// Finds the first occurrence of [pattern] at or after [start]. Returns -1.
  int indexOf(List<int> pattern, [int start = 0]) {
    if (pattern.isEmpty) return start;
    final first = pattern[0];
    final max = length - pattern.length;
    for (var i = start < 0 ? 0 : start; i <= max; i++) {
      if (bytes[i] != first) continue;
      var match = true;
      for (var j = 1; j < pattern.length; j++) {
        if (bytes[i + j] != pattern[j]) {
          match = false;
          break;
        }
      }
      if (match) return i;
    }
    return -1;
  }
}

/// Growable little-endian byte writer.
class ByteWriter {
  ByteWriter([int capacity = 64]) : _sink = BytesBuilder(copy: false) {
    if (capacity > 0) {
      // BytesBuilder grows automatically; capacity is a hint only.
    }
  }

  final BytesBuilder _sink;
  int _length = 0;

  int get length => _length;

  void u8(int v) {
    _sink.addByte(v & 0xFF);
    _length += 1;
  }

  void u16(int v) {
    _sink.addByte(v & 0xFF);
    _sink.addByte((v >> 8) & 0xFF);
    _length += 2;
  }

  void u32(int v) {
    _sink.addByte(v & 0xFF);
    _sink.addByte((v >> 8) & 0xFF);
    _sink.addByte((v >> 16) & 0xFF);
    _sink.addByte((v >> 24) & 0xFF);
    _length += 4;
  }

  void i32(int v) => u32(v & 0xFFFFFFFF);

  void u64(int v) {
    u32(v & 0xFFFFFFFF);
    u32((v ~/ 0x100000000) & 0xFFFFFFFF);
  }

  void bytes(List<int> data) {
    _sink.add(data);
    _length += data.length;
  }

  void zeros(int count) {
    if (count <= 0) return;
    _sink.add(Uint8List(count));
    _length += count;
  }

  void padTo(int alignment, {int startOffset = 0}) {
    if (alignment <= 1) return;
    final rem = (startOffset + _length) % alignment;
    if (rem != 0) zeros(alignment - rem);
  }

  void uleb128(int value) {
    var v = value;
    if (v < 0) {
      throw ArgumentError.value(value, 'value', 'ULEB128 cannot encode negative values');
    }
    do {
      var b = v & 0x7F;
      v >>= 7;
      if (v != 0) b |= 0x80;
      u8(b);
    } while (v != 0);
  }

  void sleb128(int value) {
    var v = value;
    while (true) {
      final b = v & 0x7F;
      v >>= 7;
      final signBitSet = (b & 0x40) != 0;
      if ((v == 0 && !signBitSet) || (v == -1 && signBitSet)) {
        u8(b);
        break;
      }
      u8(b | 0x80);
    }
  }

  Uint8List toBytes() => _sink.toBytes();
}

/// Builds a byte list with random-access patch support.
class PatchableBytes {
  PatchableBytes([int capacity = 64]) : _data = Uint8List(capacity);

  Uint8List _data;
  int _length = 0;

  int get length => _length;

  Uint8List get view => Uint8List.sublistView(_data, 0, _length);
  Uint8List toBytes() => Uint8List.fromList(Uint8List.sublistView(_data, 0, _length));

  void _ensure(int extra) {
    final needed = _length + extra;
    if (needed <= _data.length) return;
    var size = _data.isEmpty ? 64 : _data.length;
    while (size < needed) {
      size *= 2;
    }
    final next = Uint8List(size);
    next.setRange(0, _length, _data);
    _data = next;
  }

  void u8(int v) {
    _ensure(1);
    _data[_length++] = v & 0xFF;
  }

  void u16(int v) {
    _ensure(2);
    _data[_length++] = v & 0xFF;
    _data[_length++] = (v >> 8) & 0xFF;
  }

  void u32(int v) {
    _ensure(4);
    _data[_length++] = v & 0xFF;
    _data[_length++] = (v >> 8) & 0xFF;
    _data[_length++] = (v >> 16) & 0xFF;
    _data[_length++] = (v >> 24) & 0xFF;
  }

  void u64(int v) {
    u32(v & 0xFFFFFFFF);
    u32((v ~/ 0x100000000) & 0xFFFFFFFF);
  }

  void bytes(List<int> b) {
    _ensure(b.length);
    _data.setRange(_length, _length + b.length, b);
    _length += b.length;
  }

  void zeros(int count) {
    _ensure(count);
    _data.fillRange(_length, _length + count, 0);
    _length += count;
  }

  void align(int alignment) {
    if (alignment <= 1) return;
    final rem = _length % alignment;
    if (rem != 0) zeros(alignment - rem);
  }

  void patchU32(int offset, int v) {
    _data[offset] = v & 0xFF;
    _data[offset + 1] = (v >> 8) & 0xFF;
    _data[offset + 2] = (v >> 16) & 0xFF;
    _data[offset + 3] = (v >> 24) & 0xFF;
  }

  void patchU16(int offset, int v) {
    _data[offset] = v & 0xFF;
    _data[offset + 1] = (v >> 8) & 0xFF;
  }

  void patchU8(int offset, int v) {
    _data[offset] = v & 0xFF;
  }

  void replaceRange(int offset, List<int> b) {
    _ensure(offset + b.length - _length);
    final end = offset + b.length;
    if (end > _length) _length = end;
    _data.setRange(offset, end, b);
  }

  Uint8List sublist(int start, [int? end]) => Uint8List.sublistView(_data, start, end ?? _length);
}

int alignUp(int value, int alignment) {
  if (alignment <= 1) return value;
  final rem = value % alignment;
  return rem == 0 ? value : value + alignment - rem;
}

String hexEncode(List<int> bytes, {String separator = '', bool upper = false}) {
  final sb = StringBuffer();
  for (var i = 0; i < bytes.length; i++) {
    if (i > 0 && separator.isNotEmpty) sb.write(separator);
    final h = bytes[i].toRadixString(16).padLeft(2, '0');
    sb.write(upper ? h.toUpperCase() : h);
  }
  return sb.toString();
}

Uint8List hexDecode(String input) {
  final clean = input.replaceAll(RegExp(r'[^0-9a-fA-F]'), '');
  if (clean.length.isOdd) {
    throw const FormatException('Hex string must contain an even number of digits');
  }
  final out = Uint8List(clean.length ~/ 2);
  for (var i = 0; i < out.length; i++) {
    out[i] = int.parse(clean.substring(i * 2, i * 2 + 2), radix: 16);
  }
  return out;
}

/// Decodes Modified UTF-8 used by DEX strings.
String decodeMutf8(Uint8List bytes, [int start = 0, int? end]) {
  final stop = end ?? bytes.length;
  final out = StringBuffer();
  final units = <int>[];
  var i = start;
  while (i < stop) {
    final a = bytes[i++];
    if (a == 0) break;
    if (a < 0x80) {
      units.add(a);
    } else if ((a & 0xE0) == 0xC0) {
      if (i >= stop) throw BinaryFormatException('Truncated MUTF-8 sequence', i);
      final b = bytes[i++];
      units.add(((a & 0x1F) << 6) | (b & 0x3F));
    } else if ((a & 0xF0) == 0xE0) {
      if (i + 1 >= stop) throw BinaryFormatException('Truncated MUTF-8 sequence', i);
      final b = bytes[i++];
      final c = bytes[i++];
      units.add(((a & 0x0F) << 12) | ((b & 0x3F) << 6) | (c & 0x3F));
    } else {
      units.add(0xFFFD);
    }
  }
  // Combine UTF-16 surrogate pairs held in `units`.
  for (var j = 0; j < units.length; j++) {
    final u = units[j];
    if (u >= 0xD800 && u <= 0xDBFF && j + 1 < units.length) {
      final low = units[j + 1];
      if (low >= 0xDC00 && low <= 0xDFFF) {
        final cp = 0x10000 + ((u - 0xD800) << 10) + (low - 0xDC00);
        out.writeCharCode(cp);
        j++;
        continue;
      }
    }
    out.writeCharCode(u);
  }
  return out.toString();
}

/// Encodes Modified UTF-8 and returns (bytes, utf16 code unit count).
(Uint8List, int) encodeMutf8(String value) {
  final out = BytesBuilder(copy: false);
  var utf16Units = 0;
  for (final rune in value.runes) {
    if (rune == 0) {
      out.add(const [0xC0, 0x80]);
      utf16Units += 1;
    } else if (rune < 0x80) {
      out.addByte(rune);
      utf16Units += 1;
    } else if (rune < 0x800) {
      out.addByte(0xC0 | (rune >> 6));
      out.addByte(0x80 | (rune & 0x3F));
      utf16Units += 1;
    } else if (rune < 0x10000) {
      out.addByte(0xE0 | (rune >> 12));
      out.addByte(0x80 | ((rune >> 6) & 0x3F));
      out.addByte(0x80 | (rune & 0x3F));
      utf16Units += 1;
    } else {
      // Supplementary character: encode as two 3-byte surrogates (MUTF-8).
      final u = rune - 0x10000;
      final high = 0xD800 + (u >> 10);
      final low = 0xDC00 + (u & 0x3FF);
      for (final s in [high, low]) {
        out.addByte(0xE0 | (s >> 12));
        out.addByte(0x80 | ((s >> 6) & 0x3F));
        out.addByte(0x80 | (s & 0x3F));
        utf16Units += 1;
      }
    }
  }
  return (out.toBytes(), utf16Units);
}

/// Decodes UTF-8 bytes leniently (invalid sequences become U+FFFD).
String utf8Decode(List<int> bytes) => utf8.decode(bytes, allowMalformed: true);

/// Converts a byte range to a lowercase hex string.
String bytesToHex(List<int> data) => hexEncode(data);
