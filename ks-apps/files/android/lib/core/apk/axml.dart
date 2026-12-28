import 'dart:convert';
import 'dart:typed_data';

import 'package:xml/xml.dart' as xml;

import '../binary/bytes.dart';
import 'android_attr_ids.dart';
import 'res_strings.dart';

const String androidNamespace = 'http://schemas.android.com/apk/res/android';
const String toolsNamespace = 'http://schemas.android.com/tools';
const String xmlNamespace = 'http://www.w3.org/XML/1998/namespace';
const String xmlNsNamespace = 'http://www.w3.org/2000/xmlns/';

const int resXmlType = 0x0003;
const int resXmlStartNamespaceType = 0x0100;
const int resXmlEndNamespaceType = 0x0101;
const int resXmlStartElementType = 0x0102;
const int resXmlEndElementType = 0x0103;
const int resXmlCdataType = 0x0104;
const int resXmlResourceMapType = 0x0180;

const int typeNull = 0x00;
const int typeReference = 0x01;
const int typeAttribute = 0x02;
const int typeString = 0x03;
const int typeFloat = 0x04;
const int typeDimension = 0x05;
const int typeFraction = 0x06;
const int typeIntDec = 0x10;
const int typeIntHex = 0x11;
const int typeIntBoolean = 0x12;
const int typeColorArgb8 = 0x1c;
const int typeColorRgb8 = 0x1d;
const int typeColorArgb4 = 0x1e;
const int typeColorRgb4 = 0x1f;

const int noIndex = 0xFFFFFFFF;

/// One xmlns declaration captured in binary XML.
class AxmlNamespace {
  const AxmlNamespace(this.prefix, this.uri);
  final String prefix;
  final String uri;
}

/// Base class for nodes inside an AXML element.
abstract class AxmlNode {}

class AxmlText extends AxmlNode {
  AxmlText(this.text);
  String text;
}

class AxmlAttribute {
  AxmlAttribute({
    required this.name,
    this.namespaceUri,
    this.prefix,
    this.rawValue,
    required this.valueType,
    required this.valueData,
    this.resourceId,
  });

  String name;
  String? namespaceUri;
  String? prefix;
  String? rawValue;
  int valueType;
  int valueData;
  int? resourceId;

  String displayValue({String Function(int id)? resolveReference}) {
    return axmlValueToString(
      valueType,
      valueData,
      rawValue: rawValue,
      resolveReference: resolveReference,
    );
  }

  AxmlAttribute copy() => AxmlAttribute(
        name: name,
        namespaceUri: namespaceUri,
        prefix: prefix,
        rawValue: rawValue,
        valueType: valueType,
        valueData: valueData,
        resourceId: resourceId,
      );
}

class AxmlElement extends AxmlNode {
  AxmlElement({
    required this.name,
    this.namespaceUri,
    this.prefix,
    List<AxmlNamespace>? namespaceDeclarations,
    List<AxmlAttribute>? attributes,
    List<AxmlNode>? children,
    this.lineNumber = 0,
  })  : namespaceDeclarations = namespaceDeclarations ?? [],
        attributes = attributes ?? [],
        children = children ?? [];

  String name;
  String? namespaceUri;
  String? prefix;
  List<AxmlNamespace> namespaceDeclarations;
  List<AxmlAttribute> attributes;
  List<AxmlNode> children;
  int lineNumber;

  Iterable<AxmlElement> get childElements => children.whereType<AxmlElement>();

  AxmlElement? child(String localName) {
    for (final e in childElements) {
      if (e.name == localName) return e;
    }
    return null;
  }

  String? attributeValue(String localName, {String? namespaceUri = androidNamespace}) {
    for (final a in attributes) {
      if (a.name == localName && a.namespaceUri == namespaceUri) {
        return a.displayValue();
      }
    }
    return null;
  }

  String? plainAttribute(String localName) {
    for (final a in attributes) {
      if (a.name == localName && (a.namespaceUri == null || a.namespaceUri!.isEmpty)) {
        return a.displayValue();
      }
    }
    return null;
  }
}

class AxmlDocument {
  AxmlDocument({required this.root});
  AxmlElement root;
}

/// Result of decoding a binary XML document.
class AxmlDecodeResult {
  AxmlDecodeResult(this.document, this.stringPool, this.resourceMap);
  final AxmlDocument document;
  final ResStringPool stringPool;
  final List<int> resourceMap;
}

/// Encoder/decoder for Android binary XML (`AndroidManifest.xml`, compiled `res/*.xml`).
class AxmlCodec {
  /// Decodes binary XML to a DOM. [resolveReference] can turn resource ids into
  /// display names; it does not affect the stored typed values.
  static AxmlDecodeResult decode(Uint8List bytes, {String Function(int id)? resolveReference}) {
    final r = ByteReader(bytes, label: 'AXML');
    if (bytes.length < 8) throw BinaryFormatException('AXML too short');
    final rootType = r.u16(0);
    final rootHeader = r.u16(2);
    final rootSize = r.u32(4);
    if (rootType != resXmlType) {
      throw BinaryFormatException('Not binary XML (chunk type 0x${rootType.toRadixString(16)})');
    }
    var end = rootSize;
    if (end <= 0 || end > bytes.length) end = bytes.length;
    if (rootHeader < 8) throw BinaryFormatException('Invalid XML chunk header');
    var pool = ResStringPool(strings: const [], flags: 0, rawBytes: Uint8List(0));
    var resourceMap = <int>[];
    String poolString(int idx) {
      if (idx == noIndex || idx < 0 || idx >= pool.strings.length) return '';
      return pool.strings[idx];
    }

    final nsPrefixByUri = <String, String>{};
    final pendingNamespaces = <AxmlNamespace>[];
    final stack = <AxmlElement>[];
    AxmlElement? root;
    var pos = rootHeader;
    while (pos + 8 <= end) {
      final type = r.u16(pos);
      final headerSize = r.u16(pos + 2);
      final size = r.u32(pos + 4);
      if (headerSize < 8 || size < 8 || pos + size > bytes.length) {
        throw BinaryFormatException('Invalid XML chunk size', pos);
      }
      switch (type) {
        case resStringPoolType:
          final (p, _) = ResStringPool.read(r, pos);
          pool = p;
        case resXmlResourceMapType:
          final count = (size - headerSize) ~/ 4;
          resourceMap = List<int>.generate(count, (i) => r.u32(pos + headerSize + i * 4), growable: false);
        case resXmlStartNamespaceType:
          if (size >= 24) {
            final prefixIdx = r.u32(pos + 16);
            final uriIdx = r.u32(pos + 20);
            final prefix = poolString(prefixIdx);
            final uri = poolString(uriIdx);
            nsPrefixByUri[uri] = prefix;
            pendingNamespaces.add(AxmlNamespace(prefix, uri));
          }
        case resXmlEndNamespaceType:
          break;
        case resXmlStartElementType:
          if (size < 36) throw BinaryFormatException('Truncated start element', pos);
          final line = r.u32(pos + 8);
          final nsIdx = r.u32(pos + 16);
          final nameIdx = r.u32(pos + 20);
          final attrStart = r.u16(pos + 24);
          final attrSize = r.u16(pos + 26);
          final attrCount = r.u16(pos + 28);
          final idIndex = r.u16(pos + 30);
          final classIndex = r.u16(pos + 32);
          final styleIndex = r.u16(pos + 34);
          final nsUri = nsIdx == noIndex ? null : poolString(nsIdx);
          final el = AxmlElement(
            name: poolString(nameIdx),
            namespaceUri: nsUri,
            prefix: nsUri == null ? null : nsPrefixByUri[nsUri],
            namespaceDeclarations: List.of(pendingNamespaces),
            lineNumber: line,
          );
          pendingNamespaces.clear();
          if (attrSize < 20) throw BinaryFormatException('Invalid attribute size in AXML', pos);
          final attrBase = pos + 16 + attrStart;
          for (var i = 0; i < attrCount; i++) {
            final a = attrBase + i * attrSize;
            if (a + 20 > pos + size) throw BinaryFormatException('Attribute extends past element', a);
            final aNsIdx = r.u32(a);
            final aNameIdx = r.u32(a + 4);
            final aRawIdx = r.u32(a + 8);
            final dataType = r.u8(a + 15);
            final data = r.u32(a + 16);
            final aNs = aNsIdx == noIndex ? null : poolString(aNsIdx);
            final raw = aRawIdx == noIndex ? null : poolString(aRawIdx);
            var displayRaw = raw;
            if (dataType == typeString && data != noIndex && data < pool.strings.length) {
              displayRaw ??= pool.strings[data];
            }
            el.attributes.add(AxmlAttribute(
              name: poolString(aNameIdx),
              namespaceUri: aNs,
              prefix: aNs == null ? null : nsPrefixByUri[aNs],
              rawValue: displayRaw,
              valueType: dataType,
              valueData: data,
              resourceId: aNameIdx < resourceMap.length ? resourceMap[aNameIdx] : null,
            ));
          }
          // Indexes are unused by the DOM but validated for well-formedness.
          if (idIndex > attrCount || classIndex > attrCount || styleIndex > attrCount) {
            // Non-fatal: some packers leave stale indexes.
          }
          if (stack.isEmpty) {
            root = el;
          } else {
            stack.last.children.add(el);
          }
          stack.add(el);
        case resXmlEndElementType:
          if (stack.isNotEmpty) stack.removeLast();
        case resXmlCdataType:
          if (stack.isNotEmpty && size >= 28) {
            final dataIdx = r.u32(pos + 16);
            final text = poolString(dataIdx);
            stack.last.children.add(AxmlText(text));
          }
        default:
          // Unknown chunks (comments, etc.) are skipped.
          break;
      }
      pos += size;
    }
    if (root == null) throw BinaryFormatException('AXML document has no root element');
    return AxmlDecodeResult(AxmlDocument(root: root), pool, resourceMap);
  }

  /// Decodes binary XML and renders editable XML text.
  static String decodeToXml(Uint8List bytes, {String Function(int id)? resolveReference}) {
    final decoded = decode(bytes);
    return renderXml(decoded.document, resolveReference: resolveReference);
  }

  /// Renders a DOM as readable XML text.
  static String renderXml(AxmlDocument doc, {String Function(int id)? resolveReference}) {
    final sb = StringBuffer('<?xml version="1.0" encoding="utf-8"?>\n');
    _writeElement(sb, doc.root, 0, resolveReference);
    sb.writeln();
    return sb.toString();
  }

  static void _writeElement(StringBuffer sb, AxmlElement el, int depth, String Function(int id)? resolveReference) {
    final indent = '  ' * depth;
    final tag = el.prefix != null && el.namespaceUri != null ? '${el.prefix}:${el.name}' : el.name;
    sb.write('$indent<$tag');
    for (final ns in el.namespaceDeclarations) {
      if (ns.prefix.isEmpty) {
        sb.write(' xmlns="${_escapeAttr(ns.uri)}"');
      } else {
        sb.write(' xmlns:${ns.prefix}="${_escapeAttr(ns.uri)}"');
      }
    }
    for (final a in el.attributes) {
      final qName = a.prefix != null && a.namespaceUri != null ? '${a.prefix}:${a.name}' : a.name;
      final value = a.displayValue(resolveReference: resolveReference);
      sb.write(' $qName="${_escapeAttr(value)}"');
    }
    final hasText = el.children.any((c) => c is AxmlText);
    if (el.children.isEmpty) {
      sb.write(' />');
      return;
    }
    if (hasText) {
      sb.write('>');
      for (final c in el.children) {
        if (c is AxmlText) {
          sb.write(_escapeText(c.text));
        } else if (c is AxmlElement) {
          _writeElementInline(sb, c, resolveReference);
        }
      }
      sb.write('</$tag>');
      return;
    }
    sb.writeln('>');
    for (final c in el.children) {
      if (c is AxmlElement) {
        _writeElement(sb, c, depth + 1, resolveReference);
        sb.writeln();
      }
    }
    sb.write('$indent</$tag>');
  }

  static void _writeElementInline(StringBuffer sb, AxmlElement el, String Function(int id)? resolveReference) {
    final tag = el.prefix != null && el.namespaceUri != null ? '${el.prefix}:${el.name}' : el.name;
    sb.write('<$tag');
    for (final ns in el.namespaceDeclarations) {
      if (ns.prefix.isEmpty) {
        sb.write(' xmlns="${_escapeAttr(ns.uri)}"');
      } else {
        sb.write(' xmlns:${ns.prefix}="${_escapeAttr(ns.uri)}"');
      }
    }
    for (final a in el.attributes) {
      final qName = a.prefix != null && a.namespaceUri != null ? '${a.prefix}:${a.name}' : a.name;
      sb.write(' $qName="${_escapeAttr(a.displayValue(resolveReference: resolveReference))}"');
    }
    if (el.children.isEmpty) {
      sb.write(' />');
      return;
    }
    sb.write('>');
    for (final c in el.children) {
      if (c is AxmlText) {
        sb.write(_escapeText(c.text));
      } else if (c is AxmlElement) {
        _writeElementInline(sb, c, resolveReference);
      }
    }
    sb.write('</$tag>');
  }

  static String _escapeAttr(String s) => s
      .replaceAll('&', '&amp;')
      .replaceAll('<', '&lt;')
      .replaceAll('>', '&gt;')
      .replaceAll('"', '&quot;')
      .replaceAll('\n', '&#10;')
      .replaceAll('\r', '&#13;')
      .replaceAll('\t', '&#9;');

  static String _escapeText(String s) => s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

  /// Parses XML text and infers Android typed values.
  ///
  /// [resourceResolver] resolves `@type/name` / `@package:type/name` to a
  /// resource id. [attributeIdResolver] maps `(namespaceUri, localName)` to a
  /// framework/app attribute resource id; it defaults to the public Android
  /// framework attributes for the android namespace.
  static AxmlDocument parseXmlText(
    String xmlText, {
    int? Function(String reference)? resourceResolver,
    int? Function(String? namespaceUri, String localName)? attributeIdResolver,
    String Function(String? namespaceUri, String localName)? attributeKindResolver,
  }) {
    final xml.XmlDocument parsed;
    try {
      parsed = xml.XmlDocument.parse(xmlText);
    } on xml.XmlParserException catch (e) {
      throw BinaryFormatException('Invalid XML: ${e.message}');
    }
    int? defaultAttrId(String? ns, String local) {
      if (attributeIdResolver != null) {
        final custom = attributeIdResolver(ns, local);
        if (custom != null) return custom;
      }
      if (ns == androidNamespace) return kAndroidAttrIds[local];
      return null;
    }

    AxmlElement convert(xml.XmlElement node) {
      final el = AxmlElement(
        name: node.name.local,
        namespaceUri: _emptyToNull(node.name.namespaceUri),
        prefix: node.name.prefix,
        lineNumber: 0,
      );
      for (final attr in node.attributes) {
        final ns = attr.name.namespaceUri;
        if (ns == xmlNsNamespace) {
          if (attr.name.prefix == 'xmlns') {
            el.namespaceDeclarations.add(AxmlNamespace(attr.name.local, attr.value));
          } else if (attr.name.local == 'xmlns') {
            el.namespaceDeclarations.add(AxmlNamespace('', attr.value));
          }
          continue;
        }
        final attrNs = _emptyToNull(ns);
        final local = attr.name.local;
        final prefix = attr.name.prefix;
        final resourceId = defaultAttrId(attrNs, local);
        final kind = attributeKindResolver != null
            ? attributeKindResolver(attrNs, local)
            : _resolveKind(attrNs, local);
        el.attributes.add(_inferAttribute(
          name: local,
          namespaceUri: attrNs,
          prefix: prefix,
          value: attr.value,
          resourceId: resourceId,
          kind: kind,
          resourceResolver: resourceResolver,
          attributeIdResolver: defaultAttrId,
        ));
      }
      for (final child in node.children) {
        if (child is xml.XmlElement) {
          el.children.add(convert(child));
        } else if (child is xml.XmlCDATA) {
          if (child.value.isNotEmpty) el.children.add(AxmlText(child.value));
        } else if (child is xml.XmlText) {
          if (child.value.trim().isNotEmpty) el.children.add(AxmlText(child.value));
        }
      }
      return el;
    }

    return AxmlDocument(root: convert(parsed.rootElement));
  }

  static String? _emptyToNull(String? s) => (s == null || s.isEmpty) ? null : s;

  /// Encodes XML text directly to binary XML.
  static Uint8List encodeXml(
    String xmlText, {
    int? Function(String reference)? resourceResolver,
    int? Function(String? namespaceUri, String localName)? attributeIdResolver,
    String Function(String? namespaceUri, String localName)? attributeKindResolver,
  }) {
    final doc = parseXmlText(
      xmlText,
      resourceResolver: resourceResolver,
      attributeIdResolver: attributeIdResolver,
      attributeKindResolver: attributeKindResolver,
    );
    return encodeDocument(doc, attributeIdResolver: attributeIdResolver);
  }

  /// Encodes a DOM as binary XML.
  static Uint8List encodeDocument(
    AxmlDocument doc, {
    int? Function(String? namespaceUri, String localName)? attributeIdResolver,
  }) {
    int? attrId(AxmlAttribute a) {
      if (a.resourceId != null) return a.resourceId;
      if (a.namespaceUri == androidNamespace) return kAndroidAttrIds[a.name];
      if (attributeIdResolver != null) return attributeIdResolver(a.namespaceUri, a.name);
      return null;
    }

    // Pass 1: collect known attribute names for the resource map prefix.
    final pool = _StringPoolBuilder();
    final resourceAttrNames = <String>[];
    final resourceAttrIds = <int>[];
    final seenResourceAttr = <String>{};
    void visitForResourceMap(AxmlElement el) {
      for (final a in el.attributes) {
        final id = attrId(a);
        if (id != null && !seenResourceAttr.contains(a.name)) {
          seenResourceAttr.add(a.name);
          resourceAttrNames.add(a.name);
          resourceAttrIds.add(id);
        }
      }
      for (final c in el.childElements) {
        visitForResourceMap(c);
      }
    }

    visitForResourceMap(doc.root);
    for (final name in resourceAttrNames) {
      pool.index[name] = pool.strings.length;
      pool.strings.add(name);
    }

    // Find namespaces that are used but not declared; declare them on the root.
    final declared = <String>{};
    void collectDeclared(AxmlElement el) {
      for (final ns in el.namespaceDeclarations) {
        declared.add('${ns.prefix}\u0000${ns.uri}');
      }
      for (final c in el.childElements) {
        collectDeclared(c);
      }
    }

    collectDeclared(doc.root);
    final extraRootDecls = <AxmlNamespace>[];
    void collectUsed(AxmlElement el) {
      void use(String? prefix, String? uri) {
        if (uri == null) return;
        final key = '${prefix ?? ''}\u0000$uri';
        if (!declared.contains(key)) {
          declared.add(key);
          extraRootDecls.add(AxmlNamespace(prefix ?? '', uri));
        }
      }

      use(el.prefix, el.namespaceUri);
      for (final a in el.attributes) {
        use(a.prefix, a.namespaceUri);
      }
      for (final c in el.childElements) {
        collectUsed(c);
      }
    }

    collectUsed(doc.root);

    int idx(String s) => pool.intern(s);

    // Emit chunks.
    final chunks = ByteWriter();
    void writeNamespace(bool start, AxmlNamespace ns) {
      chunks.u16(start ? resXmlStartNamespaceType : resXmlEndNamespaceType);
      chunks.u16(16);
      chunks.u32(24);
      chunks.u32(1); // line
      chunks.u32(noIndex); // comment
      chunks.u32(idx(ns.prefix));
      chunks.u32(idx(ns.uri));
    }

    void writeElement(AxmlElement el) {
      final decls = <AxmlNamespace>[...el.namespaceDeclarations];
      if (identical(el, doc.root)) decls.addAll(extraRootDecls);
      for (final ns in decls) {
        writeNamespace(true, ns);
      }
      final nsIdx = el.namespaceUri == null ? noIndex : idx(el.namespaceUri!);
      final nameIdx = idx(el.name);
      final attrCount = el.attributes.length;
      chunks.u16(resXmlStartElementType);
      chunks.u16(16);
      chunks.u32(36 + attrCount * 20);
      chunks.u32(el.lineNumber > 0 ? el.lineNumber : 1);
      chunks.u32(noIndex);
      chunks.u32(nsIdx);
      chunks.u32(nameIdx);
      chunks.u16(20); // attributeStart
      chunks.u16(20); // attributeSize
      chunks.u16(attrCount);
      var idIndex = 0;
      for (var i = 0; i < attrCount; i++) {
        final a = el.attributes[i];
        if (a.namespaceUri == androidNamespace && a.name == 'id') idIndex = i + 1;
      }
      chunks.u16(idIndex);
      chunks.u16(0);
      chunks.u16(0);
      for (final a in el.attributes) {
        final aNs = a.namespaceUri == null ? noIndex : idx(a.namespaceUri!);
        final aName = idx(a.name);
        int rawIdx = noIndex;
        if (a.valueType == typeString) {
          final sIdx = idx(a.rawValue ?? pool.strings[a.valueData]);
          // The string value is interned as a raw-value string and reused as typed data.
          rawIdx = sIdx;
          chunks.u32(aNs);
          chunks.u32(aName);
          chunks.u32(rawIdx);
          chunks.u16(8);
          chunks.u8(0);
          chunks.u8(typeString);
          chunks.u32(sIdx);
        } else {
          chunks.u32(aNs);
          chunks.u32(aName);
          chunks.u32(rawIdx);
          chunks.u16(8);
          chunks.u8(0);
          chunks.u8(a.valueType);
          chunks.u32(a.valueData & 0xFFFFFFFF);
        }
      }
      for (final c in el.children) {
        if (c is AxmlElement) {
          writeElement(c);
        } else if (c is AxmlText) {
          final sIdx = idx(c.text);
          chunks.u16(resXmlCdataType);
          chunks.u16(16);
          chunks.u32(28);
          chunks.u32(1);
          chunks.u32(noIndex);
          chunks.u32(sIdx);
          chunks.u16(8);
          chunks.u8(0);
          chunks.u8(typeString);
          chunks.u32(sIdx);
        }
      }
      chunks.u16(resXmlEndElementType);
      chunks.u16(16);
      chunks.u32(24);
      chunks.u32(1);
      chunks.u32(noIndex);
      chunks.u32(nsIdx);
      chunks.u32(nameIdx);
      for (final ns in decls.reversed) {
        writeNamespace(false, ns);
      }
    }

    writeElement(doc.root);

    final stringPoolBytes = ResStringPool.build(pool.strings, utf8: true);
    final body = ByteWriter();
    body.bytes(stringPoolBytes);
    body.u16(resXmlResourceMapType);
    body.u16(8);
    body.u32(8 + resourceAttrIds.length * 4);
    for (final id in resourceAttrIds) {
      body.u32(id);
    }
    body.bytes(chunks.toBytes());

    final bodyBytes = body.toBytes();
    final out = ByteWriter(8 + bodyBytes.length);
    out.u16(resXmlType);
    out.u16(8);
    out.u32(8 + bodyBytes.length);
    out.bytes(bodyBytes);
    return out.toBytes();
  }

  // ---------------------------------------------------------------------------
  // Typed-value inference and formatting.

  static const Set<String> _stringAttrs = {
    'versionName', 'label', 'icon', 'roundIcon', 'theme', 'name', 'permission', 'authorities',
    'process', 'taskAffinity', 'targetActivity', 'parentActivityName', 'sharedUserId', 'value',
    'resource', 'scheme', 'host', 'port', 'path', 'pathPrefix', 'pathPattern', 'mimeType',
    'description', 'tag', 'function', 'action', 'category', 'data', 'targetPackage', 'package',
    'className', 'targetClass', 'defaultValue', 'settingsSliceUri', 'appComponentFactory',
    'backupAgent', 'manageSpaceActivity', 'zygotePreloadName', 'banner', 'logo', 'documentation',
    'requiredFeature', 'requiredNotFeature', 'license', 'key', 'valueFrom', 'summary', 'title',
    'contentDescription', 'text', 'hint', 'tooltipText', 'fontFamily', 'password', 'digits',
  };

  static const Set<String> _boolAttrs = {
    'exported', 'enabled', 'debuggable', 'allowBackup', 'supportsRtl', 'usesCleartextTraffic',
    'extractNativeLibs', 'requestLegacyExternalStorage', 'preserveLegacyExternalStorage',
    'hardwareAccelerated', 'largeHeap', 'stopWithTask', 'directBootAware',
    'defaultToDeviceProtectedStorage', 'testOnly', 'hasCode', 'persistent', 'killAfterRestore',
    'restoreAnyVersion', 'required', 'multiprocess', 'isolatedProcess', 'resizeableActivity',
    'enableOnBackInvokedCallback', 'allowAudioPlaybackCapture', 'requestRawExternalStorageAccess',
    'allowNativeHeapPointerTagging', 'visibleToInstantApps', 'isGame', 'isSplitRequired',
    'fullBackupOnly', 'usesCleartextTraffic', 'sandboxed', 'externalService', 'pruneInstantApps',
    'cantSaveState', 'textSelectable', 'clickable', 'focusable', 'singleLine', 'ellipsize',
    'scrollbars', 'fitsSystemWindows', 'clipToPadding', 'keepScreenOn', 'filterTouchesWhenObscured',
  };

  static const Set<String> _floatAttrs = {
    'alpha', 'rotation', 'rotationX', 'rotationY', 'scaleX', 'scaleY', 'translationX',
    'translationY', 'translationZ', 'fromXDelta', 'toXDelta', 'fromYDelta', 'toYDelta',
    'fromAlpha', 'toAlpha', 'fromXScale', 'toXScale', 'fromYScale', 'toYScale', 'pivotX',
    'pivotY', 'textScaleX', 'lineSpacingMultiplier', 'maxAspectRatio', 'minWidth', 'minHeight',
  };

  static const Set<String> _intAttrs = {
    'versionCode', 'compileSdkVersion', 'minSdkVersion', 'targetSdkVersion', 'maxSdkVersion',
    'installLocation', 'weightSum', 'maxLength', 'lines', 'maxLines', 'minLines', 'scrollbars',
    'layout_weight', 'columnCount', 'rowCount', 'spanCount', 'numColumns', 'progress',
    'max', 'checkedTextView', 'drawablePadding', 'lineSpacingExtra', 'textSize',
  };

  static const Map<String, int> _enums = {
    'launchMode|standard': 0, 'launchMode|singleTop': 1, 'launchMode|singleTask': 2,
    'launchMode|singleInstance': 3, 'launchMode|singleInstancePerTask': 4,
    'screenOrientation|unspecified': -1, 'screenOrientation|landscape': 0,
    'screenOrientation|portrait': 1, 'screenOrientation|user': 2, 'screenOrientation|behind': 3,
    'screenOrientation|sensor': 4, 'screenOrientation|nosensor': 5,
    'screenOrientation|sensorLandscape': 6, 'screenOrientation|sensorPortrait': 7,
    'screenOrientation|reverseLandscape': 8, 'screenOrientation|reversePortrait': 9,
    'screenOrientation|fullSensor': 10, 'screenOrientation|userLandscape': 11,
    'screenOrientation|userPortrait': 12, 'screenOrientation|fullUser': 13,
    'screenOrientation|locked': 14,
    'visibility|visible': 0, 'visibility|invisible': 4, 'visibility|gone': 8,
    'orientation|horizontal': 0, 'orientation|vertical': 1,
    'installLocation|auto': 0, 'installLocation|internalOnly': 1, 'installLocation|preferExternal': 2,
    'layout_width|match_parent': -1, 'layout_width|fill_parent': -1, 'layout_width|wrap_content': -2,
    'layout_height|match_parent': -1, 'layout_height|fill_parent': -1, 'layout_height|wrap_content': -2,
    'type|string': 0, 'type|integer': 1, 'type|boolean': 2, 'format|string': 0,
  };

  static const Map<String, Map<String, int>> _flags = {
    'configChanges': {
      'mcc': 0x0001, 'mnc': 0x0002, 'locale': 0x0004, 'touchscreen': 0x0008, 'keyboard': 0x0010,
      'keyboardHidden': 0x0020, 'navigation': 0x0040, 'orientation': 0x0080, 'screenLayout': 0x0100,
      'uiMode': 0x0200, 'screenSize': 0x0400, 'smallestScreenSize': 0x0800, 'density': 0x1000,
      'layoutDirection': 0x2000, 'colorMode': 0x4000, 'grammaticalGender': 0x8000,
      'fontScale': 0x40000000, 'fontWeightAdjustment': 0x20000000, 'mcc|mnc': 0x0003,
    },
    'windowSoftInputMode': {
      'stateUnspecified': 0x00, 'stateUnchanged': 0x01, 'stateHidden': 0x02,
      'stateAlwaysHidden': 0x03, 'stateVisible': 0x04, 'stateAlwaysVisible': 0x05,
      'adjustUnspecified': 0x00, 'adjustResize': 0x10, 'adjustPan': 0x20, 'adjustNothing': 0x30,
    },
    'protectionLevel': {
      'normal': 0x0, 'dangerous': 0x1, 'signature': 0x2, 'signatureOrSystem': 0x3,
      'privileged': 0x10, 'development': 0x20, 'appop': 0x40, 'pre23': 0x80, 'installer': 0x100,
      'verifier': 0x200, 'preinstalled': 0x400, 'setup': 0x800, 'instant': 0x1000,
      'runtime': 0x2000, 'oem': 0x4000, 'vendorPrivileged': 0x8000, 'textClassifier': 0x10000,
      'configurator': 0x20000, 'incidentReportApprover': 0x40000, 'appPredictor': 0x80000,
      'companion': 0x100000, 'retailDemo': 0x200000, 'recents': 0x400000, 'role': 0x800000,
      'knownSigner': 0x1000000, 'moduleLowest': 0x2000000,
    },
    'foregroundServiceType': {
      'dataSync': 0x1, 'mediaPlayback': 0x2, 'phoneCall': 0x4, 'location': 0x8,
      'connectedDevice': 0x10, 'mediaProjection': 0x20, 'camera': 0x40, 'microphone': 0x80,
      'health': 0x100, 'remoteMessaging': 0x200, 'systemExempted': 0x400, 'shortService': 0x800,
      'specialUse': 0x40000000,
    },
    'gravity': {
      'top': 0x30, 'bottom': 0x50, 'left': 0x03, 'right': 0x05, 'center_vertical': 0x10,
      'fill_vertical': 0x70, 'center_horizontal': 0x01, 'fill_horizontal': 0x07,
      'center': 0x11, 'fill': 0x77, 'clip_vertical': 0x80, 'clip_horizontal': 0x08,
      'start': 0x00800003, 'end': 0x00800005,
    },
    'ellipsize': {'none': 0, 'start': 1, 'middle': 2, 'end': 3, 'marquee': 4},
  };

  static String _resolveKind(String? namespaceUri, String localName) {
    if (namespaceUri != androidNamespace) return 'auto';
    if (_stringAttrs.contains(localName)) return 'string';
    if (_boolAttrs.contains(localName)) return 'bool';
    if (_floatAttrs.contains(localName)) return 'float';
    if (_enums.keys.any((k) => k.startsWith('$localName|'))) return 'enum';
    if (_flags.containsKey(localName)) return 'flags';
    if (localName == 'layout_width' || localName == 'layout_height') return 'enumOrDimension';
    if (_intAttrs.contains(localName)) return 'int';
    return 'auto';
  }

  static AxmlAttribute _inferAttribute({
    required String name,
    required String? namespaceUri,
    required String? prefix,
    required String value,
    required int? resourceId,
    required String kind,
    int? Function(String reference)? resourceResolver,
    int? Function(String? namespaceUri, String localName)? attributeIdResolver,
  }) {
    AxmlAttribute make(int type, int data, {String? raw}) => AxmlAttribute(
          name: name,
          namespaceUri: namespaceUri,
          prefix: prefix,
          rawValue: raw,
          valueType: type,
          valueData: data & 0xFFFFFFFF,
          resourceId: resourceId,
        );

    final trimmed = value.trim();

    // 1. References and attribute references (valid for almost every attr type).
    if (trimmed.startsWith('@')) {
      final ref = _parseReference(trimmed, resourceResolver);
      if (ref != null) return make(typeReference, ref);
      if (kind == 'string' || kind == 'auto') return make(typeString, 0, raw: value);
    }
    if (trimmed.startsWith('?')) {
      final attr = _parseThemeReference(trimmed, attributeIdResolver);
      if (attr != null) return make(typeAttribute, attr);
      if (kind == 'string' || kind == 'auto') return make(typeString, 0, raw: value);
    }

    switch (kind) {
      case 'string':
        return make(typeString, 0, raw: value);
      case 'bool':
        if (trimmed == 'true') return make(typeIntBoolean, 0xFFFFFFFF);
        if (trimmed == 'false') return make(typeIntBoolean, 0);
        // Fall through to literal inference for unusual values.
        break;
      case 'float':
        final d = double.tryParse(trimmed);
        if (d != null) {
          final bd = ByteData(4)..setFloat32(0, d);
          return make(typeFloat, bd.getUint32(0));
        }
        break;
      case 'enum':
        final map = <String, int>{};
        for (final entry in _enums.entries) {
          if (entry.key.startsWith('$name|')) map[entry.key.substring(name.length + 1)] = entry.value;
        }
        if (map.containsKey(trimmed)) return make(typeIntDec, map[trimmed]!);
        final i = _parseInt(trimmed);
        if (i != null) return make(typeIntDec, i);
        break;
      case 'flags':
        final map = _flags[name];
        if (map != null) {
          final parts = trimmed.split('|');
          var acc = 0;
          var ok = true;
          for (final rawPart in parts) {
            final part = rawPart.trim();
            if (part.isEmpty) continue;
            if (map.containsKey(part)) {
              acc |= map[part]!;
            } else if (name == 'configChanges' && part == 'mcc' && parts.contains('mnc')) {
              // handled by mcc|mnc entry
            } else {
              ok = false;
              break;
            }
          }
          if (ok && parts.isNotEmpty) return make(typeIntHex, acc);
        }
        final i = _parseInt(trimmed);
        if (i != null) return make(typeIntHex, i);
        break;
      case 'enumOrDimension':
      case 'int':
      case 'auto':
        break;
    }

    // 2. Booleans (only for bool attrs or generic inference).
    if (kind != 'string') {
      if (trimmed == 'true') return make(typeIntBoolean, 0xFFFFFFFF);
      if (trimmed == 'false') return make(typeIntBoolean, 0);
    }

    // 3. Colours.
    if (trimmed.startsWith('#')) {
      final color = _parseColor(trimmed);
      if (color != null) return make(color.$1, color.$2);
    }

    // 4. Floats for float-typed attributes.
    if (kind == 'float') {
      final d = double.tryParse(trimmed);
      if (d != null) {
        final bd = ByteData(4)..setFloat32(0, d);
        return make(typeFloat, bd.getUint32(0));
      }
    }

    // 5. Dimensions and fractions.
    final dim = _parseDimension(trimmed);
    if (dim != null) return make(typeDimension, dim);
    final frac = _parseFraction(trimmed);
    if (frac != null) return make(typeFraction, frac);

    // 6. Integers (including explicit hex).
    final intVal = _parseInt(trimmed);
    if (intVal != null && kind != 'string') {
      if (trimmed.startsWith('0x') || trimmed.startsWith('0X') || trimmed.startsWith('-0x') || trimmed.startsWith('-0X')) {
        return make(typeIntHex, intVal);
      }
      return make(typeIntDec, intVal);
    }

    // 7. Decimal numbers in numeric contexts become floats.
    if ((kind == 'auto' || kind == 'float') && trimmed.contains('.')) {
      final d = double.tryParse(trimmed);
      if (d != null) {
        final bd = ByteData(4)..setFloat32(0, d);
        return make(typeFloat, bd.getUint32(0));
      }
    }

    // 8. Fallback: plain string.
    return make(typeString, 0, raw: value);
  }

  static int? _parseInt(String s) {
    if (s.isEmpty) return null;
    var t = s;
    var negative = false;
    if (t.startsWith('-')) {
      negative = true;
      t = t.substring(1);
    } else if (t.startsWith('+')) {
      t = t.substring(1);
    }
    int? v;
    if (t.startsWith('0x') || t.startsWith('0X')) {
      v = int.tryParse(t.substring(2), radix: 16);
    } else if (RegExp(r'^\d+$').hasMatch(t)) {
      v = int.tryParse(t, radix: 10);
    }
    if (v == null) return null;
    if (v > 0xFFFFFFFF) return null;
    if (negative) v = -v;
    return v & 0xFFFFFFFF;
  }

  static (int, int)? _parseColor(String s) {
    final hex = s.substring(1);
    if (!RegExp(r'^[0-9a-fA-F]+$').hasMatch(hex)) return null;
    switch (hex.length) {
      case 3:
        final r = int.parse(hex[0] * 2, radix: 16);
        final g = int.parse(hex[1] * 2, radix: 16);
        final b = int.parse(hex[2] * 2, radix: 16);
        return (typeColorRgb4, 0xFF000000 | (r << 16) | (g << 8) | b);
      case 4:
        final a = int.parse(hex[0] * 2, radix: 16);
        final r = int.parse(hex[1] * 2, radix: 16);
        final g = int.parse(hex[2] * 2, radix: 16);
        final b = int.parse(hex[3] * 2, radix: 16);
        return (typeColorArgb4, (a << 24) | (r << 16) | (g << 8) | b);
      case 6:
        return (typeColorRgb8, 0xFF000000 | int.parse(hex, radix: 16));
      case 8:
        return (typeColorArgb8, int.parse(hex, radix: 16));
    }
    return null;
  }

  static int? _parseReference(String s, int? Function(String reference)? resolver) {
    final body = s.substring(1);
    if (body == 'null') return 0;
    if (body == 'empty') return 0;
    var t = body.startsWith('+') ? body.substring(1) : body;
    if (t.startsWith('0x') || t.startsWith('0X') || t.startsWith('*')) {
      final hex = t.startsWith('*') ? t.substring(1) : t;
      if (hex.startsWith('0x') || hex.startsWith('0X')) {
        final v = int.tryParse(hex.substring(2), radix: 16);
        if (v != null && v <= 0xFFFFFFFF) return v;
      }
    }
    if (resolver != null) {
      final id = resolver(trimmedRef(t));
      if (id != null) return id;
      // Try without an explicit package or with the android: prefix stripped.
      final colon = t.indexOf(':');
      if (colon > 0) {
        final rest = t.substring(colon + 1);
        final id2 = resolver(rest);
        if (id2 != null) return id2;
      }
    }
    return null;
  }

  static String trimmedRef(String t) => t.startsWith('+') ? t.substring(1) : t;

  static int? _parseThemeReference(String s, int? Function(String? namespaceUri, String localName)? resolver) {
    var body = s.substring(1);
    if (body.startsWith('?') ) body = body.substring(1);
    if (body.startsWith('attr/')) body = body.substring(5);
    if (body.startsWith('android:attr/')) body = body.substring(12);
    if (body.startsWith('android:')) body = body.substring(8);
    if (body.startsWith('0x') || body.startsWith('0X')) {
      final v = int.tryParse(body.substring(2), radix: 16);
      if (v != null && v <= 0xFFFFFFFF) return v;
    }
    if (resolver != null) {
      final id = resolver(androidNamespace, body);
      if (id != null) return id;
    }
    return kAndroidAttrIds[body];
  }

  static const List<double> _radixMults = [
    1.0 / 256.0,
    1.0 / 32768.0,
    1.0 / 8388608.0,
    1.0 / 2147483648.0,
  ];

  static int? _parseDimension(String s) {
    final m = RegExp(r'^(-?(?:\d+\.?\d*|\.\d+))(dp|dip|sp|px|pt|in|mm)$').firstMatch(s);
    if (m == null) return null;
    final value = double.parse(m.group(1)!);
    final unit = switch (m.group(2)!) {
      'px' => 0,
      'dp' || 'dip' => 1,
      'sp' => 2,
      'pt' => 3,
      'in' => 4,
      'mm' => 5,
      _ => 0,
    };
    return encodeComplex(value, unit);
  }

  static int? _parseFraction(String s) {
    final m = RegExp(r'^(-?(?:\d+\.?\d*|\.\d+))(%p|%)$').firstMatch(s);
    if (m == null) return null;
    final value = double.parse(m.group(1)!);
    final unit = m.group(2) == '%' ? 0 : 1;
    return encodeComplex(value, unit);
  }

  /// Encodes a complex (dimension/fraction) value as a 32-bit Res_value data word.
  static int encodeComplex(double value, int unit) {
    const maxMantissa = 0x7FFFFF;
    const minMantissa = -0x800000;
    for (final (radix, scale) in [(2, 32768.0), (1, 128.0), (0, 1.0), (3, 8388608.0)]) {
      final m = (value * scale).round();
      if (m >= minMantissa && m <= maxMantissa) {
        // Radix 0 only represents whole numbers; skip if it would lose precision.
        if (radix == 0 && (value - m).abs() > 1e-9) continue;
        return (((m << 8) & 0xFFFFFF00) | ((radix & 0x3) << 4) | (unit & 0xF)) & 0xFFFFFFFF;
      }
    }
    final m = value > 0 ? maxMantissa : minMantissa;
    return (((m << 8) & 0xFFFFFF00) | (1 << 4) | (unit & 0xF)) & 0xFFFFFFFF;
  }

  /// Decodes a complex value and returns its numeric part.
  static double decodeComplex(int data) {
    final radix = (data >> 4) & 0x3;
    var v = data & 0xFFFFFF00;
    if (v >= 0x80000000) v -= 0x100000000;
    return v * _radixMults[radix];
  }
}

class _StringPoolBuilder {
  final List<String> strings = [];
  final Map<String, int> index = {};

  int intern(String s) {
    final existing = index[s];
    if (existing != null) return existing;
    final i = strings.length;
    strings.add(s);
    index[s] = i;
    return i;
  }
}

/// Formats a typed Android value for display and XML text.
String axmlValueToString(
  int valueType,
  int valueData, {
  String? rawValue,
  String Function(int id)? resolveReference,
}) {
  switch (valueType) {
    case typeNull:
      return valueData == 1 ? '@empty' : '@null';
    case typeReference:
      if (valueData == 0) return '@null';
      final resolved = resolveReference?.call(valueData);
      return resolved ?? '@0x${valueData.toRadixString(16).padLeft(8, '0')}';
    case typeAttribute:
      return '?0x${valueData.toRadixString(16).padLeft(8, '0')}';
    case typeString:
      return rawValue ?? '';
    case typeFloat:
      final bd = ByteData(4)..setUint32(0, valueData & 0xFFFFFFFF);
      final f = bd.getFloat32(0);
      return _formatDouble(f);
    case typeDimension:
      final unit = switch (valueData & 0xF) {
        0 => 'px',
        1 => 'dp',
        2 => 'sp',
        3 => 'pt',
        4 => 'in',
        5 => 'mm',
        _ => '',
      };
      return '${_formatDouble(AxmlCodec.decodeComplex(valueData))}$unit';
    case typeFraction:
      final unit = (valueData & 0xF) == 0 ? '%' : '%p';
      return '${_formatDouble(AxmlCodec.decodeComplex(valueData) * 100)}$unit';
    case typeIntDec:
      final v = valueData >= 0x80000000 ? valueData - 0x100000000 : valueData;
      return v.toString();
    case typeIntHex:
      return '0x${(valueData & 0xFFFFFFFF).toRadixString(16)}';
    case typeIntBoolean:
      return valueData != 0 ? 'true' : 'false';
    case typeColorArgb8:
    case typeColorRgb8:
    case typeColorArgb4:
    case typeColorRgb4:
      return '#${(valueData & 0xFFFFFFFF).toRadixString(16).padLeft(8, '0').toUpperCase()}';
    default:
      if (rawValue != null) return rawValue;
      return '0x${valueData.toRadixString(16)}';
  }
}

String _formatDouble(double v) {
  if (v == v.roundToDouble() && v.abs() < 1e15) return v.toInt().toString();
  var s = v.toStringAsFixed(4);
  while (s.contains('.') && (s.endsWith('0') || s.endsWith('.'))) {
    s = s.substring(0, s.length - 1);
  }
  return s;
}

/// Encodes UTF-8 XML text as binary XML convenience wrapper.
Uint8List encodeAxmlFromXml(
  String xmlText, {
  int? Function(String reference)? resourceResolver,
  int? Function(String? namespaceUri, String localName)? attributeIdResolver,
}) =>
    AxmlCodec.encodeXml(xmlText, resourceResolver: resourceResolver, attributeIdResolver: attributeIdResolver);

/// Quick check for a binary XML header.
bool looksLikeAxml(Uint8List bytes) => bytes.length >= 8 && bytes[0] == 0x03 && bytes[1] == 0x00 && bytes[2] == 0x08 && bytes[3] == 0x00;

/// Re-exported helper so callers do not need dart:convert for XML bytes.
Uint8List utf8XmlBytes(String xmlText) => Uint8List.fromList(utf8.encode(xmlText));
