import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/files/file_service.dart';
import '../../core/hex/hex_document.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class HexEditorScreen extends StatefulWidget {
  const HexEditorScreen({super.key, required this.state});
  final AppState state;

  @override
  State<HexEditorScreen> createState() => _HexEditorScreenState();
}

class _HexEditorScreenState extends State<HexEditorScreen> {
  static const int _rowHeight = 22.0;
  static const int _maxOpenBytes = 64 * 1024 * 1024;

  HexDocument? _doc;
  void Function(Uint8List bytes)? _apply;
  AppTab? _returnTab;
  bool _dirtyTracked = false;

  int? _selectedOffset;
  int _bpr = 16;
  final ScrollController _scroll = ScrollController();
  final TextEditingController _gotoCtrl = TextEditingController();
  final TextEditingController _byteCtrl = TextEditingController();
  final TextEditingController _findCtrl = TextEditingController();
  final TextEditingController _replaceCtrl = TextEditingController();
  bool _showInspector = true;
  bool _showFind = false;
  bool _findHex = false;
  bool _findCase = false;
  List<int> _matches = const [];
  Set<int> _matchBytes = const {};
  int _matchIndex = -1;
  int _patternLength = 0;
  Map<String, String>? _checksums;

  @override
  void initState() {
    super.initState();
    widget.state.hexRequest.addListener(_onRequest);
    WidgetsBinding.instance.addPostFrameCallback((_) => _onRequest());
  }

  @override
  void dispose() {
    widget.state.hexRequest.removeListener(_onRequest);
    _scroll.dispose();
    _gotoCtrl.dispose();
    _byteCtrl.dispose();
    _findCtrl.dispose();
    _replaceCtrl.dispose();
    super.dispose();
  }

  void _onRequest() {
    final payload = widget.state.hexRequest.value;
    if (payload == null) return;
    widget.state.hexRequest.value = null;
    _requestLoad(payload.bytes, payload.name, payload.path, apply: payload.apply, returnTab: payload.returnTab, initialOffset: payload.initialOffset);
  }

  Future<void> _requestLoad(
    Uint8List bytes,
    String name, {
    String? path,
    void Function(Uint8List bytes)? apply,
    AppTab? returnTab,
    int initialOffset = 0,
  }) async {
    final current = _doc;
    if (current != null && current.isDirty) {
      final ok = await showConfirmDialog(
        context,
        title: 'Discard unsaved edits?',
        message: 'The current document "${current.name}" has unsaved changes. Opening another file discards them.',
        confirmLabel: 'Discard & open',
        destructive: true,
      );
      if (!ok || !mounted) return;
    }
    if (bytes.length > _maxOpenBytes) {
      if (mounted) {
        await showMessageDialog(
          context,
          title: 'File too large',
          message: 'The hex editor loads files up to ${formatBytes(_maxOpenBytes)} into memory. This file is ${formatBytes(bytes.length)}.',
          error: true,
        );
      }
      return;
    }
    setState(() {
      _doc = HexDocument(bytes, name: name, path: path);
      _apply = apply;
      _returnTab = returnTab;
      _selectedOffset = null;
      _matches = const [];
      _matchBytes = const {};
      _matchIndex = -1;
      _checksums = null;
      _showFind = false;
      _gotoCtrl.clear();
      _byteCtrl.clear();
      _dirtyTracked = false;
    });
    if (initialOffset > 0) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) _jumpToOffset(initialOffset, select: true);
      });
    }
  }

  Future<void> _pickAndOpen() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Open file in hex editor');
      if (picked == null || !mounted) return;
      await _requestLoad(picked.bytes, picked.name, path: picked.path);
    } catch (e) {
      if (mounted) showKsSnack(context, 'Could not open file: $e', error: true);
    }
  }

  void _afterEdit({bool jumpToSelection = false}) {
    final doc = _doc;
    if (doc == null) return;
    if (_selectedOffset != null && _selectedOffset! >= doc.length) {
      _selectedOffset = doc.length == 0 ? null : doc.length - 1;
    }
    _matches = const [];
    _matchBytes = const {};
    _matchIndex = -1;
    _checksums = null;
    setState(() {});
    _syncByteField();
    if (jumpToSelection && _selectedOffset != null) _scrollToOffset(_selectedOffset!);
  }

  void _syncByteField() {
    final doc = _doc;
    final off = _selectedOffset;
    if (doc == null || off == null || off >= doc.length) {
      _byteCtrl.clear();
      return;
    }
    final text = doc.bytes[off].toRadixString(16).padLeft(2, '0').toUpperCase();
    if (_byteCtrl.text.toUpperCase() != text) _byteCtrl.text = text;
  }

  void _selectOffset(int offset, {bool scroll = false}) {
    final doc = _doc;
    if (doc == null) return;
    if (doc.length == 0) {
      setState(() => _selectedOffset = null);
      return;
    }
    final clamped = offset.clamp(0, doc.length - 1);
    setState(() => _selectedOffset = clamped);
    _syncByteField();
    if (scroll) _scrollToOffset(clamped);
  }

  void _scrollToOffset(int offset) {
    final doc = _doc;
    if (doc == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !_scroll.hasClients) return;
      final row = offset ~/ _bpr;
      final maxExtent = _scroll.position.maxScrollExtent;
      final target = (row * _rowHeight - 3 * _rowHeight).clamp(0.0, maxExtent);
      _scroll.jumpTo(target);
    });
  }

  void _jumpToOffset(int offset, {bool select = true}) {
    final doc = _doc;
    if (doc == null) return;
    if (doc.length == 0) {
      showKsSnack(context, 'The document is empty', error: true);
      return;
    }
    if (offset < 0 || offset >= doc.length) {
      showKsSnack(context, 'Offset ${HexDocument.formatHexNumber(offset)} is outside the document (${HexDocument.formatHexNumber(doc.length - 1)} max)', error: true);
      return;
    }
    if (select) {
      setState(() => _selectedOffset = offset);
      _syncByteField();
    }
    _scrollToOffset(offset);
  }

  void _gotoFromField() {
    final parsed = HexDocument.parseOffset(_gotoCtrl.text);
    if (parsed == null) {
      showKsSnack(context, 'Enter an offset such as 0x1F, 1Fh or 255d', error: true);
      return;
    }
    _jumpToOffset(parsed);
  }

  Future<void> _undo() async {
    final doc = _doc;
    if (doc == null || !doc.canUndo) return;
    doc.undo();
    _afterEdit();
  }

  Future<void> _redo() async {
    final doc = _doc;
    if (doc == null || !doc.canRedo) return;
    doc.redo();
    _afterEdit();
  }

  Future<void> _saveInPlace() async {
    final doc = _doc;
    if (doc == null) return;
    final path = doc.path;
    if (path == null) {
      await _saveAs();
      return;
    }
    if (!doc.isDirty) {
      showKsSnack(context, 'No unsaved changes');
      return;
    }
    final ok = await showConfirmDialog(
      context,
      title: 'Save changes to file?',
      message: 'Overwrite "$path" with ${formatBytes(doc.length)}?\n\nUse "Save copy" to write the result to a new location and keep the original intact.',
      confirmLabel: 'Overwrite file',
      destructive: true,
    );
    if (!ok || !mounted) return;
    try {
      final tmp = File('$path.ks_tmp');
      await tmp.writeAsBytes(doc.bytes, flush: true);
      await tmp.rename(path);
      doc.markSaved();
      _dirtyTracked = false;
      widget.state.recordRecent(path);
      if (mounted) {
        setState(() {});
        showKsSnack(context, 'Saved ${doc.name}');
      }
    } catch (e) {
      if (mounted) showKsSnack(context, 'Save failed: $e', error: true);
    }
  }

  Future<void> _saveAs() async {
    final doc = _doc;
    if (doc == null) return;
    try {
      final outcome = await saveBytesInteractive(doc.copyBytes(), doc.name);
      if (!outcome.cancelled && mounted) {
        showKsSnack(context, 'Saved copy to ${outcome.location ?? 'selected location'}');
      }
    } catch (e) {
      if (mounted) showKsSnack(context, 'Save failed: $e', error: true);
    }
  }

  Future<void> _applyToTarget() async {
    final doc = _doc;
    final apply = _apply;
    if (doc == null || apply == null) return;
    apply(doc.copyBytes());
    doc.markSaved();
    if (!mounted) return;
    showKsSnack(context, 'Applied ${formatBytes(doc.length)} to the APK workspace');
    if (_returnTab != null) widget.state.setTab(_returnTab!);
  }

  void _setByte() {
    final doc = _doc;
    final off = _selectedOffset;
    if (doc == null || off == null) return;
    var text = _byteCtrl.text.trim().toUpperCase();
    if (text.startsWith('0X')) text = text.substring(2);
    if (text.length == 1) text = '0$text';
    final value = int.tryParse(text, radix: 16);
    if (value == null || value < 0 || value > 255 || text.length != 2) {
      showKsSnack(context, 'Enter exactly one byte in hex (00–FF)', error: true);
      return;
    }
    doc.setByte(off, value);
    _afterEdit();
  }

  Future<void> _overwriteDialog() async {
    final doc = _doc;
    final off = _selectedOffset;
    if (doc == null) return;
    if (off == null) {
      showKsSnack(context, 'Select a byte position first', error: true);
      return;
    }
    final value = await showTextInputDialog(
      context,
      title: 'Overwrite bytes',
      message: 'Starting at ${HexDocument.formatHexNumber(off)} (${doc.length - off} bytes available). Enter hex bytes; the file length does not change.',
      label: 'Hex bytes',
      initial: HexDocument.toHex(doc.bytes.sublist(off, math.min(doc.length, off + 4))),
      confirmLabel: 'Overwrite',
      validator: (v) {
        final bytes = HexDocument.parseHexPattern(v);
        if (bytes == null || bytes.isEmpty) return 'Enter hex bytes such as DE AD BE EF';
        if (off + bytes.length > doc.length) return 'Exceeds end of file — use "Insert bytes" instead';
        return null;
      },
    );
    if (value == null || !mounted) return;
    final bytes = HexDocument.parseHexPattern(value)!;
    doc.overwrite(off, bytes);
    _afterEdit();
    showKsSnack(context, 'Overwrote ${bytes.length} byte(s) at ${HexDocument.formatHexNumber(off)}');
  }

  Future<void> _insertDialog() async {
    final doc = _doc;
    if (doc == null) return;
    final at = _selectedOffset ?? doc.length;
    final value = await showTextInputDialog(
      context,
      title: 'Insert bytes',
      message: 'Inserted before ${HexDocument.formatHexNumber(at)}. The document grows by the number of bytes entered.',
      label: 'Hex bytes',
      initial: '00',
      confirmLabel: 'Insert',
      validator: (v) => HexDocument.parseHexPattern(v) == null ? 'Enter hex bytes such as 90 00' : null,
    );
    if (value == null || !mounted) return;
    final bytes = HexDocument.parseHexPattern(value)!;
    doc.insert(at, bytes);
    setState(() => _selectedOffset = at);
    _afterEdit(jumpToSelection: true);
    showKsSnack(context, 'Inserted ${bytes.length} byte(s) at ${HexDocument.formatHexNumber(at)}');
  }

  Future<void> _deleteDialog() async {
    final doc = _doc;
    if (doc == null) return;
    final off = _selectedOffset;
    if (off == null || off >= doc.length) {
      showKsSnack(context, 'Select a byte position first', error: true);
      return;
    }
    final remaining = doc.length - off;
    final countText = await showTextInputDialog(
      context,
      title: 'Delete bytes',
      message: 'Delete bytes starting at ${HexDocument.formatHexNumber(off)} ($remaining byte(s) remain to the end of the document).',
      label: 'Byte count',
      initial: '1',
      confirmLabel: 'Delete',
      validator: (v) {
        final n = int.tryParse(v.trim(), radix: 10);
        if (n == null || n <= 0) return 'Enter a positive number';
        if (n > remaining) return 'Only $remaining byte(s) available from this offset';
        return null;
      },
    );
    if (countText == null || !mounted) return;
    final count = int.parse(countText.trim());
    doc.remove(off, count);
    _afterEdit();
    showKsSnack(context, 'Deleted $count byte(s)');
  }

  void _parsePattern(String input) {}

  List<int>? _findPattern() {
    if (_findHex) {
      return HexDocument.parseHexPattern(_findCtrl.text);
    }
    final text = _findCtrl.text;
    if (text.isEmpty) return null;
    return utf8.encode(text);
  }

  void _runFind() {
    final doc = _doc;
    if (doc == null) return;
    final query = _findCtrl.text;
    if (query.isEmpty) {
      showKsSnack(context, 'Enter text or hex bytes to find', error: true);
      return;
    }
    final hits = <int>[];
    int patternLen;
    if (_findHex) {
      final pattern = HexDocument.parseHexPattern(query);
      if (pattern == null || pattern.isEmpty) {
        showKsSnack(context, 'Hex pattern must contain an even number of hex digits', error: true);
        return;
      }
      patternLen = pattern.length;
      hits.addAll(doc.findAll(pattern, maxResults: 5000));
    } else {
      patternLen = utf8.encode(query).length;
      var from = 0;
      while (hits.length < 5000) {
        final idx = doc.indexOfText(query, from: from, ignoreCase: _findCase);
        if (idx < 0) break;
        hits.add(idx);
        from = idx + math.max(1, query.length);
      }
    }
    final matchBytes = <int>{};
    for (final hit in hits) {
      for (var i = 0; i < patternLen && hit + i < doc.length; i++) {
        matchBytes.add(hit + i);
      }
    }
    setState(() {
      _matches = hits;
      _matchBytes = matchBytes;
      _patternLength = patternLen;
      _matchIndex = hits.isEmpty ? -1 : 0;
    });
    if (hits.isEmpty) {
      showKsSnack(context, 'No matches found');
    } else {
      _jumpToOffset(hits.first);
    }
  }

  void _stepMatch(int delta) {
    if (_matches.isEmpty) return;
    final next = (_matchIndex + delta) % _matches.length;
    setState(() => _matchIndex = next < 0 ? next + _matches.length : next);
    _jumpToOffset(_matches[_matchIndex]);
  }

  void _replaceAll() {
    final doc = _doc;
    if (doc == null) return;
    final pattern = _findPattern();
    if (pattern == null || pattern.isEmpty) {
      showKsSnack(context, _findHex ? 'Enter a valid hex pattern' : 'Enter the text to find', error: true);
      return;
    }
    final List<int> replacement;
    if (_findHex) {
      final parsed = HexDocument.parseHexPattern(_replaceCtrl.text);
      if (parsed == null) {
        showKsSnack(context, 'Replacement must be valid hex bytes (or empty)', error: true);
        return;
      }
      replacement = parsed;
    } else {
      replacement = utf8.encode(_replaceCtrl.text);
    }
    try {
      final count = doc.replaceAll(pattern, replacement, insertMode: true);
      if (count == 0) {
        showKsSnack(context, 'No matches found');
        return;
      }
      _afterEdit();
      showKsSnack(context, 'Replaced $count occurrence(s)');
    } catch (e) {
      showKsSnack(context, '$e', error: true);
    }
  }

  void _computeChecksums() {
    final doc = _doc;
    if (doc == null) return;
    setState(() => _checksums = doc.checksums());
  }

  @override
  Widget build(BuildContext context) {
    final doc = _doc;
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildToolbar(context),
        if (_showFind && doc != null) _buildFindBar(context),
        Expanded(
          child: doc == null
              ? EmptyState(
                  icon: Icons.memory_rounded,
                  title: 'Hex & binary editor',
                  message: 'Open any file as raw bytes to inspect and edit it with structure-safe hex input, insert/delete, undo/redo, search & replace, and MD5/SHA checksums. Files up to ${formatBytes(_maxOpenBytes)}.',
                  action: FilledButton.icon(
                    onPressed: _pickAndOpen,
                    icon: const Icon(Icons.file_open_rounded, size: 18),
                    label: const Text('Open file'),
                  ),
                )
              : _buildEditor(context),
        ),
      ],
    );
  }

  Widget _buildToolbar(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final doc = _doc;
    final canEdit = doc != null;
    Widget sep() => Container(width: 1, height: 22, color: scheme.outlineVariant, margin: const EdgeInsets.symmetric(horizontal: 4));
    return Container(
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
      ),
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
        child: Row(
          children: [
            TextButton.icon(onPressed: _pickAndOpen, icon: const Icon(Icons.file_open_rounded, size: 17), label: const Text('Open')),
            if (doc != null) ...[
              const SizedBox(width: 4),
              Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(doc.name, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13)),
                      if (doc.isDirty) ...[const SizedBox(width: 6), const Pill('Modified', color: Color(0xFFC27C0E))],
                    ],
                  ),
                  Text(
                    '${formatBytes(doc.length)}${doc.path == null ? '' : ' · ${doc.path}'}',
                    style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant),
                  ),
                ],
              ),
            ],
            sep(),
            IconButton(tooltip: 'Undo', onPressed: canEdit && doc.canUndo ? _undo : null, icon: const Icon(Icons.undo_rounded, size: 19)),
            IconButton(tooltip: 'Redo', onPressed: canEdit && doc.canRedo ? _redo : null, icon: const Icon(Icons.redo_rounded, size: 19)),
            sep(),
            IconButton(tooltip: 'Find & replace', onPressed: canEdit ? () => setState(() => _showFind = !_showFind) : null, icon: Icon(Icons.search_rounded, size: 19, color: _showFind ? scheme.primary : null)),
            IconButton(tooltip: 'Selection & tools', onPressed: canEdit ? () => setState(() => _showInspector = !_showInspector) : null, icon: Icon(Icons.tune_rounded, size: 19, color: _showInspector ? scheme.primary : null)),
            sep(),
            TextButton.icon(onPressed: canEdit ? _saveInPlace : null, icon: const Icon(Icons.save_rounded, size: 17), label: const Text('Save')),
            TextButton.icon(onPressed: canEdit ? _saveAs : null, icon: const Icon(Icons.save_as_rounded, size: 17), label: const Text('Save copy')),
            if (_apply != null) ...[
              const SizedBox(width: 4),
              FilledButton.icon(onPressed: _applyToTarget, icon: const Icon(Icons.check_rounded, size: 17), label: const Text('Apply to APK')),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildFindBar(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.fromLTRB(10, 8, 10, 8),
      decoration: BoxDecoration(
        color: scheme.surfaceContainer,
        border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
      ),
      child: Wrap(
        spacing: 8,
        runSpacing: 8,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          SegmentedButton<bool>(
            showSelectedIcon: false,
            segments: const [
              ButtonSegment(value: false, label: Text('Text')),
              ButtonSegment(value: true, label: Text('Hex')),
            ],
            selected: {_findHex},
            onSelectionChanged: (s) => setState(() => _findHex = s.first),
          ),
          SizedBox(
            width: 200,
            child: TextField(
              controller: _findCtrl,
              style: KsTheme.mono.copyWith(fontSize: 12.5),
              decoration: InputDecoration(hintText: _findHex ? 'E.g. 50 4B 03 04' : 'Find text…', isDense: true),
              onSubmitted: (_) => _runFind(),
            ),
          ),
          if (!_findHex)
            IconButton(
              tooltip: _findCase ? 'Match case: on' : 'Match case: off',
              onPressed: () => setState(() => _findCase = !_findCase),
              icon: Icon(Icons.match_case_rounded, size: 19, color: _findCase ? scheme.primary : null),
            ),
          SizedBox(
            width: 190,
            child: TextField(
              controller: _replaceCtrl,
              style: KsTheme.mono.copyWith(fontSize: 12.5),
              decoration: InputDecoration(hintText: _findHex ? 'Replace hex (may be empty)' : 'Replace with (may be empty)', isDense: true),
            ),
          ),
          FilledButton(onPressed: _runFind, child: const Text('Find all')),
          if (_matches.isNotEmpty) ...[
            IconButton(tooltip: 'Previous match', onPressed: () => _stepMatch(-1), icon: const Icon(Icons.keyboard_arrow_up_rounded)),
            Text(
              '${_matchIndex + 1} / ${_matches.length}',
              style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w700, color: scheme.primary),
            ),
            IconButton(tooltip: 'Next match', onPressed: () => _stepMatch(1), icon: const Icon(Icons.keyboard_arrow_down_rounded)),
          ],
          OutlinedButton.icon(
            onPressed: _replaceAll,
            icon: const Icon(Icons.find_replace_rounded, size: 16),
            label: const Text('Replace all'),
          ),
          if (_matches.isNotEmpty)
            Text('Pattern length: $_patternLength byte(s)', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
        ],
      ),
    );
  }

  Widget _buildEditor(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final wide = constraints.maxWidth >= 980;
        final hexPane = _HexPane(
          doc: _doc!,
          scrollController: _scroll,
          selectedOffset: _selectedOffset,
          matchBytes: _matchBytes,
          rowHeight: _rowHeight,
          onTapByte: (offset) => _selectOffset(offset),
          onBprChanged: (bpr) => _bpr = bpr,
        );
        final inspector = _buildInspector(context);
        if (wide) {
          return Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(child: hexPane),
              if (_showInspector) ...[
                VerticalDivider(width: 1, color: Theme.of(context).colorScheme.outlineVariant),
                SizedBox(width: 340, child: inspector),
              ],
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Expanded(child: hexPane),
            if (_showInspector) ...[
              Divider(height: 1, color: Theme.of(context).colorScheme.outlineVariant),
              SizedBox(height: math.min(360, constraints.maxHeight * 0.46), child: inspector),
            ],
          ],
        );
      },
    );
  }

  Widget _buildInspector(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final doc = _doc!;
    final off = _selectedOffset;
    final hasSelection = off != null && off < doc.length;
    final byte = hasSelection ? doc.bytes[off] : null;
    String? u16;
    String? i16;
    String? u32;
    String? i32;
    if (hasSelection) {
      final data = doc.bytes;
      if (off + 2 <= data.length) {
        final v = data[off] | (data[off + 1] << 8);
        u16 = '0x${v.toRadixString(16).padLeft(4, '0').toUpperCase()} (${v.toSigned(16)})';
      }
      if (off + 4 <= data.length) {
        final v = data[off] | (data[off + 1] << 8) | (data[off + 2] << 16) | (data[off + 3] << 24);
        u32 = '0x${(v & 0xFFFFFFFF).toRadixString(16).padLeft(8, '0').toUpperCase()} (${v.toSigned(32)})';
      }
    }
    return SingleChildScrollView(
      padding: const EdgeInsets.all(12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SectionCard(
            padding: const EdgeInsets.all(12),
            title: 'Offset & selection',
            icon: Icons.my_location_rounded,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _gotoCtrl,
                        style: KsTheme.mono.copyWith(fontSize: 12.5),
                        decoration: const InputDecoration(labelText: 'Go to offset', hintText: '0x1F, 1Fh, 255d'),
                        onSubmitted: (_) => _gotoFromField(),
                      ),
                    ),
                    const SizedBox(width: 6),
                    FilledButton(onPressed: _gotoFromField, child: const Text('Go')),
                  ],
                ),
                const SizedBox(height: 12),
                if (!hasSelection)
                  Text('Tap any byte in the hex or ASCII column to inspect and edit it. Document length: ${formatBytes(doc.length)} (${doc.length} bytes).', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.4))
                else ...[
                  InfoRow('Offset', '${HexDocument.formatHexNumber(off)}  ·  ${off}d', mono: true, copyable: true),
                  InfoRow('Byte', '0x${byte!.toRadixString(16).padLeft(2, '0').toUpperCase()}  ·  u8 ${byte}  ·  i8 ${byte.toSigned(8)}', mono: true),
                  if (u16 != null) InfoRow('u16 LE', u16, mono: true),
                  if (u32 != null) InfoRow('u32 LE', u32, mono: true),
                  InfoRow('ASCII', byte >= 32 && byte < 127 ? String.fromCharCode(byte) : '· (non-printable)', mono: true),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _byteCtrl,
                          style: KsTheme.mono.copyWith(fontSize: 12.5),
                          decoration: const InputDecoration(labelText: 'Byte (hex)', hintText: 'FF'),
                          onSubmitted: (_) => _setByte(),
                        ),
                      ),
                      const SizedBox(width: 6),
                      FilledButton(onPressed: _setByte, child: const Text('Write byte')),
                    ],
                  ),
                ],
                const SizedBox(height: 10),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    OutlinedButton.icon(onPressed: hasSelection ? _overwriteDialog : null, icon: const Icon(Icons.edit_rounded, size: 15), label: const Text('Overwrite…')),
                    OutlinedButton.icon(onPressed: _insertDialog, icon: const Icon(Icons.add_rounded, size: 15), label: const Text('Insert bytes…')),
                    OutlinedButton.icon(onPressed: hasSelection ? _deleteDialog : null, icon: const Icon(Icons.remove_rounded, size: 15), label: const Text('Delete bytes…')),
                    OutlinedButton.icon(
                      onPressed: () async {
                        final v = await showTextInputDialog(
                          context,
                          title: 'Append bytes',
                          message: 'Append hex bytes to the end of the document (current end ${HexDocument.formatHexNumber(doc.length)}).',
                          label: 'Hex bytes',
                          initial: '00',
                          confirmLabel: 'Append',
                          validator: (x) => HexDocument.parseHexPattern(x) == null ? 'Enter hex bytes' : null,
                        );
                        if (v == null || !mounted) return;
                        final bytes = HexDocument.parseHexPattern(v)!;
                        doc.append(bytes);
                        _afterEdit();
                      },
                      icon: const Icon(Icons.playlist_add_rounded, size: 15),
                      label: const Text('Append…'),
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          SectionCard(
            padding: const EdgeInsets.all(12),
            title: 'Checksums',
            icon: Icons.fingerprint_rounded,
            actions: [
              TextButton(onPressed: _computeChecksums, child: Text(_checksums == null ? 'Compute' : 'Refresh')),
            ],
            child: _checksums == null
                ? Text('Compute MD5, SHA-1 and SHA-256 of the current bytes on demand.', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant))
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (final e in _checksums!.entries)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 6),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  Text(e.key, style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700)),
                                  const Spacer(),
                                  InkWell(
                                    onTap: () => copyText(context, e.value),
                                    child: Icon(Icons.copy_rounded, size: 14, color: scheme.onSurfaceVariant),
                                  ),
                                ],
                              ),
                              SelectableText(e.value, style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant)),
                            ],
                          ),
                        ),
                    ],
                  ),
          ),
          const SizedBox(height: 10),
          BannerNote(
            message: 'Edits are held in memory with up to 500 undo steps. "Save copy" preserves the original file; structural changes can break executable formats.',
            icon: Icons.info_outline_rounded,
          ),
        ],
      ),
    );
  }
}

class _HexPane extends StatelessWidget {
  const _HexPane({
    required this.doc,
    required this.scrollController,
    required this.selectedOffset,
    required this.matchBytes,
    required this.rowHeight,
    required this.onTapByte,
    required this.onBprChanged,
  });

  final HexDocument doc;
  final ScrollController scrollController;
  final int? selectedOffset;
  final Set<int> matchBytes;
  final double rowHeight;
  final ValueChanged<int> onTapByte;
  final ValueChanged<int> onBprChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return LayoutBuilder(
      builder: (context, constraints) {
        final bpr = constraints.maxWidth >= 620 ? 16 : 8;
        onBprChanged(bpr);
        final baseStyle = KsTheme.mono.copyWith(fontSize: 12.5, color: scheme.onSurface, height: 1.15);
        final tp = TextPainter(
          text: TextSpan(text: '0', style: baseStyle),
          textDirection: TextDirection.ltr,
          textScaler: TextScaler.noScaling,
        )..layout();
        final charW = tp.width;
        final rowCount = (doc.length + bpr - 1) ~/ bpr;
        if (doc.length == 0) {
          return const EmptyState(
            compact: true,
            icon: Icons.data_array_rounded,
            title: 'Empty document',
            message: 'Zero bytes. Insert or append bytes from the tools panel.',
          );
        }
        return Container(
          color: scheme.surfaceContainerLowest,
          child: Scrollbar(
            controller: scrollController,
            child: ListView.builder(
              controller: scrollController,
              itemExtent: rowHeight,
              itemCount: rowCount,
              padding: const EdgeInsets.symmetric(vertical: 4),
              itemBuilder: (ctx, row) => _buildRow(context, row, bpr, charW, baseStyle),
            ),
          ),
        );
      },
    );
  }

  Widget _buildRow(BuildContext context, int row, int bpr, double charW, TextStyle baseStyle) {
    final scheme = Theme.of(context).colorScheme;
    final bytes = doc.bytes;
    final start = row * bpr;
    final spans = <InlineSpan>[];
    spans.add(TextSpan(
      text: '${HexDocument.formatHexNumber(start, digits: 8)}  ',
      style: TextStyle(color: scheme.onSurfaceVariant, fontWeight: FontWeight.w600),
    ));
    final selBg = scheme.primary.withValues(alpha: 0.85);
    final selFg = scheme.onPrimary;
    final matchBg = KsColors.amber.withValues(alpha: 0.38);
    for (var i = 0; i < bpr; i++) {
      if (bpr == 16 && i == 8) spans.add(const TextSpan(text: ' '));
      final idx = start + i;
      if (idx < bytes.length) {
        final b = bytes[idx];
        final selected = idx == selectedOffset;
        final matched = matchBytes.contains(idx);
        final style = selected
            ? TextStyle(backgroundColor: selBg, color: selFg, fontWeight: FontWeight.w700)
            : matched
                ? TextStyle(backgroundColor: matchBg, color: scheme.onSurface, fontWeight: FontWeight.w600)
                : null;
        spans.add(TextSpan(text: b.toRadixString(16).padLeft(2, '0').toUpperCase(), style: style));
      } else {
        spans.add(const TextSpan(text: '  '));
      }
      if (i != bpr - 1) spans.add(const TextSpan(text: ' '));
    }
    spans.add(const TextSpan(text: '  '));
    for (var i = 0; i < bpr; i++) {
      final idx = start + i;
      if (idx >= bytes.length) {
        spans.add(const TextSpan(text: ' '));
        continue;
      }
      final b = bytes[idx];
      final ch = b >= 32 && b < 127 ? String.fromCharCode(b) : '.';
      final selected = idx == selectedOffset;
      final matched = matchBytes.contains(idx);
      final style = selected
          ? TextStyle(backgroundColor: selBg, color: selFg, fontWeight: FontWeight.w700)
          : matched
              ? TextStyle(backgroundColor: matchBg, color: scheme.onSurface)
              : null;
      spans.add(TextSpan(text: ch, style: style));
    }
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTapDown: (details) {
        final rel = (details.localPosition.dx - 8) / charW;
        final hexWidth = bpr * 3 + (bpr == 16 ? 1 : 0);
        int? byteIndex;
        if (rel >= 12 && rel < 12 + hexWidth) {
          final adj = rel - 12;
          final gap = (bpr == 16 && adj >= 24) ? 1.0 : 0.0;
          final pos = math.max(0.0, adj - gap);
          final bi = pos ~/ 3;
          if (bi >= 0 && bi < bpr) byteIndex = bi;
        } else {
          final asciiRel = rel - (12 + hexWidth + 2);
          if (asciiRel >= 0 && asciiRel < bpr) byteIndex = asciiRel.floor();
        }
        if (byteIndex != null) {
          final idx = start + byteIndex;
          if (idx < bytes.length) onTapByte(idx);
        }
      },
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 8),
        child: Align(
          alignment: Alignment.centerLeft,
          child: RichText(
            maxLines: 1,
            softWrap: false,
            text: TextSpan(style: baseStyle, children: spans),
          ),
        ),
      ),
    );
  }
}
