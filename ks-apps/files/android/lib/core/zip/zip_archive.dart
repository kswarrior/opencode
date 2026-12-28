import 'dart:convert';
import 'dart:io' show ZLibCodec;
import 'dart:typed_data';

import '../binary/bytes.dart';
import '../binary/crc32.dart';

const int zipLocalHeaderSignature = 0x04034b50;
const int zipCentralHeaderSignature = 0x02014b50;
const int zipEndOfCentralDirectorySignature = 0x06054b50;
const int zip64EndOfCentralDirectorySignature = 0x06064b50;
const int zip64LocatorSignature = 0x07064b50;

/// One entry in a ZIP central directory.
class ZipEntry {
  ZipEntry({
    required this.name,
    required this.versionMadeBy,
    required this.versionNeeded,
    required this.flags,
    required this.compressionMethod,
    required this.modTime,
    required this.modDate,
    required this.crc32,
    required this.compressedSize,
    required this.uncompressedSize,
    required this.localHeaderOffset,
    required this.externalAttributes,
    required this.internalAttributes,
    required this.centralExtra,
    required this.dataOffset,
    required this.comment,
  });

  final String name;
  final int versionMadeBy;
  final int versionNeeded;
  final int flags;
  final int compressionMethod;
  final int modTime;
  final int modDate;
  final int crc32;
  final int compressedSize;
  final int uncompressedSize;
  final int localHeaderOffset;
  final int externalAttributes;
  final int internalAttributes;
  final Uint8List centralExtra;
  final int dataOffset;
  final String comment;

  bool get isDirectory => name.endsWith('/');
  bool get isEncrypted => (flags & 0x1) != 0;
  bool get isDeflated => compressionMethod == 8;
  bool get isStored => compressionMethod == 0;

  /// Unix mode when the archive was made on a Unix-like system.
  int? get unixMode => (versionMadeBy >> 8) == 3 ? (externalAttributes >> 16) & 0xFFFF : null;

  String get methodName => switch (compressionMethod) {
        0 => 'Stored',
        8 => 'Deflate',
        12 => 'BZip2',
        14 => 'LZMA',
        93 => 'Zstandard',
        _ => 'Method $compressionMethod',
      };
}

/// A parsed ZIP archive. Entries are read on demand from [bytes].
class ZipArchive {
  ZipArchive._({
    required this.bytes,
    required this.entries,
    required this.comment,
    required this.eocdOffset,
    required this.centralDirectoryOffset,
    required this.centralDirectorySize,
  });

  final Uint8List bytes;
  final List<ZipEntry> entries;
  final String comment;
  final int eocdOffset;
  final int centralDirectoryOffset;
  final int centralDirectorySize;

  static ZipArchive read(Uint8List bytes) {
    final r = ByteReader(bytes, label: 'ZIP');
    final eocdOffset = _findEocd(r);
    if (eocdOffset < 0) {
      throw BinaryFormatException('Not a ZIP archive (end of central directory not found)');
    }
    var entryCount = r.u16(eocdOffset + 10);
    var cdSize = r.u32(eocdOffset + 12);
    var cdOffset = r.u32(eocdOffset + 16);
    final diskNumber = r.u16(eocdOffset + 4);
    final cdDisk = r.u16(eocdOffset + 6);
    if (diskNumber != 0 && diskNumber != 0xFFFF) {
      throw BinaryFormatException('Multi-volume ZIP archives are not supported');
    }
    if (cdDisk != 0 && cdDisk != 0xFFFF && cdDisk != diskNumber) {
      throw BinaryFormatException('Multi-volume ZIP archives are not supported');
    }
    final commentLen = r.u16(eocdOffset + 20);
    final comment = utf8.decode(r.slice(eocdOffset + 22, commentLen), allowMalformed: true);

    // ZIP64 end of central directory locator sits immediately before the EOCD.
    if (eocdOffset >= 20 && r.u32(eocdOffset - 20) == zip64LocatorSignature) {
      final z64Offset = r.u64(eocdOffset - 12);
      if (z64Offset + 56 <= bytes.length && r.u32(z64Offset) == zip64EndOfCentralDirectorySignature) {
        entryCount = r.u64(z64Offset + 32);
        cdSize = r.u64(z64Offset + 40);
        cdOffset = r.u64(z64Offset + 48);
      }
    }

    if (cdOffset + cdSize > bytes.length) {
      throw BinaryFormatException('ZIP central directory extends past end of file');
    }
    final entries = <ZipEntry>[];
    var pos = cdOffset;
    for (var i = 0; i < entryCount; i++) {
      if (pos + 46 > bytes.length || r.u32(pos) != zipCentralHeaderSignature) {
        throw BinaryFormatException('Invalid ZIP central directory header #$i', pos);
      }
      final versionMadeBy = r.u16(pos + 4);
      final versionNeeded = r.u16(pos + 6);
      final flags = r.u16(pos + 8);
      final method = r.u16(pos + 10);
      final modTime = r.u16(pos + 12);
      final modDate = r.u16(pos + 14);
      final crc = r.u32(pos + 16);
      var compSize = r.u32(pos + 20);
      var uncompSize = r.u32(pos + 24);
      final nameLen = r.u16(pos + 28);
      final extraLen = r.u16(pos + 30);
      final entryCommentLen = r.u16(pos + 32);
      final startDisk = r.u16(pos + 34);
      final internalAttrs = r.u16(pos + 36);
      final externalAttrs = r.u32(pos + 38);
      var localOffset = r.u32(pos + 42);
      final recordEnd = pos + 46 + nameLen + extraLen + entryCommentLen;
      if (recordEnd > bytes.length) {
        throw BinaryFormatException('Truncated ZIP central directory entry', pos);
      }
      final nameBytes = r.slice(pos + 46, nameLen);
      final name = utf8.decode(nameBytes, allowMalformed: true);
      final extra = r.slice(pos + 46 + nameLen, extraLen);
      final entryComment = utf8.decode(r.slice(pos + 46 + nameLen + extraLen, entryCommentLen), allowMalformed: true);

      // ZIP64 extended information extra field.
      if (uncompSize == 0xFFFFFFFF || compSize == 0xFFFFFFFF || localOffset == 0xFFFFFFFF || startDisk == 0xFFFF) {
        final z = _parseZip64Extra(extra, uncompSize, compSize, localOffset, startDisk);
        uncompSize = z.uncompressedSize;
        compSize = z.compressedSize;
        localOffset = z.localHeaderOffset;
      }

      // Locate the local header to find where the entry's payload starts.
      if (localOffset + 30 > bytes.length || r.u32(localOffset) != zipLocalHeaderSignature) {
        throw BinaryFormatException('Invalid local header for ZIP entry "$name"', localOffset);
      }
      final localNameLen = r.u16(localOffset + 26);
      final localExtraLen = r.u16(localOffset + 28);
      final dataOffset = localOffset + 30 + localNameLen + localExtraLen;
      if (dataOffset + compSize > bytes.length) {
        throw BinaryFormatException('ZIP entry "$name" extends past end of file', localOffset);
      }

      entries.add(ZipEntry(
        name: name,
        versionMadeBy: versionMadeBy,
        versionNeeded: versionNeeded,
        flags: flags,
        compressionMethod: method,
        modTime: modTime,
        modDate: modDate,
        crc32: crc,
        compressedSize: compSize,
        uncompressedSize: uncompSize,
        localHeaderOffset: localOffset,
        externalAttributes: externalAttrs,
        internalAttributes: internalAttrs,
        centralExtra: Uint8List.fromList(extra),
        dataOffset: dataOffset,
        comment: entryComment,
      ));
      pos = recordEnd;
    }
    return ZipArchive._(
      bytes: bytes,
      entries: entries,
      comment: comment,
      eocdOffset: eocdOffset,
      centralDirectoryOffset: cdOffset,
      centralDirectorySize: cdSize,
    );
  }

  static int _findEocd(ByteReader r) {
    if (r.length < 22) return -1;
    final min = r.length - 22 - 0xFFFF < 0 ? 0 : r.length - 22 - 0xFFFF;
    for (var i = r.length - 22; i >= min; i--) {
      if (r.bytes[i] == 0x50 &&
          r.bytes[i + 1] == 0x4b &&
          r.bytes[i + 2] == 0x05 &&
          r.bytes[i + 3] == 0x06) {
        final commentLen = r.u16(i + 20);
        if (i + 22 + commentLen == r.length) return i;
      }
    }
    return -1;
  }

  static _Zip64Values _parseZip64Extra(Uint8List extra, int uncomp, int comp, int localOffset, int startDisk) {
    final r = ByteReader(extra);
    var pos = 0;
    while (pos + 4 <= extra.length) {
      final id = r.u16(pos);
      final size = r.u16(pos + 2);
      pos += 4;
      if (pos + size > extra.length) break;
      if (id == 0x0001) {
        var p = pos;
        if (uncomp == 0xFFFFFFFF && p + 8 <= pos + size) {
          uncomp = r.u64(p);
          p += 8;
        }
        if (comp == 0xFFFFFFFF && p + 8 <= pos + size) {
          comp = r.u64(p);
          p += 8;
        }
        if (localOffset == 0xFFFFFFFF && p + 8 <= pos + size) {
          localOffset = r.u64(p);
          p += 8;
        }
        if (startDisk == 0xFFFF && p + 4 <= pos + size) {
          startDisk = r.u32(p);
        }
        break;
      }
      pos += size;
    }
    return _Zip64Values(uncomp, comp, localOffset, startDisk);
  }

  ZipEntry? find(String name) {
    for (final e in entries) {
      if (e.name == name) return e;
    }
    return null;
  }

  bool contains(String name) => find(name) != null;

  /// Reads and decompresses one entry. Throws for encrypted or unsupported entries.
  Uint8List readEntry(ZipEntry entry, {bool verifyCrc = false, int? maxSize}) {
    if (entry.isEncrypted) {
      throw BinaryFormatException('ZIP entry "${entry.name}" is encrypted');
    }
    if (maxSize != null && entry.uncompressedSize > maxSize) {
      throw BinaryFormatException('ZIP entry "${entry.name}" is too large (${entry.uncompressedSize} bytes)');
    }
    final compressed = Uint8List.sublistView(bytes, entry.dataOffset, entry.dataOffset + entry.compressedSize);
    Uint8List out;
    switch (entry.compressionMethod) {
      case 0:
        out = Uint8List.fromList(compressed);
      case 8:
        try {
          final decoded = ZLibCodec(raw: true).decode(compressed);
          out = decoded is Uint8List ? decoded : Uint8List.fromList(decoded);
        } catch (e) {
          throw BinaryFormatException('Could not inflate ZIP entry "${entry.name}": $e');
        }
      default:
        throw BinaryFormatException('Unsupported ZIP compression method ${entry.compressionMethod} for "${entry.name}"');
    }
    if (out.length != entry.uncompressedSize) {
      throw BinaryFormatException(
          'ZIP entry "${entry.name}" size mismatch: expected ${entry.uncompressedSize}, got ${out.length}');
    }
    if (verifyCrc && Crc32.compute(out) != entry.crc32) {
      throw BinaryFormatException('ZIP entry "${entry.name}" failed CRC-32 verification');
    }
    return out;
  }

  Uint8List? tryReadEntry(String name, {int? maxSize}) {
    final e = find(name);
    if (e == null) return null;
    try {
      return readEntry(e, maxSize: maxSize);
    } catch (_) {
      return null;
    }
  }

  String? readText(String name, {int? maxSize}) {
    final data = tryReadEntry(name, maxSize: maxSize);
    return data == null ? null : utf8.decode(data, allowMalformed: true);
  }

  /// Raw compressed payload bytes, useful for lossless repacking.
  Uint8List rawCompressedData(ZipEntry entry) =>
      Uint8List.sublistView(bytes, entry.dataOffset, entry.dataOffset + entry.compressedSize);
}

class _Zip64Values {
  _Zip64Values(this.uncompressedSize, this.compressedSize, this.localHeaderOffset, this.startDisk);
  final int uncompressedSize;
  final int compressedSize;
  final int localHeaderOffset;
  final int startDisk;
}

/// How an entry should be written.
enum ZipCompression {
  /// Deflate when it makes the payload smaller, otherwise store.
  auto,

  /// Always deflate.
  deflate,

  /// Always store (uncompressed).
  store,
}

/// An entry to write into a new ZIP archive.
class ZipWriteEntry {
  ZipWriteEntry({
    required this.name,
    required List<int> data,
    this.compression = ZipCompression.auto,
    this.alignment = 1,
    this.modTime,
    this.modDate,
    this.compressionLevel = 6,
    this.unixMode,
    this.comment = '',
  }) : data = data is Uint8List ? data : Uint8List.fromList(data);

  ZipWriteEntry.text(
    String name,
    String text, {
    ZipCompression compression = ZipCompression.auto,
    int alignment = 1,
    int? modTime,
    int? modDate,
    int unixMode = 0x81A4, // 100644
    String comment = '',
  }) : this(
          name: name,
          data: utf8.encode(text),
          compression: compression,
          alignment: alignment,
          modTime: modTime,
          modDate: modDate,
          unixMode: unixMode,
          comment: comment,
        );

  final String name;
  final Uint8List data;
  final ZipCompression compression;
  final int alignment;
  final int? modTime;
  final int? modDate;
  final int compressionLevel;
  final int? unixMode;
  final String comment;

  bool get isDirectory => name.endsWith('/');
}

/// Builds aligned, UTF-8 ZIP archives deterministically.
class ZipWriter {
  /// DOS time/date for a [DateTime] in local time.
  static (int, int) dosDateTime(DateTime t) {
    final year = t.year < 1980 ? 1980 : (t.year > 2107 ? 2107 : t.year);
    final date = ((year - 1980) << 9) | ((t.month & 0x0F) << 5) | (t.day & 0x1F);
    final time = ((t.hour & 0x1F) << 11) | ((t.minute & 0x3F) << 5) | ((t.second ~/ 2) & 0x1F);
    return (time, date);
  }

  static Uint8List build(List<ZipWriteEntry> input, {String comment = '', int defaultAlignment = 4}) {
    final entries = input.map((e) {
      if (e.isDirectory || e.compression == ZipCompression.store) {
        return e;
      }
      return e;
    }).toList();
    if (entries.length > 0xFFFF) {
      throw BinaryFormatException('Too many ZIP entries (${entries.length}); ZIP64 writing is not supported');
    }
    final out = PatchableBytes(64 * 1024);
    final now = DateTime.now();
    final (defaultTime, defaultDate) = dosDateTime(DateTime(now.year, now.month, now.day, now.hour, now.minute, now.second ~/ 2 * 2));

    final central = <_CentralRecord>[];
    for (final e in entries) {
      final nameBytes = utf8.encode(e.name);
      if (nameBytes.length > 0xFFFF) {
        throw BinaryFormatException('ZIP entry name too long: ${e.name}');
      }
      int method;
      var payload = e.data;
      var crc = 0;
      int uncompressedSize;
      if (e.isDirectory) {
        method = 0;
        uncompressedSize = 0;
        crc = 0;
        payload = Uint8List(0);
      } else {
        uncompressedSize = e.data.length;
        crc = Crc32.compute(e.data);
        switch (e.compression) {
          case ZipCompression.store:
            method = 0;
          case ZipCompression.deflate:
            method = 8;
            payload = _deflate(e.data, e.compressionLevel);
          case ZipCompression.auto:
            if (e.data.isEmpty) {
              method = 0;
              payload = e.data;
            } else {
              final deflated = _deflate(e.data, e.compressionLevel);
              if (deflated.length < e.data.length) {
                method = 8;
                payload = deflated;
              } else {
                method = 0;
                payload = e.data;
              }
            }
        }
      }

      final flags = 0x0800; // UTF-8 names
      final localHeaderOffset = out.length;
      final (time, date) = (e.modTime ?? defaultTime, e.modDate ?? defaultDate);

      // Data alignment for stored entries (zipalign style 4/4096-byte alignment).
      final align = method == 0 && e.alignment > 1 ? e.alignment : 1;
      List<int> extra = const [];
      if (align > 1) {
        var pad = (align - ((localHeaderOffset + 30 + nameBytes.length) % align)) % align;
        if (pad > 0 && pad < 4) pad += align;
        if (pad >= 4) {
          final extraBody = Uint8List(pad - 4);
          final ew = ByteWriter(pad);
          ew.u16(0xD935); // Android ZIP alignment extra field id
          ew.u16(pad - 4);
          ew.bytes(extraBody);
          extra = ew.toBytes();
        }
      }
      if (extra.length > 0xFFFF) throw BinaryFormatException('ZIP extra field too large');
      if (payload.length > 0xFFFFFFFF || localHeaderOffset > 0xFFFFFFFF) {
        throw BinaryFormatException('ZIP64 writing is not supported (archive too large)');
      }

      out.u32(zipLocalHeaderSignature);
      out.u16(20); // version needed to extract
      out.u16(flags);
      out.u16(method);
      out.u16(time);
      out.u16(date);
      out.u32(crc);
      out.u32(payload.length);
      out.u32(e.isDirectory ? 0 : uncompressedSize);
      out.u16(nameBytes.length);
      out.u16(extra.length);
      out.bytes(nameBytes);
      out.bytes(extra);
      out.bytes(payload);

      final mode = e.unixMode ?? (e.isDirectory ? 0x41ED : 0x81A4);
      final extAttrs = ((mode & 0xFFFF) << 16) | (e.isDirectory ? 0x10 : 0);
      central.add(_CentralRecord(
        nameBytes: nameBytes,
        flags: flags,
        method: method,
        time: time,
        date: date,
        crc: crc,
        compressedSize: payload.length,
        uncompressedSize: e.isDirectory ? 0 : uncompressedSize,
        localHeaderOffset: localHeaderOffset,
        externalAttributes: extAttrs,
        comment: e.comment,
      ));
    }

    final centralOffset = out.length;
    for (final c in central) {
      final commentBytes = utf8.encode(c.comment);
      out.u32(zipCentralHeaderSignature);
      out.u16(0x0314); // made by: Unix, ZIP 2.0
      out.u16(20);
      out.u16(c.flags);
      out.u16(c.method);
      out.u16(c.time);
      out.u16(c.date);
      out.u32(c.crc);
      out.u32(c.compressedSize);
      out.u32(c.uncompressedSize);
      out.u16(c.nameBytes.length);
      out.u16(0); // extra
      out.u16(commentBytes.length);
      out.u16(0); // disk start
      out.u16(0); // internal attributes
      out.u32(c.externalAttributes);
      out.u32(c.localHeaderOffset);
      out.bytes(c.nameBytes);
      out.bytes(commentBytes);
    }
    final centralSize = out.length - centralOffset;
    if (centralOffset > 0xFFFFFFFF) throw BinaryFormatException('ZIP64 writing is not supported');
    final commentBytes = utf8.encode(comment);
    out.u32(zipEndOfCentralDirectorySignature);
    out.u16(0);
    out.u16(0);
    out.u16(central.length);
    out.u16(central.length);
    out.u32(centralSize);
    out.u32(centralOffset);
    out.u16(commentBytes.length);
    out.bytes(commentBytes);
    return out.toBytes();
  }

  static Uint8List _deflate(Uint8List data, int level) {
    final encoded = ZLibCodec(raw: true, level: level.clamp(0, 9)).encode(data);
    return encoded is Uint8List ? encoded : Uint8List.fromList(encoded);
  }
}

class _CentralRecord {
  _CentralRecord({
    required this.nameBytes,
    required this.flags,
    required this.method,
    required this.time,
    required this.date,
    required this.crc,
    required this.compressedSize,
    required this.uncompressedSize,
    required this.localHeaderOffset,
    required this.externalAttributes,
    required this.comment,
  });
  final List<int> nameBytes;
  final int flags;
  final int method;
  final int time;
  final int date;
  final int crc;
  final int compressedSize;
  final int uncompressedSize;
  final int localHeaderOffset;
  final int externalAttributes;
  final String comment;
}
