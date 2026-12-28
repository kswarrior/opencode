import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Thin bridge to optional native platform features.
///
/// Android implements the methods in `MainActivity.kt`. On every other
/// platform the bridge degrades gracefully and uses desktop OS helpers where
/// available.
class PlatformBridge {
  PlatformBridge._();
  static final PlatformBridge instance = PlatformBridge._();

  static const MethodChannel _channel = MethodChannel('com.ks.android.files/platform');

  bool get _android => !kIsWeb && Platform.isAndroid;

  Future<T?> _invoke<T>(String method, [dynamic args]) async {
    if (!_android) return null;
    try {
      return await _channel.invokeMethod<T>(method, args);
    } on PlatformException {
      return null;
    } on MissingPluginException {
      return null;
    }
  }

  /// Native storage volumes visible to the app (Android primary volume, SD
  /// cards and USB OTG volumes when mounted).
  Future<List<String>> storageRoots() async {
    if (!_android) return const [];
    try {
      final list = await _channel.invokeListMethod<String>('getStorageRoots');
      return list ?? const [];
    } on PlatformException {
      return const [];
    } on MissingPluginException {
      return const [];
    }
  }

  /// Whether the app currently has broad filesystem access on Android.
  Future<bool> hasStorageAccess() async {
    if (!_android) return true;
    return (await _invoke<bool>('hasStoragePermission')) ?? false;
  }

  /// Requests broad storage access. On Android 11+ this opens the system
  /// "All files access" settings page; on older versions it shows the runtime
  /// permission dialog. Returns true if access is already granted.
  Future<bool> requestStorageAccess() async {
    if (!_android) return true;
    return (await _invoke<bool>('requestStoragePermission')) ?? false;
  }

  Future<void> openAppSettings() async {
    if (_android) {
      await _invoke<void>('openAppSettings');
    }
  }

  /// Opens [path] with the platform's default handler. Returns true if the
  /// request was handed to the OS.
  Future<bool> openFile(String path, {String mimeType = 'application/octet-stream'}) async {
    if (_android) {
      final ok = await _invoke<bool>('openFile', {'path': path, 'mimeType': mimeType});
      return ok ?? false;
    }
    try {
      if (Platform.isMacOS) {
        await Process.start('open', [path], mode: ProcessStartMode.detached);
        return true;
      }
      if (Platform.isWindows) {
        await Process.start('cmd', ['/c', 'start', '', path], mode: ProcessStartMode.detached);
        return true;
      }
      if (Platform.isLinux) {
        await Process.start('xdg-open', [path], mode: ProcessStartMode.detached);
        return true;
      }
    } catch (_) {
      return false;
    }
    return false;
  }

  /// Shares [path] using the Android share sheet. Returns false elsewhere.
  Future<bool> shareFile(String path, {String mimeType = '*/*'}) async {
    if (_android) {
      final ok = await _invoke<bool>('shareFile', {'path': path, 'mimeType': mimeType});
      return ok ?? false;
    }
    return false;
  }

  /// Launches the Android package installer for an APK via FileProvider.
  Future<bool> installApk(String path) async {
    if (_android) {
      final ok = await _invoke<bool>('installApk', {'path': path});
      return ok ?? false;
    }
    return false;
  }

  /// Best-effort MIME type by extension for intents and previews.
  static String mimeForPath(String path) {
    final lower = path.toLowerCase();
    if (lower.endsWith('.apk') || lower.endsWith('.apks') || lower.endsWith('.xapk') || lower.endsWith('.apkm') || lower.endsWith('.aab')) {
      return 'application/vnd.android.package-archive';
    }
    if (lower.endsWith('.zip')) return 'application/zip';
    if (lower.endsWith('.json')) return 'application/json';
    if (lower.endsWith('.xml')) return 'text/xml';
    if (lower.endsWith('.txt') || lower.endsWith('.md') || lower.endsWith('.log') || lower.endsWith('.smali')) return 'text/plain';
    if (lower.endsWith('.png')) return 'image/png';
    if (lower.endsWith('.jpg') || lower.endsWith('.jpeg')) return 'image/jpeg';
    if (lower.endsWith('.gif')) return 'image/gif';
    if (lower.endsWith('.webp')) return 'image/webp';
    if (lower.endsWith('.pdf')) return 'application/pdf';
    if (lower.endsWith('.mp3')) return 'audio/mpeg';
    if (lower.endsWith('.mp4')) return 'video/mp4';
    return 'application/octet-stream';
  }
}
