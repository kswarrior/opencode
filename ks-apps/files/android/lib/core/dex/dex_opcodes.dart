import 'dart:typed_data';

// Dalvik bytecode instruction formats and opcode table.
//
// The opcode layout follows the public Dalvik bytecode specification. The
// structure of the table was adapted from Craft Anything's `dex_ops` module
// (Apache-2.0 / MIT); see docs/CRAFT_ANYTHING_REUSE.md.

enum DexFormat {
  f10x,
  f12x,
  f11n,
  f11x,
  f10t,
  f20t,
  f22x,
  f21t,
  f21s,
  f21h,
  f21c,
  f23x,
  f22b,
  f22t,
  f22s,
  f22c,
  f30t,
  f32x,
  f31i,
  f31t,
  f31c,
  f35c,
  f3rc,
  f45cc,
  f4rcc,
  f51l;

  int get units => switch (this) {
        f10x || f12x || f11n || f11x || f10t => 1,
        f20t ||
        f22x ||
        f21t ||
        f21s ||
        f21h ||
        f21c ||
        f23x ||
        f22b ||
        f22t ||
        f22s ||
        f22c =>
          2,
        f30t || f32x || f31i || f31t || f31c || f35c || f3rc => 3,
        f45cc || f4rcc => 4,
        f51l => 5,
      };
}

enum DexIndexKind { none, string, type, field, method, callSite, methodHandle, proto }

class DexOpInfo {
  const DexOpInfo(this.opcode, this.name, this.format, [this.indexKind = DexIndexKind.none]);
  final int opcode;
  final String name;
  final DexFormat format;
  final DexIndexKind indexKind;
}

const int _opUnused = 0x3e;

List<DexOpInfo>? _tableCache;

List<DexOpInfo> get dexOpcodeTable => _tableCache ??= _buildOpcodeTable();

const _payloadInfo = DexOpInfo(-1, 'payload', DexFormat.f10x);

Map<String, DexOpInfo>? _byNameCache;

Map<String, DexOpInfo> get dexMnemonics => _byNameCache ??= {
      for (final op in dexOpcodeTable)
        if (op.opcode != _opUnused && !op.name.startsWith('unused')) op.name: op,
    };

List<DexOpInfo> _buildOpcodeTable() {
  final t = List<DexOpInfo?>.filled(256, null);
  void set(int op, String name, DexFormat f, [DexIndexKind k = DexIndexKind.none]) {
    t[op] = DexOpInfo(op, name, f, k);
  }

  set(0x00, 'nop', DexFormat.f10x);
  set(0x01, 'move', DexFormat.f12x);
  set(0x02, 'move/from16', DexFormat.f22x);
  set(0x03, 'move/16', DexFormat.f32x);
  set(0x04, 'move-wide', DexFormat.f12x);
  set(0x05, 'move-wide/from16', DexFormat.f22x);
  set(0x06, 'move-wide/16', DexFormat.f32x);
  set(0x07, 'move-object', DexFormat.f12x);
  set(0x08, 'move-object/from16', DexFormat.f22x);
  set(0x09, 'move-object/16', DexFormat.f32x);
  set(0x0a, 'move-result', DexFormat.f11x);
  set(0x0b, 'move-result-wide', DexFormat.f11x);
  set(0x0c, 'move-result-object', DexFormat.f11x);
  set(0x0d, 'move-exception', DexFormat.f11x);
  set(0x0e, 'return-void', DexFormat.f10x);
  set(0x0f, 'return', DexFormat.f11x);
  set(0x10, 'return-wide', DexFormat.f11x);
  set(0x11, 'return-object', DexFormat.f11x);
  set(0x12, 'const/4', DexFormat.f11n);
  set(0x13, 'const/16', DexFormat.f21s);
  set(0x14, 'const', DexFormat.f31i);
  set(0x15, 'const/high16', DexFormat.f21h);
  set(0x16, 'const-wide/16', DexFormat.f21s);
  set(0x17, 'const-wide/32', DexFormat.f31i);
  set(0x18, 'const-wide', DexFormat.f51l);
  set(0x19, 'const-wide/high16', DexFormat.f21h);
  set(0x1a, 'const-string', DexFormat.f21c, DexIndexKind.string);
  set(0x1b, 'const-string/jumbo', DexFormat.f31c, DexIndexKind.string);
  set(0x1c, 'const-class', DexFormat.f21c, DexIndexKind.type);
  set(0x1d, 'monitor-enter', DexFormat.f11x);
  set(0x1e, 'monitor-exit', DexFormat.f11x);
  set(0x1f, 'check-cast', DexFormat.f21c, DexIndexKind.type);
  set(0x20, 'instance-of', DexFormat.f22c, DexIndexKind.type);
  set(0x21, 'array-length', DexFormat.f12x);
  set(0x22, 'new-instance', DexFormat.f21c, DexIndexKind.type);
  set(0x23, 'new-array', DexFormat.f22c, DexIndexKind.type);
  set(0x24, 'filled-new-array', DexFormat.f35c, DexIndexKind.type);
  set(0x25, 'filled-new-array/range', DexFormat.f3rc, DexIndexKind.type);
  set(0x26, 'fill-array-data', DexFormat.f31t);
  set(0x27, 'throw', DexFormat.f11x);
  set(0x28, 'goto', DexFormat.f10t);
  set(0x29, 'goto/16', DexFormat.f20t);
  set(0x2a, 'goto/32', DexFormat.f30t);
  set(0x2b, 'packed-switch', DexFormat.f31t);
  set(0x2c, 'sparse-switch', DexFormat.f31t);

  const cmp = ['cmpl-float', 'cmpg-float', 'cmpl-double', 'cmpg-double', 'cmp-long'];
  for (var i = 0; i < cmp.length; i++) {
    set(0x2d + i, cmp[i], DexFormat.f23x);
  }
  const if2 = ['if-eq', 'if-ne', 'if-lt', 'if-ge', 'if-gt', 'if-le'];
  for (var i = 0; i < if2.length; i++) {
    set(0x32 + i, if2[i], DexFormat.f22t);
  }
  const ifz = ['if-eqz', 'if-nez', 'if-ltz', 'if-gez', 'if-gtz', 'if-lez'];
  for (var i = 0; i < ifz.length; i++) {
    set(0x38 + i, ifz[i], DexFormat.f21t);
  }

  const arr = [
    'aget', 'aget-wide', 'aget-object', 'aget-boolean', 'aget-byte', 'aget-char', 'aget-short',
    'aput', 'aput-wide', 'aput-object', 'aput-boolean', 'aput-byte', 'aput-char', 'aput-short',
  ];
  for (var i = 0; i < arr.length; i++) {
    set(0x44 + i, arr[i], DexFormat.f23x);
  }
  const ifield = [
    'iget', 'iget-wide', 'iget-object', 'iget-boolean', 'iget-byte', 'iget-char', 'iget-short',
    'iput', 'iput-wide', 'iput-object', 'iput-boolean', 'iput-byte', 'iput-char', 'iput-short',
  ];
  for (var i = 0; i < ifield.length; i++) {
    set(0x52 + i, ifield[i], DexFormat.f22c, DexIndexKind.field);
  }
  const sfield = [
    'sget', 'sget-wide', 'sget-object', 'sget-boolean', 'sget-byte', 'sget-char', 'sget-short',
    'sput', 'sput-wide', 'sput-object', 'sput-boolean', 'sput-byte', 'sput-char', 'sput-short',
  ];
  for (var i = 0; i < sfield.length; i++) {
    set(0x60 + i, sfield[i], DexFormat.f21c, DexIndexKind.field);
  }
  const invoke = ['invoke-virtual', 'invoke-super', 'invoke-direct', 'invoke-static', 'invoke-interface'];
  for (var i = 0; i < invoke.length; i++) {
    set(0x6e + i, invoke[i], DexFormat.f35c, DexIndexKind.method);
    set(0x74 + i, '${invoke[i]}/range', DexFormat.f3rc, DexIndexKind.method);
  }
  const unops = [
    'neg-int', 'not-int', 'neg-long', 'not-long', 'neg-float', 'neg-double',
    'int-to-long', 'int-to-float', 'int-to-double', 'long-to-int', 'long-to-float',
    'long-to-double', 'float-to-int', 'float-to-long', 'float-to-double', 'double-to-int',
    'double-to-long', 'double-to-float', 'int-to-byte', 'int-to-char', 'int-to-short',
  ];
  const binops = [
    'add-int', 'sub-int', 'mul-int', 'div-int', 'rem-int', 'and-int', 'or-int', 'xor-int',
    'shl-int', 'shr-int', 'ushr-int',
    'add-long', 'sub-long', 'mul-long', 'div-long', 'rem-long', 'and-long', 'or-long', 'xor-long',
    'shl-long', 'shr-long', 'ushr-long',
    'add-float', 'sub-float', 'mul-float', 'div-float', 'rem-float',
    'add-double', 'sub-double', 'mul-double', 'div-double', 'rem-double',
  ];
  for (var i = 0; i < unops.length; i++) {
    set(0x7b + i, unops[i], DexFormat.f12x);
  }
  for (var i = 0; i < binops.length; i++) {
    set(0x90 + i, binops[i], DexFormat.f23x);
    set(0xb0 + i, '${binops[i]}/2addr', DexFormat.f12x);
  }
  const lit16 = ['add-int/lit16', 'rsub-int', 'mul-int/lit16', 'div-int/lit16', 'rem-int/lit16', 'and-int/lit16', 'or-int/lit16', 'xor-int/lit16'];
  for (var i = 0; i < lit16.length; i++) {
    set(0xd0 + i, lit16[i], DexFormat.f22s);
  }
  const lit8 = [
    'add-int/lit8', 'rsub-int/lit8', 'mul-int/lit8', 'div-int/lit8', 'rem-int/lit8',
    'and-int/lit8', 'or-int/lit8', 'xor-int/lit8', 'shl-int/lit8', 'shr-int/lit8', 'ushr-int/lit8',
  ];
  for (var i = 0; i < lit8.length; i++) {
    set(0xd8 + i, lit8[i], DexFormat.f22b);
  }
  set(0xfa, 'invoke-polymorphic', DexFormat.f45cc, DexIndexKind.method);
  set(0xfb, 'invoke-polymorphic/range', DexFormat.f4rcc, DexIndexKind.method);
  set(0xfc, 'invoke-custom', DexFormat.f35c, DexIndexKind.callSite);
  set(0xfd, 'invoke-custom/range', DexFormat.f3rc, DexIndexKind.callSite);
  set(0xfe, 'const-method-handle', DexFormat.f21c, DexIndexKind.methodHandle);
  set(0xff, 'const-method-type', DexFormat.f21c, DexIndexKind.proto);

  for (var i = 0; i < 256; i++) {
    t[i] ??= DexOpInfo(i, 'unused', DexFormat.f10x);
  }
  return t.cast<DexOpInfo>();
}

bool isPayloadIdentifier(int unit) => unit == 0x0100 || unit == 0x0200 || unit == 0x0300;

/// Packed-switch payload.
class DexPackedSwitchPayload {
  DexPackedSwitchPayload(this.firstKey, this.targets);
  final int firstKey;

  /// Branch offsets relative to the referencing switch instruction address.
  List<int> targets;
}

/// Sparse-switch payload.
class DexSparseSwitchPayload {
  DexSparseSwitchPayload(this.keys, this.targets);
  List<int> keys;
  List<int> targets;
}

/// Fill-array-data payload.
class DexFillArrayPayload {
  DexFillArrayPayload(this.elementWidth, this.data) : count = data.length ~/ elementWidth;
  final int elementWidth;
  final Uint8List data;
  final int count;
}

/// One decoded Dalvik instruction (or payload pseudo-instruction).
class DexInsn {
  DexInsn({
    required this.opcode,
    required this.format,
    this.address = 0,
    List<int>? regs,
    this.literal,
    this.target,
    this.index,
    this.index2,
    this.rangeStart = 0,
    this.rangeCount = 0,
    this.payload,
  }) : regs = regs ?? [];

  int opcode;
  DexFormat format;
  int address;
  List<int> regs;
  int? literal;
  int? target;
  int? index;
  int? index2;
  int rangeStart;
  int rangeCount;
  Object? payload;

  DexOpInfo get info => opcode <= 0xff ? dexOpcodeTable[opcode] : _payloadInfo;
  String get name => switch (opcode) {
        0x100 => 'packed-switch-payload',
        0x200 => 'sparse-switch-payload',
        0x300 => 'fill-array-data-payload',
        _ => info.name,
      };
  bool get isPayload => opcode >= 0x0100;
  int get size => info.format.units;

  DexInsn copy() => DexInsn(
        opcode: opcode,
        format: format,
        address: address,
        regs: List.of(regs),
        literal: literal,
        target: target,
        index: index,
        index2: index2,
        rangeStart: rangeStart,
        rangeCount: rangeCount,
        payload: payload is DexPackedSwitchPayload
            ? DexPackedSwitchPayload((payload as DexPackedSwitchPayload).firstKey, List.of((payload as DexPackedSwitchPayload).targets))
            : payload is DexSparseSwitchPayload
                ? DexSparseSwitchPayload(List.of((payload as DexSparseSwitchPayload).keys), List.of((payload as DexSparseSwitchPayload).targets))
                : payload is DexFillArrayPayload
                    ? DexFillArrayPayload((payload as DexFillArrayPayload).elementWidth,
                        Uint8List.fromList((payload as DexFillArrayPayload).data))
                    : payload,
      );
}

/// Decodes a Dalvik `insns` array into instructions and payloads.
List<DexInsn> decodeDexInsns(Uint16List units) {
  final out = <DexInsn>[];
  var pc = 0;
  int u(int i) => i < units.length ? units[i] : 0;
  int u32(int i) => u(i) | (u(i + 1) << 16);
  int s32(int i) => _signExtend(u32(i), 32);
  int s16(int v) => v >= 0x8000 ? v - 0x10000 : v;
  int s8(int v) => v >= 0x80 ? v - 0x100 : v;
  int s4(int v) => v >= 8 ? v - 16 : v;

  while (pc < units.length) {
    final w0 = units[pc];
    final ident = w0;
    if (ident == 0x0100) {
      final size = u(pc + 1);
      final firstKey = s32(pc + 2);
      final targets = <int>[];
      for (var i = 0; i < size; i++) {
        targets.add(s32(pc + 4 + i * 2));
      }
      final len = size * 2 + 4;
      out.add(DexInsn(
        opcode: 0x100,
        format: DexFormat.f10x,
        address: pc,
        payload: DexPackedSwitchPayload(firstKey, targets),
      ));
      pc += len;
      continue;
    }
    if (ident == 0x0200) {
      final size = u(pc + 1);
      final keys = <int>[];
      final targets = <int>[];
      for (var i = 0; i < size; i++) {
        keys.add(s32(pc + 2 + i * 2));
      }
      for (var i = 0; i < size; i++) {
        targets.add(s32(pc + 2 + size * 2 + i * 2));
      }
      out.add(DexInsn(
        opcode: 0x200,
        format: DexFormat.f10x,
        address: pc,
        payload: DexSparseSwitchPayload(keys, targets),
      ));
      pc += 2 + size * 4;
      continue;
    }
    if (ident == 0x0300) {
      final width = u(pc + 1);
      final count = u32(pc + 2);
      final bytes = width * count;
      final unitsLen = (bytes + 1) ~/ 2 + 4;
      final data = Uint8List(bytes);
      for (var i = 0; i < bytes; i++) {
        final word = u(pc + 4 + i ~/ 2);
        data[i] = (i.isEven ? word : word >> 8) & 0xFF;
      }
      if (width == 1 || width == 2 || width == 4 || width == 8) {
        out.add(DexInsn(
          opcode: 0x300,
          format: DexFormat.f10x,
          address: pc,
          payload: DexFillArrayPayload(width, data),
        ));
        pc += unitsLen;
        continue;
      }
      // Unknown payload identifier shape: stop to avoid runaway loops.
      break;
    }
    if (ident > 0xFF) {
      // Invalid code unit; stop decoding rather than reading garbage forever.
      out.add(DexInsn(opcode: 0x00, format: DexFormat.f10x, address: pc));
      pc += 1;
      continue;
    }
    final op = dexOpcodeTable[ident];
    final f = op.format;
    final insn = DexInsn(opcode: ident, format: f, address: pc);
    switch (f) {
      case DexFormat.f10x:
        break;
      case DexFormat.f12x:
        insn.regs = [(w0 >> 8) & 0xF, (w0 >> 12) & 0xF];
      case DexFormat.f11n:
        insn.regs = [(w0 >> 8) & 0xF];
        insn.literal = s4((w0 >> 12) & 0xF);
      case DexFormat.f11x:
        insn.regs = [(w0 >> 8) & 0xFF];
      case DexFormat.f10t:
        insn.target = pc + s8((w0 >> 8) & 0xFF);
      case DexFormat.f20t:
        insn.target = pc + s16(u(pc + 1));
      case DexFormat.f22x:
        insn.regs = [(w0 >> 8) & 0xFF, u(pc + 1)];
      case DexFormat.f21t:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.target = pc + s16(u(pc + 1));
      case DexFormat.f21s:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.literal = s16(u(pc + 1));
      case DexFormat.f21h:
        insn.regs = [(w0 >> 8) & 0xFF];
        final raw = u(pc + 1);
        insn.literal = ident == 0x19 ? s32(raw << 16) << 32 : s32(raw << 16);
        if (ident == 0x15 || ident == 0x19) {
          // Keep the full shifted literal value.
          insn.literal = ident == 0x19 ? (s16(raw) << 48) : (s16(raw) << 16);
        }
      case DexFormat.f21c:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.index = u(pc + 1);
      case DexFormat.f23x:
        insn.regs = [(w0 >> 8) & 0xFF, u(pc + 1) & 0xFF, (u(pc + 1) >> 8) & 0xFF];
      case DexFormat.f22b:
        insn.regs = [(w0 >> 8) & 0xFF, u(pc + 1) & 0xFF];
        insn.literal = s8((u(pc + 1) >> 8) & 0xFF);
      case DexFormat.f22t:
        insn.regs = [(w0 >> 8) & 0xF, (w0 >> 12) & 0xF];
        insn.target = pc + s16(u(pc + 1));
      case DexFormat.f22s:
        insn.regs = [(w0 >> 8) & 0xF, (w0 >> 12) & 0xF];
        insn.literal = s16(u(pc + 1));
      case DexFormat.f22c:
        insn.regs = [(w0 >> 8) & 0xF, (w0 >> 12) & 0xF];
        insn.index = u(pc + 1);
      case DexFormat.f30t:
        insn.target = pc + s32(pc + 1);
      case DexFormat.f32x:
        insn.regs = [u(pc + 1), u(pc + 2)];
      case DexFormat.f31i:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.literal = s32(pc + 1);
      case DexFormat.f31t:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.target = pc + s32(pc + 1);
      case DexFormat.f31c:
        insn.regs = [(w0 >> 8) & 0xFF];
        insn.index = u32(pc + 1);
      case DexFormat.f35c:
        final count = (w0 >> 12) & 0xF;
        final g = (w0 >> 8) & 0xF;
        final w2 = u(pc + 2);
        final c = w2 & 0xF;
        final d = (w2 >> 4) & 0xF;
        final e = (w2 >> 8) & 0xF;
        final ff = (w2 >> 12) & 0xF;
        final all = [c, d, e, ff, g];
        insn.regs = all.sublist(0, count > 5 ? 5 : count);
        insn.index = u(pc + 1);
      case DexFormat.f3rc:
        insn.rangeCount = (w0 >> 8) & 0xFF;
        insn.index = u(pc + 1);
        insn.rangeStart = u(pc + 2);
      case DexFormat.f45cc:
        final count = (w0 >> 12) & 0xF;
        final g = (w0 >> 8) & 0xF;
        final w2 = u(pc + 2);
        final all = [w2 & 0xF, (w2 >> 4) & 0xF, (w2 >> 8) & 0xF, (w2 >> 12) & 0xF, g];
        insn.regs = all.sublist(0, count > 5 ? 5 : count);
        insn.index = u(pc + 1);
        insn.index2 = u(pc + 3);
      case DexFormat.f4rcc:
        insn.rangeCount = (w0 >> 8) & 0xFF;
        insn.index = u(pc + 1);
        insn.rangeStart = u(pc + 2);
        insn.index2 = u(pc + 3);
      case DexFormat.f51l:
        insn.regs = [(w0 >> 8) & 0xFF];
        final lo = u32(pc + 1);
        final hi = u32(pc + 3);
        insn.literal = _signExtend(lo | (hi << 32), 64);
    }
    out.add(insn);
    pc += f.units;
  }
  return out;
}

/// Encodes instructions back into a `insns` code-unit list.
Uint16List encodeDexInsns(List<DexInsn> insns) {
  // First compute addresses.
  var pc = 0;
  for (final insn in insns) {
    insn.address = pc;
    pc += insn.isPayload ? _payloadUnits(insn) : insn.format.units;
  }
  final total = pc;
  final out = Uint16List(total);
  void put(int at, int value) {
    if (at >= 0 && at < total) out[at] = value & 0xFFFF;
  }

  for (final insn in insns) {
    final a = insn.address;
    if (insn.opcode == 0x100) {
      final p = insn.payload as DexPackedSwitchPayload;
      put(a, 0x0100);
      put(a + 1, p.targets.length);
      put(a + 2, p.firstKey);
      put(a + 3, p.firstKey >> 16);
      for (var i = 0; i < p.targets.length; i++) {
        put(a + 4 + i * 2, p.targets[i]);
        put(a + 5 + i * 2, p.targets[i] >> 16);
      }
      continue;
    }
    if (insn.opcode == 0x200) {
      final p = insn.payload as DexSparseSwitchPayload;
      put(a, 0x0200);
      put(a + 1, p.keys.length);
      for (var i = 0; i < p.keys.length; i++) {
        put(a + 2 + i * 2, p.keys[i]);
        put(a + 3 + i * 2, p.keys[i] >> 16);
      }
      final base = a + 2 + p.keys.length * 2;
      for (var i = 0; i < p.targets.length; i++) {
        put(base + i * 2, p.targets[i]);
        put(base + i * 2 + 1, p.targets[i] >> 16);
      }
      continue;
    }
    if (insn.opcode == 0x300) {
      final p = insn.payload as DexFillArrayPayload;
      put(a, 0x0300);
      put(a + 1, p.elementWidth);
      put(a + 2, p.count);
      put(a + 3, p.count >> 16);
      for (var i = 0; i < p.data.length; i++) {
        final idx = a + 4 + i ~/ 2;
        if (i.isEven) {
          put(idx, p.data[i]);
        } else {
          put(idx, out[idx] | (p.data[i] << 8));
        }
      }
      continue;
    }
    final f = insn.format;
    final op = insn.opcode;
    final regs = insn.regs;
    int r(int i) => i < regs.length ? regs[i] : 0;
    switch (f) {
      case DexFormat.f10x:
        put(a, op);
      case DexFormat.f12x:
        put(a, op | (r(0) << 8) | (r(1) << 12));
      case DexFormat.f11n:
        put(a, op | (r(0) << 8) | ((insn.literal ?? 0) & 0xF) << 12);
      case DexFormat.f11x:
        put(a, op | (r(0) << 8));
      case DexFormat.f10t:
        put(a, op | (((insn.target ?? 0) - a) & 0xFF) << 8);
      case DexFormat.f20t:
        put(a, op);
        put(a + 1, (insn.target ?? 0) - a);
      case DexFormat.f22x:
        put(a, op | (r(0) << 8));
        put(a + 1, r(1));
      case DexFormat.f21t:
        put(a, op | (r(0) << 8));
        put(a + 1, (insn.target ?? 0) - a);
      case DexFormat.f21s:
        put(a, op | (r(0) << 8));
        put(a + 1, insn.literal ?? 0);
      case DexFormat.f21h:
        put(a, op | (r(0) << 8));
        final lit = insn.literal ?? 0;
        put(a + 1, op == 0x19 ? (lit >> 48) & 0xFFFF : (lit >> 16) & 0xFFFF);
      case DexFormat.f21c:
        put(a, op | (r(0) << 8));
        put(a + 1, insn.index ?? 0);
      case DexFormat.f23x:
        put(a, op | (r(0) << 8));
        put(a + 1, r(1) | (r(2) << 8));
      case DexFormat.f22b:
        put(a, op | (r(0) << 8));
        put(a + 1, r(1) | (((insn.literal ?? 0) & 0xFF) << 8));
      case DexFormat.f22t:
        put(a, op | (r(0) << 8) | (r(1) << 12));
        put(a + 1, (insn.target ?? 0) - a);
      case DexFormat.f22s:
        put(a, op | (r(0) << 8) | (r(1) << 12));
        put(a + 1, insn.literal ?? 0);
      case DexFormat.f22c:
        put(a, op | (r(0) << 8) | (r(1) << 12));
        put(a + 1, insn.index ?? 0);
      case DexFormat.f30t:
        put(a, op);
        final rel = (insn.target ?? 0) - a;
        put(a + 1, rel);
        put(a + 2, rel >> 16);
      case DexFormat.f32x:
        put(a, op);
        put(a + 1, r(0));
        put(a + 2, r(1));
      case DexFormat.f31i:
        put(a, op | (r(0) << 8));
        final lit = insn.literal ?? 0;
        put(a + 1, lit);
        put(a + 2, lit >> 16);
      case DexFormat.f31t:
        put(a, op | (r(0) << 8));
        final rel = (insn.target ?? 0) - a;
        put(a + 1, rel);
        put(a + 2, rel >> 16);
      case DexFormat.f31c:
        put(a, op | (r(0) << 8));
        final idx = insn.index ?? 0;
        put(a + 1, idx);
        put(a + 2, idx >> 16);
      case DexFormat.f35c:
        final count = regs.length;
        put(a, op | ((count & 0xF) << 12) | ((count > 4 ? r(4) : 0) << 8));
        put(a + 1, insn.index ?? 0);
        put(a + 2, r(0) | (r(1) << 4) | (r(2) << 8) | (r(3) << 12));
      case DexFormat.f3rc:
        put(a, op | ((insn.rangeCount & 0xFF) << 8));
        put(a + 1, insn.index ?? 0);
        put(a + 2, insn.rangeStart);
      case DexFormat.f45cc:
        final count = regs.length;
        put(a, op | ((count & 0xF) << 12) | ((count > 4 ? r(4) : 0) << 8));
        put(a + 1, insn.index ?? 0);
        put(a + 2, r(0) | (r(1) << 4) | (r(2) << 8) | (r(3) << 12));
        put(a + 3, insn.index2 ?? 0);
      case DexFormat.f4rcc:
        put(a, op | ((insn.rangeCount & 0xFF) << 8));
        put(a + 1, insn.index ?? 0);
        put(a + 2, insn.rangeStart);
        put(a + 3, insn.index2 ?? 0);
      case DexFormat.f51l:
        put(a, op | (r(0) << 8));
        final lo = (insn.literal ?? 0) & 0xFFFFFFFF;
        final hi = ((insn.literal ?? 0) >> 32) & 0xFFFFFFFF;
        put(a + 1, lo);
        put(a + 2, lo >> 16);
        put(a + 3, hi);
        put(a + 4, hi >> 16);
    }
  }
  return out;
}

int _payloadUnits(DexInsn insn) {
  if (insn.opcode == 0x100) {
    final p = insn.payload as DexPackedSwitchPayload;
    return p.targets.length * 2 + 4;
  }
  if (insn.opcode == 0x200) {
    final p = insn.payload as DexSparseSwitchPayload;
    return p.keys.length * 4 + 2;
  }
  if (insn.opcode == 0x300) {
    final p = insn.payload as DexFillArrayPayload;
    return (p.data.length + 1) ~/ 2 + 4;
  }
  return 1;
}

int _signExtend(int value, int bits) {
  final mask = 1 << (bits - 1);
  return (value & (mask - 1)) - (value & mask);
}
