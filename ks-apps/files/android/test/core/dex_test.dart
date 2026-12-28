import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:ks_files/core/dex/dex_file.dart';
import 'package:ks_files/core/dex/dex_opcodes.dart';
import 'package:ks_files/core/dex/dex_smali.dart';

void main() {
  final fixture = File('test/fixtures/demo_classes.dex').readAsBytesSync();

  test('parses fixture DEX structure and instructions', () {
    final dex = DexFile.parse(fixture);
    expect(dex.version, '037');
    expect(dex.strings, contains('Hello, '));
    expect(dex.classes.length, greaterThanOrEqualTo(2));
    final greeter = dex.classByDescriptor('Ldemo/Greeter;')!;
    expect(greeter.staticFields.any((f) => dex.fieldRef(f.fieldIdx).endsWith('TAG:Ljava/lang/String;')), isTrue);
    final greet = greeter.allMethods.firstWhere((m) => dex.methodRef(m.methodIdx).contains('->greet('));
    expect(greet.code, isNotNull);
    expect(greet.code!.insns, isNotEmpty);
    final names = greet.code!.insns.map((i) => i.name).toSet();
    expect(names, contains('const-string'));
    expect(names, contains('packed-switch'));
    expect(greet.code!.tries, isNotEmpty);
    expect(greet.code!.handlers, isNotEmpty);
    final main = greeter.allMethods.firstWhere((m) => dex.methodRef(m.methodIdx).contains('->main('));
    expect(main.code!.insns.any((i) => i.name.startsWith('invoke-')), isTrue);
  });

  test('writes a valid DEX that reparses identically', () {
    final dex = DexFile.parse(fixture);
    final out = dex.write();
    final again = DexFile.parse(out);
    expect(again.strings, dex.strings);
    expect(again.types, dex.types);
    expect(again.classes.length, dex.classes.length);
    expect(again.protos.map((p) => p.parameterTypeIdx).toList(), dex.protos.map((p) => p.parameterTypeIdx).toList());

    void compareCode(DexCode? a, DexCode? b, String where) {
      if (a == null) {
        expect(b, isNull, reason: where);
        return;
      }
      expect(b, isNotNull, reason: where);
      final bb = b!;
      expect(bb.registersSize, a!.registersSize, reason: where);
      expect(bb.insSize, a.insSize, reason: where);
      expect(bb.outsSize, a.outsSize, reason: where);
      expect(bb.insns.length, a.insns.length, reason: where);
      for (var i = 0; i < a.insns.length; i++) {
        final x = a.insns[i];
        final y = bb.insns[i];
        expect(y.opcode, x.opcode, reason: '$where insn #$i ${x.name}');
        expect(y.regs, x.regs, reason: '$where insn #$i ${x.name}');
        expect(y.literal, x.literal, reason: '$where insn #$i ${x.name}');
        expect(y.target, x.target, reason: '$where insn #$i ${x.name}');
        expect(y.index, x.index, reason: '$where insn #$i ${x.name}');
        expect(y.index2, x.index2, reason: '$where insn #$i ${x.name}');
        expect(y.rangeStart, x.rangeStart, reason: '$where insn #$i ${x.name}');
        expect(y.rangeCount, x.rangeCount, reason: '$where insn #$i ${x.name}');
        if (x.payload is DexPackedSwitchPayload) {
          final xp = x.payload as DexPackedSwitchPayload;
          final yp = y.payload as DexPackedSwitchPayload;
          expect(yp.firstKey, xp.firstKey);
          expect(yp.targets, xp.targets);
        } else if (x.payload is DexSparseSwitchPayload) {
          final xp = x.payload as DexSparseSwitchPayload;
          final yp = y.payload as DexSparseSwitchPayload;
          expect(yp.keys, xp.keys);
          expect(yp.targets, xp.targets);
        } else if (x.payload is DexFillArrayPayload) {
          final xp = x.payload as DexFillArrayPayload;
          final yp = y.payload as DexFillArrayPayload;
          expect(yp.elementWidth, xp.elementWidth);
          expect(yp.data, xp.data);
        }
      }
      expect(bb.tries.length, a.tries.length, reason: where);
      for (var i = 0; i < a.tries.length; i++) {
        expect(bb.tries[i].startAddr, a.tries[i].startAddr, reason: where);
        expect(bb.tries[i].insnCount, a.tries[i].insnCount, reason: where);
      }
      expect(bb.debugInfo?.lineStart, a.debugInfo?.lineStart, reason: where);
      expect(bb.debugInfo?.parameterNames, a.debugInfo?.parameterNames, reason: where);
      expect(bb.debugInfo?.ops.length, a.debugInfo?.ops.length, reason: where);
    }

    for (var i = 0; i < dex.classes.length; i++) {
      final ca = dex.classes[i];
      final cb = again.classes[i];
      expect(cb.classIdx, ca.classIdx);
      expect(cb.accessFlags, ca.accessFlags);
      expect(cb.interfaces, ca.interfaces);
      expect(cb.sourceFileIdx, ca.sourceFileIdx);
      final ma = ca.allMethods.toList();
      final mb = cb.allMethods.toList();
      expect(mb.length, ma.length);
      for (var j = 0; j < ma.length; j++) {
        compareCode(ma[j].code, mb[j].code, '${dex.methodRef(ma[j].methodIdx)}');
      }
      if (ca.staticValues != null) {
        expect(cb.staticValues!.length, ca.staticValues!.length);
      }
      if (ca.annotations != null) {
        expect(cb.annotations, isNotNull);
        expect(cb.annotations!.classAnnotations?.items.length, ca.annotations!.classAnnotations?.items.length);
      }
    }
    final dir = Directory.systemTemp.createTempSync('ks_files_dex_');
    File('${dir.path}/rewritten.dex').writeAsBytesSync(out);
  });

  test('adds a new string, remaps indices and rewrites method code', () {
    final dex = DexFile.parse(fixture);
    final greeter = dex.classByDescriptor('Ldemo/Greeter;')!;
    final greet = greeter.allMethods.firstWhere((m) => dex.methodRef(m.methodIdx).contains('->greet('));
    final oldHello = dex.strings.indexOf('Hello, ');
    expect(oldHello, greaterThanOrEqualTo(0));
    final code = greet.code!;
    final constInsns = code.insns.where((i) => i.opcode == 0x1a && i.index == oldHello).toList();
    expect(constInsns, isNotEmpty);
    final map = dex.addStrings(['KS-EDITED-STRING', 'Hello, ']);
    final newIdx = map['KS-EDITED-STRING']!;
    expect(dex.strings[newIdx], 'KS-EDITED-STRING');
    // Sorted string pool.
    final sorted = List.of(dex.strings)..sort();
    expect(dex.strings, sorted);
    // Every instruction referencing the old string got remapped.
    final oldIndex = dex.strings.indexOf('Hello, ');
    final allRefs = <int>[];
    for (final c in dex.classes) {
      for (final m in c.allMethods) {
        for (final insn in m.code?.insns ?? const []) {
          if (insn.opcode == 0x1a || insn.opcode == 0x1b) allRefs.add(insn.index!);
        }
      }
    }
    expect(allRefs, contains(oldIndex));
    constInsns.first.index = newIdx;
    final out = dex.write();
    final again = DexFile.parse(out);
    final g2 = again.classByDescriptor('Ldemo/Greeter;')!;
    final greet2 = g2.allMethods.firstWhere((m) => again.methodRef(m.methodIdx).contains('->greet('));
    expect(greet2.code!.insns.any((i) => i.opcode == 0x1a && again.stringAt(i.index!) == 'KS-EDITED-STRING'), isTrue);
    final dir = Directory.systemTemp.createTempSync('ks_files_dex_');
    File('${dir.path}/edited.dex').writeAsBytesSync(out);
  });

  test('edits a method body in Smali, rewrites DEX and validates with dexdump', () async {
    final dex = DexFile.parse(fixture);
    final cls = dex.classByDescriptor('Ldemo/Greeter;')!;
    final method = cls.allMethods.firstWhere((m) => dex.methodRef(m.methodIdx).contains('->table('));
    final smali = disassembleSmaliMethodBody(dex, method);
    expect(smali, contains('.array-data 4'));
    final edited = smali.replaceFirst('        0x1\n', '        0x2A\n');
    expect(edited, isNot(smali));
    expect(applySmaliMethodBody(dex, method, edited), isNull);
    final out = dex.write();
    final again = DexFile.parse(out);
    final cls2 = again.classByDescriptor('Ldemo/Greeter;')!;
    final m2 = cls2.allMethods.firstWhere((m) => again.methodRef(m.methodIdx).contains('->table('));
    final payload = m2.code!.insns.firstWhere((i) => i.opcode == 0x300).payload as DexFillArrayPayload;
    expect(payload.elementWidth, 4);
    final firstValue = payload.data[0] | (payload.data[1] << 8) | (payload.data[2] << 16) | (payload.data[3] << 24);
    expect(firstValue, 0x2A);
    // Invalid smali reports a clear error and leaves the method unchanged.
    final before = m2.code!.insns.length;
    final err = applySmaliMethodBody(again, m2, '.registers 1\nthis-is-not-an-instruction\n');
    expect(err, contains('Smali error'));
    expect(m2.code!.insns.length, before);
    // Class disassembly includes method headers and fields.
    final classText = disassembleSmaliClass(again, cls2);
    expect(classText, contains('.method public static table()[I'));
    expect(classText, contains('.field public static final TAG:Ljava/lang/String; = "KS-TEST"'));
    final dexdump = ['/usr/local/lib/android/sdk/build-tools/36.1.0/dexdump', '/usr/local/lib/android/sdk/build-tools/36.0.0/dexdump'].where((p) => File(p).existsSync()).toList();
    if (dexdump.isNotEmpty) {
      final dir = Directory.systemTemp.createTempSync('ks_dex_cli_');
      final file = File('${dir.path}/edited.dex')..writeAsBytesSync(out);
      final result = await Process.run(dexdump.first, ['-d', file.path]);
      expect(result.exitCode, 0, reason: '${result.stdout}\n${result.stderr}');
      expect('${result.stdout}', contains('Class descriptor  : \'Ldemo/Greeter;\''));
      expect('${result.stderr}', isEmpty);
    }
  });
}
