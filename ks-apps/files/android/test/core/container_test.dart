import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/apk/apk_project.dart';
import 'package:ks_files/core/apk/axml.dart';
import 'package:ks_files/core/containers/container_service.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

Uint8List makeApk({required String pkg, String versionName = '1.2.3', int versionCode = 42, String? split}) {
  final manifest = AxmlCodec.encodeXml('''
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg" android:versionCode="$versionCode" android:versionName="$versionName"${split != null ? ' split="$split"' : ''}>
  <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="36" />
  <uses-permission android:name="android.permission.INTERNET" />
  <application android:label="Demo App">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
      </intent-filter>
    </activity>
  </application>
</manifest>
''');
  return ZipWriter.build([
    ZipWriteEntry(name: 'AndroidManifest.xml', data: manifest),
    ZipWriteEntry(name: 'classes.dex', data: Uint8List.fromList(List.generate(256, (i) => i & 0xFF))),
    ZipWriteEntry.text('res/raw/info.txt', 'container fixture'),
  ]);
}

void main() {
  final base = makeApk(pkg: 'com.example.demo');
  final split = makeApk(pkg: 'com.example.demo', split: 'config.arm64_v8a');
  final split2 = makeApk(pkg: 'com.example.demo', split: 'config.xxhdpi');

  test('wrapper APK inspection extracts manifest metadata', () {
    final info = ApkInspector.inspect(base);
    expect(info.packageName, 'com.example.demo');
    expect(info.versionName, '1.2.3');
    expect(info.versionCode, 42);
    expect(info.minSdk, 24);
    expect(info.targetSdk, 36);
    expect(info.applicationLabel, 'Demo App');
    expect(info.permissions, contains('android.permission.INTERNET'));
    expect(info.mainActivity, '.MainActivity');
    expect(info.components.single.kind, 'activity');
    expect(info.components.single.main, isTrue);
    expect(info.dexNames, ['classes.dex']);
    expect(info.signature!.verified, isFalse);
    // Project round trip: edit manifest and binary entry, rebuild, inspect.
    final project = ApkProject.openBytes(base, name: 'demo.apk');
    expect(project.manifestXml, contains('package="com.example.demo"'));
    project.setManifestXml(project.manifestXml.replaceFirst('1.2.3', '9.9.9'));
    final rebuilt = ApkInspector.inspect(project.buildUnsignedApk());
    expect(rebuilt.versionName, '9.9.9');
    expect(rebuilt.parseError, isNull);
  });

  test('repackages APK sets into XAPK, APKM and APKS and detects them', () {
    // First wrap the base APK in an XAPK.
    final xapk1 = ContainerService.convert(base, target: ContainerFormat.xapk, overrides: {'appName': 'Demo App'});
    final info1 = ContainerService.inspect(xapk1, fileName: 'demo.xapk');
    expect(info1.format, ContainerFormat.xapk);
    expect(info1.packageName, 'com.example.demo');
    expect(info1.apks.length, 1);
    expect(info1.appName, 'Demo App');
    expect(info1.versionName, '1.2.3');
    // Build a multi-split XAPK manually.
    final multiXapk = ZipWriter.build([
      ZipWriteEntry.text('manifest.json', jsonEncode({
        'xapk_version': 2,
        'package_name': 'com.example.demo',
        'app_name': 'Demo Split',
        'version_code': '42',
        'version_name': '1.2.3',
        'split_apks': [
          {'file': 'com.example.demo.apk', 'id': 'base'},
          {'file': 'config.arm64_v8a.apk', 'id': 'config.arm64_v8a'},
          {'file': 'config.xxhdpi.apk', 'id': 'config.xxhdpi'},
        ],
      })),
      ZipWriteEntry(name: 'com.example.demo.apk', data: base, compression: ZipCompression.store),
      ZipWriteEntry(name: 'config.arm64_v8a.apk', data: split, compression: ZipCompression.store),
      ZipWriteEntry(name: 'config.xxhdpi.apk', data: split2, compression: ZipCompression.store),
    ]);
    final infoMulti = ContainerService.inspect(multiXapk, fileName: 'multi.xapk');
    expect(infoMulti.apks.length, 3);
    expect(infoMulti.apks.first.splitName, isEmpty);
    expect(infoMulti.apks.map((e) => e.splitName), containsAll(['config.arm64_v8a', 'config.xxhdpi']));

    final apkm = ContainerService.convert(multiXapk, target: ContainerFormat.apkm, fileName: 'multi.xapk');
    final apkmInfo = ContainerService.inspect(apkm, fileName: 'multi.apkm');
    expect(apkmInfo.format, ContainerFormat.apkm);
    expect(apkmInfo.apks.length, 3);
    expect(apkmInfo.packageName, 'com.example.demo');
    final rawApkm = ZipArchive.read(apkm);
    expect(rawApkm.contains('info.json'), isTrue);
    expect(jsonDecode(rawApkm.readText('info.json')!)['pname'], 'com.example.demo');

    final apks = ContainerService.convert(apkm, target: ContainerFormat.apks, fileName: 'multi.apkm');
    final apksInfo = ContainerService.inspect(apks, fileName: 'multi.apks');
    expect(apksInfo.format, ContainerFormat.apks);
    expect(apksInfo.apks.length, 3);
    expect(apksInfo.packageName, 'com.example.demo');
    expect(ZipArchive.read(apks).contains('toc.pb'), isTrue);
    expect(ZipArchive.read(apks).entries.map((e) => e.name), contains('splits/com.example.demo.apk'));

    final backToXapk = ContainerService.convert(apks, target: ContainerFormat.xapk, fileName: 'multi.apks');
    expect(ContainerService.inspect(backToXapk, fileName: 'back.xapk').apks.length, 3);
    // Single-APK APKS can be exported as APK.
    final singleApks = ContainerService.convert(base, target: ContainerFormat.apks);
    final singleRaw = ContainerService.convert(singleApks, target: ContainerFormat.apk, fileName: 'single.apks');
    expect(ApkInspector.inspect(singleRaw).packageName, 'com.example.demo');
    // Multi-split -> raw APK is rejected honestly.
    expect(() => ContainerService.convert(multiXapk, target: ContainerFormat.apk), throwsA(isA<ContainerException>()));
    // AAB cannot be fabricated or converted.
    expect(() => ContainerService.convert(multiXapk, target: ContainerFormat.aab), throwsA(isA<ContainerException>()));
  });

  test('inspects AAB modules, detects package hint and rejects conversion', () {
    final aab = ZipWriter.build([
      ZipWriteEntry(name: 'BundleConfig.pb', data: Uint8List.fromList([0x0A, 0x03, 0x31, 0x2E, 0x30])),
      ZipWriteEntry(name: 'base/manifest/AndroidManifest.xml', data: Uint8List.fromList([...utf8.encode('package'), 0x12, 0x09, ...utf8.encode('com.aab.demo')])),
      ZipWriteEntry(name: 'base/resources.pb', data: Uint8List.fromList([1, 2, 3])),
      ZipWriteEntry(name: 'base/dex/classes.dex', data: Uint8List.fromList([4, 5, 6])),
      ZipWriteEntry(name: 'feature/manifest/AndroidManifest.xml', data: Uint8List.fromList([7])),
    ]);
    final info = ContainerService.inspect(aab, fileName: 'demo.aab');
    expect(info.format, ContainerFormat.aab);
    expect(info.modules.map((m) => m.name), containsAll(['base', 'feature']));
    expect(info.packageName, 'com.aab.demo');
    expect(info.isBundleOnly, isTrue);
    expect(info.warnings.join(), contains('bundletool'));
    expect(() => ContainerService.convert(aab, target: ContainerFormat.xapk), throwsA(isA<ContainerException>()));
  });

  test('extracts APKs safely and blocks zip-slip paths', () async {
    final dir = Directory.systemTemp.createTempSync('ks_container_');
    final xapk = ContainerService.convert(base, target: ContainerFormat.xapk);
    final files = await ContainerService.extractApks(xapk, dir);
    expect(files.length, 1);
    expect(File(files.first).existsSync(), isTrue);
    final evil = ZipWriter.build([ZipWriteEntry.text('../escape.txt', 'bad')]);
    await expectLater(ContainerService.extractAll(evil, Directory('${dir.path}/out')), throwsA(isA<ContainerException>()));
  });

  test('generated APKS toc.pb is accepted by Google bundletool when available', () async {
    final jar = Platform.environment['KS_BUNDLETOOL_JAR'] ?? '/tmp/opencode/ks-files/bundletool.jar';
    if (!File(jar).existsSync()) {
      markTestSkipped('bundletool jar not available');
      return;
    }
    final xapk = ZipWriter.build([
      ZipWriteEntry(name: 'base.apk', data: base, compression: ZipCompression.store),
      ZipWriteEntry(name: 'config.arm64_v8a.apk', data: split, compression: ZipCompression.store),
    ]);
    final apks = ContainerService.convert(xapk, target: ContainerFormat.apks, fileName: 'set.xapk');
    final dir = Directory.systemTemp.createTempSync('ks_apks_');
    final file = File('${dir.path}/set.apks')..writeAsBytesSync(apks);
    final spec = File('${dir.path}/spec.json')
      ..writeAsStringSync('{"supportedAbis":["arm64-v8a"],"supportedLocales":["en"],"screenDensity":420,"sdkVersion":34}');
    final out = Directory('${dir.path}/out');
    final result = await Process.run('java', ['-jar', jar, 'extract-apks', '--apks=${file.path}', '--output-dir=${out.path}', '--device-spec=${spec.path}']);
    expect(result.exitCode, 0, reason: '${result.stdout}\n${result.stderr}');
    expect(File('${out.path}/base.apk').existsSync(), isTrue);
    expect(File('${out.path}/config.arm64_v8a.apk').existsSync(), isTrue);
    // Extracted APK bytes are identical to the source APKs.
    expect(File('${out.path}/base.apk').readAsBytesSync(), base);
    expect(File('${out.path}/config.arm64_v8a.apk').readAsBytesSync(), split);
  }, timeout: const Timeout(Duration(minutes: 2)));
}

