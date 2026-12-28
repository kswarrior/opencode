import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:path/path.dart' as p;

import '../apk/apk_project.dart';
import '../zip/zip_archive.dart';

enum ContainerFormat { apk, apks, xapk, apkm, aab, zip, unknown }

extension ContainerFormatLabel on ContainerFormat {
  String get label => switch (this) {
        ContainerFormat.apk => 'APK',
        ContainerFormat.apks => 'APKS',
        ContainerFormat.xapk => 'XAPK',
        ContainerFormat.apkm => 'APKM',
        ContainerFormat.aab => 'AAB',
        ContainerFormat.zip => 'ZIP',
        ContainerFormat.unknown => 'Unknown',
      };

  String get extension => switch (this) {
        ContainerFormat.apk => 'apk',
        ContainerFormat.apks => 'apks',
        ContainerFormat.xapk => 'xapk',
        ContainerFormat.apkm => 'apkm',
        ContainerFormat.aab => 'aab',
        ContainerFormat.zip => 'zip',
        ContainerFormat.unknown => 'bin',
      };
}

class ContainerException implements Exception {
  ContainerException(this.message);
  final String message;
  @override
  String toString() => message;
}

class ContainerFile {
  ContainerFile({required this.path, required this.size, required this.compressedSize, required this.isApk});
  final String path;
  final int size;
  final int compressedSize;
  final bool isApk;
}

class ContainedApk {
  ContainedApk({required this.path, required this.size, required this.info, this.error});
  final String path;
  final int size;
  final ApkInfo? info;
  final String? error;

  String get packageName => info?.packageName ?? '';
  String get splitName => info?.splitName ?? '';
  bool get isSplit => splitName.isNotEmpty;
  String get label => info?.displayLabel ?? p.basename(path);
}

class ContainerModule {
  ContainerModule({required this.name, required this.fileCount, required this.totalSize, this.packageHint});
  final String name;
  final int fileCount;
  final int totalSize;
  final String? packageHint;
}

class ContainerInfo {
  ContainerInfo({
    required this.format,
    required this.fileName,
    required this.archiveSize,
    required this.entries,
    required this.apks,
    required this.modules,
    this.packageName,
    this.versionName,
    this.versionCode,
    this.minSdk,
    this.targetSdk,
    this.appName,
    this.warnings = const [],
  });

  final ContainerFormat format;
  final String fileName;
  final int archiveSize;
  final List<ContainerFile> entries;
  final List<ContainedApk> apks;
  final List<ContainerModule> modules;
  final String? packageName;
  final String? versionName;
  final String? versionCode;
  final String? minSdk;
  final String? targetSdk;
  final String? appName;
  final List<String> warnings;

  String get displayName => (appName != null && appName!.isNotEmpty) ? appName! : (packageName ?? fileName);
  int get apkCount => apks.length;
  bool get canMergeToSingleApk => apks.length == 1;
  bool get isBundleOnly => format == ContainerFormat.aab;
}

/// Detection, inspection, extraction and lossless repackaging of Android
/// application containers (APK, APKS, XAPK, APKM, AAB).
class ContainerService {
  static ContainerFormat detectFormat(Uint8List bytes, {String? fileName}) {
    final ext = (fileName ?? '').toLowerCase();
    ZipArchive? archive;
    try {
      archive = ZipArchive.read(bytes);
    } catch (_) {
      // Still classify by extension for clearer error reporting.
      if (ext.endsWith('.apk')) return ContainerFormat.apk;
      if (ext.endsWith('.apks')) return ContainerFormat.apks;
      if (ext.endsWith('.xapk')) return ContainerFormat.xapk;
      if (ext.endsWith('.apkm')) return ContainerFormat.apkm;
      if (ext.endsWith('.aab')) return ContainerFormat.aab;
      return ContainerFormat.unknown;
    }
    final names = archive.entries.map((e) => e.name).toSet();
    final lower = names.map((e) => e.toLowerCase()).toSet();
    if (lower.contains('bundleconfig.pb') || (lower.any((n) => n.endsWith('/manifest/androidmanifest.xml')) && lower.any((n) => n.endsWith('/resources.pb')))) {
      return ContainerFormat.aab;
    }
    if (lower.contains('toc.pb')) return ContainerFormat.apks;
    if (lower.contains('info.json') && lower.any((n) => n.endsWith('.apk'))) return ContainerFormat.apkm;
    // XAPK manifest.json plus APKs.
    if (lower.contains('manifest.json') && lower.any((n) => n.endsWith('.apk'))) {
      try {
        final text = archive.readText('manifest.json') ?? '';
        if (text.contains('xapk') || text.contains('split_apks') || text.contains('package_name')) return ContainerFormat.xapk;
      } catch (_) {}
    }
    if (names.contains('AndroidManifest.xml') && lower.any((n) => n.endsWith('.dex'))) return ContainerFormat.apk;
    if (ext.endsWith('.apks')) return ContainerFormat.apks;
    if (ext.endsWith('.xapk')) return ContainerFormat.xapk;
    if (ext.endsWith('.apkm')) return ContainerFormat.apkm;
    if (ext.endsWith('.apk')) return ContainerFormat.apk;
    return ContainerFormat.zip;
  }

  static ContainerFormat formatFromExtension(String path) {
    final e = p.extension(path).toLowerCase();
    switch (e) {
      case '.apk':
        return ContainerFormat.apk;
      case '.apks':
        return ContainerFormat.apks;
      case '.xapk':
        return ContainerFormat.xapk;
      case '.apkm':
        return ContainerFormat.apkm;
      case '.aab':
        return ContainerFormat.aab;
    }
    return ContainerFormat.zip;
  }

  static ContainerInfo inspect(Uint8List bytes, {String fileName = 'archive'}) {
    final format = detectFormat(bytes, fileName: fileName);
    final ZipArchive archive;
    try {
      archive = ZipArchive.read(bytes);
    } catch (e) {
      throw ContainerException('Not a readable Android container: $e');
    }
    final files = <ContainerFile>[];
    final apks = <ContainedApk>[];
    final warnings = <String>[];
    final modules = <String, ContainerModule>{};
    String? packageName;
    String? versionName;
    String? versionCode;
    String? minSdk;
    String? targetSdk;
    String? appName;

    for (final e in archive.entries) {
      if (e.isDirectory) continue;
      files.add(ContainerFile(path: e.name, size: e.uncompressedSize, compressedSize: e.compressedSize, isApk: e.name.toLowerCase().endsWith('.apk')));
      if (format == ContainerFormat.aab) {
        final seg = e.name.split('/');
        if (seg.length > 1 && seg.first != 'META-INF') {
          final mod = seg.first;
          final previous = modules[mod];
          modules[mod] = ContainerModule(name: mod, fileCount: (previous?.fileCount ?? 0) + 1, totalSize: (previous?.totalSize ?? 0) + e.uncompressedSize, packageHint: previous?.packageHint);
        }
      }
    }

    if (format == ContainerFormat.aab) {
      // AAB manifests/configuration are protobuf; extract package hint conservatively.
      final hint = _findPackageHintInProtobuf(archive, 'base/manifest/AndroidManifest.xml');
      final moduleList = modules.values.toList();
      if (hint != null) {
        packageName = hint;
        for (var i = 0; i < moduleList.length; i++) {
          moduleList[i] = ContainerModule(name: moduleList[i].name, fileCount: moduleList[i].fileCount, totalSize: moduleList[i].totalSize, packageHint: hint);
        }
      } else {
        warnings.add('AAB manifests are protobuf-encoded; package name could not be determined without bundletool.');
      }
      warnings.add('AAB is an upload format. Converting an AAB to installable APKs requires generating split APKs with Android bundletool; KS Files can inspect and extract its modules and files, but does not compile AAB to APKs.');
      return ContainerInfo(
        format: format,
        fileName: fileName,
        archiveSize: bytes.length,
        entries: files,
        apks: const [],
        modules: moduleList,
        packageName: packageName,
        warnings: warnings,
      );
    }

    // Read container metadata.
    String? metaText(String name) {
      for (final e in archive.entries) {
        if (e.name == name) {
          try {
            return archive.readText(e.name);
          } catch (_) {
            return null;
          }
        }
      }
      return null;
    }

    if (format == ContainerFormat.xapk) {
      final text = metaText('manifest.json');
      if (text != null) {
        try {
          final map = jsonDecode(text) as Map<String, dynamic>;
          packageName = _str(map['package_name']);
          versionName = _str(map['version_name']);
          versionCode = _str(map['version_code']);
          minSdk = _str(map['min_sdk_version']);
          targetSdk = _str(map['target_sdk_version']);
          appName = _str(map['app_name']) ?? _str(map['name']);
        } catch (e) {
          warnings.add('manifest.json is not valid JSON: $e');
        }
      }
    } else if (format == ContainerFormat.apkm) {
      final text = metaText('info.json');
      if (text != null) {
        try {
          final map = jsonDecode(text) as Map<String, dynamic>;
          packageName = _str(map['pname']) ?? _str(map['package_name']);
          versionName = _str(map['versionname']) ?? _str(map['version_name']);
          versionCode = _str(map['versioncode']) ?? _str(map['version_code']);
          appName = _str(map['name']) ?? _str(map['app_name']);
        } catch (e) {
          warnings.add('info.json is not valid JSON: $e');
        }
      }
      final saiText = metaText('meta.sai_v2.json');
      if (saiText != null) {
        try {
          final map = jsonDecode(saiText) as Map<String, dynamic>;
          packageName ??= _str(map['package_name']);
          versionName ??= _str(map['version_name']);
          versionCode ??= _str(map['version_code']);
        } catch (_) {}
      }
    } else if (format == ContainerFormat.apks) {
      final toc = archive.find('toc.pb');
      if (toc != null) {
        try {
          final tocBytes = archive.readEntry(toc);
          packageName = _readBuildApksPackageName(tocBytes);
        } catch (e) {
          warnings.add('Could not parse toc.pb metadata: $e');
        }
      }
    }

    // Inspect embedded APKs.
    for (final e in archive.entries) {
      if (e.isDirectory || !e.name.toLowerCase().endsWith('.apk')) continue;
      try {
        final data = archive.readEntry(e, verifyCrc: true);
        final info = ApkInspector.inspect(data);
        apks.add(ContainedApk(path: e.name, size: data.length, info: info));
        if (packageName == null && info.packageName.isNotEmpty) {
          packageName = info.packageName;
          versionName ??= info.versionName;
          versionCode ??= info.versionCode?.toString();
          minSdk ??= info.minSdk?.toString();
          targetSdk ??= info.targetSdk?.toString();
          appName ??= info.applicationLabel;
        }
      } catch (err) {
        apks.add(ContainedApk(path: e.name, size: e.uncompressedSize, info: null, error: err.toString()));
        warnings.add('Could not inspect ${e.name}: $err');
      }
    }
    if (apks.isEmpty) {
      if (format != ContainerFormat.zip) warnings.add('No APK files found inside this ${format.label} container.');
    }
    // Base APK first, then splits sorted by name.
    apks.sort((a, b) {
      final ab = a.info?.splitName == null || a.info?.splitName!.isEmpty == true;
      final bb = b.info?.splitName == null || b.info?.splitName!.isEmpty == true;
      if (ab != bb) return ab ? -1 : 1;
      return a.path.compareTo(b.path);
    });
    if (format == ContainerFormat.apk && apks.length == 1) {
      final info = apks.first.info;
      if (info != null) {
        packageName ??= info.packageName;
        versionName ??= info.versionName;
        versionCode ??= info.versionCode?.toString();
        minSdk ??= info.minSdk?.toString();
        targetSdk ??= info.targetSdk?.toString();
        appName ??= info.applicationLabel;
      }
    }
    return ContainerInfo(
      format: format,
      fileName: fileName,
      archiveSize: bytes.length,
      entries: files,
      apks: apks,
      modules: modules.values.toList(),
      packageName: packageName,
      versionName: versionName,
      versionCode: versionCode,
      minSdk: minSdk,
      targetSdk: targetSdk,
      appName: appName,
      warnings: warnings,
    );
  }

  static String? _str(Object? v) {
    if (v == null) return null;
    if (v is String) return v.isEmpty ? null : v;
    if (v is num || v is bool) return v.toString();
    return null;
  }

  /// Extracts every file of a container beneath [outputDir], rejecting unsafe paths.
  static Future<List<String>> extractAll(Uint8List bytes, Directory outputDir) async {
    final archive = ZipArchive.read(bytes);
    final root = outputDir.absolute.path;
    final written = <String>[];
    await outputDir.create(recursive: true);
    for (final e in archive.entries) {
      final target = _safeTarget(root, e.name);
      if (e.isDirectory) {
        await Directory(target).create(recursive: true);
        continue;
      }
      await File(target).parent.create(recursive: true);
      final data = archive.readEntry(e, verifyCrc: true);
      await File(target).writeAsBytes(data, flush: true);
      written.add(e.name);
    }
    return written;
  }

  /// Extracts only embedded APK files, returning their output paths.
  static Future<List<String>> extractApks(Uint8List bytes, Directory outputDir, {String? fileName}) async {
    final format = detectFormat(bytes, fileName: fileName);
    if (format == ContainerFormat.aab) {
      throw ContainerException('AAB files do not contain APKs. Extract modules/files or build APKs with Android bundletool.');
    }
    final archive = ZipArchive.read(bytes);
    final root = outputDir.absolute.path;
    final written = <String>[];
    await outputDir.create(recursive: true);
    for (final e in archive.entries) {
      if (e.isDirectory || !e.name.toLowerCase().endsWith('.apk')) continue;
      final target = _safeTarget(root, e.name);
      await File(target).parent.create(recursive: true);
      await File(target).writeAsBytes(archive.readEntry(e, verifyCrc: true), flush: true);
      written.add(target);
    }
    if (written.isEmpty) throw ContainerException('No APK files found in ${fileName ?? format.label}');
    return written;
  }

  static String _safeTarget(String root, String entryName) {
    final normalized = entryName.replaceAll('\\', '/');
    if (normalized.startsWith('/') || normalized.split('/').contains('..') || RegExp(r'^[A-Za-z]:').hasMatch(normalized)) {
      throw ContainerException('Unsafe path in archive: $entryName');
    }
    final target = p.normalize(p.join(root, normalized));
    if (!p.isWithin(root, target) && target != root) {
      throw ContainerException('Archive entry escapes output directory: $entryName');
    }
    return target;
  }

  /// Converts or repackages a container into [target] format.
  ///
  /// - XAPK/APKS/APKM inputs are repacked losslessly (APK bytes are not modified).
  /// - Single APK inputs can be wrapped as XAPK/APKS/APKM.
  /// - A single-APK container can be exported as a raw `.apk`.
  /// - Merging multiple splits into one APK is intentionally rejected.
  /// - AAB inputs are rejected for APK-producing targets (use bundletool).
  static Uint8List convert(
    Uint8List bytes, {
    required ContainerFormat target,
    String? fileName,
    Map<String, String>? overrides,
  }) {
    final sourceFormat = detectFormat(bytes, fileName: fileName);
    if (sourceFormat == ContainerFormat.aab) {
      throw ContainerException('AAB cannot be converted directly to ${target.label}: Android App Bundles must be compiled into split APKs by bundletool (outside this app). You can still inspect and extract the AAB.');
    }
    if (target == ContainerFormat.aab) {
      throw ContainerException('Creating an AAB requires Android App Bundle compilation (protobuf manifests, resource tables and signing). KS Files does not fabricate AABs.');
    }
    if (sourceFormat == ContainerFormat.unknown) throw ContainerException('Unrecognized input container.');
    final rawIsApk = sourceFormat == ContainerFormat.apk;
    ZipArchive? archive;
    List<ZipEntry> apkEntries = const [];
    final extras = <ZipWriteEntry>[];
    final rawApkList = <(String, Uint8List)>[];
    if (rawIsApk) {
      rawApkList.add((fileName != null && fileName.toLowerCase().endsWith('.apk') ? p.basename(fileName) : 'base.apk', bytes));
    } else {
      archive = ZipArchive.read(bytes);
      apkEntries = archive.entries.where((e) => !e.isDirectory && e.name.toLowerCase().endsWith('.apk')).toList();
      if (apkEntries.isEmpty) throw ContainerException('Input contains no APK files to repackage.');
      // Collect extra files worth preserving (OBBs, icons) but drop old metadata.
      for (final e in archive.entries) {
        if (e.isDirectory) continue;
        final lower = e.name.toLowerCase();
        if (lower.endsWith('.apk') || lower.endsWith('.apks') || lower == 'manifest.json' || lower == 'info.json' || lower == 'toc.pb' || lower.startsWith('meta.sai')) continue;
        extras.add(ZipWriteEntry(name: e.name, data: archive.readEntry(e, verifyCrc: true), compression: ZipCompression.store));
      }
    }

    if (target == ContainerFormat.apk) {
      if (rawIsApk) return Uint8List.fromList(bytes);
      if (apkEntries.length != 1) {
        throw ContainerException('Cannot merge ${apkEntries.length} split APKs into one APK. Merging split APKs requires resource-table and manifest merging; install/extract the splits or repackage them as XAPK, APKS or APKM.');
      }
      return archive!.readEntry(apkEntries.first, verifyCrc: true);
    }
    if (target == ContainerFormat.zip) {
      final out = <ZipWriteEntry>[
        if (rawIsApk) ZipWriteEntry(name: rawApkList.first.$1, data: rawApkList.first.$2, compression: ZipCompression.store),
        if (!rawIsApk) for (final e in apkEntries) ZipWriteEntry(name: e.name, data: archive!.readEntry(e, verifyCrc: true), compression: ZipCompression.store),
        ...extras,
      ];
      return ZipWriter.build(out, defaultAlignment: 4);
    }
    if (target == ContainerFormat.unknown) {
      throw ContainerException('Unsupported target format ${target.label}');
    }

    // Inspect APKs for metadata (needed for manifests/toc.pb).
    final apkData = <(String, Uint8List, ApkInfo?)>[];
    if (rawIsApk) {
      final data = bytes;
      ApkInfo? info;
      try {
        info = ApkInspector.inspect(data);
      } catch (_) {}
      apkData.add((rawApkList.first.$1, data, info));
    } else {
      for (final e in apkEntries) {
        final data = archive!.readEntry(e, verifyCrc: true);
        ApkInfo? info;
        try {
          info = ApkInspector.inspect(data);
        } catch (_) {}
        apkData.add((p.basename(e.name), data, info));
      }
    }
    // Base first.
    apkData.sort((a, b) {
      final ab = (a.$3?.splitName ?? '').isEmpty;
      final bb = (b.$3?.splitName ?? '').isEmpty;
      if (ab != bb) return ab ? -1 : 1;
      return a.$1.compareTo(b.$1);
    });
    final baseInfo = apkData.map((e) => e.$3).firstWhere((i) => i != null && (i.splitName == null || i.splitName!.isEmpty), orElse: () => apkData.first.$3);
    final packageName = overrides?['packageName'] ?? baseInfo?.packageName ?? 'unknown.package';
    final versionName = overrides?['versionName'] ?? baseInfo?.versionName ?? '1.0';
    final versionCode = overrides?['versionCode'] ?? baseInfo?.versionCode?.toString() ?? '1';
    final appName = overrides?['appName'] ?? baseInfo?.displayLabel ?? packageName;
    final minSdk = baseInfo?.minSdk?.toString();
    final targetSdk = baseInfo?.targetSdk?.toString();
    final permissions = baseInfo?.permissions ?? const <String>[];

    List<Map<String, String>> splitList() => [
          for (final (name, _, info) in apkData)
            {'file': name, 'id': (info?.splitName == null || info!.splitName!.isEmpty) ? 'base' : info.splitName!},
        ];

    switch (target) {
      case ContainerFormat.xapk:
        final manifest = <String, dynamic>{
          'xapk_version': 2,
          'package_name': packageName,
          'name': appName,
          'version_code': versionCode,
          'version_name': versionName,
          if (minSdk != null) 'min_sdk_version': minSdk,
          if (targetSdk != null) 'target_sdk_version': targetSdk,
          'permissions': permissions,
          'split_apks': splitList(),
          'total_size': apkData.fold<int>(0, (a, e) => a + e.$2.length),
        };
        final entries = <ZipWriteEntry>[
          ZipWriteEntry.text('manifest.json', const JsonEncoder.withIndent('  ').convert(manifest)),
          for (final (name, data, _) in apkData) ZipWriteEntry(name: name, data: data, compression: ZipCompression.store),
          ...extras,
        ];
        return ZipWriter.build(entries, defaultAlignment: 4);
      case ContainerFormat.apkm:
        final info = <String, dynamic>{
          'apkm_version': '1.0',
          'pname': packageName,
          'versioncode': versionCode,
          'versionname': versionName,
          'name': appName,
          'apks': [
            for (final (name, _, apkInfo) in apkData)
              {
                'name': name,
                'id': (apkInfo?.splitName == null || apkInfo!.splitName!.isEmpty) ? 'base' : apkInfo.splitName!,
              },
          ],
        };
        final entries = <ZipWriteEntry>[
          ZipWriteEntry.text('info.json', const JsonEncoder.withIndent('  ').convert(info)),
          for (final (name, data, _) in apkData) ZipWriteEntry(name: name, data: data, compression: ZipCompression.store),
          ...extras,
        ];
        return ZipWriter.build(entries, defaultAlignment: 4);
      case ContainerFormat.apks:
        final toc = _buildTocPb(packageName, [
          for (final (name, _, info) in apkData)
            (
              path: 'splits/$name',
              splitId: (info?.splitName == null || info!.splitName!.isEmpty) ? 'base' : info.splitName!,
              module: _moduleForSplit(info?.splitName),
              isMaster: _isMasterSplit(info?.splitName),
            ),
        ]);
        final entries = <ZipWriteEntry>[
          ZipWriteEntry(name: 'toc.pb', data: toc, compression: ZipCompression.deflate),
          for (final (name, data, _) in apkData) ZipWriteEntry(name: 'splits/$name', data: data, compression: ZipCompression.store),
          ...extras,
        ];
        return ZipWriter.build(entries, defaultAlignment: 4);
      default:
        throw ContainerException('Unsupported target format ${target.label}');
    }
  }

  static String _moduleForSplit(String? splitName) {
    if (splitName == null || splitName.isEmpty || splitName.startsWith('config.')) return 'base';
    return splitName.split('.').first;
  }

  static bool _isMasterSplit(String? splitName) => splitName == null || splitName.isEmpty || !splitName.startsWith('config.');

  static String? _findPackageHintInProtobuf(ZipArchive archive, String entryName) {
    final entry = archive.find(entryName);
    if (entry == null) return null;
    try {
      final bytes = archive.readEntry(entry);
      // Look for ASCII "package" key followed nearby by a package-like string.
      const key = [0x70, 0x61, 0x63, 0x6b, 0x61, 0x67, 0x65]; // "package"
      for (var i = 0; i + key.length < bytes.length; i++) {
        var ok = true;
        for (var j = 0; j < key.length; j++) {
          if (bytes[i + j] != key[j]) {
            ok = false;
            break;
          }
        }
        if (!ok) continue;
        // Scan forward for a plausible package name string.
        final window = bytes.sublist(i + key.length, i + key.length + 80 > bytes.length ? bytes.length : i + key.length + 80);
        final match = RegExp(r'[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*){1,}').firstMatch(latin1.decode(window, allowInvalid: true));
        if (match != null) return match.group(0);
      }
    } catch (_) {}
    return null;
  }

  // --- Protobuf helpers ----------------------------------------------------

  static List<int> _varint(int value) {
    var v = value;
    final out = <int>[];
    while (v >= 0x80) {
      out.add((v & 0x7F) | 0x80);
      v >>= 7;
    }
    out.add(v);
    return out;
  }

  static List<int> _pbTag(int field, int wire) => _varint((field << 3) | wire);
  static List<int> _pbString(int field, String value) {
    final b = utf8.encode(value);
    return [..._pbTag(field, 2), ..._varint(b.length), ...b];
  }

  static List<int> _pbMessage(int field, List<int> message) => [..._pbTag(field, 2), ..._varint(message.length), ...message];
  static List<int> _pbBool(int field, bool value) => [..._pbTag(field, 0), value ? 1 : 0];
  static List<int> _pbVarintField(int field, int value) => [..._pbTag(field, 0), ..._varint(value)];

  /// Builds a minimal BundleTool `BuildApksResult` (commands.proto) toc.pb.
  static Uint8List _buildTocPb(String packageName, List<({String path, String splitId, String module, bool isMaster})> apks) {
    final byModule = <String, List<({String path, String splitId, String module, bool isMaster})>>{};
    for (final a in apks) {
      byModule.putIfAbsent(a.module, () => []).add(a);
    }
    final variant = <int>[];
    // Variant.apk_set = 2; Variant.variant_number = 3 (0 omitted)
    final moduleOrder = byModule.keys.toList()..sort((a, b) => a == 'base' ? -1 : (b == 'base' ? 1 : a.compareTo(b)));
    for (final module in moduleOrder) {
      final moduleMeta = <int>[
        ..._pbString(1, module), // name
        ..._pbVarintField(6, 1), // delivery_type = INSTALL_TIME
        ..._pbVarintField(7, 1), // module_type = FEATURE_MODULE (base uses same enum)
      ];
      final apkSet = <int>[..._pbMessage(1, moduleMeta)];
      for (final a in byModule[module]!) {
        final splitMeta = <int>[
          ..._pbString(1, a.splitId),
          ..._pbBool(2, a.isMaster),
        ];
        final desc = <int>[
          ..._pbMessage(3, splitMeta), // split_apk_metadata
          ..._pbString(2, a.path),
        ];
        apkSet.addAll(_pbMessage(2, desc));
      }
      variant.addAll(_pbMessage(2, apkSet));
    }
    final result = <int>[
      ..._pbMessage(1, variant),
      ..._pbMessage(2, [..._pbString(2, '1.18.1-ks-files')]),
      ..._pbString(4, packageName),
    ];
    return Uint8List.fromList(result);
  }

  /// Reads the package_name (field 4) from a BuildApksResult toc.pb.
  static String? _readBuildApksPackageName(Uint8List bytes) {
    var pos = 0;
    int readVarint() {
      var result = 0;
      var shift = 0;
      while (pos < bytes.length) {
        final b = bytes[pos++];
        result |= (b & 0x7F) << shift;
        if (b & 0x80 == 0) break;
        shift += 7;
      }
      return result;
    }

    while (pos < bytes.length) {
      final tag = readVarint();
      final field = tag >> 3;
      final wire = tag & 7;
      if (wire == 0) {
        readVarint();
      } else if (wire == 2) {
        final len = readVarint();
        if (field == 4) {
          return utf8.decode(bytes.sublist(pos, (pos + len).clamp(0, bytes.length)), allowMalformed: true);
        }
        pos += len;
      } else if (wire == 5) {
        pos += 4;
      } else if (wire == 1) {
        pos += 8;
      } else {
        break;
      }
    }
    return null;
  }
}
