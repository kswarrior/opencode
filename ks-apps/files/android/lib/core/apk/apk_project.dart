import 'dart:convert';
import 'dart:typed_data';

import '../zip/zip_archive.dart';
import '../dex/dex_file.dart';
import 'apk_signer.dart';
import 'arsc.dart';
import 'axml.dart';
import 'signing_keys.dart';

class ApkProjectException implements Exception {
  ApkProjectException(this.message);
  final String message;
  @override
  String toString() => message;
}

/// One editable entry of an APK workspace.
class ApkProjectEntry {
  ApkProjectEntry({
    required this.name,
    required this.data,
    required this.isDirectory,
    this.originalStored = false,
    this.originalModTime,
    this.originalModDate,
    this.originalUnixMode,
    this.dirty = false,
  });

  final String name;
  Uint8List data;
  bool dirty;
  final bool isDirectory;
  final bool originalStored;
  final int? originalModTime;
  final int? originalModDate;
  final int? originalUnixMode;

  int get size => data.length;
}

/// A safe, in-memory workspace for inspecting and editing an APK.
///
/// The source file is never modified. Edits happen on copies of entry bytes;
/// [buildUnsignedApk] produces a fresh, aligned ZIP and [exportSignedApk]
/// signs it with the selected keystore identity.
class ApkProject {
  ApkProject._(this.name, this.sourcePath, this._entries);

  final String name;
  final String? sourcePath;
  final List<ApkProjectEntry> _entries;

  List<ApkProjectEntry> get entries => List.unmodifiable(_entries);
  bool get isDirty => _entries.any((e) => e.dirty);

  static ApkProject openBytes(Uint8List bytes, {String name = 'opened.apk', String? sourcePath}) {
    final ZipArchive archive;
    try {
      archive = ZipArchive.read(bytes);
    } catch (e) {
      throw ApkProjectException('Not a valid APK/ZIP archive: $e');
    }
    final entries = <ApkProjectEntry>[];
    for (final e in archive.entries) {
      if (e.isEncrypted) throw ApkProjectException('Encrypted ZIP entries are not supported: ${e.name}');
      Uint8List data;
      try {
        data = e.isDirectory ? Uint8List(0) : archive.readEntry(e, verifyCrc: true);
      } catch (err) {
        throw ApkProjectException('Corrupt entry ${e.name}: $err');
      }
      entries.add(ApkProjectEntry(
        name: e.name,
        data: data,
        isDirectory: e.isDirectory,
        originalStored: e.isStored,
        originalModTime: e.modTime,
        originalModDate: e.modDate,
        originalUnixMode: e.unixMode,
      ));
    }
    return ApkProject._(name, sourcePath, entries);
  }

  ApkProjectEntry? findEntry(String name) {
    for (final e in _entries) {
      if (e.name == name) return e;
    }
    return null;
  }

  Uint8List? entryBytes(String name) => findEntry(name)?.data;

  void setEntry(String name, Uint8List data) {
    if (name.endsWith('/')) throw ApkProjectException('Cannot write data to directory entry $name');
    final normalized = name.replaceAll('\\', '/');
    if (normalized.startsWith('/') || normalized.split('/').contains('..')) {
      throw ApkProjectException('Unsafe entry name: $name');
    }
    final existing = findEntry(normalized);
    if (existing != null) {
      existing.data = data;
      existing.dirty = true;
      return;
    }
    _entries.add(ApkProjectEntry(name: normalized, data: data, isDirectory: false, dirty: true));
  }

  bool removeEntry(String name) {
    final before = _entries.length;
    _entries.removeWhere((e) => e.name == name || e.name.startsWith('$name/'));
    final removed = _entries.length != before;
    return removed;
  }

  void addEntry(String name, Uint8List data, {bool markDirty = true}) {
    final normalized = name.replaceAll('\\', '/');
    if (normalized.isEmpty || normalized.endsWith('/')) throw ApkProjectException('Invalid file name');
    if (normalized.startsWith('/') || normalized.split('/').contains('..')) {
      throw ApkProjectException('Unsafe entry name: $name');
    }
    _entries.removeWhere((e) => e.name == normalized);
    _entries.add(ApkProjectEntry(name: normalized, data: data, isDirectory: false, dirty: markDirty));
  }

  bool renameEntry(String oldName, String newName) {
    final e = findEntry(oldName);
    if (e == null) return false;
    final normalized = newName.replaceAll('\\', '/');
    if (normalized.isEmpty || normalized.startsWith('/') || normalized.split('/').contains('..')) {
      throw ApkProjectException('Unsafe entry name: $newName');
    }
    if (findEntry(normalized) != null) throw ApkProjectException('Entry already exists: $normalized');
    final replacement = ApkProjectEntry(
      name: normalized,
      data: e.data,
      isDirectory: e.isDirectory,
      originalStored: e.originalStored,
      originalModTime: e.originalModTime,
      originalModDate: e.originalModDate,
      originalUnixMode: e.originalUnixMode,
    )..dirty = true;
    _entries[_entries.indexOf(e)] = replacement;
    return true;
  }

  // --- Cached parsed views -------------------------------------------------

  ArscTable? _arscCache;
  bool _arscAttempted = false;
  final Map<String, DexFile> _dexCache = {};
  final Map<String, Object> _parseErrors = {};

  Object? parseErrorFor(String entryName) => _parseErrors[entryName];

  ArscTable? get resources {
    if (_arscAttempted) return _arscCache;
    _arscAttempted = true;
    final bytes = entryBytes('resources.arsc');
    if (bytes == null) return null;
    try {
      _arscCache = ArscTable.parse(bytes);
    } catch (e) {
      _parseErrors['resources.arsc'] = e.toString();
      _arscCache = null;
    }
    return _arscCache;
  }

  void _invalidateResources() {
    _arscCache = null;
    _arscAttempted = false;
    _parseErrors.remove('resources.arsc');
  }

  String? resolveResourceReference(int id) {
    final table = resources;
    if (table == null) return '@0x${id.toRadixString(16).padLeft(8, '0')}';
    return table.nameOfId(id) ?? '@0x${id.toRadixString(16).padLeft(8, '0')}';
  }

  String get manifestXml {
    final bytes = entryBytes('AndroidManifest.xml');
    if (bytes == null) throw ApkProjectException('APK has no AndroidManifest.xml');
    try {
      return AxmlCodec.decodeToXml(bytes, resolveReference: (id) => resolveResourceReference(id) ?? '@0x${id.toRadixString(16).padLeft(8, '0')}');
    } catch (e) {
      throw ApkProjectException('Unable to decode AndroidManifest.xml: $e');
    }
  }

  void setManifestXml(String xmlText) {
    final table = resources;
    final resolver = table != null ? (String ref) => table.resourceNameToId[ref.startsWith('@') ? ref.substring(1) : ref] : null;
    final Uint8List bytes;
    try {
      bytes = AxmlCodec.encodeXml(xmlText, resourceResolver: resolver);
    } catch (e) {
      throw ApkProjectException('Manifest XML error: $e');
    }
    // Sanity check: make sure it decodes again.
    try {
      AxmlCodec.decode(bytes);
    } catch (e) {
      throw ApkProjectException('Encoded manifest failed validation: $e');
    }
    setEntry('AndroidManifest.xml', bytes);
  }

  List<String> get dexNames {
    final names = _entries
        .where((e) => !e.isDirectory && RegExp(r'^classes\d*\.dex$').hasMatch(e.name))
        .map((e) => e.name)
        .toList();
    names.sort((a, b) {
      int numOf(String s) => s == 'classes.dex' ? 1 : int.tryParse(s.substring(7, s.length - 4)) ?? 1 << 30;
      return numOf(a).compareTo(numOf(b));
    });
    return names;
  }

  DexFile? dex(String name) {
    if (_dexCache.containsKey(name)) return _dexCache[name];
    final bytes = entryBytes(name);
    if (bytes == null) return null;
    try {
      final dex = DexFile.parse(bytes);
      _dexCache[name] = dex;
      _parseErrors.remove(name);
      return dex;
    } catch (e) {
      _parseErrors[name] = e.toString();
      return null;
    }
  }

  /// Commits an edited [DexFile] back into the project as new entry bytes.
  void saveDex(String name, DexFile dex) {
    setEntry(name, dex.write());
    _dexCache[name] = dex;
    _parseErrors.remove(name);
  }

  /// Drops the cached parsed DEX and re-parses the committed entry bytes.
  /// Useful to discard unsaved in-memory mutations after a failed edit.
  DexFile? reloadDex(String name) {
    _dexCache.remove(name);
    _parseErrors.remove(name);
    return dex(name);
  }

  /// Edits one string in the global resource string pool (same-index replace).
  void editResourceString(int globalStringIndex, String newValue) {
    final table = resources;
    if (table == null) throw ApkProjectException('APK has no readable resources.arsc');
    if (globalStringIndex < 0 || globalStringIndex >= table.globalStrings.strings.length) {
      throw ApkProjectException('String index out of range');
    }
    final updated = table.replaceGlobalString(globalStringIndex, newValue);
    setEntry('resources.arsc', updated);
    _invalidateResources();
    // Re-parse lazily and surface malformed results immediately.
    final reparsed = resources;
    if (reparsed == null) throw ApkProjectException('Failed to re-parse edited resources.arsc: ${_parseErrors['resources.arsc']}');
  }

  // --- Building / signing --------------------------------------------------

  /// Builds an unsigned, freshly aligned APK ZIP with stale v1 signature
  /// artifacts removed. The original file is untouched.
  Uint8List buildUnsignedApk() {
    final out = <ZipWriteEntry>[];
    for (final e in _entries) {
      if (isJarSignatureMetaEntry(e.name)) continue;
      if (e.isDirectory) {
        out.add(ZipWriteEntry(name: e.name, data: const [], compression: ZipCompression.store));
        continue;
      }
      final lower = e.name.toLowerCase();
      final isSo = lower.endsWith('.so');
      final forceStore = isSo || lower == 'resources.arsc';
      final align = isSo ? 4096 : (lower == 'resources.arsc' ? 4 : 4);
      out.add(ZipWriteEntry(
        name: e.name,
        data: e.data,
        compression: forceStore ? ZipCompression.store : ZipCompression.auto,
        alignment: forceStore || e.originalStored ? align : 1,
        modTime: e.originalModTime,
        modDate: e.originalModDate,
        unixMode: e.originalUnixMode,
      ));
    }
    return ZipWriter.build(out, defaultAlignment: 4);
  }

  /// Signs the current workspace with [keyPair] and returns the APK bytes.
  Uint8List exportSignedApk(KsKeyPair keyPair, {ApkSignOptions options = const ApkSignOptions()}) {
    return signApk(buildUnsignedApk(), keyPair, options: options);
  }
}

// ---------------------------------------------------------------------------
// Inspection

class ApkComponent {
  ApkComponent({required this.kind, required this.name, this.exported = false, this.main = false});
  final String kind; // activity, activity-alias, service, receiver, provider
  final String name;
  final bool exported;
  final bool main;
}

class ApkInfo {
  ApkInfo();
  String packageName = '';
  String? splitName;
  String versionName = '';
  int? versionCode;
  int? minSdk;
  int? targetSdk;
  int? compileSdk;
  String? applicationLabel;
  String? applicationLabelReference;
  bool debuggable = false;
  bool? extractNativeLibs;
  bool? allowBackup;
  String? mainActivity;
  List<String> permissions = [];
  List<ApkComponent> components = [];
  List<String> abis = [];
  List<String> dexNames = [];
  List<String> nativeLibs = [];
  int fileCount = 0;
  int totalUncompressed = 0;
  int archiveSize = 0;
  String? manifestXml;
  String? parseError;
  ArscTable? resources;
  String? resourceError;
  ApkVerifyResult? signature;
  Map<String, String> applicationAttributes = {};
  Map<String, String> manifestAttributes = {};
  List<String> declaredFeatures = [];
  List<String> usesLibraries = [];

  String get displayLabel => (applicationLabel != null && applicationLabel!.isNotEmpty && !applicationLabel!.startsWith('@')) ? applicationLabel! : (packageName.isEmpty ? 'Unknown application' : packageName);
  String get sdkSummary => 'min ${minSdk ?? '?'} · target ${targetSdk ?? '?'}${compileSdk != null ? ' · compile $compileSdk' : ''}';
  String get sizeSummary => '${_fmtBytes(totalUncompressed)} uncompressed · ${_fmtBytes(archiveSize)} archive';
}

String _fmtBytes(int n) {
  if (n < 1024) return '$n B';
  if (n < 1024 * 1024) return '${(n / 1024).toStringAsFixed(1)} KB';
  if (n < 1024 * 1024 * 1024) return '${(n / (1024 * 1024)).toStringAsFixed(1)} MB';
  return '${(n / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
}

class ApkInspector {
  /// Fully inspects raw APK bytes without writing anything to disk.
  static ApkInfo inspect(Uint8List bytes) {
    final info = ApkInfo()..archiveSize = bytes.length;
    ZipArchive archive;
    try {
      archive = ZipArchive.read(bytes);
    } catch (e) {
      info.parseError = 'Not a ZIP/APK archive: $e';
      return info;
    }
    info.fileCount = archive.entries.where((e) => !e.isDirectory).length;
    final abis = <String>{};
    final libs = <String>[];
    final dexNames = <String>[];
    for (final e in archive.entries) {
      if (e.isDirectory) continue;
      info.totalUncompressed += e.uncompressedSize;
      final m = RegExp(r'^lib/([^/]+)/(.+)$').firstMatch(e.name);
      if (m != null) {
        abis.add(m.group(1)!);
        libs.add(e.name);
      }
      if (RegExp(r'^classes\d*\.dex$').hasMatch(e.name)) dexNames.add(e.name);
    }
    dexNames.sort((a, b) {
      int numOf(String s) => s == 'classes.dex' ? 1 : int.tryParse(s.substring(7, s.length - 4)) ?? 1 << 30;
      return numOf(a).compareTo(numOf(b));
    });
    final abiOrder = ['arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86', 'armeabi', 'mips', 'mips64'];
    info.abis = abis.toList()..sort((a, b) {
        final ia = abiOrder.indexOf(a);
        final ib = abiOrder.indexOf(b);
        return (ia < 0 ? 99 : ia).compareTo(ib < 0 ? 99 : ib);
      });
    info.nativeLibs = libs;
    info.dexNames = dexNames;

    // Resource table (best effort; malformed tables must not hide manifest info).
    ArscTable? table;
    final arscEntry = archive.find('resources.arsc');
    if (arscEntry != null) {
      try {
        table = ArscTable.parse(archive.readEntry(arscEntry, verifyCrc: true));
        info.resources = table;
      } catch (e) {
        info.resourceError = e.toString();
      }
    }

    // Manifest.
    final manifestEntry = archive.find('AndroidManifest.xml');
    if (manifestEntry == null) {
      info.parseError = 'Missing AndroidManifest.xml';
    } else {
      try {
        final manifestBytes = archive.readEntry(manifestEntry, verifyCrc: true);
        String resolve(int id) {
          final name = table?.nameOfId(id);
          if (name != null) return name;
          final e = table?.entryById(id);
          if (e != null) return table!.displayEntry(e);
          return '@0x${id.toRadixString(16).padLeft(8, '0')}';
        }

        final xml = AxmlCodec.decodeToXml(manifestBytes, resolveReference: resolve);
        info.manifestXml = xml;
        final doc = AxmlCodec.decode(manifestBytes, resolveReference: resolve);
        final root = doc.document.root;
        info.manifestAttributes = {for (final a in root.attributes) a.name: a.displayValue(resolveReference: resolve)};
        info.packageName = info.manifestAttributes['package'] ?? '';
        info.splitName = info.manifestAttributes['split'];
        info.versionName = info.manifestAttributes['versionName'] ?? '';
        info.versionCode = int.tryParse(info.manifestAttributes['versionCode'] ?? '');
        info.compileSdk = int.tryParse(info.manifestAttributes['compileSdkVersion'] ?? '');
        for (final child in root.children.whereType<AxmlElement>()) {
          switch (child.name) {
            case 'uses-sdk':
              final attrs = {for (final a in child.attributes) a.name: a.displayValue(resolveReference: resolve)};
              info.minSdk = int.tryParse(attrs['minSdkVersion'] ?? '');
              info.targetSdk = int.tryParse(attrs['targetSdkVersion'] ?? '');
            case 'uses-permission':
            case 'uses-permission-sdk-23':
              final n = child.attributeValue('name') ?? child.plainAttribute('name');
              if (n != null) info.permissions.add(n);
            case 'uses-feature':
              final n = child.attributeValue('name') ?? child.plainAttribute('name');
              if (n != null) info.declaredFeatures.add(n);
            case 'uses-library':
              final n = child.attributeValue('name') ?? child.plainAttribute('name');
              if (n != null) info.usesLibraries.add(n);
            case 'application':
              final attrs = {for (final a in child.attributes) a.name: a.displayValue(resolveReference: resolve)};
              info.applicationAttributes = attrs;
              info.debuggable = attrs['debuggable'] == 'true';
              info.extractNativeLibs = attrs['extractNativeLibs'] == null ? null : attrs['extractNativeLibs'] == 'true';
              info.allowBackup = attrs['allowBackup'] == null ? null : attrs['allowBackup'] == 'true';
              AxmlAttribute? labelTyped;
              for (final a in child.attributes) {
                if (a.name == 'label' && (a.namespaceUri == androidNamespace || a.namespaceUri == null)) {
                  labelTyped = a;
                  break;
                }
              }
              if (labelTyped != null) {
                if (labelTyped.valueType == 0x01) {
                  final refName = resolve(labelTyped.valueData);
                  info.applicationLabelReference = refName;
                  info.applicationLabel = attrs['label'];
                  if (info.applicationLabel != null && info.applicationLabel!.startsWith('@')) {
                    final e = table?.entryById(labelTyped.valueData);
                    if (e != null) {
                      final text = table!.displayEntry(e);
                      if (!text.startsWith('@')) info.applicationLabel = text;
                    }
                  }
                } else {
                  info.applicationLabel = labelTyped.rawValue ?? attrs['label'];
                }
              }
              for (final comp in child.children.whereType<AxmlElement>()) {
                if (!const {'activity', 'activity-alias', 'service', 'receiver', 'provider'}.contains(comp.name)) continue;
                final cAttrs = {for (final a in comp.attributes) a.name: a.displayValue(resolveReference: resolve)};
                final cname = cAttrs['name'] ?? cAttrs['targetActivity'];
                if (cname == null) continue;
                var exported = cAttrs['exported'] == 'true';
                var main = false;
                for (final filter in comp.children.whereType<AxmlElement>()) {
                  if (filter.name != 'intent-filter') continue;
                  final actions = filter.children.whereType<AxmlElement>().where((x) => x.name == 'action').map((x) => x.attributeValue('name') ?? x.plainAttribute('name')).toList();
                  final categories = filter.children.whereType<AxmlElement>().where((x) => x.name == 'category').map((x) => x.attributeValue('name') ?? x.plainAttribute('name')).toList();
                  if (actions.contains('android.intent.action.MAIN') && categories.contains('android.intent.category.LAUNCHER')) {
                    main = true;
                  }
                }
                // Android 12+ default exported state: components with intent filters are exported.
                if (cAttrs['exported'] == null && comp.children.any((c) => c is AxmlElement && c.name == 'intent-filter')) {
                  exported = true;
                }
                if (main) info.mainActivity = cname;
                info.components.add(ApkComponent(kind: comp.name, name: cname, exported: exported, main: main));
              }
          }
        }
      } catch (e) {
        info.parseError = 'Manifest parse error: $e';
      }
    }
    info.signature = verifyApk(bytes);
    return info;
  }
}

/// Utility used by the UI and tests.
String humanFileSize(int n) => _fmtBytes(n);

/// Decodes simple text previews for APK/folder files.
String? tryDecodeText(Uint8List bytes, {int maxBytes = 512 * 1024}) {
  if (bytes.length > maxBytes) return null;
  if (bytes.contains(0)) return null;
  try {
    return utf8.decode(bytes);
  } catch (_) {
    return null;
  }
}

/// Encoding helper for tests.
Uint8List utf8Bytes(String s) => Uint8List.fromList(utf8.encode(s));
