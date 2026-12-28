import 'dart:io';
import 'dart:typed_data';

import 'package:archive/archive.dart' as ar;
import 'package:path/path.dart' as p;

import '../zip/zip_archive.dart';

enum ArchiveFormat { zip, tar, tarGz, tarBz2, tarXz, tarZst, gzip, bzip2, xz, zstd, unknown }

extension ArchiveFormatLabel on ArchiveFormat {
  String get label => switch (this) {
        ArchiveFormat.zip => 'ZIP',
        ArchiveFormat.tar => 'TAR',
        ArchiveFormat.tarGz => 'TAR.GZ',
        ArchiveFormat.tarBz2 => 'TAR.BZ2',
        ArchiveFormat.tarXz => 'TAR.XZ',
        ArchiveFormat.tarZst => 'TAR.ZST',
        ArchiveFormat.gzip => 'GZIP',
        ArchiveFormat.bzip2 => 'BZIP2',
        ArchiveFormat.xz => 'XZ',
        ArchiveFormat.zstd => 'Zstandard',
        ArchiveFormat.unknown => 'Unknown',
      };

  bool get isCompressedSingle =>
      this == ArchiveFormat.gzip || this == ArchiveFormat.bzip2 || this == ArchiveFormat.xz || this == ArchiveFormat.zstd;

  bool get isTarBased => this == ArchiveFormat.tar || this == ArchiveFormat.tarGz || this == ArchiveFormat.tarBz2 || this == ArchiveFormat.tarXz || this == ArchiveFormat.tarZst;
}

class ArchiveException implements Exception {
  ArchiveException(this.message);
  final String message;
  @override
  String toString() => message;
}

class ArchiveEntryInfo {
  ArchiveEntryInfo({
    required this.name,
    required this.isDirectory,
    required this.size,
    required this.compressedSize,
    required this.compression,
    this.crc32,
    this.modified,
    this.isEncrypted = false,
    this.isSymlink = false,
    this.unixMode,
  });

  final String name;
  final bool isDirectory;
  final int size;
  final int compressedSize;
  final String compression;
  final int? crc32;
  final DateTime? modified;
  final bool isEncrypted;
  final bool isSymlink;
  final int? unixMode;

  double get ratio => compressedSize <= 0 ? 0 : size / compressedSize;
}

class ArchiveInspection {
  ArchiveInspection({
    required this.format,
    required this.fileName,
    required this.archiveSize,
    required this.entries,
    this.comment = '',
    this.warnings = const [],
  });

  final ArchiveFormat format;
  final String fileName;
  final int archiveSize;
  final List<ArchiveEntryInfo> entries;
  final String comment;
  final List<String> warnings;

  int get fileCount => entries.where((e) => !e.isDirectory).length;
  int get totalUncompressed => entries.fold(0, (a, e) => a + e.size);
  bool get isSingleCompressed => format.isCompressedSingle;
}

class ArchiveInput {
  const ArchiveInput(this.name, this.data, {this.compression = ZipCompression.auto, this.alignment = 1, this.modTime, this.modDate, this.unixMode});
  final String name;
  final Uint8List data;
  final ZipCompression compression;
  final int alignment;
  final int? modTime;
  final int? modDate;
  final int? unixMode;
}

int _nowDosTime() {
  final now = DateTime.now();
  return (now.hour << 11) | (now.minute << 5) | (now.second ~/ 2);
}

int _nowDosDate() {
  final now = DateTime.now();
  return ((now.year - 1980) << 9) | (now.month << 5) | now.day;
}

/// Multi-format archive inspection, extraction and editing.
///
/// ZIP creation/editing uses the KS Files ZIP engine; TAR/GZIP/BZIP2/XZ/ZSTD
/// decoding is powered by the `archive` package. 7z and RAR are intentionally
/// reported as unsupported instead of being silently mis-handled.
class ArchiveService {
  static const int maxExtractBytes = 2 * 1024 * 1024 * 1024;

  // -------------------------------------------------------------------------
  // Detection

  static bool _startsWith(List<int> b, List<int> prefix, [int offset = 0]) {
    if (offset + prefix.length > b.length) return false;
    for (var i = 0; i < prefix.length; i++) {
      if (b[offset + i] != prefix[i]) return false;
    }
    return true;
  }

  static bool looksLikeZip(List<int> b) {
    if (b.length < 4) return false;
    if (_startsWith(b, [0x50, 0x4B, 0x03, 0x04]) || _startsWith(b, [0x50, 0x4B, 0x05, 0x06]) || _startsWith(b, [0x50, 0x4B, 0x07, 0x08])) {
      return true;
    }
    // Self-extracting or prefixed ZIP: search the last 64 KiB for an EOCD.
    final min = b.length > 0x10000 + 22 ? b.length - 0x10000 - 22 : 0;
    for (var i = b.length - 22; i >= min; i--) {
      if (b[i] == 0x50 && b[i + 1] == 0x4B && b[i + 2] == 0x05 && b[i + 3] == 0x06) {
        final commentLen = b[i + 20] | (b[i + 21] << 8);
        if (i + 22 + commentLen == b.length) return true;
      }
    }
    return false;
  }

  static bool _isTarHeader(List<int> b) {
    if (b.length < 512) return false;
    var allZero = true;
    for (var i = 0; i < 512; i++) {
      if (b[i] != 0) {
        allZero = false;
        break;
      }
    }
    if (allZero) return false;
    // Header checksum field at bytes 148..155 (octal, NUL/space terminated).
    final field = String.fromCharCodes(b.sublist(148, 156)).replaceAll('\x00', '').trim();
    if (field.isEmpty) return false;
    final expected = int.tryParse(field, radix: 8);
    if (expected == null) return false;
    var unsignedSum = 0;
    var signedSum = 0;
    for (var i = 0; i < 512; i++) {
      final v = i >= 148 && i < 156 ? 32 : b[i];
      unsignedSum += v;
      signedSum += v >= 128 ? v - 256 : v;
    }
    return expected == unsignedSum || expected == signedSum;
  }

  static bool _isTarBytes(List<int> b) => b.length >= 512 && b.length % 512 == 0 && _isTarHeader(b);

  static ArchiveFormat detectFormat(Uint8List bytes, {String? fileName}) {
    if (_startsWith(bytes, [0x50, 0x4B, 0x03, 0x04]) || _startsWith(bytes, [0x50, 0x4B, 0x05, 0x06]) || _startsWith(bytes, [0x50, 0x4B, 0x07, 0x08])) {
      return ArchiveFormat.zip;
    }
    if (_startsWith(bytes, [0x1F, 0x8B])) {
      try {
        final decoded = const ar.GZipDecoder().decodeBytes(bytes, verify: true);
        if (_isTarBytes(decoded)) return ArchiveFormat.tarGz;
      } catch (_) {
        return ArchiveFormat.unknown;
      }
      return ArchiveFormat.gzip;
    }
    if (_startsWith(bytes, [0x42, 0x5A, 0x68])) {
      try {
        final decoded = ar.BZip2Decoder().decodeBytes(bytes, verify: true);
        if (_isTarBytes(decoded)) return ArchiveFormat.tarBz2;
      } catch (_) {
        return ArchiveFormat.unknown;
      }
      return ArchiveFormat.bzip2;
    }
    if (_startsWith(bytes, [0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00])) {
      try {
        final decoded = ar.XZDecoder().decodeBytes(bytes, verify: true);
        if (_isTarBytes(decoded)) return ArchiveFormat.tarXz;
      } catch (_) {
        return ArchiveFormat.unknown;
      }
      return ArchiveFormat.xz;
    }
    if (_startsWith(bytes, [0x28, 0xB5, 0x2F, 0xFD])) {
      try {
        final decoded = ar.ZstdDecoder().decodeBytes(bytes, verify: true);
        if (_isTarBytes(decoded)) return ArchiveFormat.tarZst;
      } catch (_) {
        return ArchiveFormat.unknown;
      }
      return ArchiveFormat.zstd;
    }
    if (_startsWith(bytes, [0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C])) return ArchiveFormat.unknown; // 7z unsupported
    if (_startsWith(bytes, [0x52, 0x61, 0x72, 0x21])) return ArchiveFormat.unknown; // RAR unsupported
    if (_isTarBytes(bytes)) return ArchiveFormat.tar;
    if (looksLikeZip(bytes)) return ArchiveFormat.zip;
    return ArchiveFormat.unknown;
  }

  static String _singleEntryName(String? fileName, ArchiveFormat format) {
    final base = fileName == null || fileName.isEmpty ? '' : p.basename(fileName);
    if (base.isEmpty) return 'data';
    final lower = base.toLowerCase();
    final exts = <String>[
      for (final f in [ArchiveFormat.gzip, ArchiveFormat.bzip2, ArchiveFormat.xz, ArchiveFormat.zstd])
        switch (f) {
          ArchiveFormat.gzip => '.gz',
          ArchiveFormat.bzip2 => '.bz2',
          ArchiveFormat.xz => '.xz',
          ArchiveFormat.zstd => '.zst',
          _ => '',
        },
    ];
    for (final ext in exts) {
      if (lower.endsWith(ext) && base.length > ext.length) return base.substring(0, base.length - ext.length);
    }
    return base;
  }

  static Uint8List _decompressSingle(Uint8List bytes, ArchiveFormat format) {
    try {
      switch (format) {
        case ArchiveFormat.gzip:
          return const ar.GZipDecoder().decodeBytes(bytes, verify: true);
        case ArchiveFormat.bzip2:
          return ar.BZip2Decoder().decodeBytes(bytes, verify: true);
        case ArchiveFormat.xz:
          return ar.XZDecoder().decodeBytes(bytes, verify: true);
        case ArchiveFormat.zstd:
          return ar.ZstdDecoder().decodeBytes(bytes, verify: true);
        default:
          throw ArchiveException('Not a single-file compressed format');
      }
    } catch (e) {
      throw ArchiveException('Decompression failed: $e');
    }
  }

  static Uint8List _tarPayload(Uint8List bytes, ArchiveFormat format) {
    switch (format) {
      case ArchiveFormat.tar:
        return bytes;
      case ArchiveFormat.tarGz:
      case ArchiveFormat.tarBz2:
      case ArchiveFormat.tarXz:
      case ArchiveFormat.tarZst:
        final single = switch (format) {
          ArchiveFormat.tarGz => ArchiveFormat.gzip,
          ArchiveFormat.tarBz2 => ArchiveFormat.bzip2,
          ArchiveFormat.tarXz => ArchiveFormat.xz,
          ArchiveFormat.tarZst => ArchiveFormat.zstd,
          _ => ArchiveFormat.tar,
        };
        return _decompressSingle(bytes, single);
      default:
        throw ArchiveException('Not a TAR archive');
    }
  }

  static List<ArchiveEntryInfo> _inspectTar(Uint8List tarBytes) {
    final archive = ar.TarDecoder().decodeBytes(tarBytes, verify: true, throwOnError: true);
    final out = <ArchiveEntryInfo>[];
    for (final f in archive.files) {
      final name = f.name;
      final isDir = f.isDirectory || name.endsWith('/');
      final isLink = f.isSymbolicLink || f.isHardLink;
      out.add(ArchiveEntryInfo(
        name: name,
        isDirectory: isDir,
        size: isDir ? 0 : f.size,
        compressedSize: isDir ? 0 : f.size,
        compression: 'None',
        modified: DateTime.fromMillisecondsSinceEpoch(f.lastModTime * 1000),
        isSymlink: isLink,
        unixMode: f.mode,
      ));
    }
    return out;
  }

  static DateTime _dosDateTime(int time, int date) {
    final year = 1980 + ((date >> 9) & 0x7F);
    final month = (date >> 5) & 0x0F;
    final day = date & 0x1F;
    final hour = (time >> 11) & 0x1F;
    final minute = (time >> 5) & 0x3F;
    final second = (time & 0x1F) * 2;
    if (month < 1 || month > 12 || day < 1 || day > 31) {
      return DateTime.fromMillisecondsSinceEpoch(0);
    }
    return DateTime(year, month, day, hour, minute, second);
  }

  static bool _zipEntryIsSymlink(ZipEntry e) {
    final mode = e.unixMode;
    if (mode == null) return false;
    return (mode & 0xF000) == 0xA000;
  }

  static List<ArchiveEntryInfo> _zipEntries(ZipArchive archive) {
    final out = <ArchiveEntryInfo>[];
    for (final e in archive.entries) {
      out.add(ArchiveEntryInfo(
        name: e.name,
        isDirectory: e.isDirectory,
        size: e.isDirectory ? 0 : e.uncompressedSize,
        compressedSize: e.compressedSize,
        compression: e.methodName,
        crc32: e.crc32,
        modified: _dosDateTime(e.modTime, e.modDate),
        isEncrypted: e.isEncrypted,
        isSymlink: _zipEntryIsSymlink(e),
        unixMode: e.unixMode,
      ));
    }
    return out;
  }

  static List<ArchiveEntryInfo> _inspectZipFallback(Uint8List bytes) {
    final archive = ar.ZipDecoder().decodeBytes(bytes, verify: true);
    final out = <ArchiveEntryInfo>[];
    for (final f in archive.files) {
      final isDir = f.isDirectory || f.name.endsWith('/');
      final isLink = f.isSymbolicLink;
      out.add(ArchiveEntryInfo(
        name: f.name,
        isDirectory: isDir,
        size: isDir ? 0 : f.size,
        compressedSize: isDir ? 0 : f.size,
        compression: f.compression?.name ?? 'Unknown',
        modified: DateTime.fromMillisecondsSinceEpoch(f.lastModTime * 1000),
        isSymlink: isLink,
        unixMode: f.mode,
      ));
    }
    return out;
  }

  // -------------------------------------------------------------------------
  // Inspection

  static ArchiveInspection inspect(Uint8List bytes, {String? fileName}) {
    final format = detectFormat(bytes, fileName: fileName);
    final warnings = <String>[];
    switch (format) {
      case ArchiveFormat.zip:
        try {
          final archive = ZipArchive.read(bytes);
          return ArchiveInspection(
            format: format,
            fileName: fileName ?? 'archive.zip',
            archiveSize: bytes.length,
            entries: _zipEntries(archive),
            comment: archive.comment,
          );
        } catch (e) {
          try {
            final entries = _inspectZipFallback(bytes);
            warnings.add('ZIP uses features handled by the compatibility decoder.');
            return ArchiveInspection(format: format, fileName: fileName ?? 'archive.zip', archiveSize: bytes.length, entries: entries, warnings: warnings);
          } catch (_) {
            throw ArchiveException('Not a readable ZIP archive: $e');
          }
        }
      case ArchiveFormat.tar:
      case ArchiveFormat.tarGz:
      case ArchiveFormat.tarBz2:
      case ArchiveFormat.tarXz:
      case ArchiveFormat.tarZst:
        try {
          final entries = _inspectTar(_tarPayload(bytes, format));
          warnings.add('TAR archives are listed and extracted read-only; use ZIP for editing.');
          return ArchiveInspection(format: format, fileName: fileName ?? 'archive.tar', archiveSize: bytes.length, entries: entries, warnings: warnings);
        } catch (e) {
          throw ArchiveException('Not a readable ${format.label} archive: $e');
        }
      case ArchiveFormat.gzip:
      case ArchiveFormat.bzip2:
      case ArchiveFormat.xz:
      case ArchiveFormat.zstd:
        try {
          final data = _decompressSingle(bytes, format);
          final name = _singleEntryName(fileName, format);
          return ArchiveInspection(
            format: format,
            fileName: fileName ?? name,
            archiveSize: bytes.length,
            entries: [
              ArchiveEntryInfo(
                name: name,
                isDirectory: false,
                size: data.length,
                compressedSize: bytes.length,
                compression: format.label,
              ),
            ],
          );
        } catch (e) {
          throw ArchiveException('Not a readable ${format.label} file: $e');
        }
      case ArchiveFormat.unknown:
        final lower = (fileName ?? '').toLowerCase();
        if (lower.endsWith('.7z') || lower.endsWith('.rar')) {
          throw ArchiveException('${lower.endsWith('.7z') ? '7z' : 'RAR'} archives are not supported. Supported formats: ZIP, TAR, TAR.GZ/BZ2/XZ/ZST, GZIP, BZIP2, XZ, ZSTD.');
        }
        throw ArchiveException('Unrecognized or unsupported archive format. Supported: ZIP, TAR, TAR.GZ/BZ2/XZ/ZST, GZIP, BZIP2, XZ, ZSTD.');
    }
  }

  // -------------------------------------------------------------------------
  // Reading / extraction

  static Uint8List readEntry(Uint8List bytes, String entryName, {int? maxBytes}) {
    final format = detectFormat(bytes);
    if (format.isCompressedSingle) {
      final data = _decompressSingle(bytes, format);
      if (maxBytes != null && data.length > maxBytes) {
        throw ArchiveException('Entry is larger than the preview limit (${data.length} bytes)');
      }
      return data;
    }
    if (format.isTarBased) {
      final archive = ar.TarDecoder().decodeBytes(_tarPayload(bytes, format), verify: true, throwOnError: true);
      for (final f in archive.files) {
        if (f.name == entryName && !f.isDirectory) {
          final data = f.content;
          if (maxBytes != null && data.length > maxBytes) {
            throw ArchiveException('Entry is larger than the preview limit (${data.length} bytes)');
          }
          return data;
        }
      }
      throw ArchiveException('Entry not found: $entryName');
    }
    if (format == ArchiveFormat.zip) {
      try {
        final archive = ZipArchive.read(bytes);
        final e = archive.find(entryName);
        if (e == null) throw ArchiveException('Entry not found: $entryName');
        if (e.isEncrypted) throw ArchiveException('Encrypted ZIP entries are not supported: $entryName');
        if (maxBytes != null && e.uncompressedSize > maxBytes) {
          throw ArchiveException('Entry is larger than the preview limit (${e.uncompressedSize} bytes)');
        }
        return archive.readEntry(e, verifyCrc: true, maxSize: maxBytes);
      } on ArchiveException {
        rethrow;
      } catch (primary) {
        try {
          final archive = ar.ZipDecoder().decodeBytes(bytes, verify: true);
          for (final f in archive.files) {
            if (f.name == entryName) {
              if (maxBytes != null && f.size > maxBytes) {
                throw ArchiveException('Entry is larger than the preview limit (${f.size} bytes)');
              }
              return f.content;
            }
          }
          throw ArchiveException('Entry not found: $entryName');
        } catch (e) {
          if (e is ArchiveException) rethrow;
          throw ArchiveException('Could not read $entryName: $primary / $e');
        }
      }
    }
    throw ArchiveException('Unsupported archive format');
  }

  static List<ArchiveEntryInfo> listEntries(Uint8List bytes, {String? fileName}) => inspect(bytes, fileName: fileName).entries;

  static String safeTarget(String root, String entryName) {
    final normalized = entryName.replaceAll('\\', '/');
    if (normalized.isEmpty) throw ArchiveException('Empty archive entry name');
    if (normalized.startsWith('/') || RegExp(r'^[A-Za-z]:').hasMatch(normalized)) {
      throw ArchiveException('Unsafe absolute path in archive: $entryName');
    }
    final parts = normalized.split('/').where((s) => s.isNotEmpty && s != '.').toList();
    if (parts.any((s) => s == '..')) {
      throw ArchiveException('Unsafe path traversal in archive: $entryName');
    }
    if (parts.isEmpty) throw ArchiveException('Invalid archive entry name: $entryName');
    final rootAbs = p.normalize(p.absolute(root));
    final target = p.normalize(p.joinAll([rootAbs, ...parts]));
    if (!p.isWithin(rootAbs, target)) {
      throw ArchiveException('Archive entry escapes output directory: $entryName');
    }
    return target;
  }

  static Future<List<String>> extractAll(
    Uint8List bytes,
    Directory outputDir, {
    void Function(int done, int total, String name)? onProgress,
    bool Function(String name)? include,
  }) async {
    final format = detectFormat(bytes);
    final root = p.normalize(outputDir.absolute.path);
    await outputDir.create(recursive: true);
    final written = <String>[];
    var writtenBytes = 0;

    void checkBudget(int add) {
      writtenBytes += add;
      if (writtenBytes > maxExtractBytes) {
        throw ArchiveException('Archive expands beyond the ${maxExtractBytes ~/ (1024 * 1024)} MiB safety limit.');
      }
    }

    void writeSync(String name, Uint8List data, {bool isDir = false}) {
      if (include != null && !include(name)) return;
      final target = safeTarget(root, name);
      if (isDir) {
        Directory(target).createSync(recursive: true);
        return;
      }
      checkBudget(data.length);
      File(target).parent.createSync(recursive: true);
      File(target).writeAsBytesSync(data, flush: true);
      written.add(target);
    }

    if (format == ArchiveFormat.zip) {
      ZipArchive? zip;
      try {
        zip = ZipArchive.read(bytes);
      } catch (_) {
        zip = null;
      }
      if (zip != null && zip.entries.every((e) => e.isStored || e.isDeflated || e.isDirectory || e.compressionMethod == 0 || e.compressionMethod == 8)) {
        final total = zip.entries.length;
        var done = 0;
        for (final e in zip.entries) {
          if (e.isEncrypted) throw ArchiveException('Encrypted ZIP entry cannot be extracted: ${e.name}');
          if (_zipEntryIsSymlink(e)) {
            done++;
            onProgress?.call(done, total, e.name);
            continue;
          }
          if (e.isDirectory) {
            writeSync(e.name, Uint8List(0), isDir: true);
          } else {
            final data = zip.readEntry(e, verifyCrc: true);
            writeSync(e.name, data);
          }
          done++;
          onProgress?.call(done, total, e.name);
        }
        return written;
      }
      // Fallback through the archive package for exotic ZIP methods.
      final archive = ar.ZipDecoder().decodeBytes(bytes, verify: true);
      var done = 0;
      for (final f in archive.files) {
        if (f.isSymbolicLink || f.isHardLink) continue;
        final isDir = f.isDirectory || f.name.endsWith('/');
        writeSync(f.name, isDir ? Uint8List(0) : f.content, isDir: isDir);
        done++;
        onProgress?.call(done, archive.files.length, f.name);
      }
      return written;
    }

    if (format.isCompressedSingle) {
      final data = _decompressSingle(bytes, format);
      final name = _singleEntryName(null, format);
      writeSync(name, data);
      onProgress?.call(1, 1, name);
      return written;
    }

    if (format.isTarBased) {
      final tarBytes = _tarPayload(bytes, format);
      final archive = ar.TarDecoder().decodeBytes(tarBytes, verify: true, throwOnError: true);
      var done = 0;
      for (final f in archive.files) {
        if (f.isSymbolicLink || f.isHardLink) continue;
        final isDir = f.isDirectory || f.name.endsWith('/');
        writeSync(f.name, isDir ? Uint8List(0) : f.content, isDir: isDir);
        done++;
        onProgress?.call(done, archive.files.length, f.name);
      }
      return written;
    }
    throw ArchiveException('Unsupported archive format');
  }

  static Future<String> extractEntry(Uint8List bytes, String entryName, Directory outputDir) async {
    final data = readEntry(bytes, entryName);
    final targetName = formatSingleName(entryName);
    final target = safeTarget(outputDir.absolute.path, targetName);
    await File(target).parent.create(recursive: true);
    await File(target).writeAsBytes(data, flush: true);
    return target;
  }

  static String formatSingleName(String entryName) => entryName.replaceAll('\\', '/').split('/').last;

  // -------------------------------------------------------------------------
  // ZIP creation / editing

  static Uint8List createZip(List<ArchiveInput> inputs, {String comment = ''}) {
    final entries = <ZipWriteEntry>[];
    final seen = <String>{};
    for (final input in inputs) {
      var name = input.name.replaceAll('\\', '/');
      while (name.startsWith('/')) {
        name = name.substring(1);
      }
      if (name.isEmpty || name.split('/').contains('..')) throw ArchiveException('Unsafe archive entry name: ${input.name}');
      if (!seen.add(name)) {
        var i = 1;
        final dot = name.lastIndexOf('.');
        final slash = name.lastIndexOf('/');
        final base = dot > slash ? name.substring(0, dot) : name;
        final ext = dot > slash ? name.substring(dot) : '';
        while (true) {
          final candidate = '$base ($i)$ext';
          if (seen.add(candidate)) {
            name = candidate;
            break;
          }
          i++;
        }
      }
      entries.add(ZipWriteEntry(
        name: name,
        data: input.data,
        compression: input.compression,
        alignment: input.alignment,
        modTime: input.modTime ?? (input.compression == ZipCompression.store ? _nowDosTime() : null),
        modDate: input.modDate ?? _nowDosDate(),
        unixMode: input.unixMode ?? 0x81A4,
      ));
    }
    return ZipWriter.build(entries, comment: comment, defaultAlignment: 4);
  }

  /// Rewrites a ZIP with added, replaced and removed entries while preserving
  /// unchanged entries (content, compression, timestamps and Unix mode).
  static Uint8List editZip(
    Uint8List original, {
    Map<String, Uint8List> replace = const {},
    List<ArchiveInput> additions = const [],
    Set<String> remove = const {},
    bool preserveStored = true,
  }) {
    final format = detectFormat(original);
    if (format != ArchiveFormat.zip) {
      throw ArchiveException('Only ZIP archives can be edited. ${format.label} is read-only; extract or repackage instead.');
    }
    final ZipArchive archive;
    try {
      archive = ZipArchive.read(original);
    } catch (e) {
      throw ArchiveException('This ZIP uses features outside the editor (e.g. ZIP64 or exotic methods): $e');
    }
    final out = <ZipWriteEntry>[];
    final handledReplacements = <String>{};
    for (final e in archive.entries) {
      if (remove.contains(e.name)) continue;
      if (e.isDirectory) {
        out.add(ZipWriteEntry(name: e.name, data: const [], compression: ZipCompression.store, modTime: e.modTime, modDate: e.modDate, unixMode: e.unixMode));
        continue;
      }
      if (e.isEncrypted) throw ArchiveException('Encrypted ZIP entries cannot be edited: ${e.name}');
      Uint8List data;
      if (replace.containsKey(e.name)) {
        data = replace[e.name]!;
        handledReplacements.add(e.name);
      } else {
        try {
          data = archive.readEntry(e, verifyCrc: true);
        } catch (err) {
          throw ArchiveException('Entry ${e.name} uses an unsupported compression method for editing.');
        }
      }
      final store = preserveStored && (e.isStored || replace.containsKey(e.name) && data.isEmpty);
      out.add(ZipWriteEntry(
        name: e.name,
        data: data,
        compression: store ? ZipCompression.store : ZipCompression.deflate,
        modTime: e.modTime,
        modDate: e.modDate,
        unixMode: e.unixMode,
      ));
    }
    for (final entry in replace.entries) {
      if (!handledReplacements.contains(entry.key)) {
        _validateNewName(entry.key);
        out.add(ZipWriteEntry(name: entry.key, data: entry.value, compression: ZipCompression.deflate, unixMode: 0x81A4));
      }
    }
    for (final add in additions) {
      _validateNewName(add.name);
      out.removeWhere((e) => e.name == add.name);
      out.add(ZipWriteEntry(
        name: add.name,
        data: add.data,
        compression: add.compression,
        alignment: add.alignment,
        modTime: add.modTime,
        modDate: add.modDate,
        unixMode: add.unixMode ?? 0x81A4,
      ));
    }
    return ZipWriter.build(out, comment: archive.comment, defaultAlignment: 4);
  }

  static void _validateNewName(String name) {
    final n = name.replaceAll('\\', '/');
    if (n.isEmpty || n.startsWith('/') || n.split('/').contains('..')) {
      throw ArchiveException('Unsafe archive entry name: $name');
    }
  }

  static Uint8List renameZipEntry(Uint8List original, String oldName, String newName) {
    _validateNewName(newName);
    final archive = ZipArchive.read(original);
    final e = archive.find(oldName);
    if (e == null) throw ArchiveException('Entry not found: $oldName');
    if (archive.contains(newName) && newName != oldName) throw ArchiveException('An entry named $newName already exists');
    final data = archive.readEntry(e, verifyCrc: true);
    final replace = <String, Uint8List>{};
    if (e.isStored) replace[newName] = data;
    final edited = editZip(original, replace: replace, remove: {oldName});
    if (!replace.containsKey(newName)) {
      return editZip(edited, additions: [ArchiveInput(newName, data, compression: e.isStored ? ZipCompression.store : ZipCompression.deflate, modTime: e.modTime, modDate: e.modDate, unixMode: e.unixMode)]);
    }
    return edited;
  }

  // -------------------------------------------------------------------------
  // Compression helpers

  static Uint8List gzipCompress(Uint8List data, {int level = 6}) {
    try {
      return const ar.GZipEncoder().encodeBytes(data, level: level);
    } catch (e) {
      throw ArchiveException('GZIP compression failed: $e');
    }
  }

  /// Creates a POSIX TAR archive.
  static Uint8List createTar(List<ArchiveInput> inputs) {
    final archive = ar.Archive();
    for (final input in inputs) {
      final name = input.name.replaceAll('\\', '/');
      if (name.isEmpty || name.startsWith('/') || name.split('/').contains('..')) {
        throw ArchiveException('Unsafe archive entry name: ${input.name}');
      }
      if (name.endsWith('/')) {
        archive.add(ar.ArchiveFile.directory(name));
      } else {
        final file = ar.ArchiveFile.bytes(name, input.data);
        if (input.modTime != null || input.modDate != null) {
          final now = DateTime.now();
          final d = DateTime(
            now.year,
            input.modDate != null ? (input.modDate! >> 5) & 0x0F : now.month,
            input.modDate != null ? input.modDate! & 0x1F : now.day,
            input.modTime != null ? (input.modTime! >> 11) & 0x1F : now.hour,
            input.modTime != null ? (input.modTime! >> 5) & 0x3F : now.minute,
          );
          file.lastModTime = d.millisecondsSinceEpoch ~/ 1000;
        }
        if (input.unixMode != null) file.mode = input.unixMode!;
        archive.add(file);
      }
    }
    return ar.TarEncoder().encodeBytes(archive);
  }

  static Uint8List createTarGz(List<ArchiveInput> inputs) => gzipCompress(createTar(inputs));

  // -------------------------------------------------------------------------
  // File-system helpers

  static Future<Uint8List> buildZipFromFiles(List<String> files, {String? baseDir, void Function(String name, int size)? onFile}) async {
    final inputs = <ArchiveInput>[];
    for (final path in files) {
      final file = File(path);
      if (!file.existsSync()) continue;
      var name = p.basename(path);
      if (baseDir != null) {
        final rel = p.relative(path, from: baseDir);
        if (!rel.startsWith('..')) name = p.posix.joinAll(rel.split(p.separator));
      }
      final data = await file.readAsBytes();
      onFile?.call(name, data.length);
      inputs.add(ArchiveInput(name, data, compression: ZipCompression.auto));
    }
    return createZip(inputs);
  }
}
