import 'dart:convert';
import 'dart:typed_data';

import '../binary/bytes.dart';

const int resStringPoolType = 0x0001;
const int resStringPoolUtf8Flag = 0x0100;
const int resStringPoolSortedFlag = 0x0001;

/// Android `ResStringPool` chunk: shared by binary XML and `resources.arsc`.
class ResStringPool {
  ResStringPool({
    required this.strings,
    required this.flags,
    required this.rawBytes,
    this.styleOffsets = const [],
    this.rawStyles,
  });

  final List<String> strings;
  final int flags;
  final Uint8List rawBytes;

  /// Style offsets from the original pool (empty when no styles).
  final List<int> styleOffsets;

  /// Raw style data (from stylesStart to the end of the chunk), when present.
  final Uint8List? rawStyles;

  bool get isUtf8 => (flags & resStringPoolUtf8Flag) != 0;

  /// Parses the string pool chunk starting at [offset]. Returns the pool and the
  /// offset immediately after the chunk.
  static (ResStringPool, int) read(ByteReader r, int offset) {
    final type = r.u16(offset);
    if (type != resStringPoolType) {
      throw BinaryFormatException('Expected string pool chunk (0x0001), found 0x${type.toRadixString(16)}', offset);
    }
    final headerSize = r.u16(offset + 2);
    final size = r.u32(offset + 4);
    if (headerSize < 28 || size < headerSize || offset + size > r.length) {
      throw BinaryFormatException('Invalid string pool header', offset);
    }
    final stringCount = r.u32(offset + 8);
    final styleCount = r.u32(offset + 12);
    final flags = r.u32(offset + 16);
    final stringsStart = r.u32(offset + 20);
    final stylesStart = r.u32(offset + 24);
    final offsetsBase = offset + headerSize;
    final stringsBase = offset + stringsStart;
    final end = offset + size;
    if (stringCount > (size - headerSize) ~/ 4 + 1) {
      throw BinaryFormatException('String pool count exceeds chunk bounds', offset);
    }
    if (styleCount > 0 && styleCount > (size - headerSize) ~/ 4 + 1) {
      throw BinaryFormatException('Style pool count exceeds chunk bounds', offset);
    }
    if (stringsStart > size || (stringCount > 0 && stringsStart == 0)) {
      throw BinaryFormatException('Invalid string pool data start', offset);
    }
    if (stringsBase > end) {
      throw BinaryFormatException('String pool data is outside the chunk', offset);
    }
    final bounds = ByteReader(Uint8List.sublistView(r.bytes, 0, end), label: 'string pool');
    final utf8Flag = (flags & resStringPoolUtf8Flag) != 0;
    final strings = List<String>.generate(stringCount, (i) {
      final strOff = bounds.u32(offsetsBase + i * 4);
      return _decodeString(bounds, stringsBase + strOff, utf8Flag);
    }, growable: false);

    final styleOffsets = <int>[];
    Uint8List? rawStyles;
    if (styleCount > 0) {
      final styleBase = offsetsBase + stringCount * 4;
      for (var i = 0; i < styleCount; i++) {
        styleOffsets.add(bounds.u32(styleBase + i * 4));
      }
      if (stylesStart != 0) {
        final sBase = offset + stylesStart;
        if (sBase > end) throw BinaryFormatException('Invalid style data start', offset);
        rawStyles = Uint8List.fromList(Uint8List.sublistView(r.bytes, sBase, end));
      }
    }
    final raw = Uint8List.fromList(Uint8List.sublistView(r.bytes, offset, end));
    return (
      ResStringPool(
        strings: strings,
        flags: flags,
        rawBytes: raw,
        styleOffsets: styleOffsets,
        rawStyles: rawStyles,
      ),
      end,
    );
  }

  static String _decodeString(ByteReader r, int start, bool utf8) {
    if (!utf8) {
      var pos = start;
      var len = r.u16(pos);
      pos += 2;
      if ((len & 0x8000) != 0) {
        len = ((len & 0x7FFF) << 16) | r.u16(pos);
        pos += 2;
      }
      if (pos + len * 2 > r.length) {
        throw BinaryFormatException('UTF-16 string extends past pool', start);
      }
      final units = Uint16List(len);
      for (var i = 0; i < len; i++) {
        units[i] = r.u16(pos + i * 2);
      }
      return String.fromCharCodes(units);
    }
    var pos = start;
    var utf16Len = r.u8(pos++);
    if ((utf16Len & 0x80) != 0) {
      utf16Len = ((utf16Len & 0x7F) << 8) | r.u8(pos++);
    }
    var byteLen = r.u8(pos++);
    if ((byteLen & 0x80) != 0) {
      byteLen = ((byteLen & 0x7F) << 8) | r.u8(pos++);
    }
    if (pos + byteLen > r.length) {
      throw BinaryFormatException('UTF-8 string extends past pool', start);
    }
    final bytes = Uint8List.sublistView(r.bytes, pos, pos + byteLen);
    return utf8Decode(bytes);
  }

  /// Builds a string pool chunk from [strings]. No style spans are written.
  static Uint8List build(List<String> strings, {bool useUtf8 = true, bool sorted = false}) {
    final data = ByteWriter();
    final offsets = <int>[];
    for (final s in strings) {
      offsets.add(data.length);
      if (useUtf8) {
        final encoded = utf8.encode(s);
        final units = _utf16Length(s);
        _writeLen8(data, units);
        _writeLen8(data, encoded.length);
        data.bytes(encoded);
        data.u8(0);
      } else {
        final units = s.codeUnits;
        if (units.length > 0x7FFF) {
          data.u16(0x8000 | ((units.length >> 16) & 0x7FFF));
          data.u16(units.length & 0xFFFF);
        } else {
          data.u16(units.length);
        }
        for (final u in units) {
          data.u16(u);
        }
        data.u16(0);
      }
    }
    data.padTo(4);
    final stringData = data.toBytes();
    final stringCount = strings.length;
    final headerSize = 28;
    final stringsStart = headerSize + stringCount * 4;
    final totalSize = stringsStart + stringData.length;
    final w = ByteWriter(totalSize);
    w.u16(resStringPoolType);
    w.u16(headerSize);
    w.u32(totalSize);
    w.u32(stringCount);
    w.u32(0); // styleCount
    w.u32((useUtf8 ? resStringPoolUtf8Flag : 0) | (sorted ? resStringPoolSortedFlag : 0));
    w.u32(stringsStart);
    w.u32(0); // stylesStart
    for (final off in offsets) {
      w.u32(off);
    }
    w.bytes(stringData);
    return w.toBytes();
  }

  /// Rebuilds this pool with replacement strings (same indices) while keeping
  /// any style data intact.
  Uint8List rebuild(List<String> newStrings) {
    if (rawStyles == null || styleOffsets.isEmpty) {
      return build(newStrings, useUtf8: isUtf8, sorted: false);
    }
    final data = ByteWriter();
    final offsets = <int>[];
    for (final s in newStrings) {
      offsets.add(data.length);
      if (isUtf8) {
        final encoded = utf8.encode(s);
        _writeLen8(data, _utf16Length(s));
        _writeLen8(data, encoded.length);
        data.bytes(encoded);
        data.u8(0);
      } else {
        final units = s.codeUnits;
        if (units.length > 0x7FFF) {
          data.u16(0x8000 | ((units.length >> 16) & 0x7FFF));
          data.u16(units.length & 0xFFFF);
        } else {
          data.u16(units.length);
        }
        for (final u in units) {
          data.u16(u);
        }
        data.u16(0);
      }
    }
    data.padTo(4);
    final stringData = data.toBytes();
    final stringCount = newStrings.length;
    final styleCount = styleOffsets.length;
    const headerSize = 28;
    final stringsStart = headerSize + (stringCount + styleCount) * 4;
    final stylesStart = stringsStart + stringData.length;
    final totalSize = stylesStart + (rawStyles?.length ?? 0);
    final w = ByteWriter(totalSize);
    w.u16(resStringPoolType);
    w.u16(headerSize);
    w.u32(totalSize);
    w.u32(stringCount);
    w.u32(styleCount);
    w.u32(flags & ~resStringPoolSortedFlag);
    w.u32(stringsStart);
    w.u32(stylesStart);
    for (final off in offsets) {
      w.u32(off);
    }
    for (final off in styleOffsets) {
      w.u32(off);
    }
    w.bytes(stringData);
    if (rawStyles != null) w.bytes(rawStyles!);
    return w.toBytes();
  }

  static int _utf16Length(String s) {
    var n = 0;
    for (final rune in s.runes) {
      n += rune > 0xFFFF ? 2 : 1;
    }
    return n;
  }

  static void _writeLen8(ByteWriter w, int len) {
    if (len > 0x7FFF) {
      throw BinaryFormatException('String too long for UTF-8 string pool ($len code units)');
    }
    if (len > 0x7F) {
      w.u8(0x80 | (len >> 8));
      w.u8(len & 0xFF);
    } else {
      w.u8(len);
    }
  }
}
