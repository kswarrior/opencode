import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/apk/arsc.dart';
import 'package:ks_files/core/binary/bytes.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

void main() {
  test('parses the reference resource table and edits a global string', () {
    final path = Platform.environment['KS_REFERENCE_APK'];
    if (path == null || !File(path).existsSync()) return;
    final zip = ZipArchive.read(File(path).readAsBytesSync());
    final arscBytes = zip.tryReadEntry('resources.arsc')!;
    final table = ArscTable.parse(arscBytes);
    expect(table.packages, isNotEmpty);
    expect(table.entries, isNotEmpty);
    expect(table.globalStrings.strings, isNotEmpty);
    // Every entry id should resolve and every simple string value should be readable.
    final sample = table.entries.firstWhere((e) => !e.isComplex && e.value?.dataType == 3);
    final oldValue = table.displayEntry(sample);
    final strIndex = sample.value!.data;
    final updated = table.replaceGlobalString(strIndex, '$oldValue EDITED');
    final table2 = ArscTable.parse(updated);
    expect(table2.globalStrings.strings.length, table.globalStrings.strings.length);
    final same = table2.entryById(sample.id)!;
    expect(table2.displayEntry(same), '$oldValue EDITED');
    // Unrelated strings and all entries are preserved.
    expect(table2.entries.length, table.entries.length);
    expect(table2.entryById(table.entries.last.id), isNotNull);
    File('/tmp/opencode/ks-files/reference/analysis/arsc_edited.arsc').writeAsBytesSync(updated);
  });

  test('rejects non-arsc bytes', () {
    expect(() => ArscTable.parse(Uint8List.fromList(List.filled(64, 0))), throwsA(isA<BinaryFormatException>()));
  });
}
