import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:material_ui/material_ui.dart' show ThemeMode;
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../core/apk/keystore.dart';
import '../core/files/file_service.dart';
import '../core/platform/platform_bridge.dart';

enum AppTab { files, apk, hex, archive, containers, signing, settings }

/// Data handed to a feature tab when another screen requests opening content.
class OpenPayload {
  OpenPayload({
    required this.bytes,
    required this.name,
    this.path,
    this.apply,
    this.returnTab,
    this.initialOffset = 0,
  });

  final Uint8List bytes;
  final String name;
  final String? path;

  /// Optional callback used by the hex editor "Apply" action (for example to
  /// write edited bytes back into an open APK project entry).
  final void Function(Uint8List bytes)? apply;
  final AppTab? returnTab;
  final int initialOffset;
}

/// Shared application state: settings, workspace, keystore and cross-tab
/// open requests. All data stays on the local device.
class AppState extends ChangeNotifier {
  AppState({Directory? supportDir}) : _injectedSupportDir = supportDir;

  final Directory? _injectedSupportDir;

  bool _initialized = false;
  bool get initialized => _initialized;

  late Directory supportDir;
  late Directory workspaceDir;
  late Directory keystoreDir;
  late Directory extractedDir;
  late KeystoreStore keystore;

  SharedPreferences? _prefs;

  ThemeMode themeMode = ThemeMode.system;
  bool showHidden = false;
  bool directoriesFirst = true;
  bool sortAscending = true;
  AppTab currentTab = AppTab.files;

  bool storageAccessGranted = true;
  List<StorageRoot> roots = const [];
  List<String> recentFiles = [];

  final ValueNotifier<OpenPayload?> apkRequest = ValueNotifier(null);
  final ValueNotifier<OpenPayload?> hexRequest = ValueNotifier(null);
  final ValueNotifier<OpenPayload?> archiveRequest = ValueNotifier(null);
  final ValueNotifier<OpenPayload?> containerRequest = ValueNotifier(null);
  final ValueNotifier<String?> filesRequest = ValueNotifier(null);

  Future<void> initialize() async {
    Directory? base;
    if (_injectedSupportDir != null) {
      base = _injectedSupportDir;
    } else {
      try {
        base = await getApplicationSupportDirectory();
      } catch (_) {
        base = Directory(p.join(Directory.systemTemp.path, 'ks_files_app'));
      }
    }
    supportDir = Directory(p.join(base.path, 'ks_files'))..createSync(recursive: true);
    workspaceDir = Directory(p.join(supportDir.path, 'workspace'))..createSync(recursive: true);
    extractedDir = Directory(p.join(workspaceDir.path, 'extracted'))..createSync(recursive: true);
    keystoreDir = Directory(p.join(supportDir.path, 'keystore'))..createSync(recursive: true);
    keystore = KeystoreStore(keystoreDir);

    try {
      _prefs = await SharedPreferences.getInstance();
    } catch (_) {
      _prefs = null;
    }
    final mode = _prefs?.getString('themeMode');
    themeMode = switch (mode) {
      'light' => ThemeMode.light,
      'dark' => ThemeMode.dark,
      _ => ThemeMode.system,
    };
    showHidden = _prefs?.getBool('showHidden') ?? false;
    directoriesFirst = _prefs?.getBool('directoriesFirst') ?? true;
    sortAscending = _prefs?.getBool('sortAscending') ?? true;
    recentFiles = _prefs?.getStringList('recentFiles') ?? [];
    await refreshRoots(notify: false);
    _initialized = true;
    notifyListeners();
  }

  Future<void> refreshRoots({bool notify = true}) async {
    final access = await PlatformBridge.instance.hasStorageAccess();
    storageAccessGranted = access;
    roots = await FileService.storageRoots(workspacePath: workspaceDir.path);
    if (notify) notifyListeners();
  }

  Future<bool> requestStorageAccess() async {
    final granted = await PlatformBridge.instance.requestStorageAccess();
    storageAccessGranted = granted;
    await refreshRoots();
    return granted;
  }

  void notifyStorageAccessChanged() {
    refreshRoots();
  }

  void setTab(AppTab tab) {
    if (currentTab == tab) return;
    currentTab = tab;
    notifyListeners();
  }

  Future<void> setThemeMode(ThemeMode mode) async {
    themeMode = mode;
    await _prefs?.setString('themeMode', switch (mode) {
      ThemeMode.light => 'light',
      ThemeMode.dark => 'dark',
      ThemeMode.system => 'system',
    });
    notifyListeners();
  }

  Future<void> setFilePrefs({bool? showHidden, bool? directoriesFirst, bool? sortAscending}) async {
    if (showHidden != null) {
      this.showHidden = showHidden;
      await _prefs?.setBool('showHidden', showHidden);
    }
    if (directoriesFirst != null) {
      this.directoriesFirst = directoriesFirst;
      await _prefs?.setBool('directoriesFirst', directoriesFirst);
    }
    if (sortAscending != null) {
      this.sortAscending = sortAscending;
      await _prefs?.setBool('sortAscending', sortAscending);
    }
    notifyListeners();
  }

  // --- Cross-tab open requests ---------------------------------------------

  void requestApk(Uint8List bytes, String name, {String? path}) {
    apkRequest.value = OpenPayload(bytes: bytes, name: name, path: path);
    setTab(AppTab.apk);
  }

  void requestHex(
    Uint8List bytes,
    String name, {
    String? path,
    void Function(Uint8List bytes)? apply,
    AppTab? returnTab,
    int initialOffset = 0,
  }) {
    hexRequest.value = OpenPayload(
      bytes: bytes,
      name: name,
      path: path,
      apply: apply,
      returnTab: returnTab,
      initialOffset: initialOffset,
    );
    setTab(AppTab.hex);
  }

  void requestArchive(Uint8List bytes, String name, {String? path}) {
    archiveRequest.value = OpenPayload(bytes: bytes, name: name, path: path);
    setTab(AppTab.archive);
  }

  void requestContainer(Uint8List bytes, String name, {String? path}) {
    containerRequest.value = OpenPayload(bytes: bytes, name: name, path: path);
    setTab(AppTab.containers);
  }

  void openInFiles(String directoryPath) {
    filesRequest.value = directoryPath;
    setTab(AppTab.files);
  }

  // --- Workspace & recent files --------------------------------------------

  void recordRecent(String path) {
    recentFiles.remove(path);
    recentFiles.insert(0, path);
    if (recentFiles.length > 15) recentFiles = recentFiles.sublist(0, 15);
    _prefs?.setStringList('recentFiles', recentFiles);
  }

  void clearRecent() {
    recentFiles = [];
    _prefs?.setStringList('recentFiles', recentFiles);
    notifyListeners();
  }

  /// Saves output bytes inside the private KS Files workspace and returns the
  /// new path. Originals are never overwritten.
  Future<String> saveToWorkspace(String fileName, Uint8List bytes, {String subdir = 'exports'}) async {
    final dir = Directory(p.join(workspaceDir.path, subdir));
    await dir.create(recursive: true);
    final safeName = p.basename(fileName.replaceAll('\\', '/'));
    final target = FileService.uniquePath(p.join(dir.path, safeName.isEmpty ? 'output.bin' : safeName));
    await File(target).writeAsBytes(bytes, flush: true);
    recordRecent(target);
    notifyListeners();
    return target;
  }

  void keysChanged() => notifyListeners();

  @override
  void dispose() {
    apkRequest.dispose();
    hexRequest.dispose();
    archiveRequest.dispose();
    containerRequest.dispose();
    filesRequest.dispose();
    super.dispose();
  }
}
