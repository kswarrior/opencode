import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/binary/bytes.dart';
import 'package:ks_files/core/binary/crc32.dart';
import 'package:ks_files/core/zip/zip_archive.dart';

void main() {
  group('ByteReader/ByteWriter', () {
    test('little endian round trip', () {
      final w = ByteWriter()
        ..u8(0xAB)
        ..u16(0x1234)
        ..u32(0x89ABCDEF)
        ..u64(0x1122334455667788)
        ..uleb128(300)
        ..sleb128(-65);
      final r = ByteReader(w.toBytes());
      expect(r.u8(0), 0xAB);
      expect(r.u16(1), 0x1234);
      expect(r.u32(3), 0x89ABCDEF);
      expect(r.u64(7), 0x1122334455667788);
      final (u, p1) = r.uleb128(15);
      expect(u, 300);
      final (s, p2) = r.sleb128(p1);
      expect(s, -65);
      expect(p2, r.length);
    });

    test('mutf8 round trips including supplementary characters and NUL', () {
      const samples = ['hello', 'héllo wörld', '日本語', '😀 emoji', 'a\u0000b'];
      for (final s in samples) {
        final (bytes, units) = encodeMutf8(s);
        final decoded = decodeMutf8(bytes);
        expect(decoded, s);
        if (s != 'a\u0000b') {
          expect(decoded.length, lessThanOrEqualTo(units + 2));
        }
      }
    });

    test('crc32 matches known vector', () {
      expect(Crc32.compute(ascii.encode('123456789')), 0xCBF43926);
    });
  });

  group('ZipArchive / ZipWriter', () {
    test('builds, reads, verifies and aligns entries', () {
      final payload = Uint8List.fromList(List.generate(2000, (i) => i % 251));
      final text = utf8.encode('hello KS Files ' * 100);
      final zipBytes = ZipWriter.build([
        ZipWriteEntry(name: 'res/raw/data.bin', data: payload, compression: ZipCompression.store, alignment: 4),
        ZipWriteEntry(name: 'lib/arm64-v8a/libdemo.so', data: payload.sublist(0, 512), compression: ZipCompression.store, alignment: 4096),
        ZipWriteEntry(name: 'assets/hello.txt', data: text),
        ZipWriteEntry(name: 'empty/', data: const []),
      ]);
      final zip = ZipArchive.read(zipBytes);
      expect(zip.entries.map((e) => e.name).toList(), [
        'res/raw/data.bin',
        'lib/arm64-v8a/libdemo.so',
        'assets/hello.txt',
        'empty/',
      ]);
      final stored = zip.find('res/raw/data.bin')!;
      expect(stored.isStored, isTrue);
      expect(stored.dataOffset % 4, 0);
      expect(zip.readEntry(stored, verifyCrc: true), payload);
      final so = zip.find('lib/arm64-v8a/libdemo.so')!;
      expect(so.dataOffset % 4096, 0);
      expect(zip.readEntry(so, verifyCrc: true).length, 512);
      final hello = zip.find('assets/hello.txt')!;
      expect(utf8.decode(zip.readEntry(hello, verifyCrc: true)), 'hello KS Files ' * 100);
      expect(zip.find('empty/')!.isDirectory, isTrue);
    });

    test('rejects non-zip data', () {
      expect(() => ZipArchive.read(Uint8List.fromList(List.filled(100, 1))), throwsA(isA<BinaryFormatException>()));
    });
  });
}
