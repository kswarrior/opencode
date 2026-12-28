import 'dart:io';
import 'package:ks_files/core/dex/dex_file.dart';
import 'package:ks_files/core/dex/dex_opcodes.dart';
void main() {
  final dex = DexFile.parse(File('test/fixtures/demo_classes.dex').readAsBytesSync());
  final g = dex.classByDescriptor('Ldemo/Greeter;')!;
  for (final m in g.allMethods) {
    final ref = dex.methodRef(m.methodIdx);
    if (ref.contains('->greet(')) {
      print(ref);
      for (final i in m.code!.insns) {
        print('${i.address} ${i.name} regs=${i.regs} lit=${i.literal} target=${i.target} idx=${i.index} kind=${i.info.indexKind} ${i.index != null && i.info.indexKind == DexIndexKind.string ? dex.stringAt(i.index!) : ""}');
      }
    }
  }
  try {
    final out = dex.write();
    print('written ${out.length}');
    final again = DexFile.parse(out);
    print('reparsed classes=${again.classes.length}');
  } catch (e, st) {
    print('ERR $e\n$st');
  }
}
