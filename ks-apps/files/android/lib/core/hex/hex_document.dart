import 'dart:convert';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;

/// Exception thrown for invalid hex editor operations.
class HexDocumentException implements Exception {
  HexDocumentException(this.message);
  final String message;
  @override
  String toString() => message;
}

enum HexEditKind { overwrite, insert, delete }

class _HexEdit {
  _HexEdit({
    required this.kind,
    required this.offset,
    required this.oldBytes,
    required this.newBytes,
    required this.beforeState,
    required this.afterState,
  });
  final HexEditKind kind;
  final int offset;
  final Uint8List oldBytes;
  final Uint8List newBytes;
  final int beforeState;
  final int afterState;
}

/// Editable in-memory byte buffer with undo/redo, search and checksums.
///
/// Designed for the KS Files hex editor. The source file is never modified
/// unless the caller explicitly writes [bytes] to a destination.
class HexDocument {
  HexDocument(List<int> bytes, {this.name = 'untitled.bin', this.path, this.readOnly = false})
      : _bytes = bytes is Uint8List ? Uint8List.fromList(bytes) : Uint8List.fromList(bytes),
        _originalLength = bytes.length;

  String name;
  String? path;
  bool readOnly;

  Uint8List _bytes;
  int _originalLength;
  int _state = 0;
  int _savedState = 0;
  int _nextState = 1;
  final List<_HexEdit> _history = [];
  int _cursor = 0; // points to the next edit slot (exclusive end of applied edits)
  static const int maxHistory = 500;

  int get length => _bytes.length;
  int get originalLength => _originalLength;
  bool get isDirty => _state != _savedState;
  bool get canUndo => _cursor > 0;
  bool get canRedo => _cursor < _history.length;

  /// Live byte data. Treat as read-only; use edit methods to mutate.
  Uint8List get bytes => _bytes;

  /// Returns a defensive copy of the bytes.
  Uint8List copyBytes() => Uint8List.fromList(_bytes);

  void markSaved() {
    _savedState = _state;
    _originalLength = _bytes.length;
    for (final e in _history) {
      // no-op; retained only for API clarity
    }
  }

  void _checkWritable() {
    if (readOnly) throw HexDocumentException('Document is read-only');
  }

  void _apply({
    required HexEditKind kind,
    required int offset,
    required Uint8List oldBytes,
    required Uint8List newBytes,
  }) {
    if (_cursor < _history.length) {
      _history.removeRange(_cursor, _history.length);
    }
    final edit = _HexEdit(
      kind: kind,
      offset: offset,
      oldBytes: oldBytes,
      newBytes: newBytes,
      beforeState: _state,
      afterState: _nextState++,
    );
    _history.add(edit);
    if (_history.length > maxHistory) _history.removeAt(0);
    _cursor = _history.length;
    _state = edit.afterState;
  }

  void _setBytes(Uint8List next) {
    _bytes = next;
  }

  /// Overwrites [data] starting at [offset] without changing length.
  void overwrite(int offset, List<int> data) {
    _checkWritable();
    if (offset < 0 || offset > _bytes.length) throw HexDocumentException('Offset out of range: $offset');
    if (data.isEmpty) return;
    if (offset + data.length > _bytes.length) {
      throw HexDocumentException('Overwrite of ${data.length} byte(s) at $offset exceeds file length ${_bytes.length}');
    }
    final old = Uint8List.fromList(_bytes.sublist(offset, offset + data.length));
    final next = Uint8List.fromList(_bytes);
    next.setRange(offset, offset + data.length, data);
    _setBytes(next);
    _apply(kind: HexEditKind.overwrite, offset: offset, oldBytes: old, newBytes: Uint8List.fromList(data));
  }

  /// Overwrites a single byte, returning the previous value.
  int setByte(int offset, int value) {
    _checkWritable();
    if (offset < 0 || offset >= _bytes.length) throw HexDocumentException('Offset out of range: $offset');
    if (value < 0 || value > 255) throw HexDocumentException('Byte value must be 0..255');
    final old = _bytes[offset];
    if (old == value) return old;
    overwrite(offset, [value]);
    return old;
  }

  /// Inserts [data] at [offset], shifting later bytes.
  void insert(int offset, List<int> data) {
    _checkWritable();
    if (offset < 0 || offset > _bytes.length) throw HexDocumentException('Offset out of range: $offset');
    if (data.isEmpty) return;
    final next = Uint8List(_bytes.length + data.length);
    next.setRange(0, offset, _bytes);
    next.setRange(offset, offset + data.length, data);
    next.setRange(offset + data.length, next.length, _bytes, offset);
    _setBytes(next);
    _apply(kind: HexEditKind.insert, offset: offset, oldBytes: Uint8List(0), newBytes: Uint8List.fromList(data));
  }

  /// Removes [count] bytes starting at [offset].
  Uint8List remove(int offset, int count) {
    _checkWritable();
    if (offset < 0 || offset > _bytes.length) throw HexDocumentException('Offset out of range: $offset');
    if (count <= 0) throw HexDocumentException('Delete length must be positive');
    if (offset + count > _bytes.length) {
      throw HexDocumentException('Delete of $count byte(s) at $offset exceeds file length ${_bytes.length}');
    }
    final removed = Uint8List.fromList(_bytes.sublist(offset, offset + count));
    final next = Uint8List(_bytes.length - count);
    next.setRange(0, offset, _bytes);
    next.setRange(offset, next.length, _bytes, offset + count);
    _setBytes(next);
    _apply(kind: HexEditKind.delete, offset: offset, oldBytes: removed, newBytes: Uint8List(0));
    return removed;
  }

  /// Appends [data] to the end of the document.
  void append(List<int> data) => insert(_bytes.length, data);

  bool undo() {
    if (!canUndo) return false;
    final edit = _history[--_cursor];
    switch (edit.kind) {
      case HexEditKind.overwrite:
        _bytes.setRange(edit.offset, edit.offset + edit.oldBytes.length, edit.oldBytes);
      case HexEditKind.insert:
        final next = Uint8List(_bytes.length - edit.newBytes.length);
        next.setRange(0, edit.offset, _bytes);
        next.setRange(edit.offset, next.length, _bytes, edit.offset + edit.newBytes.length);
        _setBytes(next);
      case HexEditKind.delete:
        final next = Uint8List(_bytes.length + edit.oldBytes.length);
        next.setRange(0, edit.offset, _bytes);
        next.setRange(edit.offset, edit.offset + edit.oldBytes.length, edit.oldBytes);
        next.setRange(edit.offset + edit.oldBytes.length, next.length, _bytes, edit.offset);
        _setBytes(next);
    }
    _state = edit.beforeState;
    return true;
  }

  bool redo() {
    if (!canRedo) return false;
    final edit = _history[_cursor++];
    switch (edit.kind) {
      case HexEditKind.overwrite:
        _bytes.setRange(edit.offset, edit.offset + edit.newBytes.length, edit.newBytes);
      case HexEditKind.insert:
        final next = Uint8List(_bytes.length + edit.newBytes.length);
        next.setRange(0, edit.offset, _bytes);
        next.setRange(edit.offset, edit.offset + edit.newBytes.length, edit.newBytes);
        next.setRange(edit.offset + edit.newBytes.length, next.length, _bytes, edit.offset);
        _setBytes(next);
      case HexEditKind.delete:
        final next = Uint8List(_bytes.length - edit.oldBytes.length);
        next.setRange(0, edit.offset, _bytes);
        next.setRange(edit.offset, next.length, _bytes, edit.offset + edit.oldBytes.length);
        _setBytes(next);
    }
    _state = edit.afterState;
    return true;
  }

  /// Discards all undo history while keeping the current bytes.
  void clearHistory() {
    _history.clear();
    _cursor = 0;
    _nextState = 1;
    _state = 0;
    _savedState = 0;
  }

  /// Finds the first occurrence of [pattern] at or after [from].
  /// Returns -1 when not found.
  int indexOf(List<int> pattern, {int from = 0}) {
    if (pattern.isEmpty) return -1;
    if (from < 0) from = 0;
    final limit = _bytes.length - pattern.length;
    if (limit < from) return -1;
    final first = pattern[0];
    outer:
    for (var i = from; i <= limit; i++) {
      if (_bytes[i] != first) continue;
      for (var j = 1; j < pattern.length; j++) {
        if (_bytes[i + j] != pattern[j]) continue outer;
      }
      return i;
    }
    return -1;
  }

  /// Finds all occurrences of [pattern], up to [maxResults].
  List<int> findAll(List<int> pattern, {int from = 0, int maxResults = 10000}) {
    final out = <int>[];
    if (pattern.isEmpty) return out;
    var pos = from;
    while (out.length < maxResults) {
      final hit = indexOf(pattern, from: pos);
      if (hit < 0) break;
      out.add(hit);
      pos = hit + 1;
    }
    return out;
  }

  int indexOfText(String text, {int from = 0, bool ignoreCase = false}) {
    if (!ignoreCase) return indexOf(utf8.encode(text), from: from);
    final haystack = latin1.decode(_bytes, allowInvalid: true).toLowerCase();
    final needle = text.toLowerCase();
    return haystack.indexOf(needle, from);
  }

  /// Replaces all occurrences of [pattern] with [replacement].
  /// Replacement length may differ from pattern length; edits are undoable as
  /// one logical operation only when equal length (overwrite), otherwise each
  /// replacement is recorded separately.
  int replaceAll(List<int> pattern, List<int> replacement, {bool insertMode = true}) {
    _checkWritable();
    if (pattern.isEmpty) throw HexDocumentException('Search pattern must not be empty');
    final hits = findAll(pattern);
    if (hits.isEmpty) return 0;
    for (final hit in hits.reversed) {
      if (!insertMode && replacement.length == pattern.length) {
        overwrite(hit, replacement);
      } else if (!insertMode) {
        throw HexDocumentException('Overwrite replacement must have the same length as the search pattern');
      } else {
        remove(hit, pattern.length);
        insert(hit, replacement);
      }
    }
    return hits.length;
  }

  /// Parses user-entered hex such as `DE AD BE EF`, `0xDE,0xAD` or `DEADBEEF`.
  static List<int>? parseHexPattern(String input) {
    var s = input.trim();
    if (s.isEmpty) return null;
    s = s.replaceAll(RegExp(r'0[xX]'), '').replaceAll(RegExp(r'[\s,;:_\-]'), '');
    if (s.isEmpty || s.length.isOdd) return null;
    if (!RegExp(r'^[0-9a-fA-F]+$').hasMatch(s)) return null;
    final out = <int>[];
    for (var i = 0; i < s.length; i += 2) {
      out.add(int.parse(s.substring(i, i + 2), radix: 16));
    }
    return out;
  }

  static String toHex(List<int> data) => data.map((b) => b.toRadixString(16).padLeft(2, '0').toUpperCase()).join(' ');

  /// Formats a classic hex dump for [start]..[start]+[length].
  String formatDump({int start = 0, int? length}) {
    final end = length == null ? _bytes.length : (start + length).clamp(0, _bytes.length);
    final sb = StringBuffer();
    for (var off = start; off < end; off += 16) {
      final rowEnd = (off + 16).clamp(0, end);
      final addr = off.toRadixString(16).padLeft(8, '0');
      final hex = StringBuffer();
      final ascii = StringBuffer();
      for (var i = off; i < rowEnd; i++) {
        final b = _bytes[i];
        hex.write(b.toRadixString(16).padLeft(2, '0').toUpperCase());
        hex.write(i == rowEnd - 1 ? '   ' : ' ');
        ascii.write(b >= 32 && b < 127 ? String.fromCharCode(b) : '.');
      }
      sb.writeln('$addr  ${hex.toString().padRight(48)}  |${ascii.toString().padRight(16)}|');
    }
    return sb.toString();
  }

  /// Checksums of the current content.
  Map<String, String> checksums() => {
        'MD5': crypto.md5.convert(_bytes).toString(),
        'SHA-1': crypto.sha1.convert(_bytes).toString(),
        'SHA-256': crypto.sha256.convert(_bytes).toString(),
      };

  static String formatHexNumber(int value, {int digits = 8}) {
    final negative = value < 0;
    final v = negative ? -value : value;
    final text = v.toRadixString(16).padLeft(digits, '0').toUpperCase();
    return negative ? '-0x$text' : '0x$text';
  }

  /// Decodes an offset expression such as `0x1F`, `1F` (hex by default) or
  /// `1Fh` / `255` with a decimal suffix `d`.
  static int? parseOffset(String input) {
    var s = input.trim().toLowerCase();
    if (s.isEmpty) return null;
    var radix = 16;
    if (s.startsWith('0x')) {
      s = s.substring(2);
    } else if (s.startsWith('0d')) {
      radix = 10;
      s = s.substring(2);
    } else if (s.endsWith('d')) {
      radix = 10;
      s = s.substring(0, s.length - 1);
    } else if (s.endsWith('h')) {
      s = s.substring(0, s.length - 1);
    }
    if (s.isEmpty) return null;
    return int.tryParse(s, radix: radix);
  }
}
