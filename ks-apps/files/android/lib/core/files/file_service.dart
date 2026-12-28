import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:path/path.dart' as p;

import '../archive/archive_service.dart';
import '../platform/platform_bridge.dart';
import '../zip/zip_archive.dart';

class FileServiceException implements Exception {
  FileServiceException(this.message);
  final String message;
  @override
  String toString() => message;
}

class FileItem {
  FileItem({
    required this.path,
    required this.name,
    required this.isDirectory,
    required this.isSymlink,
    required this.size,
    required this.modified,
    required this.mode,
  });

  final String path;
  final String name;
  final bool isDirectory;
  final bool isSymlink;
  final int size;
  final DateTime modified;
  final int mode;

  String get extension {
    final base = p.basename(name);
    final dot = base.lastIndexOf('.');
    if (dot <= 0 || dot == base.length - 1) return '';
    return base.substring(dot + 1).toLowerCase();
  }

  String get permissionsText => FileService.formatPermissions(mode, isDirectory: isDirectory);
}

class StorageRoot {
  StorageRoot(this.path, this.label, {this.kind = 'folder'});
  final String path;
  final String label;
  final String kind;
}

class TransferReport {
  TransferReport();
  final List<String> results = [];
  final List<String> errors = [];
  int bytes = 0;
  int files = 0;
  int folders = 0;
  bool get ok => errors.isEmpty;
}

class FileProperties {
  FileProperties({
    required this.path,
    required this.name,
    required this.isDirectory,
    required this.size,
    required this.modified,
    required this.mode,
    required this.readable,
    required this.writable,
    required this.executable,
    this.fileCount = 0,
    this.folderCount = 0,
    this.symlinkTarget,
  });
  final String path;
  final String name;
  final bool isDirectory;
  final int size;
  final DateTime modified;
  final int mode;
  final bool readable;
  final bool writable;
  final bool executable;
  final int fileCount;
  final int folderCount;
  final String? symlinkTarget;

  String get permissionsText => FileService.formatPermissions(mode, isDirectory: isDirectory);
}

/// Filesystem operations for the dual-panel file manager.
///
/// Every operation is defensive: destinations are validated, names are
/// de-duplicated instead of silently overwriting, symlinks are never followed
/// while recursively copying/deleting, and errors are reported per item.
class FileService {
  static const int maxPreviewBytes = 8 * 1024 * 1024;

  // -------------------------------------------------------------------------
  // Roots & navigation

  static Future<List<StorageRoot>> storageRoots({String? workspacePath}) async {
    final roots = <StorageRoot>[];
    void add(String path, String label, [String kind = 'folder']) {
      final normalized = p.normalize(path);
      if (roots.any((r) => p.equals(r.path, normalized))) return;
      roots.add(StorageRoot(normalized, label, kind: kind));
    }

    if (Platform.isAndroid) {
      final native = await PlatformBridge.instance.storageRoots();
      for (final path in native) {
        final label = p.basename(path) == '0' || path == '/storage/emulated/0'
            ? 'Internal storage'
            : 'Storage · ${p.basename(path)}';
        add(path, label, 'storage');
      }
      if (roots.isEmpty) add('/storage/emulated/0', 'Internal storage', 'storage');
      if (workspacePath != null) add(workspacePath, 'KS Workspace', 'workspace');
      return roots;
    }

    final home = Platform.environment['HOME'] ?? Platform.environment['USERPROFILE'];
    if (home != null && home.isNotEmpty) {
      add(home, Platform.isWindows ? 'User profile' : 'Home', 'home');
      for (final name in ['Downloads', 'Documents', 'Desktop']) {
        final dir = p.join(home, name);
        if (Directory(dir).existsSync()) add(dir, name);
      }
    }
    if (Platform.isWindows) {
      for (final letter in 'CDEFGHIJKLMNOPQRSTUVWXYZ'.split('')) {
        final drive = '$letter:\\';
        if (Directory(drive).existsSync()) add(drive, '$letter: drive', 'drive');
      }
    } else {
      add('/', 'Root filesystem', 'root');
    }
    if (workspacePath != null) add(workspacePath, 'KS Workspace', 'workspace');
    return roots;
  }

  static Future<String> defaultStartDirectory() async {
    if (Platform.isAndroid) return '/storage/emulated/0';
    final home = Platform.environment['HOME'] ?? Platform.environment['USERPROFILE'];
    if (home != null && home.isNotEmpty) return home;
    return Directory.current.path;
  }

  static Future<List<FileItem>> listDirectory(
    String path, {
    bool showHidden = true,
    bool directoriesFirst = true,
    bool sortAscending = true,
  }) async {
    final dir = Directory(path);
    if (!await dir.exists()) {
      throw FileServiceException('Directory not found: $path');
    }
    final items = <FileItem>[];
    try {
      await for (final entity in dir.list(followLinks: false)) {
        final name = p.basename(entity.path);
        if (!showHidden && name.startsWith('.')) continue;
        try {
          final stat = await entity.stat();
          final isDir = stat.type == FileSystemEntityType.directory;
          final isLink = stat.type == FileSystemEntityType.link;
          items.add(FileItem(
            path: entity.path,
            name: name,
            isDirectory: isDir,
            isSymlink: isLink,
            size: isDir ? 0 : stat.size,
            modified: stat.modified,
            mode: stat.mode,
          ));
        } catch (_) {
          // Skip entries that vanish or cannot be stat'ed.
        }
      }
    } on FileSystemException catch (e) {
      throw FileServiceException('Cannot read $path: ${e.osError?.message ?? e.message}');
    }
    int compare(FileItem a, FileItem b) {
      var c = 0;
      if (directoriesFirst && a.isDirectory != b.isDirectory) {
        c = a.isDirectory ? -1 : 1;
      } else {
        c = a.name.toLowerCase().compareTo(b.name.toLowerCase());
        if (c == 0) c = a.name.compareTo(b.name);
      }
      return sortAscending ? c : -c;
    }

    items.sort(compare);
    return items;
  }

  static bool isWithin(String root, String path) {
    final r = p.normalize(p.absolute(root));
    final t = p.normalize(p.absolute(path));
    return t == r || p.isWithin(r, t);
  }

  static String? parentOf(String path) {
    final parent = p.dirname(path);
    if (parent == path) return null;
    return parent;
  }

  // -------------------------------------------------------------------------
  // Naming

  static String validateEntryName(String name) {
    final trimmed = name.trim();
    if (trimmed.isEmpty) throw FileServiceException('Name must not be empty');
    if (trimmed == '.' || trimmed == '..') throw FileServiceException('Invalid name: $name');
    if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\x00')) {
      throw FileServiceException('Name must not contain path separators');
    }
    if (Platform.isWindows && RegExp(r'[<>:"|?*]').hasMatch(trimmed)) {
      throw FileServiceException('Name contains characters not allowed on Windows');
    }
    return trimmed;
  }

  static String uniquePath(String desiredPath) {
    if (FileSystemEntity.typeSync(desiredPath, followLinks: false) == FileSystemEntityType.notFound) return desiredPath;
    final dir = p.dirname(desiredPath);
    final base = p.basenameWithoutExtension(desiredPath);
    final ext = p.extension(desiredPath);
    for (var i = 1; i < 100000; i++) {
      final candidate = p.join(dir, '$base ($i)$ext');
      if (FileSystemEntity.typeSync(candidate, followLinks: false) == FileSystemEntityType.notFound) return candidate;
    }
    throw FileServiceException('Could not find a free name for $desiredPath');
  }

  // -------------------------------------------------------------------------
  // Create / rename / delete

  static Future<String> createDirectory(String parent, String name) async {
    final clean = validateEntryName(name);
    final dir = Directory(parent);
    if (!await dir.exists()) throw FileServiceException('Parent folder does not exist: $parent');
    final target = p.join(parent, clean);
    if (FileSystemEntity.typeSync(target, followLinks: false) != FileSystemEntityType.notFound) {
      throw FileServiceException('"$clean" already exists');
    }
    await Directory(target).create(recursive: false);
    return target;
  }

  static Future<String> createFile(String parent, String name, {List<int> data = const [], bool overwrite = false}) async {
    final clean = validateEntryName(name);
    final target = p.join(parent, clean);
    final type = FileSystemEntity.typeSync(target, followLinks: false);
    if (type != FileSystemEntityType.notFound && !overwrite) {
      throw FileServiceException('"$clean" already exists');
    }
    if (type == FileSystemEntityType.directory) throw FileServiceException('A folder named "$clean" already exists');
    await File(target).writeAsBytes(data, flush: true);
    return target;
  }

  static Future<String> rename(String path, String newName) async {
    final clean = validateEntryName(newName);
    final parent = p.dirname(path);
    final target = p.join(parent, clean);
    if (p.equals(path, target)) return path;
    if (FileSystemEntity.typeSync(target, followLinks: false) != FileSystemEntityType.notFound) {
      throw FileServiceException('"$clean" already exists in this folder');
    }
    final type = FileSystemEntity.typeSync(path, followLinks: false);
    if (type == FileSystemEntityType.notFound) throw FileServiceException('Item no longer exists: ${p.basename(path)}');
    if (type == FileSystemEntityType.link) {
      await Link(path).rename(target);
    } else if (type == FileSystemEntityType.directory) {
      await Directory(path).rename(target);
    } else {
      await File(path).rename(target);
    }
    return target;
  }

  static Future<TransferReport> deleteEntities(List<String> paths) async {
    final report = TransferReport();
    for (final path in paths) {
      try {
        final type = FileSystemEntity.typeSync(path, followLinks: false);
        if (type == FileSystemEntityType.notFound) {
          report.errors.add('Not found: ${p.basename(path)}');
          continue;
        }
        if (type == FileSystemEntityType.directory) {
          final dir = Directory(path);
          final n = await _countTree(dir);
          await dir.delete(recursive: true);
          report.files += n.$1;
          report.bytes += n.$2;
          report.folders += n.$3;
        } else if (type == FileSystemEntityType.link) {
          await Link(path).delete();
          report.files++;
        } else {
          final len = await File(path).length();
          await File(path).delete();
          report.files++;
          report.bytes += len;
        }
        report.results.add(path);
      } catch (e) {
        report.errors.add('${p.basename(path)}: ${_friendlyError(e)}');
      }
    }
    return report;
  }

  static Future<(int, int, int)> _countTree(Directory dir) async {
    var files = 0;
    var bytes = 0;
    var folders = 0;
    try {
      await for (final e in dir.list(followLinks: false)) {
        final t = await e.stat();
        if (t.type == FileSystemEntityType.directory) {
          folders++;
          final sub = await _countTree(Directory(e.path));
          files += sub.$1;
          bytes += sub.$2;
          folders += sub.$3;
        } else if (t.type == FileSystemEntityType.link) {
          files++;
        } else {
          files++;
          bytes += t.size;
        }
      }
    } catch (_) {}
    return (files, bytes, folders);
  }

  // -------------------------------------------------------------------------
  // Copy / move

  static Future<TransferReport> copyEntities(
    List<String> sources,
    String destinationDir, {
    bool overwrite = false,
    void Function(String source, String destination)? onProgress,
  }) async {
    final report = TransferReport();
    final destDir = Directory(destinationDir);
    if (!await destDir.exists()) {
      report.errors.add('Destination folder does not exist: $destinationDir');
      return report;
    }
    for (final source in sources) {
      try {
        final type = FileSystemEntity.typeSync(source, followLinks: false);
        if (type == FileSystemEntityType.notFound) {
          report.errors.add('Not found: ${p.basename(source)}');
          continue;
        }
        if (type == FileSystemEntityType.directory && isWithin(source, destinationDir)) {
          report.errors.add('Cannot copy a folder into itself: ${p.basename(source)}');
          continue;
        }
        final desired = p.join(destinationDir, p.basename(source));
        final target = overwrite ? desired : uniquePath(desired);
        if (overwrite && FileSystemEntity.typeSync(target, followLinks: false) != FileSystemEntityType.notFound) {
          await deleteEntities([target]);
        }
        onProgress?.call(source, target);
        if (type == FileSystemEntityType.link) {
          report.errors.add('Skipping symbolic link: ${p.basename(source)}');
          continue;
        }
        if (type == FileSystemEntityType.directory) {
          await _copyDirectory(Directory(source), Directory(target), report, onProgress);
        } else {
          final len = await File(source).length();
          await File(source).copy(target);
          report.files++;
          report.bytes += len;
        }
        report.results.add(target);
      } catch (e) {
        report.errors.add('${p.basename(source)}: ${_friendlyError(e)}');
      }
    }
    return report;
  }

  static Future<void> _copyDirectory(
    Directory source,
    Directory target,
    TransferReport report,
    void Function(String, String)? onProgress,
  ) async {
    await target.create(recursive: true);
    report.folders++;
    await for (final entity in source.list(followLinks: false)) {
      final name = p.basename(entity.path);
      final dest = p.join(target.path, name);
      final type = FileSystemEntity.typeSync(entity.path, followLinks: false);
      if (type == FileSystemEntityType.directory) {
        await _copyDirectory(Directory(entity.path), Directory(dest), report, onProgress);
      } else if (type == FileSystemEntityType.link) {
        // Do not follow symlinks (prevents cycles / escaping the source tree).
      } else if (type == FileSystemEntityType.file) {
        onProgress?.call(entity.path, dest);
        final len = await File(entity.path).length();
        await File(entity.path).copy(dest);
        report.files++;
        report.bytes += len;
      }
    }
    report.results.add(target.path);
  }

  static Future<TransferReport> moveEntities(
    List<String> sources,
    String destinationDir, {
    bool overwrite = false,
    void Function(String source, String destination)? onProgress,
  }) async {
    final report = TransferReport();
    final destDir = Directory(destinationDir);
    if (!await destDir.exists()) {
      report.errors.add('Destination folder does not exist: $destinationDir');
      return report;
    }
    final destNorm = p.normalize(p.absolute(destinationDir));
    for (final source in sources) {
      try {
        final type = FileSystemEntity.typeSync(source, followLinks: false);
        if (type == FileSystemEntityType.notFound) {
          report.errors.add('Not found: ${p.basename(source)}');
          continue;
        }
        if (type == FileSystemEntityType.directory && isWithin(source, destNorm)) {
          report.errors.add('Cannot move a folder into itself: ${p.basename(source)}');
          continue;
        }
        final sameParent = p.equals(p.dirname(p.normalize(p.absolute(source))), destNorm);
        if (sameParent && p.equals(p.normalize(p.absolute(source)), p.normalize(p.absolute(p.join(destNorm, p.basename(source)))))) {
          // Moving to the same folder: no-op for overwrite, otherwise error.
          if (!overwrite) {
            report.errors.add('Already in this folder: ${p.basename(source)}');
          }
          continue;
        }
        final desired = p.join(destNorm, p.basename(source));
        final target = overwrite ? desired : uniquePath(desired);
        if (overwrite && FileSystemEntity.typeSync(target, followLinks: false) != FileSystemEntityType.notFound) {
          await deleteEntities([target]);
        }
        onProgress?.call(source, target);
        try {
          if (type == FileSystemEntityType.link) {
            await Link(source).rename(target);
          } else if (type == FileSystemEntityType.directory) {
            await Directory(source).rename(target);
          } else {
            await File(source).rename(target);
          }
          if (type == FileSystemEntityType.directory) {
            final c = await _countTree(Directory(target));
            report.files += c.$1;
            report.bytes += c.$2;
            report.folders += c.$3 + 1;
          } else if (type == FileSystemEntityType.file) {
            report.files++;
            report.bytes += await File(target).length();
          }
          report.results.add(target);
        } on FileSystemException {
          // Cross-device move: copy then delete the source.
          final copyReport = await copyEntities([source], destNorm, overwrite: overwrite, onProgress: onProgress);
          if (copyReport.errors.isNotEmpty) {
            report.errors.addAll(copyReport.errors);
            continue;
          }
          final delReport = await deleteEntities([source]);
          if (delReport.errors.isNotEmpty) {
            report.errors.addAll(delReport.errors);
            continue;
          }
          report.files += copyReport.files;
          report.folders += copyReport.folders;
          report.bytes += copyReport.bytes;
          report.results.addAll(copyReport.results);
        }
      } catch (e) {
        report.errors.add('${p.basename(source)}: ${_friendlyError(e)}');
      }
    }
    return report;
  }

  // -------------------------------------------------------------------------
  // Permissions

  static String formatPermissions(int mode, {bool isDirectory = false}) {
    final bits = mode & 0x1FF;
    String triplet(int offset) {
      final r = bits & (1 << (offset + 2)) != 0;
      final w = bits & (1 << (offset + 1)) != 0;
      final x = bits & (1 << offset) != 0;
      return '${r ? 'r' : '-'}${w ? 'w' : '-'}${x ? 'x' : '-'}';
    }

    return '${isDirectory ? 'd' : '-'}${triplet(6)}${triplet(3)}${triplet(0)}';
  }

  /// Parses `rwxr-xr-x`, `drwxr-xr-x` or octal `0755` into a mode int.
  static int? parsePermissions(String input, {bool? isDirectory}) {
    var s = input.trim();
    if (s.isEmpty) return null;
    final octal = RegExp(r'^0?[0-7]{3,4}$');
    if (octal.hasMatch(s)) return int.parse(s, radix: 8);
    if (s.length == 10 && (s[0] == 'd' || s[0] == '-' || s[0] == 'l')) {
      s = s.substring(1);
    }
    if (s.length != 9) return null;
    if (!RegExp(r'^[r-][w-][x-][r-][w-][x-][r-][w-][x-]$').hasMatch(s)) return null;
    var mode = 0;
    const weights = [0x100, 0x80, 0x40, 0x20, 0x10, 0x8, 0x4, 0x2, 0x1];
    for (var i = 0; i < 9; i++) {
      if (s[i] != '-') mode |= weights[i];
    }
    return mode;
  }

  static Future<TransferReport> setPermissions(List<String> paths, String modeText) async {
    final report = TransferReport();
    final mode = parsePermissions(modeText);
    if (mode == null) {
      report.errors.add('Invalid permission string. Use 0755 or rwxr-xr-x.');
      return report;
    }
    if (Platform.isWindows) {
      report.errors.add('POSIX permissions are not supported on Windows.');
      return report;
    }
    final octal = mode.toRadixString(8).padLeft(3, '0');
    for (final path in paths) {
      try {
        if (FileSystemEntity.typeSync(path, followLinks: false) == FileSystemEntityType.notFound) {
          report.errors.add('Not found: ${p.basename(path)}');
          continue;
        }
        final res = await Process.run('chmod', [octal, path]);
        if (res.exitCode == 0) {
          report.results.add(path);
        } else {
          report.errors.add('${p.basename(path)}: ${res.stderr.toString().trim()}');
        }
      } catch (e) {
        report.errors.add('${p.basename(path)}: ${_friendlyError(e)}');
      }
    }
    return report;
  }

  // -------------------------------------------------------------------------
  // Properties

  static Future<FileProperties> properties(String path, {bool computeSize = true}) async {
    final stat = await FileStat.stat(path);
    if (stat.type == FileSystemEntityType.notFound) throw FileServiceException('Item not found: $path');
    if (stat.type == FileSystemEntityType.link) {
      final target = await Link(path).target();
      return FileProperties(
        path: path,
        name: p.basename(path),
        isDirectory: false,
        size: stat.size,
        modified: stat.modified,
        mode: stat.mode,
        readable: true,
        writable: true,
        executable: false,
        symlinkTarget: target,
      );
    }
    final isDir = stat.type == FileSystemEntityType.directory;
    var files = 0;
    var folders = 0;
    var bytes = isDir ? 0 : stat.size;
    if (isDir && computeSize) {
      final count = await _countTree(Directory(path));
      files = count.$1;
      folders = count.$3;
      bytes = count.$2;
    }
    final mode = stat.mode;
    return FileProperties(
      path: path,
      name: p.basename(path),
      isDirectory: isDir,
      size: bytes,
      modified: stat.modified,
      mode: mode,
      readable: mode & 0x100 != 0,
      writable: mode & 0x80 != 0,
      executable: mode & 0x40 != 0,
      fileCount: files,
      folderCount: folders,
    );
  }

  // -------------------------------------------------------------------------
  // Search

  static bool _matchesName(String name, String query, bool caseSensitive) {
    final n = caseSensitive ? name : name.toLowerCase();
    final q = caseSensitive ? query : query.toLowerCase();
    if (!q.contains('*') && !q.contains('?')) return n.contains(q);
    final pattern = RegExp(
      '^${q.split('').map((c) {
        if (c == '*') return '.*';
        if (c == '?') return '.';
        return RegExp.escape(c);
      }).join()}\$',
      caseSensitive: caseSensitive,
    );
    return pattern.hasMatch(n);
  }

  /// Recursively searches [root] for names matching [query] (substring or
  /// glob using `*` / `?`). Errors in unreadable folders are skipped.
  static Future<List<FileItem>> search(
    String root,
    String query, {
    bool caseSensitive = false,
    bool includeHidden = false,
    int maxResults = 500,
    bool Function()? isCancelled,
  }) async {
    final q = query.trim();
    if (q.isEmpty) return const [];
    final out = <FileItem>[];
    final pending = <Directory>[Directory(root)];
    while (pending.isNotEmpty && out.length < maxResults) {
      if (isCancelled?.call() ?? false) break;
      final dir = pending.removeLast();
      List<FileSystemEntity> children;
      try {
        children = await dir.list(followLinks: false).toList();
      } catch (_) {
        continue;
      }
      for (final entity in children) {
        if (out.length >= maxResults) break;
        final name = p.basename(entity.path);
        if (!includeHidden && name.startsWith('.')) continue;
        try {
          final stat = await entity.stat();
          final isDir = stat.type == FileSystemEntityType.directory;
          if (_matchesName(name, q, caseSensitive)) {
            out.add(FileItem(
              path: entity.path,
              name: name,
              isDirectory: isDir,
              isSymlink: stat.type == FileSystemEntityType.link,
              size: isDir ? 0 : stat.size,
              modified: stat.modified,
              mode: stat.mode,
            ));
          }
          if (isDir) pending.add(Directory(entity.path));
        } catch (_) {}
      }
    }
    out.sort((a, b) => a.path.toLowerCase().compareTo(b.path.toLowerCase()));
    return out;
  }

  // -------------------------------------------------------------------------
  // Reading / hashing / archives

  static Future<Uint8List> readFile(String path, {int? maxBytes}) async {
    final file = File(path);
    if (!await file.exists()) throw FileServiceException('File not found: $path');
    final len = await file.length();
    if (maxBytes != null && len > maxBytes) {
      throw FileServiceException('File is too large to open ($len bytes, limit $maxBytes).');
    }
    return file.readAsBytes();
  }

  /// Packs [sources] into a ZIP and writes it to [outputZipPath]. If
  /// [includeBaseDir] is true, each selected folder's name is kept as the
  /// top-level path inside the archive.
  static Future<Uint8List> zipPaths(
    List<String> sources, {
    bool includeBaseDir = true,
    void Function(String path, int size)? onFile,
  }) async {
    final inputs = <ArchiveInput>[];
    Future<void> visit(String fsPath, String archivePath) async {
      final type = FileSystemEntity.typeSync(fsPath, followLinks: false);
      if (type == FileSystemEntityType.directory) {
        if (archivePath.isNotEmpty) inputs.add(ArchiveInput('$archivePath/', Uint8List(0), compression: ZipCompression.store));
        final children = await Directory(fsPath).list(followLinks: false).toList();
        children.sort((a, b) => a.path.compareTo(b.path));
        for (final child in children) {
          final n = p.basename(child.path);
          if (n == '.') continue;
          await visit(child.path, archivePath.isEmpty ? n : '$archivePath/$n');
        }
      } else if (type == FileSystemEntityType.link) {
        // Skip symlinks to avoid leaking unrelated content or dangling entries.
      } else if (type == FileSystemEntityType.file) {
        final data = await File(fsPath).readAsBytes();
        onFile?.call(fsPath, data.length);
        final name = archivePath.isEmpty ? p.basename(fsPath) : archivePath;
        inputs.add(ArchiveInput(name, data, compression: ZipCompression.auto));
      }
    }

    for (final source in sources) {
      final base = p.basename(source);
      await visit(source, includeBaseDir ? base : '');
    }
    return ArchiveService.createZip(inputs);
  }

  static Future<List<String>> writeZip(String outputPath, List<String> sources, {bool includeBaseDir = true}) async {
    final bytes = await zipPaths(sources, includeBaseDir: includeBaseDir);
    await File(outputPath).writeAsBytes(bytes, flush: true);
    return [outputPath];
  }

  static String _friendlyError(Object e) {
    if (e is FileSystemException) {
      final msg = e.osError?.message ?? e.message;
      return msg.isEmpty ? e.toString() : msg;
    }
    if (e is FileServiceException) return e.message;
    return e.toString();
  }
}
