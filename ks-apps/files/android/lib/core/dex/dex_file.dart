import 'dart:convert';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;

import '../binary/bytes.dart';
import 'dex_opcodes.dart';

// ---------------------------------------------------------------------------
// Access flags

const int accPublic = 0x0001;
const int accPrivate = 0x0002;
const int accProtected = 0x0004;
const int accStatic = 0x0008;
const int accFinal = 0x0010;
const int accSynchronized = 0x0020;
const int accVolatile = 0x0040;
const int accBridge = 0x0040;
const int accTransient = 0x0080;
const int accVarargs = 0x0080;
const int accNative = 0x0100;
const int accInterface = 0x0200;
const int accAbstract = 0x0400;
const int accStrict = 0x0800;
const int accSynthetic = 0x1000;
const int accAnnotation = 0x2000;
const int accEnum = 0x4000;
const int accConstructor = 0x10000;
const int accDeclaredSynchronized = 0x20000;

const int dexNoIndex = 0xFFFFFFFF;

String dexClassAccessFlags(int flags) {
  final s = <String>[];
  if ((flags & accPublic) != 0) s.add('public');
  if ((flags & accPrivate) != 0) s.add('private');
  if ((flags & accProtected) != 0) s.add('protected');
  if ((flags & accStatic) != 0) s.add('static');
  if ((flags & accFinal) != 0) s.add('final');
  if ((flags & accSynchronized) != 0) s.add('synchronized');
  if ((flags & accVolatile) != 0) s.add('volatile');
  if ((flags & accTransient) != 0) s.add('transient');
  if ((flags & accNative) != 0) s.add('native');
  if ((flags & accInterface) != 0) s.add('interface');
  if ((flags & accAbstract) != 0) s.add('abstract');
  if ((flags & accStrict) != 0) s.add('strictfp');
  if ((flags & accSynthetic) != 0) s.add('synthetic');
  if ((flags & accAnnotation) != 0) s.add('annotation');
  if ((flags & accEnum) != 0) s.add('enum');
  if ((flags & accConstructor) != 0) s.add('constructor');
  if ((flags & accDeclaredSynchronized) != 0) s.add('declared-synchronized');
  return s.join(' ');
}

String dexFieldAccessFlags(int flags) {
  final s = <String>[];
  if ((flags & accPublic) != 0) s.add('public');
  if ((flags & accPrivate) != 0) s.add('private');
  if ((flags & accProtected) != 0) s.add('protected');
  if ((flags & accStatic) != 0) s.add('static');
  if ((flags & accFinal) != 0) s.add('final');
  if ((flags & accVolatile) != 0) s.add('volatile');
  if ((flags & accTransient) != 0) s.add('transient');
  if ((flags & accSynthetic) != 0) s.add('synthetic');
  if ((flags & accEnum) != 0) s.add('enum');
  return s.join(' ');
}

String dexMethodAccessFlags(int flags) {
  final s = <String>[];
  if ((flags & accPublic) != 0) s.add('public');
  if ((flags & accPrivate) != 0) s.add('private');
  if ((flags & accProtected) != 0) s.add('protected');
  if ((flags & accStatic) != 0) s.add('static');
  if ((flags & accFinal) != 0) s.add('final');
  if ((flags & accSynchronized) != 0) s.add('synchronized');
  if ((flags & accBridge) != 0) s.add('bridge');
  if ((flags & accVarargs) != 0) s.add('varargs');
  if ((flags & accNative) != 0) s.add('native');
  if ((flags & accAbstract) != 0) s.add('abstract');
  if ((flags & accStrict) != 0) s.add('strictfp');
  if ((flags & accSynthetic) != 0) s.add('synthetic');
  if ((flags & accConstructor) != 0) s.add('constructor');
  if ((flags & accDeclaredSynchronized) != 0) s.add('declared-synchronized');
  return s.join(' ');
}

// ---------------------------------------------------------------------------
// Model classes

class DexProto {
  DexProto({required this.shortyIdx, required this.returnTypeIdx, required this.parameterTypeIdx});
  int shortyIdx;
  int returnTypeIdx;
  List<int> parameterTypeIdx;
}

class DexFieldId {
  DexFieldId({required this.classIdx, required this.typeIdx, required this.nameIdx});
  final int classIdx;
  final int typeIdx;
  int nameIdx;
}

class DexMethodId {
  DexMethodId({required this.classIdx, required this.protoIdx, required this.nameIdx});
  final int classIdx;
  final int protoIdx;
  int nameIdx;
}

class DexEncodedField {
  DexEncodedField({required this.fieldIdx, required this.accessFlags});
  final int fieldIdx;
  int accessFlags;
}

class DexEncodedMethod {
  DexEncodedMethod({required this.methodIdx, required this.accessFlags, this.code});
  final int methodIdx;
  int accessFlags;
  DexCode? code;
}

class DexCatchHandler {
  DexCatchHandler({required this.typed, this.catchAll});
  /// `(typeIdx, address)` pairs.
  List<(int, int)> typed;

  /// Catch-all address, or null when there is no catch-all handler.
  int? catchAll;
}

class DexTryItem {
  DexTryItem({required this.startAddr, required this.insnCount, required this.handlerIndex});
  int startAddr;
  int insnCount;
  int handlerIndex;
}

class DexDebugOp {
  DexDebugOp(this.opcode, [List<int>? args]) : args = args ?? [];
  final int opcode;
  final List<int> args;
}

class DexDebugInfo {
  DexDebugInfo({this.lineStart = 1, List<int>? parameterNames, List<DexDebugOp>? ops})
      : parameterNames = parameterNames ?? [],
        ops = ops ?? [];
  int lineStart;

  /// ULEBp1 values: 0 means no name, otherwise string index + 1.
  List<int> parameterNames;
  List<DexDebugOp> ops;
}

class DexCode {
  DexCode({
    required this.registersSize,
    required this.insSize,
    required this.outsSize,
    required this.insns,
    this.tries = const [],
    this.handlers = const [],
    this.debugInfo,
  });

  int registersSize;
  int insSize;
  int outsSize;
  List<DexInsn> insns;
  List<DexTryItem> tries;
  List<DexCatchHandler> handlers;
  DexDebugInfo? debugInfo;

  /// Total word registers occupied by method parameters (including `this`).
  int get parameterWords {
    var words = 0;
    // Filled in by DexFile when needed; default keeps original ins size.
    return words;
  }
}

class DexAnnotationItem {
  DexAnnotationItem({required this.visibility, required this.annotation});
  int visibility; // 0=build, 1=runtime, 2=system
  DexEncodedAnnotation annotation;
}

class DexAnnotationSet {
  DexAnnotationSet(this.items);
  List<DexAnnotationItem> items;
}

class DexAnnotationSetRef {
  DexAnnotationSetRef(this.sets);
  List<DexAnnotationSet> sets;
}

class DexAnnotationsDirectory {
  DexAnnotationsDirectory({
    this.classAnnotations,
    List<(int, DexAnnotationSet)>? fieldAnnotations,
    List<(int, DexAnnotationSet)>? methodAnnotations,
    List<(int, DexAnnotationSetRef)>? parameterAnnotations,
  })  : fieldAnnotations = fieldAnnotations ?? [],
        methodAnnotations = methodAnnotations ?? [],
        parameterAnnotations = parameterAnnotations ?? [];
  DexAnnotationSet? classAnnotations;
  List<(int, DexAnnotationSet)> fieldAnnotations;
  List<(int, DexAnnotationSet)> methodAnnotations;
  List<(int, DexAnnotationSetRef)> parameterAnnotations;
}

class DexEncodedAnnotation {
  DexEncodedAnnotation({required this.typeIdx, List<(int, DexEncodedValue)>? elements})
      : elements = elements ?? [];
  int typeIdx;
  List<(int, DexEncodedValue)> elements;
}

class DexEncodedValue {
  DexEncodedValue(this.type, {this.intValue = 0, this.boolValue = false, this.array, this.annotation});
  int type;
  int intValue;
  bool boolValue;
  List<DexEncodedValue>? array;
  DexEncodedAnnotation? annotation;

  DexEncodedValue copy() => DexEncodedValue(
        type,
        intValue: intValue,
        boolValue: boolValue,
        array: array?.map((e) => e.copy()).toList(),
        annotation: annotation == null
            ? null
            : DexEncodedAnnotation(
                typeIdx: annotation!.typeIdx,
                elements: annotation!.elements.map((e) => (e.$1, e.$2.copy())).toList(),
              ),
      );
}

class DexClassDef {
  DexClassDef({
    required this.classIdx,
    required this.accessFlags,
    required this.superclassIdx,
    List<int>? interfaces,
    this.sourceFileIdx = dexNoIndex,
    this.annotations,
    List<DexEncodedField>? staticFields,
    List<DexEncodedField>? instanceFields,
    List<DexEncodedMethod>? directMethods,
    List<DexEncodedMethod>? virtualMethods,
    this.staticValues,
  })  : interfaces = interfaces ?? [],
        staticFields = staticFields ?? [],
        instanceFields = instanceFields ?? [],
        directMethods = directMethods ?? [],
        virtualMethods = virtualMethods ?? [];

  int classIdx;
  int accessFlags;
  int superclassIdx;
  List<int> interfaces;
  int sourceFileIdx;
  DexAnnotationsDirectory? annotations;
  List<DexEncodedField> staticFields;
  List<DexEncodedField> instanceFields;
  List<DexEncodedMethod> directMethods;
  List<DexEncodedMethod> virtualMethods;
  List<DexEncodedValue>? staticValues;

  Iterable<DexEncodedMethod> get allMethods => [...directMethods, ...virtualMethods];
}

class DexCallSite {
  DexCallSite(this.values);
  List<DexEncodedValue> values;
}

class DexMethodHandle {
  DexMethodHandle(this.type, this.index);
  final int type;
  final int index;
}

/// Parsed DEX file with structural editing support.
class DexFile {
  DexFile({
    required this.version,
    required this.strings,
    required this.types,
    required this.protos,
    required this.fields,
    required this.methods,
    required this.classes,
    List<DexCallSite>? callSites,
    List<DexMethodHandle>? methodHandles,
    this.hiddenApiRaw,
    this.linkRaw,
    this.originalChecksum,
  })  : callSites = callSites ?? [],
        methodHandles = methodHandles ?? [];

  String version; // "035", "037", "038", "039", "040"
  List<String> strings;
  List<String> types;
  List<DexProto> protos;
  List<DexFieldId> fields;
  List<DexMethodId> methods;
  List<DexClassDef> classes;
  List<DexCallSite> callSites;
  List<DexMethodHandle> methodHandles;
  Uint8List? hiddenApiRaw;
  Uint8List? linkRaw;
  int? originalChecksum;

  String stringAt(int idx) => idx >= 0 && idx < strings.length ? strings[idx] : '<string#$idx>';
  String typeName(int idx) => idx == dexNoIndex ? '?' : (idx >= 0 && idx < types.length ? types[idx] : '<type#$idx>');

  String protoDescriptor(int protoIdx) {
    if (protoIdx < 0 || protoIdx >= protos.length) return '()V';
    final p = protos[protoIdx];
    return '(${p.parameterTypeIdx.map(typeName).join()})${typeName(p.returnTypeIdx)}';
  }

  String shortyFor(int protoIdx) {
    if (protoIdx < 0 || protoIdx >= protos.length) return 'V';
    final p = protos[protoIdx];
    final sb = StringBuffer();
    String shortOf(String desc) {
      if (desc.isEmpty) return 'V';
      final c = desc[0];
      return c == '[' || c == 'L' ? 'L' : c;
    }

    sb.write(shortOf(typeName(p.returnTypeIdx)));
    for (final t in p.parameterTypeIdx) {
      sb.write(shortOf(typeName(t)));
    }
    return sb.toString();
  }

  String fieldRef(int idx) {
    if (idx < 0 || idx >= fields.length) return '<field#$idx>';
    final f = fields[idx];
    return '${typeName(f.classIdx)}->${stringAt(f.nameIdx)}:${typeName(f.typeIdx)}';
  }

  String methodRef(int idx) {
    if (idx < 0 || idx >= methods.length) return '<method#$idx>';
    final m = methods[idx];
    return '${typeName(m.classIdx)}->${stringAt(m.nameIdx)}${protoDescriptor(m.protoIdx)}';
  }

  DexClassDef? classByDescriptor(String descriptor) {
    final ti = types.indexOf(descriptor);
    if (ti < 0) return null;
    for (final c in classes) {
      if (c.classIdx == ti) return c;
    }
    return null;
  }

  // -------------------------------------------------------------------------
  // Parsing

  static DexFile parse(Uint8List bytes) {
    final r = ByteReader(bytes, label: 'DEX');
    if (bytes.length < 0x70) {
      throw BinaryFormatException('DEX file is too small (${bytes.length} bytes)');
    }
    final magic = String.fromCharCodes(bytes.sublist(0, 8));
    if (!magic.startsWith('dex\n') || bytes[7] != 0) {
      throw BinaryFormatException('Not a DEX file (bad magic)');
    }
    final version = String.fromCharCodes(bytes.sublist(4, 7));
    if (r.u32(0x28) != 0x12345678) {
      throw BinaryFormatException('Unsupported DEX endianness (reverse endian DEX is not supported)');
    }
    // Magic "dex\n" + 3-byte version + NUL: verify first 8 bytes more strictly.
    if (bytes[0] != 0x64 || bytes[1] != 0x65 || bytes[2] != 0x78 || bytes[3] != 0x0A) {
      throw BinaryFormatException('Not a DEX file (bad magic)');
    }
    final fileSize = r.u32(0x20);
    if (fileSize > bytes.length || fileSize < 0x70) {
      throw BinaryFormatException('DEX header declares invalid file size $fileSize (actual ${bytes.length})');
    }
    final headerSize = r.u32(0x24);
    if (headerSize != 0x70) {
      throw BinaryFormatException('Unexpected DEX header size 0x${headerSize.toRadixString(16)}');
    }

    final stringIdsSize = r.u32(0x38);
    final stringIdsOff = r.u32(0x3c);
    final typeIdsSize = r.u32(0x40);
    final typeIdsOff = r.u32(0x44);
    final protoIdsSize = r.u32(0x48);
    final protoIdsOff = r.u32(0x4c);
    final fieldIdsSize = r.u32(0x50);
    final fieldIdsOff = r.u32(0x54);
    final methodIdsSize = r.u32(0x58);
    final methodIdsOff = r.u32(0x5c);
    final classDefsSize = r.u32(0x60);
    final classDefsOff = r.u32(0x64);
    final mapOff = r.u32(0x34);

    void checkTable(String name, int off, int count, int entrySize) {
      if (count == 0) {
        if (off != 0 && off > fileSize) {
          throw BinaryFormatException('$name offset out of range');
        }
        return;
      }
      if (off < 0x70 || off + count * entrySize > fileSize) {
        throw BinaryFormatException('$name table out of range (off=0x${off.toRadixString(16)}, count=$count)');
      }
    }

    checkTable('string_ids', stringIdsOff, stringIdsSize, 4);
    checkTable('type_ids', typeIdsOff, typeIdsSize, 4);
    checkTable('proto_ids', protoIdsOff, protoIdsSize, 12);
    checkTable('field_ids', fieldIdsOff, fieldIdsSize, 8);
    checkTable('method_ids', methodIdsOff, methodIdsSize, 8);
    checkTable('class_defs', classDefsOff, classDefsSize, 32);

    // Strings.
    final strings = <String>[];
    for (var i = 0; i < stringIdsSize; i++) {
      final dataOff = r.u32(stringIdsOff + i * 4);
      if (dataOff >= fileSize) throw BinaryFormatException('String #$i data offset out of range');
      final (_, p) = r.uleb128(dataOff);
      var end = p;
      while (end < fileSize && bytes[end] != 0) {
        end++;
      }
      if (end >= fileSize) throw BinaryFormatException('Unterminated string data #$i');
      strings.add(decodeMutf8(Uint8List.sublistView(bytes, p, end)));
    }

    // Types.
    final types = <String>[];
    for (var i = 0; i < typeIdsSize; i++) {
      final descIdx = r.u32(typeIdsOff + i * 4);
      types.add(stringAtIdx(strings, descIdx));
    }

    // Protos.
    List<int> readTypeList(int off, int limit) {
      if (off == 0) return [];
      if (off + 4 > limit) throw BinaryFormatException('Type list out of range', off);
      final count = r.u32(off);
      if (off + 4 + count * 2 > limit) throw BinaryFormatException('Type list extends past file', off);
      return List<int>.generate(count, (i) => r.u16(off + 4 + i * 2));
    }

    final protos = <DexProto>[];
    for (var i = 0; i < protoIdsSize; i++) {
      final base = protoIdsOff + i * 12;
      final shortyIdx = r.u32(base);
      final retIdx = r.u32(base + 4);
      final paramsOff = r.u32(base + 8);
      protos.add(DexProto(
        shortyIdx: shortyIdx,
        returnTypeIdx: retIdx,
        parameterTypeIdx: readTypeList(paramsOff, fileSize),
      ));
    }

    final fields = <DexFieldId>[];
    for (var i = 0; i < fieldIdsSize; i++) {
      final base = fieldIdsOff + i * 8;
      fields.add(DexFieldId(classIdx: r.u16(base), typeIdx: r.u16(base + 2), nameIdx: r.u32(base + 4)));
    }

    final methods = <DexMethodId>[];
    for (var i = 0; i < methodIdsSize; i++) {
      final base = methodIdsOff + i * 8;
      methods.add(DexMethodId(classIdx: r.u16(base), protoIdx: r.u16(base + 2), nameIdx: r.u32(base + 4)));
    }

    // Helper that does not depend on DexFile instance state yet.
    DexCode? parseCode(int codeOff) {
      if (codeOff == 0) return null;
      if (codeOff + 16 > fileSize) throw BinaryFormatException('Code item out of range', codeOff);
      final regs = r.u16(codeOff);
      final ins = r.u16(codeOff + 2);
      final outs = r.u16(codeOff + 4);
      final triesSize = r.u16(codeOff + 6);
      final debugOff = r.u32(codeOff + 8);
      final insnsSize = r.u32(codeOff + 12);
      if (codeOff + 16 + insnsSize * 2 > fileSize) {
        throw BinaryFormatException('Instruction array extends past file', codeOff);
      }
      final units = Uint16List(insnsSize);
      for (var i = 0; i < insnsSize; i++) {
        units[i] = r.u16(codeOff + 16 + i * 2);
      }
      var p = codeOff + 16 + insnsSize * 2;
      if (triesSize > 0 && insnsSize.isOdd) p += 2;
      final tryItems = <DexTryItem>[];
      final rawTries = <(int, int, int)>[];
      for (var i = 0; i < triesSize; i++) {
        if (p + 8 > fileSize) throw BinaryFormatException('Try item extends past file', p);
        rawTries.add((r.u32(p), r.u16(p + 4), r.u16(p + 6)));
        p += 8;
      }
      final handlers = <DexCatchHandler>[];
      if (triesSize > 0) {
        final handlerListBase = p;
        var listCount = 0;
        int q;
        (listCount, q) = r.uleb128(handlerListBase);
        final offMap = <int, int>{};
        for (var i = 0; i < listCount; i++) {
          final rel = q - handlerListBase;
          var size;
          (size, q) = r.sleb128(q);
          final typed = <(int, int)>[];
          final count = size.abs();
          for (var j = 0; j < count; j++) {
            int typeIdx, addr;
            (typeIdx, q) = r.uleb128(q);
            (addr, q) = r.uleb128(q);
            typed.add((typeIdx, addr));
          }
          int? catchAll;
          if (size <= 0) {
            int ca;
            (ca, q) = r.uleb128(q);
            catchAll = ca;
          }
          offMap[rel] = handlers.length;
          handlers.add(DexCatchHandler(typed: typed, catchAll: catchAll));
        }
        for (final (start, count, handlerOff) in rawTries) {
          tryItems.add(DexTryItem(
            startAddr: start,
            insnCount: count,
            handlerIndex: offMap[handlerOff] ?? 0,
          ));
        }
      }
      DexDebugInfo? debug;
      if (debugOff != 0) {
        debug = _parseDebugInfo(r, debugOff, fileSize);
      }
      return DexCode(
        registersSize: regs,
        insSize: ins,
        outsSize: outs,
        insns: decodeDexInsns(units),
        tries: tryItems,
        handlers: handlers,
        debugInfo: debug,
      );
    }

    // Class definitions.
    final classes = <DexClassDef>[];
    final annotationsCache = <int, DexAnnotationsDirectory?>{};
    final codeCache = <int, DexCode?>{};
    final encodedArrayCache = <int, List<DexEncodedValue>?>{};

    DexAnnotationsDirectory? parseAnnotationsDirectory(int off) {
      if (off == 0) return null;
      if (annotationsCache.containsKey(off)) return annotationsCache[off];
      if (off + 16 > fileSize) throw BinaryFormatException('Annotations directory out of range', off);
      final classSetOff = r.u32(off);
      final fieldsSize = r.u32(off + 4);
      final methodsSize = r.u32(off + 8);
      final paramsSize = r.u32(off + 12);
      var p = off + 16;
      final fieldAnns = <(int, DexAnnotationSet)>[];
      for (var i = 0; i < fieldsSize; i++) {
        if (p + 8 > fileSize) throw BinaryFormatException('Field annotation out of range', p);
        fieldAnns.add((r.u32(p), parseAnnotationSet(r.u32(p + 4))));
        p += 8;
      }
      final methodAnns = <(int, DexAnnotationSet)>[];
      for (var i = 0; i < methodsSize; i++) {
        if (p + 8 > fileSize) throw BinaryFormatException('Method annotation out of range', p);
        methodAnns.add((r.u32(p), parseAnnotationSet(r.u32(p + 4))));
        p += 8;
      }
      final paramAnns = <(int, DexAnnotationSetRef)>[];
      for (var i = 0; i < paramsSize; i++) {
        if (p + 8 > fileSize) throw BinaryFormatException('Parameter annotation out of range', p);
        paramAnns.add((r.u32(p), parseAnnotationSetRef(r.u32(p + 4))));
        p += 8;
      }
      final dir = DexAnnotationsDirectory(
        classAnnotations: classSetOff == 0 ? null : parseAnnotationSet(classSetOff),
        fieldAnnotations: fieldAnns,
        methodAnnotations: methodAnns,
        parameterAnnotations: paramAnns,
      );
      annotationsCache[off] = dir;
      return dir;
    }

    DexAnnotationSet parseAnnotationSet(int off) {
      if (off == 0) return DexAnnotationSet([]);
      if (off + 4 > fileSize) throw BinaryFormatException('Annotation set out of range', off);
      final count = r.u32(off);
      final items = <DexAnnotationItem>[];
      for (var i = 0; i < count; i++) {
        if (off + 4 + i * 4 + 4 > fileSize) throw BinaryFormatException('Annotation set entry out of range', off);
        final itemOff = r.u32(off + 4 + i * 4);
        if (itemOff == 0) continue;
        if (itemOff + 1 > fileSize) throw BinaryFormatException('Annotation item out of range', itemOff);
        final visibility = r.u8(itemOff);
        final (ann, _) = decodeEncodedAnnotation(r, itemOff + 1, fileSize);
        items.add(DexAnnotationItem(visibility: visibility, annotation: ann));
      }
      return DexAnnotationSet(items);
    }

    DexAnnotationSetRef parseAnnotationSetRef(int off) {
      if (off == 0) return DexAnnotationSetRef([]);
      if (off + 4 > fileSize) throw BinaryFormatException('Annotation set ref list out of range', off);
      final count = r.u32(off);
      final sets = <DexAnnotationSet>[];
      for (var i = 0; i < count; i++) {
        if (off + 4 + i * 4 + 4 > fileSize) throw BinaryFormatException('Annotation set ref out of range', off);
        sets.add(parseAnnotationSet(r.u32(off + 4 + i * 4)));
      }
      return DexAnnotationSetRef(sets);
    }

    List<DexEncodedValue>? parseEncodedArrayAt(int off) {
      if (off == 0) return null;
      if (encodedArrayCache.containsKey(off)) return encodedArrayCache[off];
      final (vals, _) = decodeEncodedArray(r, off, fileSize);
      encodedArrayCache[off] = vals;
      return vals;
    }

    for (var i = 0; i < classDefsSize; i++) {
      final base = classDefsOff + i * 32;
      final classIdx = r.u32(base);
      final accessFlags = r.u32(base + 4);
      final superclassIdx = r.u32(base + 8);
      final interfacesOff = r.u32(base + 12);
      final sourceFileIdx = r.u32(base + 16);
      final annotationsOff = r.u32(base + 20);
      final classDataOff = r.u32(base + 24);
      final staticValuesOff = r.u32(base + 28);
      final staticFields = <DexEncodedField>[];
      final instanceFields = <DexEncodedField>[];
      final directMethods = <DexEncodedMethod>[];
      final virtualMethods = <DexEncodedMethod>[];

      if (classDataOff != 0) {
        if (classDataOff + 4 > fileSize) throw BinaryFormatException('Class data out of range', classDataOff);
        var p = classDataOff;
        int sf, inf, dm, vm;
        (sf, p) = r.uleb128(p);
        (inf, p) = r.uleb128(p);
        (dm, p) = r.uleb128(p);
        (vm, p) = r.uleb128(p);
        if (sf > 1000000 || inf > 1000000 || dm > 1000000 || vm > 1000000) {
          throw BinaryFormatException('Unreasonable class data counts at 0x${classDataOff.toRadixString(16)}');
        }
        var running = 0;
        for (var j = 0; j < sf; j++) {
          int diff, flags;
          (diff, p) = r.uleb128(p);
          (flags, p) = r.uleb128(p);
          running += diff;
          staticFields.add(DexEncodedField(fieldIdx: running, accessFlags: flags));
        }
        running = 0;
        for (var j = 0; j < inf; j++) {
          int diff, flags;
          (diff, p) = r.uleb128(p);
          (flags, p) = r.uleb128(p);
          running += diff;
          instanceFields.add(DexEncodedField(fieldIdx: running, accessFlags: flags));
        }
        running = 0;
        for (var j = 0; j < dm; j++) {
          int diff, flags, codeOff;
          (diff, p) = r.uleb128(p);
          (flags, p) = r.uleb128(p);
          (codeOff, p) = r.uleb128(p);
          running += diff;
          DexCode? code;
          if (codeOff == 0) {
            code = null;
          } else if (codeCache.containsKey(codeOff)) {
            code = codeCache[codeOff];
          } else {
            code = parseCode(codeOff);
            codeCache[codeOff] = code;
          }
          directMethods.add(DexEncodedMethod(methodIdx: running, accessFlags: flags, code: code));
        }
        running = 0;
        for (var j = 0; j < vm; j++) {
          int diff, flags, codeOff;
          (diff, p) = r.uleb128(p);
          (flags, p) = r.uleb128(p);
          (codeOff, p) = r.uleb128(p);
          running += diff;
          DexCode? code;
          if (codeOff == 0) {
            code = null;
          } else if (codeCache.containsKey(codeOff)) {
            code = codeCache[codeOff];
          } else {
            code = parseCode(codeOff);
            codeCache[codeOff] = code;
          }
          virtualMethods.add(DexEncodedMethod(methodIdx: running, accessFlags: flags, code: code));
        }
      }
      classes.add(DexClassDef(
        classIdx: classIdx,
        accessFlags: accessFlags,
        superclassIdx: superclassIdx,
        interfaces: readTypeList(interfacesOff, fileSize),
        sourceFileIdx: sourceFileIdx,
        annotations: parseAnnotationsDirectory(annotationsOff),
        staticFields: staticFields,
        instanceFields: instanceFields,
        directMethods: directMethods,
        virtualMethods: virtualMethods,
        staticValues: parseEncodedArrayAt(staticValuesOff),
      ));
    }

    // Map list: hidden API flags, call sites and method handles.
    Uint8List? hiddenApiRaw;
    final callSites = <DexCallSite>[];
    final methodHandles = <DexMethodHandle>[];
    if (mapOff != 0 && mapOff + 4 <= fileSize) {
      final count = r.u32(mapOff);
      for (var i = 0; i < count; i++) {
        final e = mapOff + 4 + i * 12;
        if (e + 12 > fileSize) break;
        final type = r.u16(e);
        final size = r.u32(e + 4);
        final off = r.u32(e + 8);
        if (type == 0x0007 && size > 0 && off + size * 4 <= fileSize) {
          for (var j = 0; j < size; j++) {
            final arrOff = r.u32(off + j * 4);
            final vals = parseEncodedArrayAt(arrOff) ?? [];
            callSites.add(DexCallSite(vals));
          }
        } else if (type == 0x0008 && size > 0 && off + size * 8 <= fileSize) {
          for (var j = 0; j < size; j++) {
            final base = off + j * 8;
            methodHandles.add(DexMethodHandle(r.u16(base), r.u16(base + 4)));
          }
        } else if (type == 0xF000 && size > 0 && off + size * 4 <= fileSize) {
          hiddenApiRaw = Uint8List.fromList(Uint8List.sublistView(bytes, off, off + size * 4));
        }
      }
    }

    final linkSize = r.u32(0x2c);
    final linkOff = r.u32(0x30);
    Uint8List? linkRaw;
    if (linkSize > 0 && linkOff + linkSize <= fileSize) {
      linkRaw = Uint8List.fromList(Uint8List.sublistView(bytes, linkOff, linkOff + linkSize));
    }

    return DexFile(
      version: version,
      strings: strings,
      types: types,
      protos: protos,
      fields: fields,
      methods: methods,
      classes: classes,
      callSites: callSites,
      methodHandles: methodHandles,
      hiddenApiRaw: hiddenApiRaw,
      linkRaw: linkRaw,
      originalChecksum: r.u32(8),
    );
  }

  static String stringAtIdx(List<String> strings, int idx) {
    if (idx < 0 || idx >= strings.length) throw BinaryFormatException('Invalid string index $idx');
    return strings[idx];
  }

  static DexDebugInfo _parseDebugInfo(ByteReader r, int off, int fileSize) {
    var p = off;
    int lineStart;
    (lineStart, p) = r.uleb128(p);
    int paramCount;
    (paramCount, p) = r.uleb128(p);
    final params = <int>[];
    for (var i = 0; i < paramCount; i++) {
      int v;
      (v, p) = r.uleb128(p);
      params.add(v);
    }
    final ops = <DexDebugOp>[];
    var guard = 0;
    while (p < fileSize && guard++ < 10000000) {
      final op = r.u8(p++);
      if (op == 0x00) break;
      if (op == 0x01) {
        int a;
        (a, p) = r.uleb128(p);
        ops.add(DexDebugOp(0x01, [a]));
      } else if (op == 0x02) {
        int a;
        (a, p) = r.sleb128(p);
        ops.add(DexDebugOp(0x02, [a]));
      } else if (op == 0x03) {
        int reg, name, type;
        (reg, p) = r.uleb128(p);
        (name, p) = r.uleb128(p);
        (type, p) = r.uleb128(p);
        ops.add(DexDebugOp(0x03, [reg, name, type]));
      } else if (op == 0x04) {
        int reg, name, type, sig;
        (reg, p) = r.uleb128(p);
        (name, p) = r.uleb128(p);
        (type, p) = r.uleb128(p);
        (sig, p) = r.uleb128(p);
        ops.add(DexDebugOp(0x04, [reg, name, type, sig]));
      } else if (op == 0x05 || op == 0x06) {
        int a;
        (a, p) = r.uleb128(p);
        ops.add(DexDebugOp(op, [a]));
      } else if (op == 0x07 || op == 0x08) {
        ops.add(DexDebugOp(op));
      } else if (op == 0x09) {
        int a;
        (a, p) = r.uleb128(p);
        ops.add(DexDebugOp(0x09, [a]));
      } else {
        ops.add(DexDebugOp(op));
      }
    }
    return DexDebugInfo(lineStart: lineStart, parameterNames: params, ops: ops);
  }

  // -------------------------------------------------------------------------
  // Encoded values

  static (DexEncodedValue, int) decodeEncodedValue(ByteReader r, int pos, int limit) {
    if (pos >= limit) throw BinaryFormatException('Encoded value out of range', pos);
    final header = r.u8(pos);
    final type = header & 0x1F;
    final arg = header >> 5;
    var p = pos + 1;
    int readUnsigned(int size) {
      if (p + size > limit) throw BinaryFormatException('Encoded value extends past limit', p);
      var v = 0;
      for (var i = 0; i < size; i++) {
        v |= r.u8(p + i) << (8 * i);
      }
      p += size;
      return v;
    }

    switch (type) {
      case 0x00: // byte
        final v = readUnsigned(1);
        return (DexEncodedValue(type, intValue: v >= 0x80 ? v - 0x100 : v), p);
      case 0x02: // short
        final v = readUnsigned(arg + 1);
        final bits = (arg + 1) * 8;
        final sign = 1 << (bits - 1);
        return (DexEncodedValue(type, intValue: (v & (sign - 1)) - (v & sign)), p);
      case 0x03: // char
        return (DexEncodedValue(type, intValue: readUnsigned(arg + 1)), p);
      case 0x04: // int
        final v = readUnsigned(arg + 1);
        final bits = (arg + 1) * 8;
        final sign = 1 << (bits - 1);
        return (DexEncodedValue(type, intValue: (v & (sign - 1)) - (v & sign)), p);
      case 0x06: // long
        final v = readUnsigned(arg + 1);
        final bits = (arg + 1) * 8;
        if (bits >= 64) {
          return (DexEncodedValue(type, intValue: v), p);
        }
        final sign = 1 << (bits - 1);
        return (DexEncodedValue(type, intValue: (v & (sign - 1)) - (v & sign)), p);
      case 0x10: // float (right-zero-extended)
        final v = readUnsigned(arg + 1);
        final size = arg + 1;
        return (DexEncodedValue(type, intValue: (v << ((4 - size) * 8)) & 0xFFFFFFFF), p);
      case 0x11: // double
        final v = readUnsigned(arg + 1);
        final size = arg + 1;
        final shifted = size >= 8 ? v : (v << ((8 - size) * 8));
        return (DexEncodedValue(type, intValue: shifted), p);
      case 0x15: // method type
      case 0x16: // method handle
      case 0x17: // string
      case 0x18: // type
      case 0x19: // field
      case 0x1A: // method
      case 0x1B: // enum
        return (DexEncodedValue(type, intValue: readUnsigned(arg + 1)), p);
      case 0x1C: // array
        final (vals, next) = decodeEncodedArray(r, pos + 1, limit);
        return (DexEncodedValue(type, array: vals), next);
      case 0x1D: // annotation
        final (ann, next) = decodeEncodedAnnotation(r, pos + 1, limit);
        return (DexEncodedValue(type, annotation: ann), next);
      case 0x1E: // null
        return (DexEncodedValue(type), p);
      case 0x1F: // boolean
        return (DexEncodedValue(type, boolValue: arg != 0), p);
      default:
        throw BinaryFormatException('Unknown encoded value type 0x${type.toRadixString(16)}', pos);
    }
  }

  static (List<DexEncodedValue>, int) decodeEncodedArray(ByteReader r, int pos, int limit) {
    int count;
    int p;
    (count, p) = r.uleb128(pos);
    if (count > 10000000) throw BinaryFormatException('Unreasonable encoded array size', pos);
    final vals = <DexEncodedValue>[];
    for (var i = 0; i < count; i++) {
      final (v, next) = decodeEncodedValue(r, p, limit);
      vals.add(v);
      p = next;
    }
    return (vals, p);
  }

  static (DexEncodedAnnotation, int) decodeEncodedAnnotation(ByteReader r, int pos, int limit) {
    int typeIdx, size, p;
    (typeIdx, p) = r.uleb128(pos);
    (size, p) = r.uleb128(p);
    if (size > 1000000) throw BinaryFormatException('Unreasonable annotation size', pos);
    final elements = <(int, DexEncodedValue)>[];
    for (var i = 0; i < size; i++) {
      int nameIdx;
      (nameIdx, p) = r.uleb128(p);
      final (v, next) = decodeEncodedValue(r, p, limit);
      elements.add((nameIdx, v));
      p = next;
    }
    return (DexEncodedAnnotation(typeIdx: typeIdx, elements: elements), p);
  }

  // -------------------------------------------------------------------------
  // Editing helpers

  /// Adds [newStrings] to the string pool, keeping it sorted and remapping
  /// every string index in the model (names, const-string, debug info, ...).
  /// Returns a map from each requested string to its resulting index.
  Map<String, int> addStrings(Iterable<String> newStrings) {
    final existing = <String, int>{};
    for (var i = 0; i < strings.length; i++) {
      existing[strings[i]] = i;
    }
    final toAdd = <String>{};
    for (final s in newStrings) {
      if (!existing.containsKey(s)) toAdd.add(s);
    }
    if (toAdd.isEmpty) {
      return {for (final s in newStrings) s: existing[s] ?? -1};
    }
    final all = <String>[...strings, ...toAdd]..sort();
    final newIndex = <String, int>{};
    for (var i = 0; i < all.length; i++) {
      newIndex[all[i]] = i;
    }
    final remap = List<int>.generate(strings.length, (i) => newIndex[strings[i]]!);
    _applyStringRemap(remap);
    strings = all;
    return {for (final s in newStrings) s: newIndex[s]!};
  }

  int internString(String s) {
    final idx = strings.indexOf(s);
    if (idx >= 0) return idx;
    return addStrings([s])[s]!;
  }

  void _applyStringRemap(List<int> remap) {
    int m(int idx) => idx >= 0 && idx < remap.length ? remap[idx] : idx;
    int mp1(int v) => v == 0 ? 0 : m(v - 1) + 1;

    for (final p in protos) {
      p.shortyIdx = m(p.shortyIdx);
    }
    for (final f in fields) {
      f.nameIdx = m(f.nameIdx);
    }
    for (final md in methods) {
      md.nameIdx = m(md.nameIdx);
    }

    void remapValue(DexEncodedValue v) {
      if (v.type == 0x17) {
        v.intValue = m(v.intValue);
      } else if (v.type == 0x1C && v.array != null) {
        for (final e in v.array!) {
          remapValue(e);
        }
      } else if (v.type == 0x1D && v.annotation != null) {
        remapAnnotation(v.annotation!);
      }
    }

    void remapAnnotation(DexEncodedAnnotation a) {
      for (final e in a.elements) {
        final (nameIdx, value) = e;
        // Replace tuple with remapped name index.
        final pos = a.elements.indexOf(e);
        a.elements[pos] = (m(nameIdx), value);
        remapValue(value);
      }
    }

    for (final c in classes) {
      if (c.sourceFileIdx != dexNoIndex) c.sourceFileIdx = m(c.sourceFileIdx);
      if (c.staticValues != null) {
        for (final v in c.staticValues!) {
          remapValue(v);
        }
      }
      final dir = c.annotations;
      if (dir != null) {
        void remapSet(DexAnnotationSet s) {
          for (final item in s.items) {
            remapAnnotation(item.annotation);
          }
        }

        if (dir.classAnnotations != null) remapSet(dir.classAnnotations!);
        for (final (_, s) in dir.fieldAnnotations) {
          remapSet(s);
        }
        for (final (_, s) in dir.methodAnnotations) {
          remapSet(s);
        }
        for (final (_, r) in dir.parameterAnnotations) {
          for (final s in r.sets) {
            remapSet(s);
          }
        }
      }
      for (final method in c.allMethods) {
        final code = method.code;
        if (code == null) continue;
        for (final insn in code.insns) {
          if ((insn.opcode == 0x1a || insn.opcode == 0x1b) && insn.index != null) {
            insn.index = m(insn.index!);
          }
        }
        final dbg = code.debugInfo;
        if (dbg != null) {
          for (var i = 0; i < dbg.parameterNames.length; i++) {
            dbg.parameterNames[i] = mp1(dbg.parameterNames[i]);
          }
          for (final op in dbg.ops) {
            if (op.opcode == 0x03) {
              op.args[1] = mp1(op.args[1]);
              op.args[2] = mp1(op.args[2]);
            } else if (op.opcode == 0x04) {
              op.args[1] = mp1(op.args[1]);
              op.args[2] = mp1(op.args[2]);
              op.args[3] = mp1(op.args[3]);
            } else if (op.opcode == 0x09) {
              op.args[0] = mp1(op.args[0]);
            }
          }
        }
      }
    }
    for (final cs in callSites) {
      for (final v in cs.values) {
        remapValue(v);
      }
    }
  }

  // -------------------------------------------------------------------------
  // Writing

  Uint8List write() {
    final stringData = strings.map(_encodeStringData).toList();
    final stringOffsets = List<int>.filled(strings.length, 0);

    // Collect code items (one per distinct DexCode instance) and debug items.
    final codeList = <DexCode>[];
    final codeOffsets = Map<DexCode, int>.identity();
    for (final c in classes) {
      for (final m in c.allMethods) {
        if (m.code != null && !codeOffsets.containsKey(m.code)) {
          codeOffsets[m.code!] = 0;
          codeList.add(m.code!);
        }
      }
    }
    final codeBuilds = codeList.map(_CodeBuild.new).toList();
    final debugOffsets = Map<DexDebugInfo, int>.identity();
    final debugList = <(DexDebugInfo, Uint8List)>[];
    for (final cb in codeBuilds) {
      final dbg = cb.code.debugInfo;
      if (dbg != null && !debugOffsets.containsKey(dbg)) {
        debugOffsets[dbg] = 0;
        debugList.add((dbg, encodeDebugInfo(dbg)));
      }
    }

    // Type lists: interfaces per class and parameter lists per proto.
    final typeListBytes = <Uint8List>[];
    Uint8List encodeTypeList(List<int> typesList) {
      final w = ByteWriter(4 + typesList.length * 2);
      w.u32(typesList.length);
      for (final t in typesList) {
        w.u16(t);
      }
      w.padTo(4);
      return w.toBytes();
    }

    final classInterfaceListIndex = List<int>.filled(classes.length, -1);
    for (var i = 0; i < classes.length; i++) {
      if (classes[i].interfaces.isNotEmpty) {
        classInterfaceListIndex[i] = typeListBytes.length;
        typeListBytes.add(encodeTypeList(classes[i].interfaces));
      }
    }
    final protoParamListIndex = List<int>.filled(protos.length, -1);
    for (var i = 0; i < protos.length; i++) {
      if (protos[i].parameterTypeIdx.isNotEmpty) {
        protoParamListIndex[i] = typeListBytes.length;
        typeListBytes.add(encodeTypeList(protos[i].parameterTypeIdx));
      }
    }

    // Annotation structures deduplicated by identity.
    final annotItemIndex = Map<DexAnnotationItem, int>.identity();
    final annotItemBytes = <Uint8List>[];
    int internAnnotationItem(DexAnnotationItem item) {
      final existing = annotItemIndex[item];
      if (existing != null) return existing;
      final w = ByteWriter();
      w.u8(item.visibility);
      _writeEncodedAnnotation(w, item.annotation);
      final idx = annotItemBytes.length;
      annotItemBytes.add(w.toBytes());
      annotItemIndex[item] = idx;
      return idx;
    }

    final annotSetIndex = Map<DexAnnotationSet, int>.identity();
    final annotSetItems = <List<int>>[];
    int internAnnotationSet(DexAnnotationSet set) {
      final existing = annotSetIndex[set];
      if (existing != null) return existing;
      final items = [for (final it in set.items) internAnnotationItem(it)];
      final idx = annotSetItems.length;
      annotSetItems.add(items);
      annotSetIndex[set] = idx;
      return idx;
    }

    final refListIndex = Map<DexAnnotationSetRef, int>.identity();
    final refListSets = <List<int>>[];
    int internRefList(DexAnnotationSetRef ref) {
      final existing = refListIndex[ref];
      if (existing != null) return existing;
      final sets = [for (final s in ref.sets) internAnnotationSet(s)];
      final idx = refListSets.length;
      refListSets.add(sets);
      refListIndex[ref] = idx;
      return idx;
    }

    final dirIndex = Map<DexAnnotationsDirectory, int>.identity();
    final dirRecords = <_DirRecord>[];
    int internDir(DexAnnotationsDirectory dir) {
      final existing = dirIndex[dir];
      if (existing != null) return existing;
      final rec = _DirRecord(
        classSet: dir.classAnnotations == null ? -1 : internAnnotationSet(dir.classAnnotations!),
        fields: [for (final (idx, s) in dir.fieldAnnotations) (idx, internAnnotationSet(s))],
        methods: [for (final (idx, s) in dir.methodAnnotations) (idx, internAnnotationSet(s))],
        params: [for (final (idx, r) in dir.parameterAnnotations) (idx, internRefList(r))],
      );
      final idx = dirRecords.length;
      dirRecords.add(rec);
      dirIndex[dir] = idx;
      return idx;
    }

    final classDirIndex = List<int>.filled(classes.length, -1);
    for (var i = 0; i < classes.length; i++) {
      final dir = classes[i].annotations;
      if (dir != null) classDirIndex[i] = internDir(dir);
    }

    // Encoded arrays (static values + call sites).
    final encodedArrayBytes = <Uint8List>[];
    int addEncodedArray(List<DexEncodedValue> values) {
      final w = ByteWriter();
      _writeEncodedArray(w, values);
      final idx = encodedArrayBytes.length;
      encodedArrayBytes.add(w.toBytes());
      return idx;
    }

    final classStaticArrayIndex = List<int>.filled(classes.length, -1);
    for (var i = 0; i < classes.length; i++) {
      final sv = classes[i].staticValues;
      if (sv != null) classStaticArrayIndex[i] = addEncodedArray(sv);
    }
    final callSiteArrayIndex = <int>[];
    for (final cs in callSites) {
      callSiteArrayIndex.add(addEncodedArray(cs.values));
    }

    // Method handle bytes.
    final methodHandleBytes = BytesBuilder(copy: false);
    for (final h in methodHandles) {
      methodHandleBytes.add(Uint8List(8));
      final w = ByteWriter();
      w.u16(h.type);
      w.u16(0);
      w.u16(h.index);
      w.u16(0);
      methodHandleBytes.add(w.toBytes());
    }

    // Fixed section offsets (ids and class defs).
    final strCount = strings.length;
    final typeCount = types.length;
    final protoCount = protos.length;
    final fieldCount = fields.length;
    final methodCount = methods.length;
    final classCount = classes.length;

    var pos = 0x70;
    final stringIdsOff = pos;
    pos += 4 * strCount;
    final typeIdsOff = pos;
    pos += 4 * typeCount;
    final protoIdsOff = pos;
    pos += 12 * protoCount;
    final fieldIdsOff = pos;
    pos += 8 * fieldCount;
    final methodIdsOff = pos;
    pos += 8 * methodCount;
    final classDefsOff = pos;
    pos += 32 * classCount;
    final callSiteIdsOff = callSites.isNotEmpty ? pos : 0;
    pos += 4 * callSites.length;
    final methodHandlesOff = methodHandles.isNotEmpty ? pos : 0;
    pos += 8 * methodHandles.length;

    // Fixed sizes for annotation-related sections.
    final annotItemSizes = annotItemBytes.map((b) => b.length).toList();
    final annotSetSizes = [for (final s in annotSetItems) 4 + 4 * s.length];
    final refListSizes = [for (final s in refListSets) 4 + 4 * s.length];
    final dirSizes = [for (final d in dirRecords) 16 + 8 * (d.fields.length + d.methods.length + d.params.length)];
    final encodedArraySizes = encodedArrayBytes.map((b) => b.length).toList();

    // Iterative layout for class_data sizes (which depend on code offsets).
    var classDataSizes = List<int>.filled(classCount, 0);
    List<Uint8List> classDataBytes = List.generate(classCount, (_) => Uint8List(0));

    int align4(int v) => (v + 3) & ~3;

    // Layout result variables.
    late int typeListsOff, annotSetRefOff, annotSetsOff, classDataOff, codeOff, stringDataOff;
    late int debugInfoOff, annotItemsOff, encodedArraysOff, annotDirsOff, hiddenApiOff, mapOff, linkOff;
    late List<int> typeListOffsets, annotSetOffsets, refListOffsets, dirOffsets, encodedArrayOffsets;

    for (var iter = 0; iter < 12; iter++) {
      var p = pos;
      p = align4(p);
      typeListsOff = p;
      typeListOffsets = [];
      for (final b in typeListBytes) {
        typeListOffsets.add(p);
        p += b.length;
      }
      p = align4(p);
      annotSetRefOff = p;
      refListOffsets = [];
      for (final sz in refListSizes) {
        refListOffsets.add(p);
        p += sz;
      }
      p = align4(p);
      annotSetsOff = p;
      annotSetOffsets = [];
      for (final sz in annotSetSizes) {
        annotSetOffsets.add(p);
        p += sz;
      }
      p = align4(p);
      classDataOff = p;
      final classDataStart = p;
      for (var i = 0; i < classCount; i++) {
        p += classDataSizes[i];
      }
      p = align4(p);
      codeOff = p;
      for (var i = 0; i < codeList.length; i++) {
        codeOffsets[codeList[i]] = p;
        p += codeBuilds[i].encodedSize;
      }
      p = align4(p);
      stringDataOff = p;
      for (var i = 0; i < strCount; i++) {
        stringOffsets[i] = p;
        p += stringData[i].length;
      }
      p = align4(p);
      debugInfoOff = p;
      for (final (dbg, bytes) in debugList) {
        debugOffsets[dbg] = p;
        p += bytes.length;
      }
      p = align4(p);
      annotItemsOff = p;
      final annotItemOffsets = <int>[];
      for (final sz in annotItemSizes) {
        annotItemOffsets.add(p);
        p += sz;
      }
      p = align4(p);
      encodedArraysOff = p;
      encodedArrayOffsets = [];
      for (final sz in encodedArraySizes) {
        encodedArrayOffsets.add(p);
        p += sz;
      }
      p = align4(p);
      annotDirsOff = p;
      dirOffsets = [];
      for (final sz in dirSizes) {
        dirOffsets.add(p);
        p += sz;
      }
      p = align4(p);
      hiddenApiOff = hiddenApiRaw != null ? p : 0;
      if (hiddenApiRaw != null) p += hiddenApiRaw!.length;
      p = align4(p);
      linkOff = linkRaw != null ? p : 0;
      if (linkRaw != null) p += linkRaw!.length;
      p = align4(p);
      mapOff = p;

      // Encode class data with the current code offsets.
      final newClassData = <Uint8List>[];
      for (final c in classes) {
        newClassData.add(_encodeClassData(c, codeOffsets));
      }
      final newSizes = newClassData.map((b) => b.length).toList();
      var same = true;
      for (var i = 0; i < classCount; i++) {
        if (newSizes[i] != classDataSizes[i]) {
          same = false;
          break;
        }
      }
      classDataBytes = newClassData;
      classDataSizes = newSizes;
      // Recompute map size with current layout data (sizes do not affect offsets here).
      final mapEntryCount = _mapEntryCount(
        strCount: strCount,
        typeCount: typeCount,
        protoCount: protoCount,
        fieldCount: fieldCount,
        methodCount: methodCount,
        classCount: classCount,
        callSiteCount: callSites.length,
        methodHandleCount: methodHandles.length,
        typeListCount: typeListBytes.length,
        refListCount: refListSets.length,
        annotSetCount: annotSetItems.length,
        classDataCount: classDataBytes.where((b) => b.isNotEmpty).length,
        codeCount: codeList.length,
        debugCount: debugList.length,
        annotItemCount: annotItemBytes.length,
        encodedArrayCount: encodedArrayBytes.length,
        dirCount: dirRecords.length,
        hasHiddenApi: hiddenApiRaw != null,
        hasLink: linkRaw != null,
      );
      if (same && iter > 0) {
        // Offsets from this pass are final once class data sizes are stable.
        // Still need to break after a stable pass.
        final fileSize = mapOff + 4 + mapEntryCount * 12;
        if (iter > 0) break;
      }
      // Loop again if sizes changed.
      if (iter == 11) {
        throw StateError('DEX layout did not converge');
      }
      if (same) {
        // We already computed final layout for this pass; break.
        break;
      }
    }

    // Re-encode class data once more to guarantee offsets match final layout
    // (the loop only exits when sizes are unchanged from the previous pass).
    final finalClassData = <Uint8List>[];
    for (final c in classes) {
      finalClassData.add(_encodeClassData(c, codeOffsets));
    }

    final mapEntryCount = _mapEntryCount(
      strCount: strCount,
      typeCount: typeCount,
      protoCount: protoCount,
      fieldCount: fieldCount,
      methodCount: methodCount,
      classCount: classCount,
      callSiteCount: callSites.length,
      methodHandleCount: methodHandles.length,
      typeListCount: typeListBytes.length,
      refListCount: refListSets.length,
      annotSetCount: annotSetItems.length,
      classDataCount: finalClassData.where((b) => b.isNotEmpty).length,
      codeCount: codeList.length,
      debugCount: debugList.length,
      annotItemCount: annotItemBytes.length,
      encodedArrayCount: encodedArrayBytes.length,
      dirCount: dirRecords.length,
      hasHiddenApi: hiddenApiRaw != null,
      hasLink: linkRaw != null,
    );

    final fileSize = mapOff + 4 + mapEntryCount * 12;
    final out = Uint8List(fileSize);
    final w = ByteWriter(fileSize);

    // Header.
    w.bytes(ascii.encode('dex\n'));
    w.bytes(ascii.encode(version));
    w.u8(0);
    w.u32(0); // checksum placeholder
    w.zeros(20); // signature placeholder
    w.u32(fileSize);
    w.u32(0x70);
    w.u32(0x12345678);
    w.u32(linkRaw?.length ?? 0);
    w.u32(linkOff);
    w.u32(mapOff);
    w.u32(strCount);
    w.u32(strCount > 0 ? stringIdsOff : 0);
    w.u32(typeCount);
    w.u32(typeCount > 0 ? typeIdsOff : 0);
    w.u32(protoCount);
    w.u32(protoCount > 0 ? protoIdsOff : 0);
    w.u32(fieldCount);
    w.u32(fieldCount > 0 ? fieldIdsOff : 0);
    w.u32(methodCount);
    w.u32(methodCount > 0 ? methodIdsOff : 0);
    w.u32(classCount);
    w.u32(classCount > 0 ? classDefsOff : 0);
    final dataStart = align4(pos);
    w.u32(fileSize - dataStart);
    w.u32(dataStart);
    assert(w.length == 0x70);

    // string_ids
    for (var i = 0; i < strCount; i++) {
      w.u32(stringOffsets[i]);
    }
    // type_ids
    for (final t in types) {
      w.u32(strings.indexOf(t));
    }
    // proto_ids
    for (var i = 0; i < protoCount; i++) {
      final p = protos[i];
      w.u32(p.shortyIdx);
      w.u32(p.returnTypeIdx);
      w.u32(protoParamListIndex[i] < 0 ? 0 : typeListOffsets[protoParamListIndex[i]]);
    }
    // field_ids
    for (final f in fields) {
      w.u16(f.classIdx);
      w.u16(f.typeIdx);
      w.u32(f.nameIdx);
    }
    // method_ids
    for (final m in methods) {
      w.u16(m.classIdx);
      w.u16(m.protoIdx);
      w.u32(m.nameIdx);
    }
    // class_defs
    for (var i = 0; i < classCount; i++) {
      final c = classes[i];
      w.u32(c.classIdx);
      w.u32(c.accessFlags);
      w.u32(c.superclassIdx);
      w.u32(classInterfaceListIndex[i] < 0 ? 0 : typeListOffsets[classInterfaceListIndex[i]]);
      w.u32(c.sourceFileIdx);
      w.u32(classDirIndex[i] < 0 ? 0 : dirOffsets[classDirIndex[i]]);
      w.u32(finalClassData[i].isEmpty ? 0 : classDataOff + _prefixLength(finalClassData, i));
      w.u32(classStaticArrayIndex[i] < 0 ? 0 : encodedArrayOffsets[classStaticArrayIndex[i]]);
    }
    // call_site_ids
    for (var i = 0; i < callSites.length; i++) {
      w.u32(encodedArrayOffsets[callSiteArrayIndex[i]]);
    }
    // method_handles
    for (final h in methodHandles) {
      w.u16(h.type);
      w.u16(0);
      w.u16(h.index);
      w.u16(0);
    }

    void padTo(int target) {
      if (w.length < target) w.zeros(target - w.length);
    }

    // Type lists.
    padTo(typeListsOff);
    for (final b in typeListBytes) {
      w.bytes(b);
    }
    // Annotation set ref lists.
    padTo(annotSetRefOff);
    for (var i = 0; i < refListSets.length; i++) {
      final sets = refListSets[i];
      w.u32(sets.length);
      for (final s in sets) {
        w.u32(annotSetOffsets[s]);
      }
    }
    // Annotation sets.
    padTo(annotSetsOff);
    for (final items in annotSetItems) {
      w.u32(items.length);
      for (final it in items) {
        w.u32(annotItemOffsetsFor(it, annotItemsOff, annotItemSizes));
      }
    }
    // Class data.
    padTo(classDataOff);
    for (final b in finalClassData) {
      w.bytes(b);
    }
    // Code items.
    padTo(codeOff);
    for (final cb in codeBuilds) {
      final dbg = cb.code.debugInfo;
      w.bytes(cb.encode(dbg == null ? 0 : debugOffsets[dbg]!));
    }
    // String data.
    padTo(stringDataOff);
    for (final b in stringData) {
      w.bytes(b);
    }
    // Debug info.
    padTo(debugInfoOff);
    for (final (_, bytes) in debugList) {
      w.bytes(bytes);
    }
    // Annotation items.
    padTo(annotItemsOff);
    for (final b in annotItemBytes) {
      w.bytes(b);
    }
    // Encoded arrays.
    padTo(encodedArraysOff);
    for (final b in encodedArrayBytes) {
      w.bytes(b);
    }
    // Annotation directories.
    padTo(annotDirsOff);
    for (final d in dirRecords) {
      w.u32(d.classSet < 0 ? 0 : annotSetOffsets[d.classSet]);
      w.u32(d.fields.length);
      w.u32(d.methods.length);
      w.u32(d.params.length);
      for (final (idx, s) in d.fields) {
        w.u32(idx);
        w.u32(annotSetOffsets[s]);
      }
      for (final (idx, s) in d.methods) {
        w.u32(idx);
        w.u32(annotSetOffsets[s]);
      }
      for (final (idx, r) in d.params) {
        w.u32(idx);
        w.u32(refListOffsets[r]);
      }
    }
    // Hidden API.
    if (hiddenApiRaw != null) {
      padTo(hiddenApiOff);
      w.bytes(hiddenApiRaw!);
    }
    // Link data.
    if (linkRaw != null) {
      padTo(linkOff);
      w.bytes(linkRaw!);
    }
    // Map list.
    padTo(mapOff);
    final mapEntries = <(int, int, int)>[];
    void map(int type, int size, int offset) {
      if (size > 0) mapEntries.add((type, size, offset));
    }

    map(0x0000, 1, 0);
    map(0x0001, strCount, strCount > 0 ? stringIdsOff : 0);
    map(0x0002, typeCount, typeCount > 0 ? typeIdsOff : 0);
    map(0x0003, protoCount, protoCount > 0 ? protoIdsOff : 0);
    map(0x0004, fieldCount, fieldCount > 0 ? fieldIdsOff : 0);
    map(0x0005, methodCount, methodCount > 0 ? methodIdsOff : 0);
    map(0x0006, classCount, classCount > 0 ? classDefsOff : 0);
    map(0x0007, callSites.length, callSiteIdsOff);
    map(0x0008, methodHandles.length, methodHandlesOff);
    map(0x0009, linkRaw == null ? 0 : 1, linkOff);
    map(0x1000, 1, mapOff);
    map(0x1001, typeListBytes.length, typeListsOff);
    map(0x1002, refListSets.length, annotSetRefOff);
    map(0x1003, annotSetItems.length, annotSetsOff);
    map(0x2000, finalClassData.where((b) => b.isNotEmpty).length, classDataOff);
    map(0x2001, codeList.length, codeOff);
    map(0x2002, strCount, strCount > 0 ? stringDataOff : 0);
    map(0x2003, debugList.length, debugInfoOff);
    map(0x2004, annotItemBytes.length, annotItemsOff);
    map(0x2005, encodedArrayBytes.length, encodedArraysOff);
    map(0x2006, dirRecords.length, annotDirsOff);
    map(0xF000, hiddenApiRaw == null ? 0 : hiddenApiRaw!.length ~/ 4, hiddenApiOff);
    w.u32(mapEntries.length);
    for (final (type, size, offset) in mapEntries) {
      w.u16(type);
      w.u16(0);
      w.u32(size);
      w.u32(offset);
    }

    out.setRange(0, w.length, w.toBytes());
    // SHA-1 signature over bytes[32..] and Adler-32 checksum over bytes[12..].
    final sig = crypto.sha1.convert(Uint8List.sublistView(out, 32));
    out.setRange(12, 32, sig.bytes);
    final checksum = _adler32(Uint8List.sublistView(out, 12));
    out[8] = checksum & 0xFF;
    out[9] = (checksum >> 8) & 0xFF;
    out[10] = (checksum >> 16) & 0xFF;
    out[11] = (checksum >> 24) & 0xFF;
    return out;
  }

  /// Helper to resolve annotation item offsets from an interned index.
  int Function(int, int, List<int>) get _annotItemOffsetsHelper => (idx, base, sizes) {
        var p = base;
        for (var i = 0; i < idx; i++) {
          p += sizes[i];
        }
        return p;
      };

  int annotItemOffsetsFor(int idx, int base, List<int> sizes) => _annotItemOffsetsHelper(idx, base, sizes);

  int _prefixLength(List<Uint8List> list, int index) {
    var p = 0;
    for (var i = 0; i < index; i++) {
      p += list[i].length;
    }
    return p;
  }

  Uint8List _encodeClassData(DexClassDef c, Map<DexCode, int> codeOffsets) {
    final w = ByteWriter();
    w.uleb128(c.staticFields.length);
    w.uleb128(c.instanceFields.length);
    w.uleb128(c.directMethods.length);
    w.uleb128(c.virtualMethods.length);
    var running = 0;
    for (final f in c.staticFields) {
      w.uleb128(f.fieldIdx - running);
      w.uleb128(f.accessFlags);
      running = f.fieldIdx;
    }
    running = 0;
    for (final f in c.instanceFields) {
      w.uleb128(f.fieldIdx - running);
      w.uleb128(f.accessFlags);
      running = f.fieldIdx;
    }
    running = 0;
    for (final m in c.directMethods) {
      w.uleb128(m.methodIdx - running);
      w.uleb128(m.accessFlags);
      w.uleb128(m.code == null ? 0 : (codeOffsets[m.code] ?? 0));
      running = m.methodIdx;
    }
    running = 0;
    for (final m in c.virtualMethods) {
      w.uleb128(m.methodIdx - running);
      w.uleb128(m.accessFlags);
      w.uleb128(m.code == null ? 0 : (codeOffsets[m.code] ?? 0));
      running = m.methodIdx;
    }
    return w.toBytes();
  }

  static int _mapEntryCount({
    required int strCount,
    required int typeCount,
    required int protoCount,
    required int fieldCount,
    required int methodCount,
    required int classCount,
    required int callSiteCount,
    required int methodHandleCount,
    required int typeListCount,
    required int refListCount,
    required int annotSetCount,
    required int classDataCount,
    required int codeCount,
    required int debugCount,
    required int annotItemCount,
    required int encodedArrayCount,
    required int dirCount,
    required bool hasHiddenApi,
    required bool hasLink,
  }) {
    var n = 2; // header + map_list
    bool add(int c) => c > 0;
    if (add(strCount)) n++;
    if (add(typeCount)) n++;
    if (add(protoCount)) n++;
    if (add(fieldCount)) n++;
    if (add(methodCount)) n++;
    if (add(classCount)) n++;
    if (add(callSiteCount)) n++;
    if (add(methodHandleCount)) n++;
    if (hasLink) n++;
    if (add(typeListCount)) n++;
    if (add(refListCount)) n++;
    if (add(annotSetCount)) n++;
    if (add(classDataCount)) n++;
    if (add(codeCount)) n++;
    if (add(debugCount)) n++;
    if (add(annotItemCount)) n++;
    if (add(encodedArrayCount)) n++;
    if (add(dirCount)) n++;
    if (hasHiddenApi) n++;
    return n;
  }

  static Uint8List _encodeStringData(String s) {
    final (mutf8, utf16Len) = encodeMutf8(s);
    final w = ByteWriter(5 + mutf8.length + 1);
    w.uleb128(utf16Len);
    w.bytes(mutf8);
    w.u8(0);
    return w.toBytes();
  }

  static Uint8List encodeDebugInfo(DexDebugInfo d) {
    final w = ByteWriter();
    w.uleb128(d.lineStart);
    w.uleb128(d.parameterNames.length);
    for (final n in d.parameterNames) {
      w.uleb128(n);
    }
    for (final op in d.ops) {
      w.u8(op.opcode);
      if (op.opcode == 0x01) {
        w.uleb128(op.args[0]);
      } else if (op.opcode == 0x02) {
        w.sleb128(op.args[0]);
      } else if (op.opcode == 0x03) {
        w.uleb128(op.args[0]);
        w.uleb128(op.args[1]);
        w.uleb128(op.args[2]);
      } else if (op.opcode == 0x04) {
        w.uleb128(op.args[0]);
        w.uleb128(op.args[1]);
        w.uleb128(op.args[2]);
        w.uleb128(op.args[3]);
      } else if (op.opcode == 0x05 || op.opcode == 0x06 || op.opcode == 0x09) {
        w.uleb128(op.args[0]);
      }
    }
    w.u8(0);
    return w.toBytes();
  }

  static void _writeEncodedAnnotation(ByteWriter w, DexEncodedAnnotation a) {
    w.uleb128(a.typeIdx);
    w.uleb128(a.elements.length);
    for (final (nameIdx, v) in a.elements) {
      w.uleb128(nameIdx);
      _writeEncodedValue(w, v);
    }
  }

  static void _writeEncodedArray(ByteWriter w, List<DexEncodedValue> values) {
    w.uleb128(values.length);
    for (final v in values) {
      _writeEncodedValue(w, v);
    }
  }

  static void _writeEncodedValue(ByteWriter w, DexEncodedValue v) {
    void writeUnsignedMinimal(int value, {required bool signed}) {
      var size = 1;
      for (var s = 1; s <= 8; s++) {
        size = s;
        if (signed) {
          // Check if value fits in s signed bytes.
          final min = -(1 << (s * 8 - 1));
          final max = (1 << (s * 8 - 1)) - 1;
          if (s == 8 || (value >= min && value <= max)) break;
        } else {
          if (s == 8 || value < (1 << (s * 8))) break;
        }
      }
      w.u8(((size - 1) << 5) | v.type);
      for (var i = 0; i < size; i++) {
        w.u8((value >> (8 * i)) & 0xFF);
      }
    }

    switch (v.type) {
      case 0x00: // byte
        w.u8(v.type);
        w.u8(v.intValue & 0xFF);
      case 0x02: // short
      case 0x04: // int
      case 0x06: // long
        writeUnsignedMinimal(v.intValue, signed: true);
      case 0x03: // char
        writeUnsignedMinimal(v.intValue, signed: false);
      case 0x10: // float
        var bits = v.intValue & 0xFFFFFFFF;
        var size = 4;
        while (size > 1 && (bits & 0xFF) == 0) {
          bits >>= 8;
          size--;
        }
        w.u8(((size - 1) << 5) | v.type);
        for (var i = 0; i < size; i++) {
          w.u8((bits >> (8 * i)) & 0xFF);
        }
      case 0x11: // double
        var bits = v.intValue;
        var size = 8;
        while (size > 1 && (bits & 0xFF) == 0) {
          bits >>= 8;
          size--;
        }
        w.u8(((size - 1) << 5) | v.type);
        for (var i = 0; i < size; i++) {
          w.u8((bits >> (8 * i)) & 0xFF);
        }
      case 0x15:
      case 0x16:
      case 0x17:
      case 0x18:
      case 0x19:
      case 0x1A:
      case 0x1B:
        var value = v.intValue;
        var size = 1;
        while (size < 4 && (value >> (8 * size)) != 0) {
          size++;
        }
        w.u8(((size - 1) << 5) | v.type);
        for (var i = 0; i < size; i++) {
          w.u8((value >> (8 * i)) & 0xFF);
        }
      case 0x1C:
        w.u8(v.type);
        _writeEncodedArray(w, v.array ?? const []);
      case 0x1D:
        w.u8(v.type);
        _writeEncodedAnnotation(w, v.annotation ?? DexEncodedAnnotation(typeIdx: 0));
      case 0x1E:
        w.u8(v.type);
      case 0x1F:
        w.u8((v.boolValue ? 1 : 0) << 5 | v.type);
      default:
        throw StateError('Cannot encode unknown value type 0x${v.type.toRadixString(16)}');
    }
  }

  /// Standard Adler-32 checksum used by DEX files.
  static int _adler32(Uint8List data) {
    const mod = 65521;
    var a = 1, b = 0;
    for (final byte in data) {
      a = (a + byte) % mod;
      b = (b + a) % mod;
    }
    return ((b << 16) | a) & 0xFFFFFFFF;
  }
}

class _DirRecord {
  _DirRecord({required this.classSet, required this.fields, required this.methods, required this.params});
  final int classSet;
  final List<(int, int)> fields;
  final List<(int, int)> methods;
  final List<(int, int)> params;
}

class _CodeBuild {
  _CodeBuild(this.code) {
    units = encodeDexInsns(code.insns);
    // Encode catch handlers with offsets relative to the handler list start.
    final hw = ByteWriter();
    hw.uleb128(code.handlers.length);
    handlerOffsets = [];
    for (final h in code.handlers) {
      handlerOffsets.add(hw.length);
      final size = h.catchAll != null ? -h.typed.length : h.typed.length;
      hw.sleb128(size);
      for (final (typeIdx, addr) in h.typed) {
        hw.uleb128(typeIdx);
        hw.uleb128(addr);
      }
      if (h.catchAll != null) {
        hw.uleb128(h.catchAll!);
      }
    }
    handlerBytes = hw.toBytes();
    encodedSize = 16 +
        units.length * 2 +
        ((code.tries.isNotEmpty && units.length.isOdd) ? 2 : 0) +
        code.tries.length * 8 +
        (code.tries.isNotEmpty ? handlerBytes.length : 0);
  }

  final DexCode code;
  late final Uint16List units;
  late final List<int> handlerOffsets;
  late final Uint8List handlerBytes;
  late final int encodedSize;

  Uint8List encode(int debugInfoOff) {
    final w = ByteWriter(encodedSize);
    w.u16(code.registersSize);
    w.u16(code.insSize);
    w.u16(code.outsSize);
    w.u16(code.tries.length);
    w.u32(debugInfoOff);
    w.u32(units.length);
    for (final u in units) {
      w.u16(u);
    }
    if (code.tries.isNotEmpty && units.length.isOdd) w.u16(0);
    for (final t in code.tries) {
      w.u32(t.startAddr);
      w.u16(t.insnCount);
      w.u16(t.handlerIndex < handlerOffsets.length ? handlerOffsets[t.handlerIndex] : 0);
    }
    if (code.tries.isNotEmpty) w.bytes(handlerBytes);
    return w.toBytes();
  }
}
