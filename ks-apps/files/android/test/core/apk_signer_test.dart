import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/apk/apk_signer.dart';
import 'package:ks_files/core/apk/keystore.dart';
import 'package:ks_files/core/apk/signing_keys.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

Uint8List buildTestZip() {
  return ZipWriter.build([
    ZipWriteEntry.text('AndroidManifest.xml', '<manifest package="com.example.test"/>'),
    ZipWriteEntry(name: 'classes.dex', data: Uint8List.fromList(List.generate(5000, (i) => i & 0xFF))),
    ZipWriteEntry(name: 'lib/arm64-v8a/libdemo.so', data: Uint8List.fromList(List.generate(3000, (i) => (i * 7) & 0xFF)), alignment: 4096),
    ZipWriteEntry.text('res/raw/hello.txt', 'Hello KS Files'),
    ZipWriteEntry(name: 'assets/empty.bin', data: Uint8List(0)),
  ], defaultAlignment: 4);
}

void main() {
  late KsKeyPair keyPair;

  setUpAll(() {
    keyPair = KsKeyPair.generate(commonName: 'KS Files Test', organization: 'KS Files', organizationalUnit: 'Testing', bits: 2048);
  });

  test('generates self-signed certificate and round-trips key material', () {
    final cert = keyPair.certificate;
    expect(cert.selfSigned, isTrue);
    expect(cert.signatureValid, isTrue);
    expect(cert.subject, contains('CN=KS Files Test'));
    expect(cert.signatureAlgorithm, 'SHA256withRSA');
    expect(cert.publicKeyBits, 2048);
    expect(cert.spkiAlgorithmName, 'RSA');
    expect(cert.notBefore, isNotNull);
    expect(cert.notAfter, isNotNull);
    final pem = pemEncode('PRIVATE KEY', keyPair.privateKey.pkcs8);
    final parsed = parsePrivateKeyPem(pem);
    expect(parsed.rsa, isNotNull);
    expect(parsed.rsa!.modulus, keyPair.privateKey.rsa!.modulus);
    expect(parsed.pkcs8, keyPair.privateKey.pkcs8);
  });

  test('keystore stores, encrypts, reloads and imports identities', () {
    final dir = Directory.systemTemp.createTempSync('ks_keys_');
    final store = KeystoreStore(dir);
    final rec = store.save('release', keyPair, password: 's3cret');
    expect(rec.encrypted, isTrue);
    expect(store.list().single.alias, 'release');
    expect(() => store.load('release'), throwsA(isA<KeystoreException>()));
    expect(() => store.load('release', password: 'wrong'), throwsA(isA<KeystoreException>()));
    final loaded = store.load('release', password: 's3cret');
    expect(loaded.privateKey.rsa!.modulus, keyPair.privateKey.rsa!.modulus);
    expect(loaded.certificate.fingerprintSha256, keyPair.certificate.fingerprintSha256);
    // File on disk must not contain the plaintext key PEM label.
    final raw = File(rec.path).readAsStringSync();
    expect(raw.contains('BEGIN PRIVATE KEY'), isFalse);
    // Plain entry.
    store.save('debug', keyPair);
    expect(store.load('debug').certificate.subject, keyPair.certificate.subject);
    // Re-encrypt.
    store.changePassword('debug', null, 'newpass');
    expect(store.load('debug', password: 'newpass').certificate.selfSigned, isTrue);
    // Import PEM.
    final imported = store.importPem(
      alias: 'imported',
      privateKeyPem: pemEncode('PRIVATE KEY', keyPair.privateKey.pkcs8),
      certificatePem: pemEncode('CERTIFICATE', keyPair.certificate.der),
    );
    expect(imported.alias, 'imported');
    store.delete('imported');
    expect(store.list().map((e) => e.alias), isNot(contains('imported')));
  });

  test('signs APK with v1, v2 and v3 and verifies all schemes', () {
    final unsigned = buildTestZip();
    final signed = signApk(unsigned, keyPair);
    expect(signed.length, greaterThan(unsigned.length));
    final result = verifyApk(signed);
    expect(result.errors, isEmpty);
    expect(result.hasV1, isTrue);
    expect(result.v1Verified, isTrue, reason: result.v1Signers.map((e) => e.errors).join('\n'));
    expect(result.hasV2Block, isTrue);
    expect(result.v2Verified, isTrue, reason: result.v2Signers.map((e) => e.errors).join('\n'));
    expect(result.hasV3Block, isTrue);
    expect(result.v3Verified, isTrue, reason: result.v3Signers.map((e) => e.errors).join('\n'));
    expect(result.v3Signers.single.minSdk, 28);
    expect(result.v3Signers.single.maxSdk, 0x7FFFFFFF);
    expect(result.signerCertificates, isNotEmpty);
    expect(result.signerCertificates.first.fingerprintSha256, keyPair.certificate.fingerprintSha256);
    expect(result.v2Signers.single.algorithmIds, [ApkSigAlgorithm.rsaPkcs1Sha256]);
    // ZIP remains readable and contains all original entries plus META-INF.
    final zip = ZipArchive.read(signed);
    expect(zip.entries.map((e) => e.name), containsAll(['AndroidManifest.xml', 'classes.dex', 'res/raw/hello.txt', 'META-INF/MANIFEST.MF', 'META-INF/CERT.SF', 'META-INF/CERT.RSA']));
    expect(utf8.decode(zip.readEntry(zip.find('res/raw/hello.txt')!)), 'Hello KS Files');
    final so = zip.find('lib/arm64-v8a/libdemo.so')!;
    final nameLen = signed[so.localHeaderOffset + 26] | (signed[so.localHeaderOffset + 27] << 8);
    final extraLen = signed[so.localHeaderOffset + 28] | (signed[so.localHeaderOffset + 29] << 8);
    expect((so.localHeaderOffset + 30 + nameLen + extraLen) % 4096, 0);
  });

  test('detects tampering and supports v1-only / v2-only / v3-only', () {
    final unsigned = buildTestZip();
    final signed = signApk(unsigned, keyPair);
    // Flip a byte inside the first entry's compressed data (after local headers).
    final tampered = Uint8List.fromList(signed);
    tampered[80] ^= 0x01;
    final bad = verifyApk(tampered);
    expect(bad.v2Verified, isFalse);
    expect(bad.v3Verified, isFalse);

    final v1Only = signApk(unsigned, keyPair, options: const ApkSignOptions(v1: true, v2: false, v3: false));
    final r1 = verifyApk(v1Only);
    expect(r1.v1Verified, isTrue, reason: r1.v1Signers.map((e) => e.errors).join('\n'));
    expect(r1.hasV2Block, isFalse);

    final v2Only = signApk(unsigned, keyPair, options: const ApkSignOptions(v1: false, v2: true, v3: false));
    final r2 = verifyApk(v2Only);
    expect(r2.v1Signers, isEmpty);
    expect(r2.v2Verified, isTrue, reason: r2.v2Signers.map((e) => e.errors).join('\n'));
    expect(r2.hasV3Block, isFalse);

    final v3Only = signApk(unsigned, keyPair, options: const ApkSignOptions(v1: false, v2: false, v3: true));
    final r3 = verifyApk(v3Only);
    expect(r3.v3Verified, isTrue, reason: r3.v3Signers.map((e) => e.errors).join('\n'));
    expect(r3.v1Signers, isEmpty);
  });

  test('cross-validates signatures with Android apksigner when available', () async {
    final apksigner = [
      '/usr/local/lib/android/sdk/build-tools/36.1.0/apksigner',
      '/usr/local/lib/android/sdk/build-tools/36.0.0/apksigner',
    ].where((p) => File(p).existsSync()).toList();
    if (apksigner.isEmpty) {
      markTestSkipped('apksigner not installed');
      return;
    }
    final dir = Directory.systemTemp.createTempSync('ks_sign_cli_');
    final unsigned = buildTestZip();
    for (final entry in {
      'all': const ApkSignOptions(),
      'v1': const ApkSignOptions(v1: true, v2: false, v3: false),
      'v2': const ApkSignOptions(v1: false, v2: true, v3: false),
    }.entries) {
      final signed = signApk(unsigned, keyPair, options: entry.value);
      final file = File('${dir.path}/${entry.key}.apk')..writeAsBytesSync(signed);
      final result = await Process.run(apksigner.first, ['verify', '--min-sdk-version', '24', '--verbose', '--print-certs', file.path]);
      expect(result.exitCode, 0, reason: '${entry.key}: ${result.stdout}\n${result.stderr}');
      final out = '${result.stdout}';
      // apksigner reports v1 as false when v2/v3 already cover minSdk >= 24.
      if (!entry.value.v2 && !entry.value.v3) expect(out, contains('Verified using v1 scheme (JAR signing): true'));
      if (entry.value.v2) expect(out, contains('Verified using v2 scheme (APK Signature Scheme v2): true'));
      if (entry.value.v3) expect(out, contains('Verified using v3 scheme (APK Signature Scheme v3): true'));
      if (entry.value.v1 && (entry.value.v2 || entry.value.v3)) {
        final legacy = await Process.run(apksigner.first, ['verify', '--min-sdk-version', '21', '--max-sdk-version', '23', '--verbose', file.path]);
        expect(legacy.exitCode, 0, reason: '${entry.key} legacy: ${legacy.stdout}\n${legacy.stderr}');
        expect('${legacy.stdout}', contains('Verified using v1 scheme (JAR signing): true'));
      }
    }
  }, timeout: const Timeout(Duration(minutes: 3)));
}
