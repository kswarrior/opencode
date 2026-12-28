import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/apk/apk_project.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ApkFilesTab extends StatefulWidget {
  const ApkFilesTab({
    super.key,
    required this.project,
    required this.revision,
    required this.state,
    required this.onChanged,
    required this.onOpenHex,
  });

  final ApkProject project;
  final int revision;
  final AppState state;
  final VoidCallback onChanged;
  final void Function(String name, Uint8List bytes) onOpenHex;

  @override
  State<ApkFilesTab> createState() => _ApkFilesTabState();
}

class _ApkFilesTabState extends State<ApkFilesTab> {
  final TextEditingController _search = TextEditingController();
  String _query = '';

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  Future<void> _previewEntry(ApkProjectEntry entry) async {
    final text = tryDecodeText(entry.data, maxBytes: 2 * 1024 * 1024);
    final isImage = RegExp(r'\.(png|jpg|jpeg|gif|webp|bmp)$', caseSensitive: false).hasMatch(entry.name);
    final Uint8List bytes = entry.data;
    final preview = entry.data.length > 4096 ? entry.data.sublist(0, 4096) : entry.data;
    await showDialog<void>(
      context: context,
      builder: (ctx) {
        final scheme = Theme.of(ctx).colorScheme;
        Widget body;
        if (isImage) {
          body = InteractiveViewer(child: Center(child: Image.memory(bytes, errorBuilder: (_, _, _) => const Icon(Icons.broken_image_rounded, size: 48))));
        } else if (text != null) {
          body = Container(
            decoration: BoxDecoration(
              color: scheme.surfaceContainerLowest,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: scheme.outlineVariant),
            ),
            child: SingleChildScrollView(
              padding: const EdgeInsets.all(12),
              child: SelectableText(text, style: KsTheme.mono.copyWith(color: scheme.onSurface)),
            ),
          );
        } else {
          final lines = <String>[];
          for (var off = 0; off < preview.length; off += 16) {
            final end = off + 16 > preview.length ? preview.length : off + 16;
            final hex = preview.sublist(off, end).map((b) => b.toRadixString(16).padLeft(2, '0')).join(' ');
            lines.add('${off.toRadixString(16).padLeft(8, '0')}  ${hex.padRight(47)}');
          }
          body = Container(
            decoration: BoxDecoration(
              color: scheme.surfaceContainerLowest,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: scheme.outlineVariant),
            ),
            child: SingleChildScrollView(
              padding: const EdgeInsets.all(12),
              child: SelectableText(lines.join('\n'), style: KsTheme.mono.copyWith(color: scheme.onSurface)),
            ),
          );
        }
        return AlertDialog(
          title: Row(
            children: [
              FileIconTile(name: entry.name, size: 30),
              const SizedBox(width: 10),
              Expanded(child: Text(entry.name, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 17))),
            ],
          ),
          content: SizedBox(
            width: 680,
            height: 440,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (text == null && !isImage)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Text(
                      'Binary preview (first ${formatBytes(preview.length)} of ${formatBytes(entry.data.length)}). Use the hex editor for full byte-level access.',
                      style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
                    ),
                  ),
                Expanded(child: body),
                const SizedBox(height: 6),
                Text('${formatBytes(entry.data.length)} uncompressed · APK entry', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
              ],
            ),
          ),
          actions: [
            TextButton.icon(
              onPressed: () async {
                Navigator.of(ctx).pop();
                final out = await pickDirectoryInteractive(context, title: 'Save entry to folder', initialPath: widget.state.workspaceDir.path);
                if (out == null) return;
                final target = p.join(out, p.basename(entry.name));
                try {
                  await File(target).writeAsBytes(entry.data, flush: true);
                  if (mounted) showKsSnack(context, 'Saved ${p.basename(entry.name)}');
                } catch (e) {
                  if (mounted) showKsSnack(context, '$e', error: true);
                }
              },
              icon: const Icon(Icons.download_rounded, size: 17),
              label: const Text('Export'),
            ),
            if (text != null)
              OutlinedButton.icon(
                onPressed: () async {
                  Navigator.of(ctx).pop();
                  await _editEntryText(entry);
                },
                icon: const Icon(Icons.edit_note_rounded, size: 17),
                label: const Text('Edit text'),
              ),
            OutlinedButton.icon(
              onPressed: () {
                Navigator.of(ctx).pop();
                widget.onOpenHex(entry.name, entry.data);
              },
              icon: const Icon(Icons.memory_rounded, size: 17),
              label: const Text('Hex'),
            ),
            FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
          ],
        );
      },
    );
  }

  Future<void> _editEntryText(ApkProjectEntry entry) async {
    final edited = await showBytesEditorDialog(context, title: 'Edit ${entry.name}', initialBytes: entry.data);
    if (edited == null || !mounted) return;
    widget.project.setEntry(entry.name, edited);
    widget.onChanged();
    if (mounted) showKsSnack(context, 'Updated ${entry.name} (${formatBytes(edited.length)})');
  }

  Future<void> _renameEntry(ApkProjectEntry entry) async {
    final name = await showTextInputDialog(
      context,
      title: 'Rename entry',
      label: 'Entry path',
      initial: entry.name,
      confirmLabel: 'Rename',
      validator: (v) {
        final t = v.trim().replaceAll('\\', '/');
        if (t.isEmpty) return 'Entry name cannot be empty';
        if (t.startsWith('/') || t.endsWith('/')) return 'Entry must be a file path without leading or trailing slash';
        if (t.split('/').contains('..')) return 'Path traversal is not allowed';
        return null;
      },
    );
    if (name == null || !mounted) return;
    final normalized = name.trim().replaceAll('\\', '/');
    if (normalized == entry.name) return;
    try {
      if (widget.project.findEntry(normalized) != null) {
        final ok = await showConfirmDialog(context, title: 'Entry exists', message: '$normalized already exists. Replace it with ${entry.name}?', confirmLabel: 'Replace', destructive: true);
        if (!ok || !mounted) return;
        widget.project.removeEntry(normalized);
      }
      widget.project.renameEntry(entry.name, normalized);
      widget.onChanged();
      if (mounted) showKsSnack(context, 'Renamed entry to $normalized');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Rename failed', message: '$e', error: true);
    }
  }

  Future<void> _deleteEntry(ApkProjectEntry entry) async {
    final ok = await showConfirmDialog(
      context,
      title: 'Remove entry?',
      message: 'Remove "${entry.name}" from the APK workspace? The original file on disk is untouched until you build and save.',
      confirmLabel: 'Remove',
      destructive: true,
    );
    if (!ok || !mounted) return;
    widget.project.removeEntry(entry.name);
    widget.onChanged();
    if (mounted) showKsSnack(context, 'Removed ${entry.name}');
  }

  Future<void> _addFiles() async {
    final picked = await pickMultipleBytesInteractive(dialogTitle: 'Add files to APK');
    if (picked.isEmpty || !mounted) return;
    var added = 0;
    for (final file in picked) {
      if (!mounted) break;
      final entryName = await showTextInputDialog(
        context,
        title: 'Add ${file.name}',
        message: 'Choose where this file is stored inside the APK. You can use a path like assets/${file.name}.',
        label: 'Entry path',
        initial: file.name,
        confirmLabel: 'Add',
        validator: (v) {
          final t = v.trim().replaceAll('\\', '/');
          if (t.isEmpty) return 'Entry path cannot be empty';
          if (t.startsWith('/') || t.endsWith('/')) return 'Use a relative file path';
          if (t.split('/').contains('..')) return 'Path traversal is not allowed';
          return null;
        },
      );
      if (entryName == null) continue;
      if (!mounted) return;
      final normalized = entryName.trim().replaceAll('\\', '/');
      if (widget.project.findEntry(normalized) != null) {
        final ok = await showConfirmDialog(context, title: 'Entry exists', message: '$normalized already exists. Replace it?', confirmLabel: 'Replace', destructive: true);
        if (!ok) continue;
      }
      widget.project.setEntry(normalized, file.bytes);
      added++;
    }
    if (added > 0) {
      widget.onChanged();
      if (mounted) showKsSnack(context, 'Added $added file(s) to the APK workspace');
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final q = _query.trim().toLowerCase();
    final entries = widget.project.entries.where((e) => q.isEmpty || e.name.toLowerCase().contains(q)).toList()
      ..sort((a, b) => a.name.toLowerCase().compareTo(b.name.toLowerCase()));
    final totalSize = widget.project.entries.fold<int>(0, (a, e) => a + e.data.length);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Row(
            children: [
              Expanded(
                child: TextField(
                  controller: _search,
                  onChanged: (v) => setState(() => _query = v),
                  decoration: InputDecoration(
                    hintText: 'Filter entries…',
                    prefixIcon: const Icon(Icons.search_rounded, size: 17),
                    suffixIcon: _query.isEmpty
                        ? null
                        : IconButton(
                            icon: const Icon(Icons.close_rounded, size: 16),
                            onPressed: () {
                              _search.clear();
                              setState(() => _query = '');
                            },
                          ),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              FilledButton.icon(
                onPressed: _addFiles,
                icon: const Icon(Icons.add_rounded, size: 17),
                label: const Text('Add files'),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 7, 14, 4),
          child: Text(
            '${entries.length} of ${widget.project.entries.length} entries · ${formatBytes(totalSize)} uncompressed. Changes stay in the workspace until you build on the Build & Sign tab.',
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
          ),
        ),
        Expanded(
          child: entries.isEmpty
              ? const EmptyState(icon: Icons.folder_off_rounded, title: 'No matching entries', message: 'Try a different filter.')
              : ListView.builder(
                  padding: const EdgeInsets.fromLTRB(10, 4, 10, 14),
                  itemCount: entries.length,
                  itemExtent: 50,
                  itemBuilder: (ctx, i) {
                    final e = entries[i];
                    return Padding(
                      padding: const EdgeInsets.symmetric(vertical: 1.5),
                      child: Material(
                        color: scheme.surfaceContainerLowest,
                        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(9), side: BorderSide(color: scheme.outlineVariant)),
                        child: InkWell(
                          borderRadius: BorderRadius.circular(9),
                          onTap: e.isDirectory ? null : () => _previewEntry(e),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 8),
                            child: Row(
                              children: [
                                FileIconTile(name: e.name, isDirectory: e.isDirectory, size: 30),
                                const SizedBox(width: 9),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    mainAxisAlignment: MainAxisAlignment.center,
                                    children: [
                                      Text(e.name, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w600, color: scheme.onSurface)),
                                      if (!e.isDirectory)
                                        Text(
                                          '${formatBytes(e.size)}${e.originalStored ? ' · stored' : ' · deflated'}',
                                          style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
                                        ),
                                    ],
                                  ),
                                ),
                                if (e.dirty) const Padding(padding: EdgeInsets.only(right: 4), child: Pill('modified', color: Color(0xFFC27C0E))),
                                PopupMenuButton<String>(
                                  tooltip: 'Entry actions',
                                  padding: EdgeInsets.zero,
                                  icon: const Icon(Icons.more_horiz_rounded, size: 19),
                                  onSelected: (v) async {
                                    switch (v) {
                                      case 'preview':
                                        await _previewEntry(e);
                                      case 'edit':
                                        await _editEntryText(e);
                                      case 'hex':
                                        widget.onOpenHex(e.name, e.data);
                                      case 'rename':
                                        await _renameEntry(e);
                                      case 'delete':
                                        await _deleteEntry(e);
                                    }
                                  },
                                  itemBuilder: (ctx) => [
                                    if (!e.isDirectory) ...[
                                      const PopupMenuItem(value: 'preview', child: Text('Preview')),
                                      const PopupMenuItem(value: 'edit', child: Text('Edit as text')),
                                      const PopupMenuItem(value: 'hex', child: Text('Open in hex editor')),
                                    ],
                                    const PopupMenuItem(value: 'rename', child: Text('Rename / move')),
                                    PopupMenuItem(value: 'delete', child: Text('Remove', style: TextStyle(color: Theme.of(ctx).colorScheme.error))),
                                  ],
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    );
                  },
                ),
        ),
      ],
    );
  }
}
