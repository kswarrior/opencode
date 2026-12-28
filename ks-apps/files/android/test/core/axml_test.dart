import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/apk/android_attr_ids.dart';
import 'package:ks_files/core/apk/axml.dart';
import 'package:ks_files/core/binary/bytes.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

void main() {
  const manifest = '''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.demo"
    android:versionCode="42"
    android:versionName="1.2.3">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="36" />
    <uses-permission android:name="android.permission.INTERNET" />
    <application android:label="Demo App" android:icon="@0x7f030001" android:debuggable="false" android:allowBackup="true">
        <activity android:name=".MainActivity" android:exported="true" android:launchMode="singleTop">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <meta-data android:name="answer" android:value="42" />
    </application>
</manifest>
''';

  test('AXML text -> binary -> DOM -> text round trip', () {
    final binary = AxmlCodec.encodeXml(manifest);
    expect(looksLikeAxml(binary), isTrue);
    final decoded = AxmlCodec.decode(binary);
    final root = decoded.document.root;
    expect(root.name, 'manifest');
    expect(root.plainAttribute('package'), 'com.example.demo');
    expect(root.attributeValue('versionCode'), '42');
    expect(root.attributeValue('versionName'), '1.2.3');
    final app = root.child('application')!;
    expect(app.attributeValue('label'), 'Demo App');
    expect(app.attributeValue('debuggable'), 'false');
    final activity = app.child('activity')!;
    expect(activity.attributeValue('exported'), 'true');
    expect(activity.attributeValue('launchMode'), '1');
    expect(activity.attributeValue('name'), '.MainActivity');

    // The rendered XML can be parsed and re-encoded to an equivalent document.
    final text = AxmlCodec.renderXml(decoded.document);
    expect(text, contains('xmlns:android="http://schemas.android.com/apk/res/android"'));
    final again = AxmlCodec.decode(AxmlCodec.encodeXml(text));
    final activity2 = again.document.root.child('application')!.child('activity')!;
    expect(activity2.attributeValue('exported'), 'true');
    expect(activity2.attributeValue('launchMode'), '1');
    expect(activity2.attributeValue('name'), '.MainActivity');
    // android:name attributes must carry their framework resource id.
    final nameAttr = activity2.attributes.firstWhere((a) => a.name == 'name');
    expect(nameAttr.resourceId, kAndroidAttrIds['name']);
  });

  test('AXML decoder rejects garbage and truncation safely', () {
    expect(() => AxmlCodec.decode(Uint8List.fromList([1, 2, 3])), throwsA(isA<BinaryFormatException>()));
    final good = AxmlCodec.encodeXml(manifest);
    expect(() => AxmlCodec.decode(Uint8List.sublistView(good, 0, 40)), throwsA(isA<BinaryFormatException>()));
  });

  test('decodes and re-encodes framework attributes of the reference manifest', () {
    final path = Platform.environment['KS_REFERENCE_APK'];
    if (path == null || !File(path).existsSync()) return;
    final zip = ZipArchive.read(File(path).readAsBytesSync());
    final manifestBytes = zip.tryReadEntry('AndroidManifest.xml')!;
    final decoded = AxmlCodec.decode(manifestBytes);
    final root = decoded.document.root;
    final pkg = root.plainAttribute('package');
    expect(pkg, isNotEmpty);
    final xmlText = AxmlCodec.renderXml(decoded.document);
    expect(xmlText, contains('<manifest'));
    final reencoded = AxmlCodec.encodeXml(xmlText);
    File('/tmp/opencode/ks-files/reference/analysis/reencoded_manifest.bin').writeAsBytesSync(reencoded);
    final second = AxmlCodec.decode(reencoded).document.root;
    expect(second.plainAttribute('package'), pkg);
    expect(second.child('application'), isNotNull);
    // Compare every attribute count/name/value along the tree.
    void compare(AxmlElement a, AxmlElement b) {
      expect(b.name, a.name);
      expect(b.attributes.length, a.attributes.length,
          reason: 'attribute count of <${a.name}>: ${a.attributes.map((x) => x.name)} vs ${b.attributes.map((x) => x.name)}');
      for (var i = 0; i < a.attributes.length; i++) {
        expect(b.attributes[i].name, a.attributes[i].name);
        expect(b.attributes[i].displayValue(), a.attributes[i].displayValue());
      }
      final ac = a.childElements.toList();
      final bc = b.childElements.toList();
      expect(bc.length, ac.length, reason: 'child count of <${a.name}>');
      for (var i = 0; i < ac.length; i++) {
        compare(ac[i], bc[i]);
      }
    }

    compare(root, second);
    File('/tmp/opencode/ks-files/reference/analysis/decoded_manifest.xml').writeAsStringSync(xmlText);
  });
}
