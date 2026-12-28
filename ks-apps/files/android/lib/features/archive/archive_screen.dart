import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/archive/archive_service.dart';
import '../../core/files/file_service.dart';
import '../../core/zip/zip_archive.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ArchiveScreen extends StatefulWidget {
  const ArchiveScreen({super.key, required this.state});
  final AppState state;

  @override
  State<ArchiveScreen> createState() => _ArchiveScreenState();
}

class _ArchiveScreenState extends State<ArchiveScreen> {
  Uint8List? _bytes;
  String _fileName = '';
  String? _sourcePath;
  ArchiveInspection? _inspection;
  final Set<String> _selected = {};
  final TextEditingController _search = TextEditingController();
  String _query = '';
  bool _dirty = false;
  bool _busy = false;
  String _busyLabel = '';
  String? _progressLabel;
  String? _error;

  @override
  void initState() {
    super.initState();
    widget.state.archiveRequest.addListener(_onRequest);
    WidgetsBinding.instance.addPostFrameCallback((_) => _onRequest());
  }

  @override
  void dispose() {
    widget.state.archiveRequest.removeListener(_onRequest);
    _search.dispose();
    super.dispose();
  }

  void _onRequest() {
    final payload = widget.state.archiveRequest.value;
    if (payload == null) return;
    widget.state.archiveRequest.value = null;
    _openWithGuard(payload.bytes, payload.name, payload.path);
  }

  Future<void> _openWithGuard(Uint8List bytes, String name, String? path) async {
    if (_dirty) {
      final ok = await showConfirmDialog(
        context,
        title: 'Discard unsaved archive edits?',
        message: 'The open archive "$_fileName" has edits that have not been saved to a new archive.',
        confirmLabel: 'Discard & open',
        destructive: true,
      );
      if (!ok || !mounted) return;
    }
    await _load(bytes, name, path);
  }

  Future<void> _load(Uint8List bytes, String name, String? path) async {
    setState(() {
      _error = null;
      _progressLabel = null;
    });
    try {
      final inspection = ArchiveService.inspect(bytes, fileName: name);
      if (!mounted) return;
      setState(() {
        _bytes = bytes;
        _fileName = name;
        _sourcePath = path;
        _inspection = inspection;
        _selected.clear();
        _dirty = false;
        _query = '';
        _search.clear();
        _error = null;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _bytes = null;
        _inspection = null;
        _error = '$e';
      });
      await showMessageDialog(context, title: 'Cannot open archive', message: '$e', error: true);
    }
  }

  Future<void> _pickAndOpen() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Open archive', allowedExtensions: archiveExtensions);
      if (picked == null || !mounted) return;
      await _openWithGuard(picked.bytes, picked.name, picked.path);
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'File picker failed', message: '$e', error: true);
    }
  }

  Future<void> _createFromFiles(String kind) async {
    try {
      final picked = await pickMultipleBytesInteractive(dialogTitle: 'Choose files to archive');
      if (picked.isEmpty || !mounted) return;
      final ext = switch (kind) {
        'zip' => 'zip',
        'tar' => 'tar',
        _ => 'tar.gz',
      };
      final name = await showTextInputDialog(
        context,
        title: 'Create ${kind.toUpperCase()} archive',
        message: 'The archive is saved to the KS Workspace and you can choose a location to save a copy.',
        label: 'Archive name',
        initial: 'archive.$ext',
        confirmLabel: 'Create',
        validator: (v) {
          final t = v.trim();
          if (t.isEmpty) return 'Name is required';
          if (t.contains('/') || t.contains('\\')) return 'Name must not contain path separators';
          return null;
        },
      );
      if (name == null || !mounted) return;
      var fileName = name.trim();
      if (!fileName.toLowerCase().endsWith('.$ext')) fileName = '$fileName.$ext';
      await _runBusy('Creating $fileName', () async {
        final inputs = <ArchiveInput>[
          for (final f in picked)
            ArchiveInput(p.basename(f.name), f.bytes, compression: ZipCompression.auto),
        ];
        final bytes = switch (kind) {
          'zip' => ArchiveService.createZip(inputs),
          'tar' => ArchiveService.createTar(inputs),
          _ => ArchiveService.createTarGz(inputs),
        };
        if (!mounted) return;
        final workspacePath = await deliverOutput(context, widget.state, bytes, fileName, subdir: 'archives');
        if (!mounted) return;
        await _load(bytes, fileName, workspacePath);
        if (mounted) showKsSnack(context, 'Created $fileName · ${formatBytes(bytes.length)}');
      });
    } catch (e) {
      if (mounted) showKsSnack(context, '$e', error: true);
    }
  }

  Future<void> _runBusy(String label, Future<void> Function() task) async {
    if (_busy) {
      showKsSnack(context, 'Another archive operation is running: $_busyLabel');
      return;
    }
    setState(() {
      _busy = true;
      _busyLabel = label;
      _progressLabel = null;
    });
    try {
      await task();
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Archive operation failed', message: '$e', error: true);
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _busyLabel = '';
          _progressLabel = null;
        });
      }
    }
  }

  Future<void> _preview(ArchiveEntryInfo entry) async {
    final bytes = _bytes;
    if (bytes == null) return;
    try {
      final data = ArchiveService.readEntry(bytes, entry.name, maxBytes: 2 * 1024 * 1024);
      if (!mounted) return;
      final lower = entry.name.toLowerCase();
      final isImage = ['.png', '.jpg', '.jpeg', '.gif', '.webp', '.bmp'].any(lower.endsWith);
      String? text;
      if (!isImage) {
        try {
          final decoded = utf8.decode(data);
          if (!decoded.contains('\u0000')) text = decoded;
        } catch (_) {}
      }
      await showDialog<void>(
        context: context,
        builder: (ctx) {
          final scheme = Theme.of(ctx).colorScheme;
          Widget body;
          if (isImage) {
            body = InteractiveViewer(
              child: Center(
                child: Image.memory(data, errorBuilder: (_, _, _) => const Icon(Icons.broken_image_rounded, size: 48)),
              ),
            );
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
            final preview = data.length > 4096 ? data.sublist(0, 4096) : data;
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
                        'Binary preview (first ${formatBytes(data.length)} of ${formatBytes(entry.size)}). Use the hex editor for full byte-level access.',
                        style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
                      ),
                    ),
                  Expanded(child: body),
                  const SizedBox(height: 6),
                  Text(
                    '${formatBytes(entry.size)} uncompressed · ${formatBytes(entry.compressedSize)} stored · ${entry.compression}',
                    style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
                  ),
                ],
              ),
            ),
            actions: [
              TextButton.icon(
                onPressed: () {
                  Navigator.of(ctx).pop();
                  widget.state.requestHex(data, p.basename(entry.name), returnTab: AppTab.archive);
                },
                icon: const Icon(Icons.memory_rounded, size: 17),
                label: const Text('Hex editor'),
              ),
              FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
            ],
          );
        },
      );
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Cannot preview entry', message: '$e', error: true);
    }
  }

  Future<void> _extract({required bool onlySelected}) async {
    final bytes = _bytes;
    final inspection = _inspection;
    if (bytes == null || inspection == null || _busy) return;
    if (onlySelected && _selected.isEmpty) {
      showKsSnack(context, 'Select at least one entry to extract', error: true);
      return;
    }
    final start = await FileService.defaultStartDirectory();
    if (!mounted) return;
    final target = await pickDirectoryInteractive(context, initialPath: start, title: onlySelected ? 'Extract selected entries to…' : 'Extract archive to…');
    if (target == null || !mounted) return;
    final selected = Set<String>.from(_selected);
    await _runBusy(
      onlySelected ? 'Extracting ${selected.length} entry(ies)…' : 'Extracting ${inspection.fileCount} file(s)…',
      () async {
        final outDir = Directory(target);
        final include = onlySelected
            ? (String name) => selected.any((s) => name == s || name == '$s/' || name.startsWith('$s/'))
            : null;
        final written = await ArchiveService.extractAll(
          bytes,
          outDir,
          include: include,
          onProgress: (done, total, name) {
            if (mounted && done % 10 == 0) {
              setState(() => _progressLabel = '$done / $total · $name');
            }
          },
        );
        if (!mounted) return;
        showKsSnack(
          context,
          'Extracted ${written.length} file(s) to $target',
          action: SnackBarAction(
            label: 'Open folder',
            onPressed: () => widget.state.openInFiles(target),
          ),
        );
      },
    );
  }

  Future<void> _extractSingle(ArchiveEntryInfo entry) async {
    final bytes = _bytes;
    if (bytes == null) return;
    final start = await FileService.defaultStartDirectory();
    if (!mounted) return;
    final target = await pickDirectoryInteractive(context, initialPath: start, title: 'Extract "${p.basename(entry.name)}" to…');
    if (target == null || !mounted) return;
    await _runBusy('Extracting ${p.basename(entry.name)}…', () async {
      final path = await ArchiveService.extractEntry(bytes, entry.name, Directory(target));
      if (mounted) showKsSnack(context, 'Extracted to $path');
    });
  }

  Future<void> _addFiles() async {
    final bytes = _bytes;
    final inspection = _inspection;
    if (bytes == null || inspection == null || inspection.format != ArchiveFormat.zip) return;
    try {
      final picked = await pickMultipleBytesInteractive(dialogTitle: 'Add files to ZIP');
      if (picked.isEmpty || !mounted) return;
      final additions = <ArchiveInput>[];
      final replace = <String, Uint8List>{};
      final existing = inspection.entries.map((e) => e.name).toSet();
      for (final file in picked) {
        if (!context.mounted) return;
        var entryName = p.basename(file.name);
        if (existing.contains(entryName)) {
          final overwrite = await showConfirmDialog(
            context,
            title: 'Replace existing entry?',
            message: '"$entryName" already exists in the ZIP. Replace it with the selected file?',
            confirmLabel: 'Replace',
          );
          if (!overwrite) {
            if (!mounted) return;
            final chosen = await showTextInputDialog(
              context,
              title: 'Entry name',
              message: 'Choose a different path for this file inside the archive.',
              label: 'Entry path',
              initial: 'new-$entryName',
              validator: (v) {
                final t = v.trim().replaceAll('\\', '/');
                if (t.isEmpty) return 'Entry name is required';
                if (t.startsWith('/') || t.split('/').contains('..')) return 'Use a relative path without ..';
                if (existing.contains(t) && !replace.containsKey(t)) return 'That entry already exists';
                return null;
              },
            );
            if (chosen == null || !mounted) continue;
            entryName = chosen.trim().replaceAll('\\', '/');
          } else {
            replace[entryName] = file.bytes;
            continue;
          }
        }
        additions.add(ArchiveInput(entryName, file.bytes));
        existing.add(entryName);
      }
      if (additions.isEmpty && replace.isEmpty) return;
      final updated = ArchiveService.editZip(bytes, replace: replace, additions: additions);
      _applyBytes(updated);
      if (mounted) showKsSnack(context, 'Added ${additions.length} file(s)${replace.isEmpty ? '' : ' · replaced ${replace.length}'}');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Could not add files', message: '$e', error: true);
    }
  }

  Future<void> _replaceEntry(ArchiveEntryInfo entry) async {
    final bytes = _bytes;
    if (bytes == null) return;
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Replace "${entry.name}" with…');
      if (picked == null || !mounted) return;
      final updated = ArchiveService.editZip(bytes, replace: {entry.name: picked.bytes});
      _applyBytes(updated);
      if (mounted) showKsSnack(context, 'Replaced ${entry.name} · ${formatBytes(picked.bytes.length)}');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Could not replace entry', message: '$e', error: true);
    }
  }

  Future<void> _renameEntry(ArchiveEntryInfo entry) async {
    final bytes = _bytes;
    final inspection = _inspection;
    if (bytes == null || inspection == null) return;
    final name = await showTextInputDialog(
      context,
      title: 'Rename entry',
      label: 'New entry path',
      initial: entry.name,
      confirmLabel: 'Rename',
      validator: (v) {
        final t = v.trim().replaceAll('\\', '/');
        if (t.isEmpty) return 'Entry name is required';
        if (t.startsWith('/') || t.endsWith('/') || t.split('/').contains('..')) return 'Use a relative file path';
        if (t != entry.name && inspection.entries.any((e) => e.name == t)) return 'An entry with that name already exists';
        return null;
      },
    );
    if (name == null || !mounted) return;
    final newName = name.trim().replaceAll('\\', '/');
    if (newName == entry.name) return;
    try {
      final updated = ArchiveService.renameZipEntry(bytes, entry.name, newName);
      _selected.remove(entry.name);
      _applyBytes(updated);
      if (mounted) showKsSnack(context, 'Renamed to $newName');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Rename failed', message: '$e', error: true);
    }
  }

  Future<void> _removeEntries() async {
    final bytes = _bytes;
    final inspection = _inspection;
    if (bytes == null || inspection == null || _selected.isEmpty) return;
    if (inspection.format != ArchiveFormat.zip) {
      showKsSnack(context, 'Only ZIP archives can be edited in place', error: true);
      return;
    }
    final targets = _selected.where((s) => inspection.entries.any((e) => e.name == s)).toList()..sort();
    if (targets.isEmpty) return;
    final ok = await showConfirmDialog(
      context,
      title: 'Remove ${targets.length} entry(ies)?',
      message: 'The entries are removed from the working copy only. The original archive on disk is not modified until you save a new copy.',
      confirmLabel: 'Remove',
      destructive: true,
    );
    if (!ok || !mounted) return;
    try {
      final updated = ArchiveService.editZip(bytes, remove: targets.toSet());
      _selected.clear();
      _applyBytes(updated);
      if (mounted) showKsSnack(context, 'Removed ${targets.length} entry(ies) from working copy');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Remove failed', message: '$e', error: true);
    }
  }

  void _applyBytes(Uint8List updated) {
    final inspection = ArchiveService.inspect(updated, fileName: _fileName);
    setState(() {
      _bytes = updated;
      _inspection = inspection;
      _dirty = true;
      _selected.removeWhere((s) => !inspection.entries.any((e) => e.name == s));
    });
  }

  Future<void> _saveCopy() async {
    final bytes = _bytes;
    final inspection = _inspection;
    if (bytes == null || inspection == null) return;
    final base = p.basenameWithoutExtension(_fileName);
    final ext = inspection.format == ArchiveFormat.zip
        ? '.zip'
        : inspection.format == ArchiveFormat.gzip
            ? '.gz'
            : '.${_fileName.contains('.') ? _fileName.split('.').last : 'bin'}';
    final suggested = _dirty && inspection.format == ArchiveFormat.zip ? '$base-edited$ext' : _fileName;
    await _runBusy('Saving archive…', () async {
      final name = await showTextInputDialog(
        context,
        title: 'Save archive as',
        message: _dirty
            ? 'The working copy is saved under a new name; the original file is kept untouched.'
            : 'Saves a copy of the archive to the selected location, and keeps a workspace copy.',
        label: 'File name',
        initial: suggested,
        confirmLabel: 'Save',
        validator: (v) => v.trim().isEmpty ? 'File name is required' : null,
      );
      if (name == null || !mounted) return;
      var fileName = name.trim();
      if (!fileName.contains('.')) fileName = '$fileName$ext';
      await deliverOutput(context, widget.state, bytes, fileName, subdir: 'archives');
      if (!mounted) return;
      setState(() {
        _dirty = false;
        _fileName = fileName;
      });
    });
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildToolbar(context),
        if (_busy)
          Material(
            color: Theme.of(context).colorScheme.primaryContainer,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
              child: Row(
                children: [
                  const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      _progressLabel == null ? _busyLabel : '$_busyLabel · $_progressLabel',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ),
                ],
              ),
            ),
          ),
        Expanded(
          child: _inspection == null
              ? _buildEmpty(context)
              : _buildContent(context, _inspection!),
        ),
      ],
    );
  }

  Widget _buildToolbar(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final hasArchive = _inspection != null;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
      ),
      child: Row(
        children: [
          TextButton.icon(
            onPressed: _busy ? null : _pickAndOpen,
            icon: const Icon(Icons.folder_open_rounded, size: 17),
            label: const Text('Open archive'),
          ),
          const SizedBox(width: 2),
          PopupMenuButton<String>(
            enabled: !_busy,
            tooltip: 'Create a new archive',
            onSelected: _createFromFiles,
            itemBuilder: (ctx) => const [
              PopupMenuItem(value: 'zip', child: ListTile(leading: Icon(Icons.folder_zip_outlined), title: Text('Create ZIP'), dense: true, contentPadding: EdgeInsets.zero)),
              PopupMenuItem(value: 'tar', child: ListTile(leading: Icon(Icons.archive_outlined), title: Text('Create TAR'), dense: true, contentPadding: EdgeInsets.zero)),
              PopupMenuItem(value: 'tar.gz', child: ListTile(leading: Icon(Icons.folder_zip_outlined), title: Text('Create TAR.GZ'), dense: true, contentPadding: EdgeInsets.zero)),
            ],
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 8),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: const [
                  Icon(Icons.add_rounded, size: 17),
                  SizedBox(width: 4),
                  Text('New', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                  Icon(Icons.arrow_drop_down_rounded, size: 18),
                ],
              ),
            ),
          ),
          const Spacer(),
          if (hasArchive) ...[
            if (_dirty) const Pill('Modified', color: Color(0xFFC27C0E), icon: Icons.edit_rounded),
            const SizedBox(width: 6),
            FilledButton.icon(
              onPressed: _busy ? null : _saveCopy,
              icon: const Icon(Icons.save_alt_rounded, size: 17),
              label: Text(_dirty ? 'Save new copy' : 'Save copy'),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildEmpty(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SingleChildScrollView(
      padding: const EdgeInsets.all(24),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 780),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const SizedBox(height: 10),
              Row(
                children: [
                  const KsMark(size: 52),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('Archive manager', style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w800)),
                        const SizedBox(height: 4),
                        Text(
                          'Browse, preview, extract and create archives offline. ZIP files can be edited in place, including replacing, renaming and removing entries.',
                          style: TextStyle(color: scheme.onSurfaceVariant, height: 1.4),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              if (_error != null) ...[
                const SizedBox(height: 14),
                BannerNote(message: _error!, icon: Icons.error_outline_rounded, color: scheme.error),
              ],
              const SizedBox(height: 18),
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: [
                  FilledButton.icon(onPressed: _pickAndOpen, icon: const Icon(Icons.folder_open_rounded, size: 18), label: const Text('Open archive')),
                  OutlinedButton.icon(onPressed: () => _createFromFiles('zip'), icon: const Icon(Icons.folder_zip_outlined, size: 18), label: const Text('Create ZIP')),
                  OutlinedButton.icon(onPressed: () => _createFromFiles('tar.gz'), icon: const Icon(Icons.archive_outlined, size: 18), label: const Text('Create TAR.GZ')),
                ],
              ),
              const SizedBox(height: 20),
              SectionCard(
                title: 'Supported formats',
                icon: Icons.info_outline_rounded,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    InfoRow('List · extract', 'ZIP, TAR, TAR.GZ, TAR.BZ2, TAR.XZ, TAR.ZST, GZIP, BZIP2, XZ, ZSTD'),
                    InfoRow('Create · edit', 'Create ZIP / TAR / TAR.GZ · Edit ZIP entries (add, replace, rename, remove)'),
                    InfoRow('Read-only', 'TAR and compressed single files are extraction-only'),
                    InfoRow('Not supported', '7z and RAR are reported honestly; no partial extraction is attempted'),
                    const SizedBox(height: 8),
                    BannerNote(
                      message: 'Archives are processed in memory. Extraction rejects path traversal and symlinks, and applies a safety limit on total expanded size. Original archives are never overwritten — edits are saved as a new copy.',
                      icon: Icons.shield_outlined,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildContent(BuildContext context, ArchiveInspection inspection) {
    final scheme = Theme.of(context).colorScheme;
    final bytes = _bytes!;
    final isZip = inspection.format == ArchiveFormat.zip;
    final q = _query.trim().toLowerCase();
    final entries = inspection.entries.where((e) => q.isEmpty || e.name.toLowerCase().contains(q)).toList();
    final selectedEntries = inspection.entries.where((e) => _selected.contains(e.name)).toList();
    final selectedBytes = selectedEntries.fold<int>(0, (a, e) => a + e.size);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 10),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Row(
            children: [
              FileIconTile(name: _fileName, size: 38),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(_fileName, maxLines: 1, overflow: TextOverflow.ellipsis, style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800)),
                    const SizedBox(height: 2),
                    Wrap(
                      spacing: 6,
                      runSpacing: 4,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Pill(inspection.format.label, color: scheme.primary),
                        Pill(formatBytes(inspection.archiveSize)),
                        Pill('${inspection.fileCount} files'),
                        Text('expands to ${formatBytes(inspection.totalUncompressed)}', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                        if (_sourcePath != null)
                          Text('· ${_sourcePath!}', maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant)),
                      ],
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        if (inspection.warnings.isNotEmpty || !isZip)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 8, 12, 0),
            child: BannerNote(
              message: inspection.warnings.isNotEmpty
                  ? inspection.warnings.join('\n')
                  : '${inspection.format.label} archives are read-only in KS Files. Extract entries or create a new ZIP to edit.',
              icon: Icons.info_outline_rounded,
              color: const Color(0xFFC27C0E),
            ),
          ),
        if (inspection.comment.isNotEmpty)
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 6, 14, 0),
            child: Text('ZIP comment: ${inspection.comment}', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
          ),
        Container(
          padding: const EdgeInsets.fromLTRB(10, 8, 10, 8),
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
                    isDense: true,
                  ),
                ),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: _busy ? null : () => _extract(onlySelected: false),
                icon: const Icon(Icons.unarchive_outlined, size: 17),
                label: const Text('Extract all'),
              ),
              if (isZip) ...[
                const SizedBox(width: 6),
                OutlinedButton.icon(
                  onPressed: _busy ? null : _addFiles,
                  icon: const Icon(Icons.add_rounded, size: 17),
                  label: const Text('Add files'),
                ),
              ],
            ],
          ),
        ),
        if (_selected.isNotEmpty)
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            decoration: BoxDecoration(
              color: scheme.primaryContainer.withValues(alpha: 0.55),
              border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
            ),
            child: Wrap(
              spacing: 8,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  '${_selected.length} selected · ${formatBytes(selectedBytes)}',
                  style: TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5, color: scheme.onPrimaryContainer),
                ),
                FilledButton.tonalIcon(
                  onPressed: _busy ? null : () => _extract(onlySelected: true),
                  icon: const Icon(Icons.unarchive_outlined, size: 15),
                  label: const Text('Extract selected'),
                ),
                if (isZip)
                  OutlinedButton.icon(
                    onPressed: _removeEntries,
                    icon: Icon(Icons.delete_outline_rounded, size: 15, color: scheme.error),
                    label: Text('Remove', style: TextStyle(color: scheme.error)),
                  ),
                IconButton(
                  tooltip: 'Clear selection',
                  visualDensity: VisualDensity.compact,
                  onPressed: () => setState(_selected.clear),
                  icon: const Icon(Icons.close_rounded, size: 18),
                ),
              ],
            ),
          ),
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 6, 14, 4),
          child: Text(
            '${entries.length} of ${inspection.entries.length} entries${bytes.isEmpty ? '' : ' · working copy ${formatBytes(bytes.length)}'}',
            style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
          ),
        ),
        Expanded(
          child: entries.isEmpty
              ? EmptyState(
                  icon: Icons.search_off_rounded,
                  title: inspection.entries.isEmpty ? 'Empty archive' : 'No matching entries',
                  message: inspection.entries.isEmpty ? 'This archive contains no entries. Add files to a ZIP working copy.' : 'Try a different filter.',
                )
              : ListView.builder(
                  padding: const EdgeInsets.fromLTRB(10, 2, 10, 14),
                  itemExtent: 52,
                  itemCount: entries.length,
                  itemBuilder: (ctx, i) {
                    final e = entries[i];
                    final sel = _selected.contains(e.name);
                    return Padding(
                      padding: const EdgeInsets.symmetric(vertical: 1.5),
                      child: Material(
                        color: sel ? scheme.primaryContainer.withValues(alpha: 0.5) : scheme.surfaceContainerLowest,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(9),
                          side: BorderSide(color: sel ? scheme.primary.withValues(alpha: 0.5) : scheme.outlineVariant),
                        ),
                        child: InkWell(
                          borderRadius: BorderRadius.circular(9),
                          onTap: e.isDirectory ? null : () => _preview(e),
                          child: Padding(
                            padding: const EdgeInsets.fromLTRB(2, 0, 4, 0),
                            child: Row(
                              children: [
                                Checkbox(
                                  value: sel,
                                  visualDensity: VisualDensity.compact,
                                  onChanged: (v) => setState(() {
                                    if (v == true) {
                                      _selected.add(e.name);
                                    } else {
                                      _selected.remove(e.name);
                                    }
                                  }),
                                ),
                                FileIconTile(name: e.name, isDirectory: e.isDirectory, size: 28),
                                const SizedBox(width: 8),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    mainAxisAlignment: MainAxisAlignment.center,
                                    children: [
                                      Text(e.name, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w600, color: scheme.onSurface)),
                                      Text(
                                        e.isDirectory
                                            ? 'Folder'
                                            : '${formatBytes(e.size)} · ${formatBytes(e.compressedSize)} · ${e.compression}',
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
                                      ),
                                    ],
                                  ),
                                ),
                                if (e.isEncrypted) const Padding(padding: EdgeInsets.only(right: 4), child: Pill('encrypted', color: Color(0xFFC27C0E))),
                                PopupMenuButton<String>(
                                  tooltip: 'Entry actions',
                                  padding: EdgeInsets.zero,
                                  icon: const Icon(Icons.more_horiz_rounded, size: 19),
                                  onSelected: (v) async {
                                    switch (v) {
                                      case 'preview':
                                        await _preview(e);
                                      case 'extract':
                                        await _extractSingle(e);
                                      case 'replace':
                                        await _replaceEntry(e);
                                      case 'rename':
                                        await _renameEntry(e);
                                      case 'remove':
                                        setState(() {
                                          _selected
                                            ..clear()
                                            ..add(e.name);
                                        });
                                        await _removeEntries();
                                    }
                                  },
                                  itemBuilder: (ctx) => [
                                    if (!e.isDirectory) const PopupMenuItem(value: 'preview', child: Text('Preview')),
                                    const PopupMenuItem(value: 'extract', child: Text('Extract…')),
                                    if (isZip && !e.isDirectory) const PopupMenuItem(value: 'replace', child: Text('Replace with file…')),
                                    if (isZip) const PopupMenuItem(value: 'rename', child: Text('Rename / move')),
                                    if (isZip)
                                      PopupMenuItem(
                                        value: 'remove',
                                        child: Text('Remove', style: TextStyle(color: Theme.of(ctx).colorScheme.error)),
                                      ),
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
