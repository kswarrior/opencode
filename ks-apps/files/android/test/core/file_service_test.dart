import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/archive/archive_service.dart';
import 'package:ks_files/core/files/file_service.dart';

void main() {
  late Directory temp;

  setUp(() {
    temp = Directory.systemTemp.createTempSync('ks_files_fs_');
  });

  tearDown(() {
    if (temp.existsSync()) temp.deleteSync(recursive: true);
  });

  test('lists, creates, renames and deletes files and folders', () async {
    final created = await FileService.createDirectory(temp.path, 'Alpha');
    expect(Directory(created).existsSync(), isTrue);
    await FileService.createFile(created, 'note.txt', data: utf8.encode('hello'));
    await FileService.createFile(temp.path, 'zeta.txt', data: [1, 2, 3]);
    await FileService.createFile(temp.path, '.hidden', data: []);
    expect(() => FileService.createFile(created, 'note.txt'), throwsA(isA<FileServiceException>()));
    expect(() => FileService.validateEntryName('../evil'), throwsA(isA<FileServiceException>()));

    final all = await FileService.listDirectory(temp.path);
    expect(all.map((e) => e.name), ['Alpha', '.hidden', 'zeta.txt']);
    final sortedDesc = await FileService.listDirectory(temp.path, directoriesFirst: false, sortAscending: false);
    expect(sortedDesc.first.name, 'zeta.txt');
    final visible = await FileService.listDirectory(temp.path, showHidden: false);
    expect(visible.map((e) => e.name), isNot(contains('.hidden')));

    final renamed = await FileService.rename(created, 'Beta');
    expect(renamed, '${temp.path}/Beta');
    expect(Directory(renamed).existsSync(), isTrue);
    expect(() => FileService.rename(renamed, 'zeta.txt'), throwsA(isA<FileServiceException>()));

    final item = (await FileService.listDirectory(temp.path)).firstWhere((e) => e.name == 'zeta.txt');
    expect(item.isDirectory, isFalse);
    expect(item.size, 3);
    expect(item.extension, 'txt');
    final fileProps = await FileService.properties(item.path);
    expect(fileProps.size, 3);
    expect(fileProps.isDirectory, isFalse);
    final dirProps = await FileService.properties(renamed);
    expect(dirProps.isDirectory, isTrue);
    expect(dirProps.fileCount, 1);
    expect(dirProps.size, 5);
  });

  test('copies and moves recursively without overwriting by default', () async {
    final src = await FileService.createDirectory(temp.path, 'src');
    await FileService.createFile(src, 'a.txt', data: [1]);
    final sub = await FileService.createDirectory(src, 'sub');
    await FileService.createFile(sub, 'b.txt', data: [2, 3]);
    final dest = await FileService.createDirectory(temp.path, 'dest');

    final copy1 = await FileService.copyEntities([src], dest);
    expect(copy1.errors, isEmpty);
    expect(copy1.files, 2);
    expect(copy1.bytes, 3);
    final copied = '${dest.path}/src';
    expect(File('$copied/a.txt').readAsBytesSync(), [1]);
    expect(File('$copied/sub/b.txt').readAsBytesSync(), [2, 3]);

    // Copying again creates "src (1)" rather than overwriting.
    final copy2 = await FileService.copyEntities([src], dest);
    expect(copy2.errors, isEmpty);
    expect(Directory('${dest.path}/src (1)').existsSync(), isTrue);

    // Copying a folder into itself is rejected.
    final self = await FileService.copyEntities([src], sub.path);
    expect(self.errors.single, contains('into itself'));

    // Move across folders.
    final moved = await FileService.moveEntities(['$copied/a.txt'], dest.path);
    expect(moved.errors, isEmpty);
    expect(moved.results.single, '${dest.path}/a (1).txt');
    expect(File('$copied/a.txt').existsSync(), isFalse);

    // Move to same folder is reported, not destructive.
    final same = await FileService.moveEntities([src], temp.path);
    expect(same.errors.single, contains('Already in this folder'));

    // Delete recursively.
    final del = await FileService.deleteEntities([copied, '${dest.path}/src (1)']);
    expect(del.errors, isEmpty);
    expect(del.files, 4);
    expect(Directory(copied).existsSync(), isFalse);
  });

  test('search supports substrings, globs and hidden filtering', () async {
    await FileService.createDirectory(temp.path, 'Reports');
    await FileService.createDirectory(temp.path, 'Reports/2026');
    await FileService.createFile('${temp.path}/Reports', 'annual_plan.pdf', data: [1]);
    await FileService.createFile('${temp.path}/Reports/2026', 'budget_plan.xlsx', data: [2]);
    await FileService.createFile(temp.path, 'plan.txt', data: [3]);
    await FileService.createFile(temp.path, '.plan_hidden', data: [4]);

    final plans = await FileService.search(temp.path, 'plan');
    expect(plans.map((e) => e.name), containsAll(['plan.txt', 'annual_plan.pdf', 'budget_plan.xlsx']));
    expect(plans.map((e) => e.name), isNot(contains('.plan_hidden')));
    final glob = await FileService.search(temp.path, '*.txt');
    expect(glob.map((e) => e.name), ['plan.txt']);
    final q = await FileService.search(temp.path, 'PLAN', caseSensitive: true);
    expect(q, isEmpty);
    final hidden = await FileService.search(temp.path, '*hidden', includeHidden: true);
    expect(hidden.single.name, '.plan_hidden');
  });

  test('permission strings parse and format', () {
    expect(FileService.formatPermissions(0x1ED, isDirectory: true), 'drwxr-xr-x');
    expect(FileService.formatPermissions(0x1A4), '-rw-r--r--');
    expect(FileService.formatPermissions(0x1FF), '-rwxrwxrwx');
    expect(FileService.parsePermissions('0755'), 0x1ED);
    expect(FileService.parsePermissions('rwxr-xr-x'), 0x1ED);
    expect(FileService.parsePermissions('drwxr-xr-x'), 0x1ED);
    expect(FileService.parsePermissions('rw-r--r--'), 0x1A4);
    expect(FileService.parsePermissions('rwxr-xr-z'), isNull);
    expect(FileService.parsePermissions('0999'), isNull);
  });

  test('zips folders and preserves base directory', () async {
    final folder = await FileService.createDirectory(temp.path, 'bundle');
    await FileService.createFile(folder, 'one.txt', data: [1, 2]);
    final sub = await FileService.createDirectory(folder, 'nested');
    await FileService.createFile(sub, 'two.txt', data: [3]);
    final bytes = await FileService.zipPaths([folder]);
    final info = ArchiveService.inspect(bytes);
    expect(info.entries.map((e) => e.name), containsAll(['bundle/one.txt', 'bundle/nested/two.txt']));
    expect(ArchiveService.readEntry(bytes, 'bundle/nested/two.txt'), [3]);
  });
}
