import 'dart:convert';
import 'dart:typed_data';

import 'dex_file.dart';
import 'dex_opcodes.dart';

/// Error raised while parsing or assembling Smali text.
class SmaliAssemblyException implements Exception {
  SmaliAssemblyException(this.message, [this.line]);
  final String message;
  final int? line;

  @override
  String toString() => line == null ? 'Smali error: $message' : 'Smali error (line $line): $message';
}

/// Result of assembling an edited method body.
class SmaliMethodBody {
  SmaliMethodBody({
    required this.registersSize,
    required this.insSize,
    required this.outsSize,
    required this.insns,
    required this.tries,
    required this.handlers,
  });

  final int registersSize;
  final int insSize;
  final int outsSize;
  final List<DexInsn> insns;
  final List<DexTryItem> tries;
  final List<DexCatchHandler> handlers;

  DexCode toCode() => DexCode(
        registersSize: registersSize,
        insSize: insSize,
        outsSize: outsSize,
        insns: insns,
        tries: tries,
        handlers: handlers,
      );
}

// ---------------------------------------------------------------------------
// Disassembler

/// Renders a whole DEX class as Smali text.
String disassembleSmaliClass(DexFile dex, DexClassDef cls) {
  final sb = StringBuffer();
  final flags = dexClassAccessFlags(cls.accessFlags);
  sb.writeln('.class${flags.isEmpty ? '' : ' $flags'} ${dex.typeName(cls.classIdx)}');
  if (cls.superclassIdx != dexNoIndex) {
    sb.writeln('.super ${dex.typeName(cls.superclassIdx)}');
  }
  if (cls.sourceFileIdx != dexNoIndex) {
    sb.writeln('.source "${_escapeSmaliString(dex.stringAt(cls.sourceFileIdx))}"');
  }
  for (final iface in cls.interfaces) {
    sb.writeln('.implements ${dex.typeName(iface)}');
  }
  if (cls.annotations != null) {
    sb.writeln();
    sb.writeln('# Annotations directory present: ${cls.annotations!.classAnnotations?.items.length ?? 0} class annotation(s), '
        '${cls.annotations!.fieldAnnotations.length} field, ${cls.annotations!.methodAnnotations.length} method, '
        '${cls.annotations!.parameterAnnotations.length} parameter');
  }

  void writeFields(List<DexEncodedField> fields, List<DexEncodedValue>? staticValues, bool isStatic) {
    for (var i = 0; i < fields.length; i++) {
      final f = fields[i];
      final ref = dex.fields[f.fieldIdx];
      final fFlags = dexFieldAccessFlags(f.accessFlags);
      sb.writeln();
      final typeName = dex.typeName(ref.typeIdx);
      final name = dex.stringAt(ref.nameIdx);
      var line = '.field${fFlags.isEmpty ? '' : ' $fFlags'} $name:$typeName';
      if (isStatic && staticValues != null && i < staticValues.length) {
        final v = _renderEncodedValue(dex, staticValues[i]);
        if (v != null) line += ' = $v';
      }
      sb.writeln(line);
    }
  }

  if (cls.staticFields.isNotEmpty || cls.instanceFields.isNotEmpty) {
    sb.writeln();
    writeFields(cls.staticFields, cls.staticValues, true);
    writeFields(cls.instanceFields, null, false);
  }

  for (final method in cls.allMethods) {
    sb.writeln();
    sb.write(disassembleSmaliMethod(dex, method));
  }
  return sb.toString();
}

String _renderEncodedValue(DexFile dex, DexEncodedValue v) {
  switch (v.type) {
    case 0x1E:
      return 'null';
    case 0x1F:
      return v.boolValue ? 'true' : 'false';
    case 0x17:
      return '"${_escapeSmaliString(dex.stringAt(v.intValue))}"';
    case 0x18:
      return dex.typeName(v.intValue);
    case 0x00:
    case 0x02:
    case 0x03:
    case 0x04:
    case 0x06:
      return '0x${v.intValue.toRadixString(16)}L';
    default:
      return null;
  }
}

/// Renders one method (header, body, footer).
String disassembleSmaliMethod(DexFile dex, DexEncodedMethod method) {
  final ref = dex.methods[method.methodIdx];
  final flags = dexMethodAccessFlags(method.accessFlags);
  final sb = StringBuffer();
  sb.writeln('.method${flags.isEmpty ? '' : ' $flags'} ${dex.stringAt(ref.nameIdx)}${dex.protoDescriptor(ref.protoIdx)}');
  if (method.code != null) {
    sb.writeln(disassembleSmaliMethodBody(dex, method));
  }
  sb.writeln('.end method');
  return sb.toString();
}

/// Renders an editable method body: `.registers`, `.catch` directives and
/// instructions with labels and payload blocks.
String disassembleSmaliMethodBody(DexFile dex, DexEncodedMethod method) {
  final code = method.code;
  if (code == null) return '';
  final insns = code.insns;
  final totalUnits = insns.fold<int>(0, (sum, i) => sum + _insnUnits(i));
  final payloadAddresses = <int>{};
  final labelAddresses = <int>{};
  final switchBaseByPayload = <int, int>{};

  for (final insn in insns) {
    if (insn.isPayload) {
      payloadAddresses.add(insn.address);
      continue;
    }
    if (insn.opcode == 0x2b || insn.opcode == 0x2c) {
      final target = insn.target;
      if (target != null) {
        payloadAddresses.add(target);
        switchBaseByPayload.putIfAbsent(target, () => insn.address);
      }
    } else if (insn.opcode == 0x26) {
      if (insn.target != null) payloadAddresses.add(insn.target!);
    } else if (insn.target != null) {
      labelAddresses.add(insn.target!);
    }
  }

  // Add switch payload branch targets as labels.
  for (final insn in insns) {
    if (insn.opcode == 0x100) {
      final p = insn.payload as DexPackedSwitchPayload;
      final base = switchBaseByPayload[insn.address] ?? insn.address;
      for (final rel in p.targets) {
        labelAddresses.add(base + rel);
      }
    } else if (insn.opcode == 0x200) {
      final p = insn.payload as DexSparseSwitchPayload;
      final base = switchBaseByPayload[insn.address] ?? insn.address;
      for (final rel in p.targets) {
        labelAddresses.add(base + rel);
      }
    }
  }

  // Try ranges and catch handlers.
  final tryLabels = <int>{};
  for (final t in code.tries) {
    tryLabels.add(t.startAddr);
    tryLabels.add(t.startAddr + t.insnCount);
    if (t.handlerIndex >= 0 && t.handlerIndex < code.handlers.length) {
      final h = code.handlers[t.handlerIndex];
      for (final (_, addr) in h.typed) {
        labelAddresses.add(addr);
      }
      if (h.catchAll != null) labelAddresses.add(h.catchAll!);
    }
  }
  labelAddresses.addAll(tryLabels);

  final sb = StringBuffer();
  sb.writeln('    .registers ${code.registersSize}');
  for (final t in code.tries) {
    if (t.handlerIndex < 0 || t.handlerIndex >= code.handlers.length) continue;
    final h = code.handlers[t.handlerIndex];
    final start = ':label_${t.startAddr}';
    final end = ':label_${t.startAddr + t.insnCount}';
    for (final (typeIdx, addr) in h.typed) {
      sb.writeln('    .catch ${dex.typeName(typeIdx)} {$start .. $end} :label_$addr');
    }
    if (h.catchAll != null) {
      sb.writeln('    .catchall {$start .. $end} :label_${h.catchAll}');
    }
  }

  for (final insn in insns) {
    final addr = insn.address;
    if (insn.isPayload) {
      sb.writeln();
      sb.writeln(':payload_$addr');
      if (insn.opcode == 0x100) {
        final p = insn.payload as DexPackedSwitchPayload;
        final base = switchBaseByPayload[addr] ?? addr;
        sb.writeln('    .packed-switch ${_formatKey(p.firstKey)}');
        for (final rel in p.targets) {
          sb.writeln('        :label_${base + rel}');
        }
        sb.writeln('    .end packed-switch');
      } else if (insn.opcode == 0x200) {
        final p = insn.payload as DexSparseSwitchPayload;
        final base = switchBaseByPayload[addr] ?? addr;
        sb.writeln('    .sparse-switch');
        for (var i = 0; i < p.keys.length && i < p.targets.length; i++) {
          sb.writeln('        ${_formatKey(p.keys[i])} -> :label_${base + p.targets[i]}');
        }
        sb.writeln('    .end sparse-switch');
      } else if (insn.opcode == 0x300) {
        final p = insn.payload as DexFillArrayPayload;
        sb.writeln('    .array-data ${p.elementWidth}');
        final width = p.elementWidth;
        final count = p.count;
        for (var i = 0; i < count; i++) {
          var value = 0;
          for (var b = 0; b < width; b++) {
            final idx = i * width + b;
            if (idx < p.data.length) value |= p.data[idx] << (8 * b);
          }
          final suffix = width == 1 ? 't' : (width == 2 ? 's' : (width == 8 ? 'L' : ''));
          final unsigned = width == 8 ? BigInt.from(value).toUnsigned(64).toRadixString(16) : value.toRadixString(16);
          sb.writeln('        0x$unsigned$suffix');
        }
        sb.writeln('    .end array-data');
      }
      continue;
    }
    if (labelAddresses.contains(addr)) {
      sb.writeln();
      sb.writeln(':label_$addr');
    }
    sb.writeln('    ${_formatInsn(dex, insn)}');
  }
  if (labelAddresses.contains(totalUnits)) {
    sb.writeln();
    sb.writeln(':label_$totalUnits');
  }
  return sb.toString();
}

int _insnUnits(DexInsn insn) {
  if (insn.opcode == 0x100) return (insn.payload as DexPackedSwitchPayload).targets.length * 2 + 4;
  if (insn.opcode == 0x200) return (insn.payload as DexSparseSwitchPayload).keys.length * 4 + 2;
  if (insn.opcode == 0x300) return (((insn.payload as DexFillArrayPayload).data.length + 1) ~/ 2) + 4;
  return insn.format.units;
}

String _formatKey(int v) => v >= 0 ? '0x${v.toRadixString(16)}' : v.toString();

String _escapeSmaliString(String s) {
  final sb = StringBuffer();
  for (final rune in s.runes) {
    if (rune == 0x5C) {
      sb.write(r'\\');
    } else if (rune == 0x22) {
      sb.write(r'\"');
    } else if (rune == 0x0A) {
      sb.write(r'\n');
    } else if (rune == 0x0D) {
      sb.write(r'\r');
    } else if (rune == 0x09) {
      sb.write(r'\t');
    } else if (rune == 0x08) {
      sb.write(r'\b');
    } else if (rune == 0x0C) {
      sb.write(r'\f');
    } else if (rune < 0x20 || rune == 0x7F) {
      sb.write('\\u${rune.toRadixString(16).padLeft(4, '0')}');
    } else if (rune <= 0xFFFF) {
      sb.writeCharCode(rune);
    } else {
      // Encode supplementary characters as a surrogate pair.
      final v = rune - 0x10000;
      sb.writeCharCode(0xD800 | (v >> 10));
      sb.writeCharCode(0xDC00 | (v & 0x3FF));
    }
  }
  return sb.toString();
}

String _formatInsn(DexFile dex, DexInsn insn) {
  final op = insn.opcode;
  final f = insn.format;
  final m = insn.name;
  String v(int r) => 'v$r';
  String label(int? addr) => ':label_${addr ?? 0}';
  String payloadLabel(int? addr) => ':payload_${addr ?? 0}';
  String refFor(DexIndexKind kind, int? idx, {int opcode = -1}) {
    final index = idx ?? 0;
    switch (kind) {
      case DexIndexKind.string:
        return '"${_escapeSmaliString(dex.stringAt(index))}"';
      case DexIndexKind.type:
        return dex.typeName(index);
      case DexIndexKind.field:
        return dex.fieldRef(index);
      case DexIndexKind.method:
        return dex.methodRef(index);
      case DexIndexKind.proto:
        return dex.protoDescriptor(index);
      case DexIndexKind.callSite:
        return '@call_site_$index';
      case DexIndexKind.methodHandle:
        return _formatMethodHandle(dex, index);
      case DexIndexKind.none:
        return '0x${index.toRadixString(16)}';
    }
  }

  String formatLiteral(DexInsn i) {
    final lit = i.literal ?? 0;
    if (i.opcode == 0x15 || i.opcode == 0x19) {
      final bits = i.opcode == 0x15 ? 32 : 64;
      final unsigned = BigInt.from(lit).toUnsigned(bits).toRadixString(16);
      return '0x${unsigned.padLeft(bits ~/ 4, '0')}';
    }
    return lit.toString();
  }

  String refs() {
    final kind = insn.info.indexKind;
    final r = refFor(kind, insn.index);
    if (f == DexFormat.f45cc || f == DexFormat.f4rcc) {
      return '$r, ${dex.protoDescriptor(insn.index2 ?? 0)}';
    }
    return r;
  }

  String regList() {
    if (f == DexFormat.f3rc || f == DexFormat.f4rcc) {
      final count = insn.rangeCount;
      if (count == 0) return '{}';
      return '{${v(insn.rangeStart)} .. ${v(insn.rangeStart + count - 1)}}';
    }
    return '{${insn.regs.map(v).join(', ')}}';
  }

  switch (f) {
    case DexFormat.f10x:
      return m;
    case DexFormat.f12x:
      return '$m ${v(insn.regs[0])}, ${v(insn.regs[1])}';
    case DexFormat.f11n:
      return '$m ${v(insn.regs[0])}, ${insn.literal ?? 0}';
    case DexFormat.f11x:
      return '$m ${v(insn.regs[0])}';
    case DexFormat.f10t:
    case DexFormat.f20t:
    case DexFormat.f30t:
      return '$m ${label(insn.target)}';
    case DexFormat.f21t:
      return '$m ${v(insn.regs[0])}, ${label(insn.target)}';
    case DexFormat.f21s:
    case DexFormat.f21h:
    case DexFormat.f31i:
    case DexFormat.f51l:
      return '$m ${v(insn.regs[0])}, ${formatLiteral(insn)}';
    case DexFormat.f21c:
      return '$m ${v(insn.regs[0])}, ${refs()}';
    case DexFormat.f22x:
    case DexFormat.f32x:
      return '$m ${v(insn.regs[0])}, ${v(insn.regs[1])}';
    case DexFormat.f23x:
      return '$m ${v(insn.regs[0])}, ${v(insn.regs[1])}, ${v(insn.regs[2])}';
    case DexFormat.f22b:
    case DexFormat.f22s:
    case DexFormat.f22t:
      return '$m ${v(insn.regs[0])}, ${v(insn.regs[1])}, ${f == DexFormat.f22t ? label(insn.target) : '${insn.literal ?? 0}'}';
    case DexFormat.f22c:
      return '$m ${v(insn.regs[0])}, ${v(insn.regs[1])}, ${refs()}';
    case DexFormat.f31t:
      if (op == 0x26) return '$m ${v(insn.regs[0])}, ${payloadLabel(insn.target)}';
      return '$m ${v(insn.regs[0])}, ${payloadLabel(insn.target)}';
    case DexFormat.f31c:
      return '$m ${v(insn.regs[0])}, ${refs()}';
    case DexFormat.f35c:
      return '$m ${regList()}, ${refs()}';
    case DexFormat.f3rc:
      return '$m ${regList()}, ${refs()}';
    case DexFormat.f45cc:
      return '$m ${regList()}, ${refs()}';
    case DexFormat.f4rcc:
      return '$m ${regList()}, ${refs()}';
  }
}

String _formatMethodHandle(DexFile dex, int index) {
  if (index < 0 || index >= dex.methodHandles.length) return '@method_handle_$index';
  final h = dex.methodHandles[index];
  const names = [
    'static-put',
    'static-get',
    'instance-put',
    'instance-get',
    'invoke-instance',
    'invoke-constructor',
    'invoke-direct',
    'invoke-static',
    'invoke-interface',
  ];
  final prefix = h.type < names.length ? names[h.type] : 'handle${h.type}';
  final target = h.type <= 3 ? dex.fieldRef(h.index) : dex.methodRef(h.index);
  return '$prefix@$target';
}

// ---------------------------------------------------------------------------
// Assembler

class _CatchClause {
  _CatchClause(this.line, this.typeName, this.startLabel, this.endLabel, this.handlerLabel);
  final int line;
  final String? typeName; // null = catchall
  final String startLabel;
  final String endLabel;
  final String handlerLabel;
}

class _PendingInsn {
  _PendingInsn(this.line, this.op, {this.payloadKind = 0});
  final int line;
  final DexOpInfo op;
  final int payloadKind; // 0 normal, 1 packed, 2 sparse, 3 fill-array
  List<int> regs = [];
  int rangeStart = 0;
  int rangeCount = 0;
  int? literal;
  String? targetLabel;
  String? ref1;
  String? ref2;
  int firstKey = 0;
  int width = 4;
  List<String> payloadLabels = [];
  List<int> sparseKeys = [];
  List<int> arrayValues = [];
}

class _PackedPending {
  _PackedPending(this.labels);
  final List<String> labels;
}

/// Assembles edited Smali method bodies back into DEX code items.
class SmaliAssembler {
  SmaliAssembler(this.dex);
  final DexFile dex;

  SmaliMethodBody assembleMethodBody({
    required String text,
    required int insSize,
    required int existingOutsSize,
  }) {
    final rawLines = text.split('\n');
    int? registersSize;
    int? localsCount;
    for (final raw in rawLines) {
      final line = _stripComment(raw).trim();
      if (line.startsWith('.registers ')) {
        registersSize = _parseRegCount(line.substring('.registers '.length).trim(), 0);
      } else if (line.startsWith('.locals ')) {
        localsCount = _parseRegCount(line.substring('.locals '.length).trim(), 0);
      }
    }
    if (registersSize == null && localsCount == null) {
      throw SmaliAssemblyException('Missing .registers or .locals directive');
    }
    if (registersSize == null) {
      registersSize = insSize + localsCount!;
    }
    if (registersSize < insSize) {
      throw SmaliAssemblyException('registersSize $registersSize is smaller than insSize $insSize');
    }

    final pending = <_PendingInsn>[];
    final labelPositions = <String, int>{};
    final catches = <_CatchClause>[];
    var li = 0;
    while (li < rawLines.length) {
      final lineNo = li + 1;
      var line = _stripComment(rawLines[li]).trim();
      li++;
      if (line.isEmpty) continue;
      if (line.startsWith('.method') || line.startsWith('.end method')) continue;
      if (line.startsWith('.registers') || line.startsWith('.locals')) continue;
      if (line.startsWith('.line') ||
          line.startsWith('.local') ||
          line.startsWith('.end local') ||
          line.startsWith('.prologue') ||
          line.startsWith('.epilogue') ||
          line.startsWith('.restart local') ||
          line.startsWith('.param')) {
        continue; // debug directives are ignored
      }
      // Leading labels on a line.
      while (line.startsWith(':')) {
        final m = RegExp(r'^:([A-Za-z0-9_.$]+)\s*(.*)$').firstMatch(line);
        if (m == null) throw SmaliAssemblyException('Invalid label syntax', lineNo);
        final name = m.group(1)!;
        if (labelPositions.containsKey(name)) {
          throw SmaliAssemblyException('Duplicate label :$name', lineNo);
        }
        labelPositions[name] = pending.length;
        line = m.group(2)!.trim();
        if (line.isEmpty) break;
      }
      if (line.isEmpty) continue;

      if (line.startsWith('.catch')) {
        catches.add(_parseCatch(line, lineNo));
        continue;
      }
      if (line.startsWith('.packed-switch')) {
        final first = _parseIntLiteral(line.substring('.packed-switch'.length).trim(), lineNo);
        final labels = <String>[];
        var closed = false;
        while (li < rawLines.length) {
          final lno = li + 1;
          final l = _stripComment(rawLines[li]).trim();
          li++;
          if (l.isEmpty) continue;
          if (l == '.end packed-switch') {
            closed = true;
            break;
          }
          if (!l.startsWith(':')) throw SmaliAssemblyException('Expected label in .packed-switch block', lno);
          labels.add(l.substring(1).trim());
        }
        if (!closed) throw SmaliAssemblyException('Unterminated .packed-switch block', lineNo);
        final p = _PendingInsn(lineNo, dexMnemonics['nop']!, payloadKind: 1);
        p.firstKey = first;
        p.payloadLabels = labels;
        pending.add(p);
        continue;
      }
      if (line.startsWith('.sparse-switch')) {
        final labels = <String>[];
        final keys = <int>[];
        var closed = false;
        while (li < rawLines.length) {
          final lno = li + 1;
          final l = _stripComment(rawLines[li]).trim();
          li++;
          if (l.isEmpty) continue;
          if (l == '.end sparse-switch') {
            closed = true;
            break;
          }
          final m = RegExp(r'^(.+?)\s*->\s*:([A-Za-z0-9_.$]+)$').firstMatch(l);
          if (m == null) throw SmaliAssemblyException('Expected "key -> :label" in .sparse-switch block', lno);
          keys.add(_parseIntLiteral(m.group(1)!.trim(), lno));
          labels.add(m.group(2)!);
        }
        if (!closed) throw SmaliAssemblyException('Unterminated .sparse-switch block', lineNo);
        if (keys.length != labels.length) throw SmaliAssemblyException('Sparse switch key/label mismatch', lineNo);
        final p = _PendingInsn(lineNo, dexMnemonics['nop']!, payloadKind: 2);
        p.sparseKeys = keys;
        p.payloadLabels = labels;
        pending.add(p);
        continue;
      }
      if (line.startsWith('.array-data')) {
        final widthText = line.substring('.array-data'.length).trim();
        final width = int.tryParse(widthText);
        if (width == null || ![1, 2, 4, 8].contains(width)) {
          throw SmaliAssemblyException('Invalid .array-data element width "$widthText"', lineNo);
        }
        final values = <int>[];
        var closed = false;
        while (li < rawLines.length) {
          final lno = li + 1;
          final l = _stripComment(rawLines[li]).trim();
          li++;
          if (l.isEmpty) continue;
          if (l == '.end array-data') {
            closed = true;
            break;
          }
          values.add(_parseArrayElement(l, width, lno));
        }
        if (!closed) throw SmaliAssemblyException('Unterminated .array-data block', lineNo);
        final p = _PendingInsn(lineNo, dexMnemonics['nop']!, payloadKind: 3);
        p.width = width;
        p.arrayValues = values;
        pending.add(p);
        continue;
      }
      if (line.startsWith('.')) {
        throw SmaliAssemblyException('Unsupported directive "$line"', lineNo);
      }
      pending.add(_parseInstruction(line, lineNo, registersSize, insSize));
    }

    // Collect new string literals and intern them in one batch.
    final newStrings = <String>[];
    for (final p in pending) {
      if (p.payloadKind != 0) continue;
      if (p.op.indexKind == DexIndexKind.string && p.ref1 != null) {
        newStrings.add(_unquoteSmali(p.ref1!, p.line));
      }
    }
    if (newStrings.isNotEmpty) dex.addStrings(newStrings);
    final resolver = _RefResolver(dex);

    // Build instructions (addresses assigned below).
    final insns = <DexInsn>[];
    final pendingByIndex = <int, _PendingInsn>{};
    final payloadOrdinals = <int>[];
    for (var i = 0; i < pending.length; i++) {
      final p = pending[i];
      pendingByIndex[i] = p;
      if (p.payloadKind != 0) {
        payloadOrdinals.add(i);
        if (p.payloadKind == 1) {
          insns.add(DexInsn(
            opcode: 0x100,
            format: DexFormat.f10x,
            payload: DexPackedSwitchPayload(p.firstKey, List.filled(p.payloadLabels.length, 0)),
          ));
        } else if (p.payloadKind == 2) {
          insns.add(DexInsn(
            opcode: 0x200,
            format: DexFormat.f10x,
            payload: DexSparseSwitchPayload(
              List.of(p.sparseKeys),
              List.filled(p.payloadLabels.length, 0),
            ),
          ));
        } else {
          final bytes = Uint8List(p.arrayValues.length * p.width);
          for (var k = 0; k < p.arrayValues.length; k++) {
            final v = BigInt.from(p.arrayValues[k]);
            for (var b = 0; b < p.width; b++) {
              bytes[k * p.width + b] = ((v >> (8 * b)) & BigInt.from(0xFF)).toInt();
            }
          }
          insns.add(DexInsn(
            opcode: 0x300,
            format: DexFormat.f10x,
            payload: DexFillArrayPayload(p.width, bytes),
          ));
        }
        continue;
      }
      final op = p.op;
      final insn = DexInsn(
        opcode: op.opcode,
        format: op.format,
        regs: List.of(p.regs),
        literal: p.literal,
        rangeStart: p.rangeStart,
        rangeCount: p.rangeCount,
      );
      final kind = op.indexKind;
      if (kind != DexIndexKind.none) {
        final idx = resolver.resolve(kind, p.ref1 ?? '', p.line);
        insn.index = idx;
        if (op.format == DexFormat.f45cc || op.format == DexFormat.f4rcc) {
          insn.index2 = resolver.resolve(DexIndexKind.proto, p.ref2 ?? '', p.line);
        }
      }
      insns.add(insn);
    }

    // Assign addresses.
    var pc = 0;
    final addresses = List<int>.filled(insns.length + 1, 0);
    for (var i = 0; i < insns.length; i++) {
      addresses[i] = pc;
      pc += _insnUnits(insns[i]);
    }
    addresses[insns.length] = pc;
    final labelAddresses = <String, int>{};
    labelPositions.forEach((name, pos) {
      if (pos < 0 || pos > insns.length) {
        throw SmaliAssemblyException('Label :$name points outside method');
      }
      labelAddresses[name] = addresses[pos];
    });
    int labelAddress(String name, int line) {
      final addr = labelAddresses[name];
      if (addr == null) {
        throw SmaliAssemblyException('Unknown label :$name', line);
      }
      return addr;
    }

    // Resolve branch targets and identify payload references.
    final switchBaseByPayloadOrdinal = <int, int>{};
    final payloadOrdinalByAddress = <int, int>{};
    for (final ord in payloadOrdinals) {
      payloadOrdinalByAddress[addresses[ord]] = ord;
    }
    for (var i = 0; i < insns.length; i++) {
      final p = pending[i];
      if (p.payloadKind != 0) continue;
      if (p.targetLabel != null) {
        final lname = p.targetLabel!;
        final pos = labelPositions[lname];
        if (pos == null) throw SmaliAssemblyException('Unknown label :$lname', p.line);
        final addr = labelAddress(lname, p.line);
        insns[i].target = addr;
        if (p.op.opcode == 0x2b || p.op.opcode == 0x2c || p.op.opcode == 0x26) {
          final targetOrd = pos;
          if (targetOrd < 0 || targetOrd >= insns.length || insns[targetOrd].isPayload == false) {
            throw SmaliAssemblyException('$lname is not a payload block', p.line);
          }
          if (p.op.opcode == 0x2b || p.op.opcode == 0x2c) {
            switchBaseByPayloadOrdinal.putIfAbsent(targetOrd, () => addresses[i]);
          }
        }
      }
    }

    // Fill payload branch offsets (relative to the switch instruction).
    for (final ord in payloadOrdinals) {
      final p = pending[ord];
      final insn = insns[ord];
      if (p.payloadKind == 1) {
        final packed = insn.payload as DexPackedSwitchPayload;
        final base = switchBaseByPayloadOrdinal[ord] ?? addresses[ord];
        for (var k = 0; k < p.payloadLabels.length; k++) {
          final target = labelAddress(p.payloadLabels[k], p.line);
          packed.targets[k] = target - base;
        }
      } else if (p.payloadKind == 2) {
        final sparse = insn.payload as DexSparseSwitchPayload;
        final base = switchBaseByPayloadOrdinal[ord] ?? addresses[ord];
        for (var k = 0; k < p.payloadLabels.length; k++) {
          final target = labelAddress(p.payloadLabels[k], p.line);
          sparse.targets[k] = target - base;
        }
      }
    }

    // Validate targets/offsets and register encodings.
    for (var i = 0; i < insns.length; i++) {
      final p = pending[i];
      if (p.payloadKind != 0) continue;
      _validateInsn(p, insns[i], addresses[i]);
    }

    // Assemble try/catch clauses grouped by range.
    final tries = <DexTryItem>[];
    final handlers = <DexCatchHandler>[];
    final groups = <String, List<_CatchClause>>{};
    for (final c in catches) {
      final start = labelAddress(c.startLabel, c.line);
      final end = labelAddress(c.endLabel, c.line);
      final key = '$start:$end';
      groups.putIfAbsent(key, () => []).add(c);
    }
    groups.forEach((key, clauses) {
      final parts = key.split(':');
      final start = int.parse(parts[0]);
      final end = int.parse(parts[1]);
      if (end <= start) {
        throw SmaliAssemblyException('Empty .catch range (${clauses.first.startLabel} .. ${clauses.first.endLabel})', clauses.first.line);
      }
      if (start < 0 || end > pc) {
        throw SmaliAssemblyException('Try range extends outside method code', clauses.first.line);
      }
      final typed = <(int, int)>[];
      int? catchAll;
      for (final c in clauses) {
        final hAddr = labelAddress(c.handlerLabel, c.line);
        if (c.typeName == null) {
          catchAll = hAddr;
        } else {
          final typeIdx = resolver.resolveType(c.typeName!, c.line);
          typed.add((typeIdx, hAddr));
        }
      }
      if (typed.isEmpty && catchAll == null) return;
      final handlerIndex = handlers.length;
      handlers.add(DexCatchHandler(typed: typed, catchAll: catchAll));
      tries.add(DexTryItem(startAddr: start, insnCount: end - start, handlerIndex: handlerIndex));
    });
    tries.sort((a, b) => a.startAddr.compareTo(b.startAddr));

    // Compute outs size from invoke-like instructions.
    var computedOuts = 0;
    for (final insn in insns) {
      if (insn.isPayload) continue;
      final f = insn.format;
      if (f == DexFormat.f35c || f == DexFormat.f45cc) {
        if (insn.regs.length > computedOuts) computedOuts = insn.regs.length;
      } else if (f == DexFormat.f3rc || f == DexFormat.f4rcc) {
        if (insn.rangeCount > computedOuts) computedOuts = insn.rangeCount;
      }
    }
    if (computedOuts > 255) {
      throw SmaliAssemblyException('Too many outgoing argument words ($computedOuts)');
    }
    final outs = computedOuts > existingOutsSize ? computedOuts : existingOutsSize;

    return SmaliMethodBody(
      registersSize: registersSize,
      insSize: insSize,
      outsSize: outs,
      insns: insns,
      tries: tries,
      handlers: handlers,
    );
  }

  _CatchClause _parseCatch(String line, int lineNo) {
    final isAll = line.startsWith('.catchall');
    final rest = isAll ? line.substring('.catchall'.length).trim() : line.substring('.catch'.length).trim();
    String? typeName;
    String labelPart;
    if (isAll) {
      labelPart = rest;
    } else {
      final sp = rest.indexOf(RegExp(r'\s'));
      if (sp < 0) throw SmaliAssemblyException('Invalid .catch directive', lineNo);
      typeName = rest.substring(0, sp).trim();
      labelPart = rest.substring(sp).trim();
    }
    final m = RegExp(r'^\{([^}]+)\}\s+:([A-Za-z0-9_.$]+)$').firstMatch(labelPart.trim());
    if (m == null) throw SmaliAssemblyException('Invalid .catch range/handler syntax', lineNo);
    final range = m.group(1)!.split('..');
    if (range.length != 2) throw SmaliAssemblyException('Invalid .catch range syntax', lineNo);
    String clean(String s) {
      final t = s.trim();
      if (!t.startsWith(':')) throw SmaliAssemblyException('Expected label in .catch range', lineNo);
      return t.substring(1).trim();
    }

    return _CatchClause(lineNo, typeName, clean(range[0]), clean(range[1]), m.group(2)!);
  }

  _PendingInsn _parseInstruction(String line, int lineNo, int registersSize, int insSize) {
    final firstSpace = line.indexOf(RegExp(r'\s'));
    final mnemonic = firstSpace < 0 ? line : line.substring(0, firstSpace);
    final rest = firstSpace < 0 ? '' : line.substring(firstSpace + 1).trim();
    final op = dexMnemonics[mnemonic];
    if (op == null) {
      throw SmaliAssemblyException('Unknown instruction "$mnemonic"', lineNo);
    }
    final p = _PendingInsn(lineNo, op);
    final operands = _splitOperands(rest);
    final f = op.format;

    int reg(String token) {
      final t = token.trim();
      if (t.startsWith('v') || t.startsWith('V')) {
        final n = int.tryParse(t.substring(1));
        if (n == null || n < 0) throw SmaliAssemblyException('Invalid register "$t"', lineNo);
        return n;
      }
      if (t.startsWith('p') || t.startsWith('P')) {
        final n = int.tryParse(t.substring(1));
        if (n == null || n < 0) throw SmaliAssemblyException('Invalid register "$t"', lineNo);
        if (n >= insSize) throw SmaliAssemblyException('Parameter register $t out of range (ins size $insSize)', lineNo);
        return registersSize - insSize + n;
      }
      throw SmaliAssemblyException('Invalid register "$t"', lineNo);
    }

    void expectOperands(int n) {
      if (operands.length != n) {
        throw SmaliAssemblyException('$mnemonic expects $n operand(s), found ${operands.length}', lineNo);
      }
    }

    String stripLabel(String token) {
      final t = token.trim();
      if (!t.startsWith(':')) throw SmaliAssemblyException('Expected label, found "$t"', lineNo);
      return t.substring(1).trim();
    }

    void parseRegList(String token) {
      final t = token.trim();
      if (!t.startsWith('{') || !t.endsWith('}')) {
        throw SmaliAssemblyException('Expected register list in braces, found "$t"', lineNo);
      }
      final body = t.substring(1, t.length - 1).trim();
      if (body.isEmpty) {
        p.regs = [];
        p.rangeStart = 0;
        p.rangeCount = 0;
        return;
      }
      if (body.contains('..')) {
        final parts = body.split('..');
        if (parts.length != 2) throw SmaliAssemblyException('Invalid register range "$t"', lineNo);
        final s = reg(parts[0]);
        final e = reg(parts[1]);
        if (e < s) throw SmaliAssemblyException('Register range end before start in "$t"', lineNo);
        p.rangeStart = s;
        p.rangeCount = e - s + 1;
      } else {
        p.regs = body.split(',').map((e) => reg(e)).toList();
      }
    }

    switch (f) {
      case DexFormat.f10x:
        expectOperands(0);
      case DexFormat.f12x:
        expectOperands(2);
        p.regs = [reg(operands[0]), reg(operands[1])];
      case DexFormat.f11n:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.literal = _fitSigned32OrUnsigned(_parseIntLiteral(operands[1], lineNo), 4, lineNo, operand: operands[1]);
      case DexFormat.f11x:
        expectOperands(1);
        p.regs = [reg(operands[0])];
      case DexFormat.f10t:
      case DexFormat.f20t:
      case DexFormat.f30t:
        expectOperands(1);
        p.targetLabel = stripLabel(operands[0]);
      case DexFormat.f21t:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.targetLabel = stripLabel(operands[1]);
      case DexFormat.f21s:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.literal = _fitSigned32OrUnsigned(_parseIntLiteral(operands[1], lineNo), 2, lineNo, operand: operands[1]);
      case DexFormat.f21h:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        final lit = _parseIntLiteral(operands[1], lineNo);
        if (op.opcode == 0x15) {
          if ((lit & 0xFFFF) != 0) {
            throw SmaliAssemblyException('const/high16 literal must have its low 16 bits zero: ${operands[1]}', lineNo);
          }
          if (lit < -0x80000000 || lit > 0xFFFFFFFF) {
            throw SmaliAssemblyException('const/high16 literal out of range: ${operands[1]}', lineNo);
          }
        } else {
          final low = BigInt.from(lit).toUnsigned(64) & BigInt.parse('0xffffffffffff', radix: 16);
          if (low != BigInt.zero) {
            throw SmaliAssemblyException('const-wide/high16 literal must have its low 48 bits zero: ${operands[1]}', lineNo);
          }
        }
        p.literal = lit;
      case DexFormat.f21c:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.ref1 = operands[1];
      case DexFormat.f23x:
        expectOperands(3);
        p.regs = [reg(operands[0]), reg(operands[1]), reg(operands[2])];
      case DexFormat.f22b:
        expectOperands(3);
        p.regs = [reg(operands[0]), reg(operands[1])];
        p.literal = _fitSigned32OrUnsigned(_parseIntLiteral(operands[2], lineNo), 1, lineNo, operand: operands[2]);
      case DexFormat.f22t:
        expectOperands(3);
        p.regs = [reg(operands[0]), reg(operands[1])];
        p.targetLabel = stripLabel(operands[2]);
      case DexFormat.f22s:
        expectOperands(3);
        p.regs = [reg(operands[0]), reg(operands[1])];
        p.literal = _fitSigned32OrUnsigned(_parseIntLiteral(operands[2], lineNo), 2, lineNo, operand: operands[2]);
      case DexFormat.f22c:
        expectOperands(3);
        p.regs = [reg(operands[0]), reg(operands[1])];
        p.ref1 = operands[2];
      case DexFormat.f31i:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.literal = _fitSigned32OrUnsigned(_parseIntLiteral(operands[1], lineNo), 4, lineNo, operand: operands[1]);
      case DexFormat.f31t:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.targetLabel = stripLabel(operands[1]);
      case DexFormat.f31c:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.ref1 = operands[1];
      case DexFormat.f51l:
        expectOperands(2);
        p.regs = [reg(operands[0])];
        p.literal = _parseIntLiteral(operands[1], lineNo);
      case DexFormat.f35c:
        expectOperands(2);
        parseRegList(operands[0]);
        if (p.rangeCount != 0) {
          throw SmaliAssemblyException('$mnemonic does not accept a register range; use a register list', lineNo);
        }
        p.ref1 = operands[1];
      case DexFormat.f3rc:
        expectOperands(2);
        parseRegList(operands[0]);
        p.ref1 = operands[1];
      case DexFormat.f45cc:
        expectOperands(3);
        parseRegList(operands[0]);
        p.ref1 = operands[1];
        p.ref2 = operands[2];
      case DexFormat.f4rcc:
        expectOperands(3);
        parseRegList(operands[0]);
        p.ref1 = operands[1];
        p.ref2 = operands[2];
      case DexFormat.f22x:
      case DexFormat.f32x:
        expectOperands(2);
        p.regs = [reg(operands[0]), reg(operands[1])];
    }
    return p;
  }

  void _validateInsn(_PendingInsn p, DexInsn insn, int address) {
    final f = p.op.format;
    final line = p.line;
    void checkReg(int r, int max, String label) {
      if (r < 0 || r > max) {
        throw SmaliAssemblyException('Register $label (v$r) out of range 0..$max for ${p.op.name}', line);
      }
    }

    int? rel;
    if (insn.target != null) rel = insn.target! - address;
    switch (f) {
      case DexFormat.f12x:
        checkReg(insn.regs[0], 15, 'A');
        checkReg(insn.regs[1], 15, 'B');
      case DexFormat.f11n:
        checkReg(insn.regs[0], 15, 'A');
        final lit = insn.literal ?? 0;
        if (lit < -8 || lit > 7) throw SmaliAssemblyException('${p.op.name} literal $lit out of range -8..7', line);
      case DexFormat.f11x:
        checkReg(insn.regs[0], 255, 'AA');
      case DexFormat.f10t:
        if (rel == null || rel < -128 || rel > 127) {
          throw SmaliAssemblyException('${p.op.name} target out of range (offset $rel, must fit signed 16-bit byte)', line);
        }
      case DexFormat.f20t:
        if (rel == null || rel < -32768 || rel > 32767) {
          throw SmaliAssemblyException('${p.op.name} target out of range (offset $rel)', line);
        }
      case DexFormat.f22x:
        checkReg(insn.regs[0], 255, 'AA');
        checkReg(insn.regs[1], 65535, 'BBBB');
      case DexFormat.f32x:
        checkReg(insn.regs[0], 65535, 'AAAA');
        checkReg(insn.regs[1], 65535, 'BBBB');
      case DexFormat.f21t:
        checkReg(insn.regs[0], 255, 'AA');
        if (rel == null || rel < -32768 || rel > 32767) {
          throw SmaliAssemblyException('${p.op.name} target out of range (offset $rel)', line);
        }
      case DexFormat.f21s:
        checkReg(insn.regs[0], 255, 'AA');
        final lit = insn.literal ?? 0;
        if (lit < -32768 || lit > 32767) {
          throw SmaliAssemblyException('${p.op.name} literal $lit out of range -32768..32767', line);
        }
      case DexFormat.f21h:
        checkReg(insn.regs[0], 255, 'AA');
      case DexFormat.f21c:
        checkReg(insn.regs[0], 255, 'AA');
        if ((insn.index ?? 0) > 0xFFFF) {
          throw SmaliAssemblyException('${p.op.name} index ${insn.index} does not fit in 16 bits', line);
        }
      case DexFormat.f23x:
        checkReg(insn.regs[0], 255, 'AA');
        checkReg(insn.regs[1], 255, 'BB');
        checkReg(insn.regs[2], 255, 'CC');
      case DexFormat.f22b:
        checkReg(insn.regs[0], 255, 'AA');
        checkReg(insn.regs[1], 255, 'BB');
        final lit = insn.literal ?? 0;
        if (lit < -128 || lit > 127) {
          throw SmaliAssemblyException('${p.op.name} literal $lit out of range -128..127', line);
        }
      case DexFormat.f22t:
        checkReg(insn.regs[0], 15, 'A');
        checkReg(insn.regs[1], 15, 'B');
        if (rel == null || rel < -32768 || rel > 32767) {
          throw SmaliAssemblyException('${p.op.name} target out of range (offset $rel)', line);
        }
      case DexFormat.f22s:
        checkReg(insn.regs[0], 15, 'A');
        checkReg(insn.regs[1], 15, 'B');
        final lit = insn.literal ?? 0;
        if (lit < -32768 || lit > 32767) {
          throw SmaliAssemblyException('${p.op.name} literal $lit out of range -32768..32767', line);
        }
      case DexFormat.f22c:
        checkReg(insn.regs[0], 15, 'A');
        checkReg(insn.regs[1], 15, 'B');
        if ((insn.index ?? 0) > 0xFFFF) {
          throw SmaliAssemblyException('${p.op.name} index ${insn.index} does not fit in 16 bits', line);
        }
      case DexFormat.f30t:
      case DexFormat.f31t:
        if (f == DexFormat.f31i || f == DexFormat.f31c) {
          // handled below
        }
        if (f == DexFormat.f31t) {
          checkReg(insn.regs[0], 255, 'AA');
          if (rel == null || rel < -0x80000000 || rel > 0x7FFFFFFF) {
            throw SmaliAssemblyException('${p.op.name} target out of range', line);
          }
        }
      case DexFormat.f31i:
        checkReg(insn.regs[0], 255, 'AA');
      case DexFormat.f31c:
        checkReg(insn.regs[0], 255, 'AA');
      case DexFormat.f35c:
        if (insn.regs.length > 5) {
          throw SmaliAssemblyException('${p.op.name} register list has more than 5 entries', line);
        }
        for (final r in insn.regs) {
          checkReg(r, 15, 'register');
        }
        if ((insn.index ?? 0) > 0xFFFF) {
          throw SmaliAssemblyException('${p.op.name} index ${insn.index} does not fit in 16 bits', line);
        }
      case DexFormat.f3rc:
        if (insn.rangeCount > 255) {
          throw SmaliAssemblyException('${p.op.name} register range too large (${insn.rangeCount})', line);
        }
        if (insn.rangeStart + insn.rangeCount - 1 > 65535) {
          throw SmaliAssemblyException('${p.op.name} register range exceeds v65535', line);
        }
        if ((insn.index ?? 0) > 0xFFFF) {
          throw SmaliAssemblyException('${p.op.name} index ${insn.index} does not fit in 16 bits', line);
        }
      case DexFormat.f45cc:
        if (insn.regs.length > 5) {
          throw SmaliAssemblyException('${p.op.name} register list has more than 5 entries', line);
        }
        for (final r in insn.regs) {
          checkReg(r, 15, 'register');
        }
      case DexFormat.f4rcc:
        if (insn.rangeCount > 255) {
          throw SmaliAssemblyException('${p.op.name} register range too large (${insn.rangeCount})', line);
        }
        if (insn.rangeStart + insn.rangeCount - 1 > 65535) {
          throw SmaliAssemblyException('${p.op.name} register range exceeds v65535', line);
        }
      case DexFormat.f51l:
        checkReg(insn.regs[0], 255, 'AA');
      case DexFormat.f10x:
        break;
    }
  }
}

class _RefResolver {
  _RefResolver(this.dex) {
    for (var i = 0; i < dex.types.length; i++) {
      types.putIfAbsent(dex.types[i], () => i);
    }
    for (var i = 0; i < dex.protos.length; i++) {
      protos.putIfAbsent(dex.protoDescriptor(i), () => i);
    }
    for (var i = 0; i < dex.fields.length; i++) {
      fields.putIfAbsent(dex.fieldRef(i), () => i);
    }
    for (var i = 0; i < dex.methods.length; i++) {
      methods.putIfAbsent(dex.methodRef(i), () => i);
    }
  }

  final DexFile dex;
  final Map<String, int> types = {};
  final Map<String, int> protos = {};
  final Map<String, int> fields = {};
  final Map<String, int> methods = {};

  int resolveType(String token, int line) {
    final t = token.trim();
    final idx = types[t];
    if (idx == null) {
      throw SmaliAssemblyException('Unknown type descriptor "$t" (only existing types can be referenced)', line);
    }
    return idx;
  }

  int resolve(DexIndexKind kind, String raw, int line) {
    final token = raw.trim();
    switch (kind) {
      case DexIndexKind.string:
        final s = _unquoteSmali(token, line);
        final idx = dex.strings.indexOf(s);
        if (idx < 0) throw SmaliAssemblyException('Internal error: string not interned', line);
        return idx;
      case DexIndexKind.type:
        return resolveType(token, line);
      case DexIndexKind.field:
        final idx = fields[token];
        if (idx == null) {
          throw SmaliAssemblyException('Unknown field reference "$token" (only existing fields can be referenced)', line);
        }
        return idx;
      case DexIndexKind.method:
        final idx = methods[token];
        if (idx == null) {
          throw SmaliAssemblyException('Unknown method reference "$token" (only existing methods can be referenced)', line);
        }
        return idx;
      case DexIndexKind.proto:
        final idx = protos[token];
        if (idx == null) {
          throw SmaliAssemblyException('Unknown prototype descriptor "$token"', line);
        }
        return idx;
      case DexIndexKind.callSite:
        final m = RegExp(r'^@call_site_(\d+)$').firstMatch(token);
        if (m == null) throw SmaliAssemblyException('Invalid call site reference "$token"', line);
        final idx = int.parse(m.group(1)!);
        if (idx < 0 || idx >= dex.callSites.length) {
          throw SmaliAssemblyException('Call site index $idx out of range', line);
        }
        return idx;
      case DexIndexKind.methodHandle:
        final at = token.indexOf('@');
        if (at <= 0) throw SmaliAssemblyException('Invalid method handle reference "$token"', line);
        final prefix = token.substring(0, at).trim();
        final target = token.substring(at + 1).trim();
        const kinds = {
          'static-put': (0, true),
          'static-get': (1, true),
          'instance-put': (2, true),
          'instance-get': (3, true),
          'invoke-instance': (4, false),
          'invoke-constructor': (5, false),
          'invoke-direct': (6, false),
          'invoke-static': (7, false),
          'invoke-interface': (8, false),
        };
        final k = kinds[prefix];
        if (k == null) throw SmaliAssemblyException('Unknown method handle kind "$prefix"', line);
        int targetIdx;
        if (k.$2) {
          final idx = fields[target];
          if (idx == null) throw SmaliAssemblyException('Unknown field reference "$target"', line);
          targetIdx = idx;
        } else {
          final idx = methods[target];
          if (idx == null) throw SmaliAssemblyException('Unknown method reference "$target"', line);
          targetIdx = idx;
        }
        for (var i = 0; i < dex.methodHandles.length; i++) {
          final h = dex.methodHandles[i];
          if (h.type == k.$1 && h.index == targetIdx) return i;
        }
        throw SmaliAssemblyException('Method handle "$token" is not in the method handle pool', line);
      case DexIndexKind.none:
        throw SmaliAssemblyException('Unexpected index operand', line);
    }
  }
}

// ---------------------------------------------------------------------------
// Text parsing helpers

String _stripComment(String line) {
  var inString = false;
  var escaped = false;
  for (var i = 0; i < line.length; i++) {
    final c = line[i];
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (c == r'\') {
        escaped = true;
      } else if (c == '"') {
        inString = false;
      }
    } else {
      if (c == '"') {
        inString = true;
      } else if (c == '#') {
        return line.substring(0, i);
      }
    }
  }
  return line;
}

List<String> _splitOperands(String s) {
  final out = <String>[];
  if (s.trim().isEmpty) return out;
  var depthBrace = 0;
  var depthParen = 0;
  var inString = false;
  var escaped = false;
  var start = 0;
  for (var i = 0; i < s.length; i++) {
    final c = s[i];
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (c == r'\') {
        escaped = true;
      } else if (c == '"') {
        inString = false;
      }
      continue;
    }
    if (c == '"') {
      inString = true;
    } else if (c == '{') {
      depthBrace++;
    } else if (c == '}') {
      depthBrace--;
    } else if (c == '(') {
      depthParen++;
    } else if (c == ')') {
      depthParen--;
    } else if (c == ',' && depthBrace == 0 && depthParen == 0) {
      out.add(s.substring(start, i).trim());
      start = i + 1;
    }
  }
  out.add(s.substring(start).trim());
  return out;
}

String _unquoteSmali(String token, int line) {
  final t = token.trim();
  if (t.length < 2 || !t.startsWith('"') || !t.endsWith('"')) {
    throw SmaliAssemblyException('Expected double-quoted string literal, found $t', line);
  }
  final body = t.substring(1, t.length - 1);
  final sb = StringBuffer();
  var i = 0;
  while (i < body.length) {
    final c = body[i++];
    if (c != r'\') {
      sb.write(c);
      continue;
    }
    if (i >= body.length) throw SmaliAssemblyException('Dangling escape in string literal', line);
    final e = body[i++];
    switch (e) {
      case 'n':
        sb.write('\n');
      case 'r':
        sb.write('\r');
      case 't':
        sb.write('\t');
      case 'b':
        sb.write('\b');
      case 'f':
        sb.write('\f');
      case '"':
        sb.write('"');
      case "'":
        sb.write("'");
      case r'\':
        sb.write(r'\');
      case 'u':
        if (i + 4 > body.length) throw SmaliAssemblyException('Incomplete \\u escape in string literal', line);
        final code = int.tryParse(body.substring(i, i + 4), radix: 16);
        if (code == null) throw SmaliAssemblyException('Invalid \\u escape in string literal', line);
        sb.writeCharCode(code);
        i += 4;
      default:
        throw SmaliAssemblyException('Unsupported escape \\$e in string literal', line);
    }
  }
  return sb.toString();
}

int _parseIntLiteral(String token, int line) {
  var t = token.trim();
  if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) {
    final inner = t.substring(1, t.length - 1);
    if (inner.length != 1) throw SmaliAssemblyException('Invalid character literal $t', line);
    return inner.codeUnitAt(0);
  }
  if (t.endsWith('L') || t.endsWith('l')) t = t.substring(0, t.length - 1);
  var negative = false;
  if (t.startsWith('-')) {
    negative = true;
    t = t.substring(1);
  } else if (t.startsWith('+')) {
    t = t.substring(1);
  }
  BigInt? value;
  if (t.startsWith('0x') || t.startsWith('0X')) {
    final hex = t.substring(2);
    if (hex.isEmpty || !RegExp(r'^[0-9a-fA-F]+$').hasMatch(hex)) {
      throw SmaliAssemblyException('Invalid hexadecimal literal $token', line);
    }
    value = BigInt.parse(hex, radix: 16);
  } else if (RegExp(r'^\d+$').hasMatch(t)) {
    value = BigInt.parse(t);
  } else {
    throw SmaliAssemblyException('Invalid integer literal $token', line);
  }
  if (negative) value = -value;
  // Wrap into signed 64-bit range.
  final mod = BigInt.one << 64;
  value = value % mod;
  if (value >= (BigInt.one << 63)) value -= mod;
  return value.toInt();
}

int _parseArrayElement(String token, int width, int line) {
  var t = token.trim();
  String? suffix;
  final last = t.isNotEmpty ? t[t.length - 1] : '';
  if (last == 't' || last == 's' || last == 'L' || last == 'l') {
    suffix = last.toLowerCase();
    t = t.substring(0, t.length - 1);
  }
  final v = _parseIntLiteral(t, line);
  final bits = width * 8;
  final min = -(BigInt.one << (bits - 1));
  final maxUnsigned = (BigInt.one << bits) - BigInt.one;
  final bv = BigInt.from(v);
  if (bv < min || bv > maxUnsigned) {
    throw SmaliAssemblyException('Array element $token does not fit in $width byte(s)', line);
  }
  if (suffix != null) {
    if (width == 1 && suffix != 't') throw SmaliAssemblyException('Invalid byte suffix "$suffix"', line);
    if (width == 2 && suffix != 's') throw SmaliAssemblyException('Invalid short suffix "$suffix"', line);
    if (width == 8 && suffix != 'l') throw SmaliAssemblyException('Invalid long suffix "$suffix"', line);
  }
  return v;
}

int _fitSigned32OrUnsigned(int value, int byteCount, int line, {String? operand}) {
  final bits = byteCount * 8;
  final min = -(BigInt.one << (bits - 1));
  final maxUnsigned = (BigInt.one << bits) - BigInt.one;
  final bv = BigInt.from(value);
  if (bv < min || bv > maxUnsigned) {
    throw SmaliAssemblyException(
        'Literal ${operand ?? value} does not fit in ${byteCount * 8}-bit signed/unsigned range', line);
  }
  if (bv > maxUnsigned - (BigInt.one << (bits - 1))) {
    // Convert two's-complement unsigned representation to signed.
    return (bv - (BigInt.one << bits)).toInt();
  }
  return value;
}

int _parseRegCount(String token, int line) {
  final n = int.tryParse(token);
  if (n == null || n < 0 || n > 65535) {
    throw SmaliAssemblyException('Invalid register count "$token"', line == 0 ? null : line);
  }
  return n;
}

/// Convenience wrapper: parses and assembles a method body, replacing the
/// method's code in [dex]. Returns an error string instead of throwing.
String? applySmaliMethodBody(DexFile dex, DexEncodedMethod method, String body) {
  final old = method.code;
  if (old == null) return 'Method has no code item to edit';
  try {
    final result = SmaliAssembler(dex).assembleMethodBody(
      text: body,
      insSize: old.insSize,
      existingOutsSize: old.outsSize,
    );
    method.code = result.toCode();
    return null;
  } on SmaliAssemblyException catch (e) {
    return e.toString();
  }
}

/// Exposed helper for tests/UI.
String encodeSmaliMethodBody(DexFile dex, DexEncodedMethod method) {
  return disassembleSmaliMethodBody(dex, method);
}

/// UTF-8 helper used when saving disassembly text.
Uint8List smaliUtf8(String text) => Uint8List.fromList(utf8.encode(text));
