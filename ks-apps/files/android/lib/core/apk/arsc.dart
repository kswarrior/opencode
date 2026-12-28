import 'dart:convert';
import 'dart:typed_data';

import '../binary/bytes.dart';
import 'axml.dart' show axmlValueToString, typeString;
import 'res_strings.dart';

const int resTableType = 0x0002;
const int resTablePackageType = 0x0200;
const int resTableTypeType = 0x0201;
const int resTableTypeSpecType = 0x0202;

const int resTableEntryFlagComplex = 0x0001;
const int resTableEntryFlagPublic = 0x0002;
const int resTableEntryFlagWeak = 0x0004;
const int resTableEntryFlagCompact = 0x0008;

const int resTableTypeFlagSparse = 0x01;
const int resTableTypeFlagOffset16 = 0x02;

/// A `Res_value` (typed data word).
class ResValue {
  const ResValue(this.dataType, this.data);
  final int dataType;
  final int data;

  String display({String Function(int id)? resolveReference}) =>
      axmlValueToString(dataType, data, resolveReference: resolveReference);
}

/// One item of a complex/bag entry (`ResTable_map`).
class ArscMapItem {
  const ArscMapItem(this.nameResourceId, this.value);
  final int nameResourceId;
  final ResValue value;
}

/// A single resource entry in a particular configuration.
class ArscEntry {
  ArscEntry({
    required this.id,
    required this.packageId,
    required this.typeId,
    required this.entryIndex,
    required this.packageName,
    required this.typeName,
    required this.keyName,
    required this.configRaw,
    required this.configLabel,
    required this.flags,
    required this.isComplex,
    this.value,
    this.parentId = 0,
    this.mapItems = const [],
  });

  /// Full resource id (0xPPTTEEEE).
  final int id;
  final int packageId;
  final int typeId;
  final int entryIndex;
  final String packageName;
  final String typeName;
  final String keyName;
  final Uint8List configRaw;
  final String configLabel;
  final int flags;
  final bool isComplex;
  final ResValue? value;
  final int parentId;
  final List<ArscMapItem> mapItems;

  String get fullName => '$typeName/$keyName';
  bool get isPublic => (flags & resTableEntryFlagPublic) != 0;

  String displayValue({String Function(int id)? resolveReference, String? Function(int index)? resolveString}) {
    String fmt(ResValue v) {
      if (v.dataType == typeString && resolveString != null) return resolveString(v.data) ?? '';
      return v.display(resolveReference: resolveReference);
    }

    if (!isComplex) return fmt(value ?? const ResValue(0, 0));
    final parts = <String>[];
    if (parentId != 0) parts.add('parent=${resolveReference?.call(parentId) ?? '@0x${parentId.toRadixString(16)}'}');
    for (final item in mapItems) {
      final name = resolveReference?.call(item.nameResourceId) ?? '0x${item.nameResourceId.toRadixString(16)}';
      parts.add('$name=${fmt(item.value)}');
    }
    return '{ ${parts.join(', ')} }';
  }
}

/// Parsed `resources.arsc`.
class ArscTable {
  ArscTable._({
    required this.bytes,
    required this.packages,
    required this.globalStrings,
    required this.entries,
    required this.typesByPackage,
    required this.entryCount,
    required this.globalStringsStart,
    required this.globalStringsEnd,
  });

  final Uint8List bytes;
  final List<ArscPackage> packages;
  final ResStringPool globalStrings;
  final List<ArscEntry> entries;
  final List<List<String>> typesByPackage;

  /// Number of type/entry slots (from type specs), including unconfigured ones.
  final int entryCount;
  final int globalStringsStart;
  final int globalStringsEnd;

  late final Map<int, ArscEntry> _byId = () {
    final map = <int, ArscEntry>{};
    for (final e in entries) {
      map.putIfAbsent(e.id, () => e);
    }
    return map;
  }();

  ArscEntry? entryById(int id) => _byId[id];

  /// Resolves a resource id to `@type/name` when known.
  String? nameOfId(int id) {
    final e = _byId[id];
    if (e == null) return null;
    return '@${e.typeName}/${e.keyName}';
  }

  /// Display text for an entry, resolving resource references and strings.
  String displayEntry(ArscEntry e) => e.displayValue(
        resolveReference: (id) => nameOfId(id) ?? '@0x${id.toRadixString(16).padLeft(8, '0')}',
        resolveString: (i) => i >= 0 && i < globalStrings.strings.length ? globalStrings.strings[i] : '<string $i>',
      );

  /// Map from `type/name` (and `package:type/name`) to resource id, for XML resolvers.
  Map<String, int> get resourceNameToId {
    final map = <String, int>{};
    for (final e in entries) {
      map.putIfAbsent('${e.typeName}/${e.keyName}', () => e.id);
      map.putIfAbsent('${e.packageName}:${e.typeName}/${e.keyName}', () => e.id);
    }
    return map;
  }

  static ArscTable parse(Uint8List bytes, {bool loadEntries = true}) {
    final r = ByteReader(bytes, label: 'resources.arsc');
    if (bytes.length < 12 || r.u16(0) != resTableType) {
      throw BinaryFormatException('Not an Android resource table (missing RES_TABLE_TYPE header)');
    }
    final headerSize = r.u16(2);
    final tableSize = r.u32(4) == 0 || r.u32(4) > bytes.length ? bytes.length : r.u32(4);
    final packageCount = r.u32(8);
    if (headerSize < 12 || headerSize > tableSize) {
      throw BinaryFormatException('Invalid resource table header');
    }
    ResStringPool? globalPool;
    var globalStart = 0;
    var globalEnd = 0;
    final packages = <ArscPackage>[];
    final allEntries = <ArscEntry>[];
    final typesByPackage = <List<String>>[];
    var specEntryTotal = 0;
    var pos = headerSize;
    var packageIndex = 0;
    while (pos + 8 <= tableSize) {
      final type = r.u16(pos);
      final cHeader = r.u16(pos + 2);
      final cSize = r.u32(pos + 4);
      if (cHeader < 8 || cSize < 8 || pos + cSize > bytes.length) {
        throw BinaryFormatException('Invalid chunk in resource table', pos);
      }
      if (type == resStringPoolType && globalPool == null) {
        final (pool, _) = ResStringPool.read(r, pos);
        globalPool = pool;
        globalStart = pos;
        globalEnd = pos + cSize;
      } else if (type == resTablePackageType) {
        final pkg = _parsePackage(r, pos, cSize, packageIndex, loadEntries ? allEntries : null);
        packages.add(pkg.packageInfo);
        typesByPackage.add(pkg.typeNames);
        specEntryTotal += pkg.specEntries;
        packageIndex++;
      }
      pos += cSize;
    }
    if (globalPool == null) {
      throw BinaryFormatException('Resource table has no global string pool');
    }
    // AOSP resource ids never have package id 0; guard against malformed headers.
    if (packageCount > packages.length + 8) {
      throw BinaryFormatException('Resource table declares $packageCount packages but only ${packages.length} were readable');
    }
    return ArscTable._(
      bytes: bytes,
      packages: packages,
      globalStrings: globalPool,
      entries: allEntries,
      typesByPackage: typesByPackage,
      entryCount: specEntryTotal,
      globalStringsStart: globalStart,
      globalStringsEnd: globalEnd,
    );
  }

  static _PackageParse _parsePackage(ByteReader r, int start, int size, int index, List<ArscEntry>? outEntries) {
    final headerSize = r.u16(start + 2);
    if (headerSize < 284 || start + size > r.length) {
      throw BinaryFormatException('Invalid resource package header', start);
    }
    final pkgId = r.u32(start + 8);
    final nameUnits = <int>[];
    for (var i = 0; i < 128; i++) {
      final u = r.u16(start + 12 + i * 2);
      if (u == 0) break;
      nameUnits.add(u);
    }
    final pkgName = String.fromCharCodes(nameUnits);
    final typeStringsOffset = r.u32(start + 268);
    final keyStringsOffset = r.u32(start + 276);
    final hasTypeIdOffset = headerSize >= 288;
    final typeIdOffset = hasTypeIdOffset && start + 288 <= start + headerSize ? r.u32(start + 284) : 0;

    ResStringPool parsePoolAt(int rel) {
      final off = start + rel;
      if (rel <= 0 || off + 28 > start + size) {
        throw BinaryFormatException('Package "$pkgName" string pool offset out of range', start);
      }
      final (pool, _) = ResStringPool.read(r, off);
      return pool;
    }

    final typePool = parsePoolAt(typeStringsOffset);
    final keyPool = parsePoolAt(keyStringsOffset);

    final pkg = ArscPackage(
      id: pkgId,
      name: pkgName,
      typeStrings: typePool.strings,
      keyStrings: keyPool.strings,
      typeIdOffset: typeIdOffset,
    );

    var specEntries = 0;
    // Type specs may appear after type chunks; collect them for entry counts and iteration.
    final typeChunks = <int>[];
    var pos = start + headerSize;
    final end = start + size;
    while (pos + 8 <= end) {
      final type = r.u16(pos);
      final cHeader = r.u16(pos + 2);
      final cSize = r.u32(pos + 4);
      if (cHeader < 8 || cSize < 8 || pos + cSize > end) break;
      if (type == resTableTypeSpecType) {
        if (cSize >= 16) specEntries += r.u32(pos + 12);
      } else if (type == resTableTypeType) {
        typeChunks.add(pos);
      }
      pos += cSize;
    }

    if (outEntries != null) {
      for (final chunkStart in typeChunks) {
        _parseTypeChunk(r, chunkStart, start, pkg, typePool, keyPool, outEntries, typeIdOffset);
      }
    }
    return _PackageParse(pkg, typePool.strings, specEntries);
  }

  static void _parseTypeChunk(
    ByteReader r,
    int start,
    int pkgStart,
    ArscPackage pkg,
    ResStringPool typePool,
    ResStringPool keyPool,
    List<ArscEntry> out,
    int typeIdOffset,
  ) {
    final headerSize = r.u16(start + 2);
    final size = r.u32(start + 4);
    final rawTypeId = r.u8(start + 8);
    final flags = r.u8(start + 9);
    final entryCount = r.u32(start + 12);
    final entriesStart = r.u32(start + 16);
    if (headerSize < 24 || start + entriesStart > start + size) {
      throw BinaryFormatException('Invalid type chunk header', start);
    }
    final configSize = r.u32(start + 20);
    if (configSize < 4 || 20 + configSize > headerSize) {
      throw BinaryFormatException('Invalid type configuration size', start);
    }
    final configRaw = Uint8List.fromList(Uint8List.sublistView(r.bytes, start + 20, start + 20 + configSize));
    final configLabel = formatResConfig(configRaw);
    final effectiveTypeId = (rawTypeId + typeIdOffset) & 0xFF;
    final typeName = _typeName(typePool.strings, rawTypeId, effectiveTypeId);
    final entriesBase = start + entriesStart;
    final end = start + size;

    void readEntryAt(int entryIndex, int offset) {
      final a = entriesBase + offset;
      if (a + 8 > end) return;
      final first = r.u16(a);
      final entryFlags = r.u16(a + 2);
      var keyIdx = 0;
      int valueStart;
      final isCompact = (entryFlags & resTableEntryFlagCompact) != 0;
      if (isCompact) {
        keyIdx = first;
        valueStart = a + 4;
      } else {
        keyIdx = r.u32(a + 4);
        valueStart = a + first;
      }
      if (valueStart + 8 > end && (entryFlags & resTableEntryFlagComplex) == 0) return;
      final keyName = (keyIdx >= 0 && keyIdx < keyPool.strings.length) ? keyPool.strings[keyIdx] : 'key_$keyIdx';
      final id = ((pkg.id & 0xFF) << 24) | (effectiveTypeId << 16) | (entryIndex & 0xFFFF);
      final isComplex = (entryFlags & resTableEntryFlagComplex) != 0;
      if (isCompact) {
        final value = _readValue(r, valueStart);
        out.add(ArscEntry(
          id: id,
          packageId: pkg.id,
          typeId: effectiveTypeId,
          entryIndex: entryIndex,
          packageName: pkg.name,
          typeName: typeName,
          keyName: keyName,
          configRaw: configRaw,
          configLabel: configLabel,
          flags: entryFlags,
          isComplex: false,
          value: value,
        ));
        return;
      }
      if (isComplex) {
        if (valueStart + 8 > end) return;
        final parent = r.u32(valueStart);
        final count = r.u32(valueStart + 4);
        final items = <ArscMapItem>[];
        var p = valueStart + 8;
        for (var i = 0; i < count && p + 12 <= end; i++) {
          final nameId = r.u32(p);
          final value = _readValue(r, p + 4);
          items.add(ArscMapItem(nameId, value));
          p += 12;
        }
        out.add(ArscEntry(
          id: id,
          packageId: pkg.id,
          typeId: effectiveTypeId,
          entryIndex: entryIndex,
          packageName: pkg.name,
          typeName: typeName,
          keyName: keyName,
          configRaw: configRaw,
          configLabel: configLabel,
          flags: entryFlags,
          isComplex: true,
          parentId: parent,
          mapItems: items,
        ));
      } else {
        final value = _readValue(r, valueStart);
        out.add(ArscEntry(
          id: id,
          packageId: pkg.id,
          typeId: effectiveTypeId,
          entryIndex: entryIndex,
          packageName: pkg.name,
          typeName: typeName,
          keyName: keyName,
          configRaw: configRaw,
          configLabel: configLabel,
          flags: entryFlags,
          isComplex: false,
          value: value,
        ));
      }
    }

    if ((flags & resTableTypeFlagSparse) != 0) {
      // Sparse entries: pairs of (u16 index, u16 offset in 4-byte units).
      for (var i = 0; i < entryCount; i++) {
        final p = start + headerSize + i * 4;
        if (p + 4 > end) break;
        final idx = r.u16(p);
        final off = r.u16(p + 2) * 4;
        readEntryAt(idx, off);
      }
    } else if ((flags & resTableTypeFlagOffset16) != 0) {
      for (var i = 0; i < entryCount; i++) {
        final p = start + headerSize + i * 2;
        if (p + 2 > end) break;
        final off = r.u16(p);
        if (off == 0xFFFF) continue;
        readEntryAt(i, off * 4);
      }
    } else {
      for (var i = 0; i < entryCount; i++) {
        final p = start + headerSize + i * 4;
        if (p + 4 > end) break;
        final off = r.u32(p);
        if (off == 0xFFFFFFFF) continue;
        readEntryAt(i, off);
      }
    }
  }

  static ResValue _readValue(ByteReader r, int at) {
    // Res_value: size u16, res0 u8, dataType u8, data u32.
    return ResValue(r.u8(at + 3), r.u32(at + 4));
  }

  static String _typeName(List<String> typeStrings, int rawTypeId, int effectiveTypeId) {
    if (rawTypeId >= 1 && rawTypeId <= typeStrings.length) return typeStrings[rawTypeId - 1];
    if (effectiveTypeId >= 1 && effectiveTypeId <= typeStrings.length) return typeStrings[effectiveTypeId - 1];
    return 'type$rawTypeId';
  }

  /// Returns new table bytes with one global string replaced (same index).
  /// All resource id references remain stable.
  Uint8List replaceGlobalString(int index, String newValue) {
    if (index < 0 || index >= globalStrings.strings.length) {
      throw RangeError.index(index, globalStrings.strings, 'index');
    }
    final updated = List<String>.of(globalStrings.strings);
    updated[index] = newValue;
    final newPool = globalStrings.rebuild(updated);
    final w = ByteWriter(bytes.length - (globalStringsEnd - globalStringsStart) + newPool.length);
    // Copy table header (usually 12 bytes) and patch its total size at the end.
    final prefix = Uint8List.sublistView(bytes, 0, globalStringsStart);
    w.bytes(prefix);
    w.bytes(newPool);
    w.bytes(Uint8List.sublistView(bytes, globalStringsEnd));
    final out = w.toBytes();
    final tableSize = out.length;
    out[4] = tableSize & 0xFF;
    out[5] = (tableSize >> 8) & 0xFF;
    out[6] = (tableSize >> 16) & 0xFF;
    out[7] = (tableSize >> 24) & 0xFF;
    // Keep top-level package chunk headers intact; sizes are relative already.
    return out;
  }
}

class ArscPackage {
  ArscPackage({
    required this.id,
    required this.name,
    required this.typeStrings,
    required this.keyStrings,
    required this.typeIdOffset,
  });

  final int id;
  final String name;
  final List<String> typeStrings;
  final List<String> keyStrings;
  final int typeIdOffset;
}

class _PackageParse {
  _PackageParse(this.packageInfo, this.typeNames, this.specEntries);
  final ArscPackage packageInfo;
  final List<String> typeNames;
  final int specEntries;
}

/// Formats a `ResTable_config` as a readable Android qualifier string.
String formatResConfig(Uint8List raw) {
  if (raw.length < 4) return 'default';
  final r = ByteReader(raw);
  final size = r.u32(0);
  final parts = <String>[];
  int u8(int off) => off + 1 <= raw.length ? raw[off] : 0;
  int u16(int off) => off + 2 <= raw.length ? r.u16(off) : 0;

  final mcc = u16(4);
  final mnc = u16(6);
  if (mcc != 0) parts.add('mcc$mcc');
  if (mnc != 0) parts.add('mnc$mnc');
  if (raw.length >= 10) {
    final lang = _unpackLocalePart([raw[8], raw[9]]);
    final country = raw.length >= 12 ? _unpackLocalePart([raw[10], raw[11]]) : '';
    if (lang.isNotEmpty) {
      if (country.isNotEmpty) {
        parts.add(country.length == 2 ? '$lang-r$country' : '$lang-$country');
      } else {
        parts.add(lang);
      }
    }
  }
  if (raw.length >= 13) {
    final orientation = raw[12];
    switch (orientation) {
      case 1:
        parts.add('port');
      case 2:
        parts.add('land');
      case 3:
        parts.add('square');
    }
  }
  if (raw.length >= 14) {
    final touch = raw[13];
    switch (touch) {
      case 1:
        parts.add('notouch');
      case 2:
        parts.add('stylus');
      case 3:
        parts.add('finger');
    }
  }
  if (raw.length >= 16) {
    final density = r.u16(14);
    switch (density) {
      case 0:
        break;
      case 120:
        parts.add('ldpi');
      case 160:
        parts.add('mdpi');
      case 213:
        parts.add('tvdpi');
      case 240:
        parts.add('hdpi');
      case 320:
        parts.add('xhdpi');
      case 480:
        parts.add('xxhdpi');
      case 640:
        parts.add('xxxhdpi');
      case 0xFFFE:
        parts.add('anydpi');
      case 0xFFFF:
        parts.add('nodpi');
      default:
        parts.add('${density}dpi');
    }
  }
  if (raw.length >= 17) {
    final keyboard = raw[16];
    final names = {1: 'nokeys', 2: 'qwerty', 3: '12key'};
    if (names.containsKey(keyboard)) parts.add(names[keyboard]!);
  }
  if (raw.length >= 18) {
    final nav = raw[17];
    final names = {1: 'nonav', 2: 'dpad', 3: 'trackball', 4: 'wheel'};
    if (names.containsKey(nav)) parts.add(names[nav]!);
  }
  if (raw.length >= 29) {
    final screenLayout = raw[28];
    switch (screenLayout & 0x0F) {
      case 1:
        parts.add('small');
      case 2:
        parts.add('normal');
      case 3:
        parts.add('large');
      case 4:
        parts.add('xlarge');
    }
    if ((screenLayout & 0x10) != 0) parts.add('notlong');
    if ((screenLayout & 0x20) != 0) parts.add('long');
  }
  if (raw.length >= 30) {
    final uiMode = raw[29];
    switch (uiMode & 0x0F) {
      case 2:
        parts.add('desk');
      case 3:
        parts.add('car');
      case 4:
        parts.add('television');
      case 5:
        parts.add('appliance');
      case 6:
        parts.add('watch');
      case 7:
        parts.add('vrheadset');
    }
    switch (uiMode & 0x30) {
      case 0x10:
        parts.add('notnight');
      case 0x20:
        parts.add('night');
    }
  }
  if (raw.length >= 32) {
    final sw = r.u16(30);
    if (sw != 0) parts.add('sw${sw}dp');
  }
  if (raw.length >= 36) {
    final w = r.u16(32);
    final h = r.u16(34);
    if (w != 0) parts.add('w${w}dp');
    if (h != 0) parts.add('h${h}dp');
  }
  if (raw.length >= 26) {
    final sdk = r.u16(24);
    final minor = raw.length >= 28 ? r.u16(26) : 0;
    if (sdk != 0 || minor != 0) {
      parts.add(minor != 0 ? 'v$sdk.$minor' : 'v$sdk');
    }
  }
  return parts.isEmpty ? 'default' : parts.join('-');
}

/// Unpacks Android's 2-byte language/country encoding (supports 3-letter packed codes).
String _unpackLocalePart(List<int> b) {
  if (b.length < 2) return '';
  final b0 = b[0];
  final b1 = b[1];
  if (b0 == 0 && b1 == 0) return '';
  if ((b0 & 0x80) != 0) {
    // 3-letter packed base-31 (ISO 639-2 / region).
    final first = b1 & 0x1F;
    final second = ((b1 & 0xE0) >> 5) | ((b0 & 0x03) << 3);
    final third = (b0 & 0x7C) >> 2;
    final chars = [first, second, third].map((v) => String.fromCharCode(0x61 + v)).join();
    return chars;
  }
  return [b0, b1].where((c) => c != 0).map((c) => String.fromCharCode(c)).join();
}

/// Quick check for an Android resource table header.
bool looksLikeArsc(Uint8List bytes) => bytes.length >= 12 && bytes[0] == 0x02 && bytes[1] == 0x00 && bytes[2] == 0x0C && bytes[3] == 0x00;
