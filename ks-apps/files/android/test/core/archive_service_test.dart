import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/archive/archive_service.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

void main() {
  final textBytes = Uint8List.fromList(utf8.encode('Hello KS Files archive world! ' * 30));

  test('creates, inspects, edits and extracts ZIP archives', () async {
    final zip = ArchiveService.createZip([
      ArchiveInput('docs/readme.txt', textBytes),
      ArchiveInput('bin/data.bin', Uint8List.fromList(List.generate(64, (i) => i)), compression: ZipCompression.store),
      ArchiveInput('empty.txt', Uint8List(0)),
    ]);
    final info = ArchiveService.inspect(zip, fileName: 'test.zip');
    expect(info.format, ArchiveFormat.zip);
    expect(info.entries.length, 3);
    expect(info.fileCount, 3);
    expect(info.entries.firstWhere((e) => e.name == 'docs/readme.txt').size, textBytes.length);
    expect(info.entries.firstWhere((e) => e.name == 'bin/data.bin').compression, 'Stored');
    expect(utf8.decode(ArchiveService.readEntry(zip, 'docs/readme.txt')), 'Hello KS Files archive world! ' * 30);

    final edited = ArchiveService.editZip(
      zip,
      replace: {'docs/readme.txt': Uint8List.fromList(utf8.encode('replaced'))},
      additions: [ArchiveInput('new/file.txt', Uint8List.fromList(utf8.encode('new')))],
      remove: {'empty.txt'},
    );
    final editedEntries = ArchiveService.inspect(edited).entries.map((e) => e.name).toList();
    expect(editedEntries, containsAll(['docs/readme.txt', 'bin/data.bin', 'new/file.txt']));
    expect(editedEntries, isNot(contains('empty.txt')));
    expect(utf8.decode(ArchiveService.readEntry(edited, 'docs/readme.txt')), 'replaced');
    // Stored entry remains stored.
    expect(ArchiveService.inspect(edited).entries.firstWhere((e) => e.name == 'bin/data.bin').compression, 'Stored');

    final renamed = ArchiveService.renameZipEntry(edited, 'new/file.txt', 'new/renamed.txt');
    expect(ArchiveService.inspect(renamed).entries.map((e) => e.name), contains('new/renamed.txt'));
    expect(() => ArchiveService.renameZipEntry(renamed, 'missing', 'x'), throwsA(isA<ArchiveException>()));

    final dir = Directory.systemTemp.createTempSync('ks_archive_');
    final files = await ArchiveService.extractAll(edited, Directory('${dir.path}/out'));
    expect(files.length, 3);
    expect(File('${dir.path}/out/docs/readme.txt').readAsStringSync(), 'replaced');
    expect(File('${dir.path}/out/new/renamed.txt').existsSync(), isFalse); // used un-renamed edited copy
    expect(File('${dir.path}/out/bin/data.bin').readAsBytesSync()[63], 63);
  });

  test('blocks zip-slip traversal during extraction', () async {
    final dir = Directory.systemTemp.createTempSync('ks_zip_slip_');
    final evil = ZipWriter.build([
      ZipWriteEntry.text('../escape.txt', 'bad'),
    ]);
    await expectLater(ArchiveService.extractAll(evil, Directory('${dir.path}/out')), throwsA(isA<ArchiveException>()));
    expect(File('${dir.path}/escape.txt').existsSync(), isFalse);
    final nested = ZipWriter.build([
      ZipWriteEntry.text('ok/../../escape2.txt', 'bad'),
    ]);
    await expectLater(ArchiveService.extractAll(nested, Directory('${dir.path}/out2')), throwsA(isA<ArchiveException>()));
  });

  test('reads and writes TAR, TAR.GZ and GZIP', () async {
    final inputs = [
      ArchiveInput('a.txt', textBytes),
      ArchiveInput('dir/b.bin', Uint8List.fromList([1, 2, 3, 4])),
    ];
    final tar = ArchiveService.createTar(inputs);
    expect(ArchiveService.detectFormat(tar), ArchiveFormat.tar);
    expect(ArchiveService.inspect(tar).entries.map((e) => e.name), ['a.txt', 'dir/b.bin']);
    expect(ArchiveService.readEntry(tar, 'dir/b.bin'), [1, 2, 3, 4]);

    final tarGz = ArchiveService.createTarGz(inputs);
    expect(ArchiveService.detectFormat(tarGz, fileName: 'x.tar.gz'), ArchiveFormat.tarGz);
    final tgzInfo = ArchiveService.inspect(tarGz, fileName: 'x.tgz');
    expect(tgzInfo.entries.length, 2);
    expect(utf8.decode(ArchiveService.readEntry(tarGz, 'a.txt')), utf8.decode(textBytes));

    final dir = Directory.systemTemp.createTempSync('ks_tar_');
    final outFiles = await ArchiveService.extractAll(tarGz, Directory('${dir.path}/out'));
    expect(outFiles.length, 2);
    expect(File('${dir.path}/out/dir/b.bin').readAsBytesSync(), [1, 2, 3, 4]);

    final gz = ArchiveService.gzipCompress(textBytes);
    expect(ArchiveService.detectFormat(gz, fileName: 'hello.txt.gz'), ArchiveFormat.gzip);
    final gzInfo = ArchiveService.inspect(gz, fileName: 'hello.txt.gz');
    expect(gzInfo.entries.single.name, 'hello.txt');
    expect(ArchiveService.readEntry(gz, 'hello.txt'), textBytes);
    final singleOut = await ArchiveService.extractAll(gz, Directory('${dir.path}/single'));
    expect(File(singleOut.single).readAsBytesSync(), textBytes);
  });

  test('reports unsupported formats honestly and refuses editing TAR', () {
    expect(ArchiveService.detectFormat(Uint8List.fromList([0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C, 0, 0]), fileName: 'x.7z'), ArchiveFormat.unknown);
    expect(() => ArchiveService.inspect(Uint8List.fromList([0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C, 0, 0]), fileName: 'x.7z'), throwsA(isA<ArchiveException>()));
    expect(() => ArchiveService.inspect(Uint8List.fromList([1, 2, 3]), fileName: 'x.rar'), throwsA(isA<ArchiveException>()));
    final tar = ArchiveService.createTar([ArchiveInput('a.txt', Uint8List.fromList([1]))]);
    expect(() => ArchiveService.editZip(tar, replace: {'a.txt': Uint8List.fromList([2])}), throwsA(isA<ArchiveException>()));
  });
}
