import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/hex/hex_document.dart';

void main() {
  test('overwrite, setByte, undo/redo and dirty state', () {
    final doc = HexDocument([0x00, 0x11, 0x22, 0x33], name: 'x.bin');
    expect(doc.isDirty, isFalse);
    doc.setByte(1, 0xAA);
    expect(doc.bytes[1], 0xAA);
    expect(doc.isDirty, isTrue);
    doc.overwrite(2, [0xBB, 0xCC]);
    expect(doc.copyBytes(), [0x00, 0xAA, 0xBB, 0xCC]);
    expect(() => doc.overwrite(3, [1, 2]), throwsA(isA<HexDocumentException>()));
    doc.markSaved();
    expect(doc.isDirty, isFalse);
    expect(doc.undo(), isTrue);
    expect(doc.copyBytes(), [0x00, 0xAA, 0x22, 0x33]);
    expect(doc.isDirty, isTrue);
    expect(doc.undo(), isTrue);
    expect(doc.copyBytes(), [0x00, 0x11, 0x22, 0x33]);
    expect(doc.isDirty, isTrue); // differs from the saved state
    expect(doc.redo(), isTrue);
    expect(doc.bytes[1], 0xAA);
    expect(doc.redo(), isTrue);
    expect(doc.copyBytes(), [0x00, 0xAA, 0xBB, 0xCC]);
    expect(doc.isDirty, isFalse);
    // A new edit truncates redo history.
    doc.setByte(0, 0xFF);
    expect(doc.canRedo, isFalse);
    expect(doc.copyBytes(), [0xFF, 0xAA, 0xBB, 0xCC]);
  });

  test('insert, delete and read-only enforcement', () {
    final doc = HexDocument([1, 2, 3]);
    doc.insert(1, [9, 8]);
    expect(doc.copyBytes(), [1, 9, 8, 2, 3]);
    final removed = doc.remove(2, 2);
    expect(removed, [8, 2]);
    expect(doc.copyBytes(), [1, 9, 3]);
    doc.undo();
    expect(doc.copyBytes(), [1, 9, 8, 2, 3]);
    doc.undo();
    expect(doc.copyBytes(), [1, 2, 3]);
    doc.redo();
    doc.redo();
    expect(doc.copyBytes(), [1, 9, 3]);
    doc.append([7]);
    expect(doc.copyBytes(), [1, 9, 3, 7]);
    final ro = HexDocument([1, 2], readOnly: true);
    expect(() => ro.setByte(0, 2), throwsA(isA<HexDocumentException>()));
  });

  test('search, replace, hex pattern parsing and checksums', () {
    final doc = HexDocument([0xDE, 0xAD, 0xBE, 0xEF, 0x00, 0xDE, 0xAD, 0xBE, 0xEF]);
    expect(doc.indexOf([0xBE, 0xEF]), 2);
    expect(doc.indexOf([0xBE, 0xEF], from: 3), 7);
    expect(doc.findAll([0xDE, 0xAD]), [0, 5]);
    expect(doc.indexOfText('dead', ignoreCase: true), -1); // DE AD contains 0xDE 0xAD not ASCII
    final ascii = HexDocument('Hello KS Files, hello'.codeUnits);
    expect(ascii.indexOfText('hello', ignoreCase: true), 0);
    expect(ascii.indexOfText('hello', ignoreCase: true, from: 1), 16);
    final replaced = doc.replaceAll([0xDE, 0xAD], [0xCA, 0xFE], insertMode: false);
    expect(replaced, 2);
    expect(doc.copyBytes(), [0xCA, 0xFE, 0xBE, 0xEF, 0x00, 0xCA, 0xFE, 0xBE, 0xEF]);
    expect(HexDocument.parseHexPattern('DE AD be ef'), [0xDE, 0xAD, 0xBE, 0xEF]);
    expect(HexDocument.parseHexPattern('0xDE,0xAD,0xBE,0xEF'), [0xDE, 0xAD, 0xBE, 0xEF]);
    expect(HexDocument.parseHexPattern('ABC'), isNull);
    expect(HexDocument.parseHexPattern('0xGG'), isNull);
    expect(HexDocument.parseHexPattern('XYZ'), isNull);
    expect(HexDocument.parseOffset('0x10'), 16);
    expect(HexDocument.parseOffset('1F'), 31);
    expect(HexDocument.parseOffset('255d'), 255);
    expect(HexDocument.parseOffset('0d42'), 42);
    expect(HexDocument.parseOffset('zz'), isNull);
    final sums = doc.checksums();
    expect(sums['SHA-256']!.length, 64);
    expect(doc.formatDump(start: 0, length: 4), contains('CA FE BE EF'));
  });

  test('history is capped but document remains consistent', () {
    final doc = HexDocument(Uint8List(2));
    for (var i = 0; i < HexDocument.maxHistory + 25; i++) {
      doc.setByte(0, (i + 1) & 0xFF);
    }
    expect(doc.bytes[0], (HexDocument.maxHistory + 25) & 0xFF);
    var undos = 0;
    while (doc.undo()) {
      undos++;
    }
    expect(undos, HexDocument.maxHistory);
    expect(doc.bytes[0], (25) & 0xFF);
  });
}
