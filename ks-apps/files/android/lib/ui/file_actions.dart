import 'dart:io';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';

import '../app/app_state.dart';
import '../core/files/file_service.dart';
import '../core/platform/platform_bridge.dart';
import 'widgets.dart';

class PickedBytes {
  PickedBytes({required this.name, required this.bytes, this.path});
  final String name;
  final Uint8List bytes;
  final String? path;
}

class SaveOutcome {
  SaveOutcome({required this.savedToDevice, this.location, this.cancelled = false});
  final bool savedToDevice;
  final String? location;
  final bool cancelled;
}

const List<String> apkLikeExtensions = ['apk', 'apks', 'xapk', 'apkm', 'aab'];
const List<String> archiveExtensions = ['zip', 'tar', 'gz', 'tgz', 'bz2', 'xz', 'zst', '7z', 'rar'];

String _uriToLocation(Uri uri) {
  if (uri.scheme == 'file') {
    try {
      return uri.toFilePath();
    } catch (_) {
      return uri.toString();
    }
  }
  return uri.toString();
}

/// Opens the system picker and returns the selected file bytes. Returns null
/// when the user cancels.
Future<PickedBytes?> pickBytesInteractive({String? dialogTitle, List<String>? allowedExtensions, String? initialDirectory}) async {
  final file = await FilePicker.pickFile(
    dialogTitle: dialogTitle,
    initialDirectory: initialDirectory,
    type: allowedExtensions == null ? FileType.any : FileType.custom,
    allowedExtensions: allowedExtensions,
  );
  if (file == null) return null;
  final bytes = await file.readAsBytes();
  return PickedBytes(name: file.name, bytes: bytes, path: file.path);
}

Future<List<PickedBytes>> pickMultipleBytesInteractive({String? dialogTitle, List<String>? allowedExtensions, String? initialDirectory}) async {
  final files = await FilePicker.pickFiles(
    dialogTitle: dialogTitle,
    initialDirectory: initialDirectory,
    type: allowedExtensions == null ? FileType.any : FileType.custom,
    allowedExtensions: allowedExtensions,
  );
  final out = <PickedBytes>[];
  for (final f in files) {
    out.add(PickedBytes(name: f.name, bytes: await f.readAsBytes(), path: f.path));
  }
  return out;
}

/// Shows the OS save dialog and writes [bytes]. Never throws for cancellation.
Future<SaveOutcome> saveBytesInteractive(Uint8List bytes, String fileName, {String? mimeType}) async {
  final uri = await FilePicker.saveFile(
    fileName: fileName,
    bytes: bytes,
    mimeType: mimeType ?? PlatformBridge.mimeForPath(fileName),
    dialogTitle: 'Save $fileName',
  );
  if (uri == null) return SaveOutcome(savedToDevice: false, cancelled: true);
  return SaveOutcome(savedToDevice: true, location: _uriToLocation(uri));
}

/// Persists [bytes] into the private KS Files workspace and offers to save a
/// copy to a user-chosen location. Returns the workspace path.
Future<String> deliverOutput(
  BuildContext context,
  AppState state,
  Uint8List bytes,
  String fileName, {
  String subdir = 'exports',
  bool promptSaveAs = true,
  String? mimeType,
}) async {
  final workspacePath = await state.saveToWorkspace(fileName, bytes, subdir: subdir);
  if (!context.mounted) return workspacePath;
  if (promptSaveAs) {
    try {
      final outcome = await saveBytesInteractive(bytes, fileName, mimeType: mimeType);
      if (outcome.savedToDevice && context.mounted) {
        showKsSnack(context, 'Saved to ${outcome.location ?? 'selected location'} · Workspace copy kept');
      }
    } catch (e) {
      if (context.mounted) {
        showKsSnack(context, 'Kept a copy in KS Workspace (${_basename(workspacePath)}). Save dialog failed: $e', error: true);
      }
    }
  }
  return workspacePath;
}

String _basename(String path) {
  final normalized = path.replaceAll('\\', '/');
  final i = normalized.lastIndexOf('/');
  return i < 0 ? normalized : normalized.substring(i + 1);
}

Future<String?> pickDirectoryInteractive(
  BuildContext context, {
  String? initialPath,
  String? title,
  String confirmLabel = 'Use this folder',
}) {
  return showDialog<String>(
    context: context,
    builder: (_) => DirectoryPickerDialog(initialPath: initialPath, title: title, confirmLabel: confirmLabel),
  );
}

/// Internal folder browser used for extraction targets and workspace actions.
/// Works on all platforms with plain filesystem paths (no SAF dependency).
class DirectoryPickerDialog extends StatefulWidget {
  const DirectoryPickerDialog({super.key, this.initialPath, this.title, this.confirmLabel = 'Use this folder'});
  final String? initialPath;
  final String? title;
  final String confirmLabel;

  @override
  State<DirectoryPickerDialog> createState() => _DirectoryPickerDialogState();
}

class _DirectoryPickerDialogState extends State<DirectoryPickerDialog> {
  String? _path;
  List<StorageRoot> _roots = const [];
  List<FileItem> _items = const [];
  bool _loading = true;
  String? _error;
  final TextEditingController _pathController = TextEditingController();

  @override
  void initState() {
    super.initState();
    _boot();
  }

  Future<void> _boot() async {
    final roots = await FileService.storageRoots();
    String start;
    if (widget.initialPath != null && Directory(widget.initialPath!).existsSync()) {
      start = widget.initialPath!;
    } else if (roots.isNotEmpty) {
      start = roots.first.path;
    } else {
      start = Directory.current.path;
    }
    if (!mounted) return;
    setState(() => _roots = roots);
    await _go(start);
  }

  Future<void> _go(String path) async {
    setState(() {
      _loading = true;
      _error = null;
      _path = path;
      _pathController.text = path;
    });
    try {
      final items = await FileService.listDirectory(path, directoriesFirst: true, sortAscending: true);
      if (!mounted) return;
      setState(() {
        _items = items.where((e) => e.isDirectory).toList();
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _items = const [];
        _error = e.toString();
        _loading = false;
      });
    }
  }

  @override
  void dispose() {
    _pathController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final path = _path;
    final parent = path == null ? null : FileService.parentOf(path);
    return AlertDialog(
      title: Row(
        children: [
          const Icon(Icons.folder_open_rounded, size: 20),
          const SizedBox(width: 8),
          Expanded(child: Text(widget.title ?? 'Choose folder', overflow: TextOverflow.ellipsis)),
        ],
      ),
      content: SizedBox(
        width: 560,
        height: 480,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                IconButton(
                  tooltip: 'Up one level',
                  onPressed: parent == null ? null : () => _go(parent),
                  icon: const Icon(Icons.arrow_upward_rounded),
                ),
                IconButton(
                  tooltip: 'Refresh',
                  onPressed: path == null ? null : () => _go(path),
                  icon: const Icon(Icons.refresh_rounded),
                ),
                const SizedBox(width: 4),
                Expanded(
                  child: DropdownButtonFormField<int>(
                    initialValue: _roots.indexWhere((r) => r.path == path) >= 0 ? _roots.indexWhere((r) => r.path == path) : null,
                    isExpanded: true,
                    decoration: const InputDecoration(labelText: 'Places'),
                    hint: const Text('Places'),
                    items: [
                      for (var i = 0; i < _roots.length; i++)
                        DropdownMenuItem<int>(value: i, child: Text('${_roots[i].label} · ${_roots[i].path}', overflow: TextOverflow.ellipsis)),
                    ],
                    onChanged: (i) {
                      if (i != null) _go(_roots[i].path);
                    },
                  ),
                ),
              ],
            ),
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _pathController,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
                    decoration: const InputDecoration(labelText: 'Path', isDense: true),
                    onSubmitted: (v) {
                      final t = v.trim();
                      if (t.isNotEmpty) _go(t);
                    },
                  ),
                ),
                const SizedBox(width: 6),
                OutlinedButton(
                  onPressed: () {
                    final t = _pathController.text.trim();
                    if (t.isNotEmpty) _go(t);
                  },
                  child: const Text('Go'),
                ),
              ],
            ),
            const SizedBox(height: 10),
            Expanded(
              child: Container(
                decoration: BoxDecoration(
                  color: scheme.surfaceContainerLowest,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: scheme.outlineVariant),
                ),
                child: _loading
                    ? const Center(child: CircularProgressIndicator(strokeWidth: 2.5))
                    : _error != null
                        ? EmptyState(
                            compact: true,
                            icon: Icons.folder_off_rounded,
                            title: 'Cannot open folder',
                            message: _error,
                          )
                        : _items.isEmpty
                            ? EmptyState(
                                compact: true,
                                icon: Icons.folder_rounded,
                                title: 'No subfolders',
                                message: 'Select "Use this folder" to use the current folder.',
                              )
                            : ListView.builder(
                                padding: const EdgeInsets.all(6),
                                itemCount: _items.length,
                                itemBuilder: (ctx, i) {
                                  final item = _items[i];
                                  return ListTile(
                                    dense: true,
                                    leading: const Icon(Icons.folder_rounded, color: Color(0xFFE0A43B)),
                                    title: Text(item.name, overflow: TextOverflow.ellipsis),
                                    subtitle: item.isSymlink ? const Text('Symbolic link') : null,
                                    onTap: () => _go(item.path),
                                  );
                                },
                              ),
              ),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Cancel')),
        FilledButton(
          onPressed: path == null || _error != null && _items.isEmpty && _loading == false && false ? null : () => Navigator.of(context).pop(path),
          child: Text(widget.confirmLabel),
        ),
      ],
    );
  }
}
