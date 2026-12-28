import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/archive/archive_service.dart';
import '../../core/files/file_service.dart';
import '../../core/platform/platform_bridge.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class _PanelController extends ChangeNotifier {
  _PanelController({required this.label, required this.state});

  final String label;
  final AppState state;

  String path = '';
  List<FileItem> items = const [];
  bool loading = false;
  String? error;
  final List<String> backStack = [];
  final List<String> forwardStack = [];
  final Set<String> selected = {};

  bool showingSearch = false;
  String searchQuery = '';
  bool searchCaseSensitive = false;
  List<FileItem> searchResults = const [];
  bool searchRunning = false;

  bool _disposed = false;
  bool lastShowHidden = false;
  bool lastDirectoriesFirst = true;
  bool lastAscending = true;
  int loadGeneration = 0;

  List<String> get selectedPaths {
    final all = showingSearch ? [...items, ...searchResults] : items;
    return all.where((e) => selected.contains(e.path)).map((e) => e.path).toList();
  }

  FileItem? itemByPath(String path) {
    for (final e in items) {
      if (e.path == path) return e;
    }
    for (final e in searchResults) {
      if (e.path == path) return e;
    }
    return null;
  }

  Future<void> initialize(String startPath) async {
    lastShowHidden = state.showHidden;
    lastDirectoriesFirst = state.directoriesFirst;
    lastAscending = state.sortAscending;
    path = startPath;
    await load();
  }

  Future<void> load() async {
    if (path.isEmpty) return;
    final gen = ++loadGeneration;
    loading = true;
    error = null;
    _notify();
    try {
      final listed = await FileService.listDirectory(
        path,
        showHidden: state.showHidden,
        directoriesFirst: state.directoriesFirst,
        sortAscending: state.sortAscending,
      );
      if (_disposed || gen != loadGeneration) return;
      items = listed;
      selected.removeWhere((s) => !items.any((e) => e.path == s));
      error = null;
    } catch (e) {
      if (_disposed || gen != loadGeneration) return;
      items = const [];
      error = e.toString();
    }
    loading = false;
    _notify();
  }

  Future<void> navigate(String newPath, {bool addHistory = true, bool clearSearch = true}) async {
    final normalized = p.normalize(newPath);
    if (addHistory && path.isNotEmpty && normalized != path) {
      backStack.add(path);
      if (backStack.length > 100) backStack.removeAt(0);
      forwardStack.clear();
    }
    path = normalized;
    if (clearSearch) {
      showingSearch = false;
      searchResults = const [];
      selected.clear();
    }
    await load();
  }

  Future<void> goUp() async {
    final parent = FileService.parentOf(path);
    if (parent != null) await navigate(parent);
  }

  Future<void> goBack() async {
    if (backStack.isEmpty) return;
    forwardStack.add(path);
    path = backStack.removeLast();
    showingSearch = false;
    selected.clear();
    await load();
  }

  Future<void> goForward() async {
    if (forwardStack.isEmpty) return;
    backStack.add(path);
    path = forwardStack.removeLast();
    showingSearch = false;
    selected.clear();
    await load();
  }

  void toggleSelect(String itemPath) {
    if (selected.contains(itemPath)) {
      selected.remove(itemPath);
    } else {
      selected.add(itemPath);
    }
    _notify();
  }

  void selectAll() {
    final all = showingSearch ? searchResults : items;
    selected
      ..clear()
      ..addAll(all.map((e) => e.path));
    _notify();
  }

  void clearSelection() {
    if (selected.isEmpty) return;
    selected.clear();
    _notify();
  }

  Future<void> runSearch(String query, {bool caseSensitive = false}) async {
    searchQuery = query;
    searchCaseSensitive = caseSensitive;
    if (query.trim().isEmpty) {
      showingSearch = false;
      searchResults = const [];
      _notify();
      return;
    }
    showingSearch = true;
    searchRunning = true;
    searchResults = const [];
    selected.clear();
    _notify();
    try {
      final res = await FileService.search(
        path,
        query,
        caseSensitive: caseSensitive,
        includeHidden: state.showHidden,
        maxResults: 500,
      );
      if (_disposed) return;
      searchResults = res;
    } catch (e) {
      if (_disposed) return;
      searchResults = const [];
      error = e.toString();
    }
    searchRunning = false;
    _notify();
  }

  void exitSearch() {
    showingSearch = false;
    searchQuery = '';
    searchResults = const [];
    selected.clear();
    _notify();
  }

  void _notify() {
    if (!_disposed) notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    super.dispose();
  }
}

class FilesScreen extends StatefulWidget {
  const FilesScreen({super.key, required this.state});
  final AppState state;

  @override
  State<FilesScreen> createState() => _FilesScreenState();
}

class _FilesScreenState extends State<FilesScreen> {
  late final _PanelController _left;
  late final _PanelController _right;
  bool _showRight = false;
  String? _busyLabel;
  bool _initialized = false;

  @override
  void initState() {
    super.initState();
    _left = _PanelController(label: 'A', state: widget.state);
    _right = _PanelController(label: 'B', state: widget.state);
    widget.state.addListener(_onAppStateChanged);
    widget.state.filesRequest.addListener(_onFilesRequest);
    _boot();
  }

  Future<void> _boot() async {
    final start = await FileService.defaultStartDirectory();
    String second = start;
    if (!Platform.isAndroid) {
      final candidates = [p.join(start, 'Downloads'), p.join(start, 'Documents'), widget.state.workspaceDir.path];
      for (final c in candidates) {
        if (Directory(c).existsSync()) {
          second = c;
          break;
        }
      }
    } else {
      second = widget.state.workspaceDir.path;
    }
    if (!mounted) return;
    await _left.initialize(start);
    await _right.initialize(second);
    if (!mounted) return;
    setState(() => _initialized = true);
  }

  void _onAppStateChanged() {
    if (!mounted) return;
    final prefsChanged = _left.lastShowHidden != widget.state.showHidden ||
        _left.lastDirectoriesFirst != widget.state.directoriesFirst ||
        _left.lastAscending != widget.state.sortAscending;
    if (prefsChanged) {
      bool apply(_PanelController c) {
        c.lastShowHidden = widget.state.showHidden;
        c.lastDirectoriesFirst = widget.state.directoriesFirst;
        c.lastAscending = widget.state.sortAscending;
        return true;
      }

      apply(_left);
      apply(_right);
      _left.load();
      if (_right.path.isNotEmpty) _right.load();
    }
  }

  void _onFilesRequest() {
    final dir = widget.state.filesRequest.value;
    if (dir == null || !mounted) return;
    widget.state.filesRequest.value = null;
    if (Directory(dir).existsSync()) {
      _left.navigate(dir);
    }
  }

  @override
  void dispose() {
    widget.state.removeListener(_onAppStateChanged);
    widget.state.filesRequest.removeListener(_onFilesRequest);
    _left.dispose();
    _right.dispose();
    super.dispose();
  }

  Future<void> _runBusy(String label, Future<void> Function() task) async {
    if (_busyLabel != null) {
      showKsSnack(context, 'Another operation is still running: $_busyLabel');
      return;
    }
    setState(() => _busyLabel = label);
    try {
      await task();
    } catch (e) {
      if (mounted) showKsSnack(context, '$e', error: true);
    } finally {
      if (mounted) setState(() => _busyLabel = null);
    }
  }

  Future<void> _copyToOther(int sourceIndex) async {
    final source = sourceIndex == 0 ? _left : _right;
    final target = sourceIndex == 0 ? _right : _left;
    final paths = source.selectedPaths;
    if (paths.isEmpty) return;
    await _runBusy('Copying ${paths.length} item(s)', () async {
      final report = await FileService.copyEntities(paths, target.path);
      source.clearSelection();
      await target.load();
      await source.load();
      if (!mounted) return;
      if (report.errors.isNotEmpty) {
        await showMessageDialog(
          context,
          title: 'Copy finished with issues',
          message: 'Copied ${report.files} file(s), ${formatBytes(report.bytes)}.\n\n${report.errors.join('\n')}',
          error: true,
        );
      } else if (report.files > 0 || report.folders > 0) {
        showKsSnack(context, 'Copied ${report.files} file(s) · ${formatBytes(report.bytes)} to panel ${target.label}');
      }
    });
  }

  Future<void> _moveToOther(int sourceIndex) async {
    final source = sourceIndex == 0 ? _left : _right;
    final target = sourceIndex == 0 ? _right : _left;
    final paths = source.selectedPaths;
    if (paths.isEmpty) return;
    await _runBusy('Moving ${paths.length} item(s)', () async {
      final report = await FileService.moveEntities(paths, target.path);
      source.clearSelection();
      await target.load();
      await source.load();
      if (!mounted) return;
      if (report.errors.isNotEmpty) {
        await showMessageDialog(
          context,
          title: 'Move finished with issues',
          message: 'Moved ${report.files} file(s), ${formatBytes(report.bytes)}.\n\n${report.errors.join('\n')}',
          error: true,
        );
      } else if (report.files > 0 || report.folders > 0) {
        showKsSnack(context, 'Moved ${report.files} file(s) to panel ${target.label}');
      }
    });
  }

  Future<void> _zipSelection(_PanelController controller) async {
    final paths = controller.selectedPaths;
    if (paths.isEmpty) return;
    final name = await showTextInputDialog(
      context,
      title: 'Compress to ZIP',
      label: 'Archive name',
      initial: paths.length == 1 ? '${p.basename(paths.first)}.zip' : 'archive.zip',
      validator: (v) => FileService.validateEntryName(v.trim().endsWith('.zip') ? v.trim() : '${v.trim()}.zip'),
    );
    if (name == null || !mounted) return;
    final fileName = name.trim().endsWith('.zip') ? name.trim() : '${name.trim()}.zip';
    await _runBusy('Creating $fileName', () async {
      final zipBytes = await FileService.zipPaths(paths);
      final destDesired = p.join(controller.path, fileName);
      final dest = FileService.uniquePath(destDesired);
      await File(dest).writeAsBytes(zipBytes, flush: true);
      controller.clearSelection();
      await controller.load();
      if (mounted) showKsSnack(context, 'Created ${p.basename(dest)} · ${formatBytes(zipBytes.length)}');
    });
  }

  Future<void> _buildUi() async {
    // Keeps the wide/narrow layout selection state.
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final wide = constraints.maxWidth >= 900;
        final leftView = _FilePanelView(
          key: const ValueKey('panel-left'),
          controller: _left,
          otherController: _right,
          state: widget.state,
          onCopyToOther: () => _copyToOther(0),
          onMoveToOther: () => _moveToOther(0),
          onZipSelection: () => _zipSelection(_left),
          onRefreshOther: () => _right.load(),
        );
        final rightView = _FilePanelView(
          key: const ValueKey('panel-right'),
          controller: _right,
          otherController: _left,
          state: widget.state,
          onCopyToOther: () => _copyToOther(1),
          onMoveToOther: () => _moveToOther(1),
          onZipSelection: () => _zipSelection(_right),
          onRefreshOther: () => _left.load(),
        );

        return Column(
          children: [
            if (_busyLabel != null)
              Material(
                color: Theme.of(context).colorScheme.primaryContainer,
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                  child: Row(
                    children: [
                      const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                      const SizedBox(width: 12),
                      Expanded(child: Text(_busyLabel!, style: Theme.of(context).textTheme.bodySmall)),
                    ],
                  ),
                ),
              ),
            if (!wide && _busyLabel == null)
              Material(
                color: Theme.of(context).colorScheme.surfaceContainerLow,
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
                  child: Row(
                    children: [
                      Expanded(
                        child: SegmentedButton<bool>(
                          showSelectedIcon: false,
                          segments: [
                            ButtonSegment(
                              value: false,
                              icon: const Icon(Icons.looks_one_outlined, size: 17),
                              label: Text('Panel A · ${p.basename(_left.path)}', overflow: TextOverflow.ellipsis),
                            ),
                            ButtonSegment(
                              value: true,
                              icon: const Icon(Icons.looks_two_outlined, size: 17),
                              label: Text('Panel B · ${p.basename(_right.path)}', overflow: TextOverflow.ellipsis),
                            ),
                          ],
                          selected: {_showRight},
                          onSelectionChanged: (s) => setState(() => _showRight = s.first),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            Expanded(
              child: !_initialized
                  ? const Center(child: CircularProgressIndicator())
                  : wide
                      ? Row(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            Expanded(child: leftView),
                            VerticalDivider(width: 1, color: Theme.of(context).colorScheme.outlineVariant),
                            Expanded(child: rightView),
                          ],
                        )
                      : _showRight
                          ? rightView
                          : leftView,
            ),
          ],
        );
      },
    );
  }
}

class _FilePanelView extends StatefulWidget {
  const _FilePanelView({
    super.key,
    required this.controller,
    required this.otherController,
    required this.state,
    required this.onCopyToOther,
    required this.onMoveToOther,
    required this.onZipSelection,
    required this.onRefreshOther,
  });

  final _PanelController controller;
  final _PanelController otherController;
  final AppState state;
  final VoidCallback onCopyToOther;
  final VoidCallback onMoveToOther;
  final VoidCallback onZipSelection;
  final VoidCallback onRefreshOther;

  @override
  State<_FilePanelView> createState() => _FilePanelViewState();
}

class _FilePanelViewState extends State<_FilePanelView> {
  final TextEditingController _searchController = TextEditingController();
  bool _searchOpen = false;

  _PanelController get c => widget.controller;

  @override
  void initState() {
    super.initState();
    c.addListener(_onChanged);
    _searchController.text = c.searchQuery;
  }

  void _onChanged() {
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    c.removeListener(_onChanged);
    _searchController.dispose();
    super.dispose();
  }

  void _snack(String msg, {bool error = false}) => showKsSnack(context, msg, error: error);

  Future<void> _newFolder() async {
    final name = await showTextInputDialog(
      context,
      title: 'New folder',
      label: 'Folder name',
      validator: (v) {
        try {
          FileService.validateEntryName(v);
          return null;
        } on FileServiceException catch (e) {
          return e.message;
        }
      },
    );
    if (name == null || !mounted) return;
    try {
      final created = await FileService.createDirectory(c.path, name);
      await c.load();
      if (mounted) _snack('Created ${p.basename(created)}');
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _newFile() async {
    final name = await showTextInputDialog(
      context,
      title: 'New file',
      label: 'File name',
      initial: 'untitled.txt',
      validator: (v) {
        try {
          FileService.validateEntryName(v);
          return null;
        } on FileServiceException catch (e) {
          return e.message;
        }
      },
    );
    if (name == null || !mounted) return;
    try {
      final created = await FileService.createFile(c.path, name, data: const []);
      await c.load();
      if (mounted) _snack('Created ${p.basename(created)}');
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _rename(FileItem item) async {
    final name = await showTextInputDialog(
      context,
      title: 'Rename',
      label: 'New name',
      initial: item.name,
      confirmLabel: 'Rename',
      validator: (v) {
        try {
          FileService.validateEntryName(v);
          return null;
        } on FileServiceException catch (e) {
          return e.message;
        }
      },
    );
    if (name == null || name == item.name || !mounted) return;
    try {
      await FileService.rename(item.path, name);
      c.selected.remove(item.path);
      await c.load();
      if (mounted) _snack('Renamed to $name');
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _delete(List<String> paths) async {
    if (paths.isEmpty) return;
    final label = paths.length == 1 ? '"${p.basename(paths.first)}"' : '${paths.length} items';
    final ok = await showConfirmDialog(
      context,
      title: 'Delete $label?',
      message: 'This permanently deletes the selected item(s) from storage. This action cannot be undone.',
      confirmLabel: 'Delete',
      destructive: true,
    );
    if (!ok || !mounted) return;
    final report = await FileService.deleteEntities(paths);
    for (final path in paths) {
      c.selected.remove(path);
    }
    await c.load();
    if (!mounted) return;
    if (report.errors.isNotEmpty) {
      await showMessageDialog(
        context,
        title: 'Delete finished with issues',
        message: '${report.errors.join('\n')}',
        error: true,
      );
    } else {
      _snack('Deleted ${paths.length} item(s)');
    }
  }

  Future<void> _properties(FileItem item) async {
    try {
      final props = await FileService.properties(item.path);
      if (!mounted) return;
      await showDialog<void>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Row(
            children: [
              FileIconTile(name: props.name, isDirectory: props.isDirectory, size: 30),
              const SizedBox(width: 10),
              Expanded(child: Text(props.name, overflow: TextOverflow.ellipsis)),
            ],
          ),
          content: SizedBox(
            width: 480,
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: [
                  InfoRow('Type', props.isDirectory ? 'Folder' : 'File'),
                  InfoRow('Location', p.dirname(props.path), mono: true, copyable: true),
                  InfoRow('Size', formatBytes(props.size), copyable: true),
                  if (props.isDirectory) InfoRow('Contents', '${props.fileCount} files · ${props.folderCount} folders'),
                  InfoRow('Modified', formatTimestamp(props.modified)),
                  InfoRow('Permissions', '${props.permissionsText}  (${(props.mode & 0x1FF).toRadixString(8).padLeft(3, '0')})', mono: true),
                  if (props.symlinkTarget != null) InfoRow('Symlink target', props.symlinkTarget!, mono: true),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () async {
                await ClipboardBridge.copy(props.path);
              },
              child: const Text('Copy path'),
            ),
            FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
          ],
        ),
      );
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _permissions(List<String> paths) async {
    if (paths.isEmpty) return;
    if (Platform.isWindows) {
      _snack('POSIX permissions are not supported on Windows', error: true);
      return;
    }
    final first = c.itemByPath(paths.first);
    final initial = first == null ? '644' : (first.mode & 0x1FF).toRadixString(8).padLeft(3, '0');
    final value = await showTextInputDialog(
      context,
      title: paths.length == 1 ? 'Change permissions' : 'Change permissions (${paths.length} items)',
      message: 'Enter an octal mode such as 644, 755, or 0755 — or an rwx string such as rw-r--r--.',
      label: 'Permissions',
      initial: initial,
      helper: 'Owner / group / other. Applies to all selected items.',
      validator: (v) => FileService.parsePermissions(v) == null ? 'Enter 3–4 octal digits or a valid rwx string' : null,
    );
    if (value == null || !mounted) return;
    final report = await FileService.setPermissions(paths, value);
    if (!mounted) return;
    if (report.errors.isNotEmpty) {
      await showMessageDialog(context, title: 'Permissions not applied to everything', message: report.errors.join('\n'), error: true);
    } else {
      _snack('Permissions updated for ${report.results.length} item(s)');
    }
    await c.load();
  }

  Future<void> _share(FileItem item) async {
    final ok = await PlatformBridge.instance.shareFile(item.path, mimeType: PlatformBridge.mimeForPath(item.path));
    if (!ok && mounted) _snack('Sharing is available on Android only', error: true);
  }

  Future<void> _installApk(FileItem item) async {
    final ok = await PlatformBridge.instance.installApk(item.path);
    if (!ok && mounted) _snack('Installer is available on Android only', error: true);
  }

  Future<void> _openWithSystem(FileItem item) async {
    final ok = await PlatformBridge.instance.openFile(item.path, mimeType: PlatformBridge.mimeForPath(item.path));
    if (!ok && mounted) _snack('No handler available for this file', error: true);
  }

  Future<void> _openHex(FileItem item) async {
    try {
      final bytes = await FileService.readFile(item.path, maxBytes: 64 * 1024 * 1024);
      if (!mounted) return;
      widget.state.requestHex(bytes, item.name, path: item.path);
      widget.state.recordRecent(item.path);
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _previewFile(FileItem item) async {
    try {
      Uint8List bytes;
      try {
        bytes = await FileService.readFile(item.path, maxBytes: 4 * 1024 * 1024);
      } on FileServiceException {
        await _openWithSystem(item);
        return;
      }
      if (!mounted) return;
      final lower = item.name.toLowerCase();
      final isImage = [
        '.png',
        '.jpg',
        '.jpeg',
        '.gif',
        '.webp',
        '.bmp',
      ].any(lower.endsWith);
      String? text;
      if (!isImage) {
        try {
          final decoded = utf8.decode(bytes);
          if (!decoded.contains('\u0000')) text = decoded;
        } catch (_) {}
      }
      await showDialog<void>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Row(
            children: [
              FileIconTile(name: item.name, size: 30),
              const SizedBox(width: 10),
              Expanded(child: Text(item.name, overflow: TextOverflow.ellipsis)),
            ],
          ),
          content: SizedBox(
            width: 640,
            height: 420,
            child: isImage
                ? InteractiveViewer(child: Center(child: Image.memory(bytes, errorBuilder: (_, _, _) => const Icon(Icons.broken_image_rounded, size: 48))))
                : text != null
                    ? Container(
                        decoration: BoxDecoration(
                          color: Theme.of(ctx).colorScheme.surfaceContainerLowest,
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: Theme.of(ctx).colorScheme.outlineVariant),
                        ),
                        child: SingleChildScrollView(
                          padding: const EdgeInsets.all(12),
                          child: SelectableText(text, style: KsTheme.mono.copyWith(color: Theme.of(ctx).colorScheme.onSurface)),
                        ),
                      )
                    : Center(
                        child: EmptyState(
                          compact: true,
                          icon: Icons.data_object_rounded,
                          title: 'Binary file',
                          message: '${formatBytes(bytes.length)} of binary data. Use the hex editor for byte-level inspection, or open with a system app.',
                        ),
                      ),
          ),
          actions: [
            TextButton(
              onPressed: () {
                Navigator.of(ctx).pop();
                _openWithSystem(item);
              },
              child: const Text('Open with…'),
            ),
            OutlinedButton.icon(
              onPressed: () {
                Navigator.of(ctx).pop();
                _openHex(item);
              },
              icon: const Icon(Icons.memory_rounded, size: 17),
              label: const Text('Hex editor'),
            ),
            FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
          ],
        ),
      );
    } catch (e) {
      _snack('$e', error: true);
    }
  }

  Future<void> _openFile(FileItem item) async {
    final lower = item.name.toLowerCase();
    if (lower.endsWith('.apk')) {
      if (item.size > 1024 * 1024 * 1024) {
        _snack('APK is too large to open in memory (${formatBytes(item.size)})', error: true);
        return;
      }
      try {
        final bytes = await FileService.readFile(item.path, maxBytes: 1024 * 1024 * 1024);
        widget.state.recordRecent(item.path);
        widget.state.requestApk(bytes, item.name, path: item.path);
      } catch (e) {
        _snack('$e', error: true);
      }
      return;
    }
    if (lower.endsWith('.apks') || lower.endsWith('.xapk') || lower.endsWith('.apkm') || lower.endsWith('.aab')) {
      try {
        final bytes = await FileService.readFile(item.path, maxBytes: 1024 * 1024 * 1024);
        widget.state.recordRecent(item.path);
        widget.state.requestContainer(bytes, item.name, path: item.path);
      } catch (e) {
        _snack('$e', error: true);
      }
      return;
    }
    if (RegExp(r'\.(zip|tar|tgz|gz|bz2|xz|zst|7z|rar)$', caseSensitive: false).hasMatch(item.name)) {
      try {
        final bytes = await FileService.readFile(item.path, maxBytes: 1024 * 1024 * 1024);
        widget.state.recordRecent(item.path);
        widget.state.requestArchive(bytes, item.name, path: item.path);
      } catch (e) {
        _snack('$e', error: true);
      }
      return;
    }
    await _previewFile(item);
  }

  Future<void> _openItem(FileItem item) async {
    if (item.isDirectory) {
      await c.navigate(item.path);
    } else {
      await _openFile(item);
    }
  }

  Widget _buildHeader(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final isRoot = FileService.parentOf(c.path) == null;
    final rootIndex = widget.state.roots.indexWhere((r) => p.equals(r.path, c.path));
    return Container(
      padding: const EdgeInsets.fromLTRB(10, 8, 10, 8),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
                decoration: BoxDecoration(color: scheme.primaryContainer, borderRadius: BorderRadius.circular(7)),
                child: Text(
                  'PANEL ${c.label}',
                  style: TextStyle(fontSize: 10, fontWeight: FontWeight.w800, letterSpacing: 0.6, color: scheme.onPrimaryContainer),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: PopupMenuButton<Object>(
                  tooltip: 'Storage roots',
                  onSelected: (v) {
                    if (v is String) c.navigate(v);
                  },
                  itemBuilder: (ctx) => [
                    for (final root in widget.state.roots)
                      PopupMenuItem<Object>(
                        value: root.path,
                        child: Row(
                          children: [
                            Icon(
                              root.kind == 'workspace'
                                  ? Icons.workspace_premium_rounded
                                  : root.kind == 'home'
                                      ? Icons.home_rounded
                                      : root.kind == 'storage'
                                          ? Icons.smartphone_rounded
                                          : root.kind == 'drive'
                                              ? Icons.storage_rounded
                                              : Icons.folder_special_rounded,
                              size: 17,
                            ),
                            const SizedBox(width: 9),
                            Expanded(child: Text(root.label, overflow: TextOverflow.ellipsis)),
                            const SizedBox(width: 8),
                            Text(root.path, style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant)),
                          ],
                        ),
                      ),
                  ],
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 6),
                    decoration: BoxDecoration(
                      border: Border.all(color: scheme.outlineVariant),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Row(
                      children: [
                        Icon(
                          rootIndex >= 0 && widget.state.roots[rootIndex].kind == 'workspace'
                              ? Icons.workspace_premium_rounded
                              : Icons.smartphone_rounded,
                          size: 15,
                          color: scheme.primary,
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: Text(
                            rootIndex >= 0 ? widget.state.roots[rootIndex].label : 'Filesystem',
                            style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        const Icon(Icons.arrow_drop_down_rounded, size: 18),
                      ],
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 4),
              IconButton(
                visualDensity: VisualDensity.compact,
                tooltip: 'Back',
                onPressed: c.backStack.isEmpty ? null : c.goBack,
                icon: const Icon(Icons.arrow_back_rounded, size: 19),
              ),
              IconButton(
                visualDensity: VisualDensity.compact,
                tooltip: 'Forward',
                onPressed: c.forwardStack.isEmpty ? null : c.goForward,
                icon: const Icon(Icons.arrow_forward_rounded, size: 19),
              ),
              IconButton(
                visualDensity: VisualDensity.compact,
                tooltip: 'Up one level',
                onPressed: isRoot ? null : c.goUp,
                icon: const Icon(Icons.arrow_upward_rounded, size: 19),
              ),
              IconButton(
                visualDensity: VisualDensity.compact,
                tooltip: 'Refresh',
                onPressed: c.loading ? null : c.load,
                icon: const Icon(Icons.refresh_rounded, size: 19),
              ),
              PopupMenuButton<String>(
                tooltip: 'Panel actions',
                onSelected: (v) async {
                  switch (v) {
                    case 'new_folder':
                      await _newFolder();
                    case 'new_file':
                      await _newFile();
                    case 'search':
                      setState(() => _searchOpen = true);
                    case 'hidden':
                      await widget.state.setFilePrefs(showHidden: !widget.state.showHidden);
                    case 'sort':
                      await widget.state.setFilePrefs(sortAscending: !widget.state.sortAscending);
                    case 'select_all':
                      c.selectAll();
                    case 'refresh_roots':
                      await widget.state.refreshRoots();
                  }
                },
                itemBuilder: (ctx) => [
                  const PopupMenuItem(value: 'new_folder', child: ListTile(leading: Icon(Icons.create_new_folder_outlined), title: Text('New folder'), dense: true, contentPadding: EdgeInsets.zero)),
                  const PopupMenuItem(value: 'new_file', child: ListTile(leading: Icon(Icons.note_add_outlined), title: Text('New file'), dense: true, contentPadding: EdgeInsets.zero)),
                  const PopupMenuItem(value: 'search', child: ListTile(leading: Icon(Icons.search_rounded), title: Text('Search in folder'), dense: true, contentPadding: EdgeInsets.zero)),
                  PopupMenuItem(
                    value: 'hidden',
                    child: ListTile(
                      leading: Icon(widget.state.showHidden ? Icons.visibility_off_outlined : Icons.visibility_outlined),
                      title: Text(widget.state.showHidden ? 'Hide hidden files' : 'Show hidden files'),
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                    ),
                  ),
                  PopupMenuItem(
                    value: 'sort',
                    child: ListTile(
                      leading: Icon(widget.state.sortAscending ? Icons.arrow_downward_rounded : Icons.arrow_upward_rounded),
                      title: Text(widget.state.sortAscending ? 'Sort Z → A' : 'Sort A → Z'),
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                    ),
                  ),
                  const PopupMenuItem(value: 'select_all', child: ListTile(leading: Icon(Icons.select_all_rounded), title: Text('Select all'), dense: true, contentPadding: EdgeInsets.zero)),
                  const PopupMenuItem(value: 'refresh_roots', child: ListTile(leading: Icon(Icons.sd_storage_outlined), title: Text('Refresh storage roots'), dense: true, contentPadding: EdgeInsets.zero)),
                ],
                icon: const Icon(Icons.more_vert_rounded, size: 19),
              ),
            ],
          ),
          const SizedBox(height: 6),
          _Breadcrumbs(
            path: c.path,
            onTap: (target) => c.navigate(target),
          ),
          if (_searchOpen) ...[
            const SizedBox(height: 6),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _searchController,
                    style: const TextStyle(fontSize: 13),
                    decoration: InputDecoration(
                      hintText: 'Find files in this folder… (* and ? wildcards)',
                      prefixIcon: const Icon(Icons.search_rounded, size: 17),
                      suffixIcon: c.showingSearch
                          ? IconButton(
                              tooltip: 'Clear search',
                              icon: const Icon(Icons.close_rounded, size: 17),
                              onPressed: () {
                                _searchController.clear();
                                c.exitSearch();
                              },
                            )
                          : null,
                      contentPadding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                    ),
                    onSubmitted: (v) => c.runSearch(v, caseSensitive: c.searchCaseSensitive),
                  ),
                ),
                const SizedBox(width: 4),
                IconButton(
                  tooltip: c.searchCaseSensitive ? 'Match case: on' : 'Match case: off',
                  onPressed: () {
                    c.searchCaseSensitive = !c.searchCaseSensitive;
                    if (c.showingSearch) c.runSearch(_searchController.text, caseSensitive: c.searchCaseSensitive);
                    else setState(() {});
                  },
                  icon: Icon(c.searchCaseSensitive ? Icons.match_case_rounded : Icons.text_fields_rounded, size: 19, color: c.searchCaseSensitive ? scheme.primary : null),
                ),
                FilledButton(
                  onPressed: () => c.runSearch(_searchController.text, caseSensitive: c.searchCaseSensitive),
                  child: const Text('Search'),
                ),
                const SizedBox(width: 4),
                IconButton(
                  tooltip: 'Close search',
                  onPressed: () {
                    setState(() => _searchOpen = false);
                    if (c.showingSearch) c.exitSearch();
                  },
                  icon: const Icon(Icons.keyboard_arrow_up_rounded),
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildSelectionBar(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final selected = c.selectedPaths;
    if (selected.isEmpty) return const SizedBox.shrink();
    final hasFile = selected.any((path) => c.itemByPath(path)?.isDirectory == false);
    final single = selected.length == 1 ? c.itemByPath(selected.first) : null;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
      decoration: BoxDecoration(
        color: scheme.primaryContainer.withValues(alpha: 0.6),
        border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
      ),
      child: Wrap(
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 6,
        runSpacing: 6,
        children: [
          Text('${selected.length} selected', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5, color: scheme.onPrimaryContainer)),
          FilledButton.tonalIcon(
            onPressed: widget.onCopyToOther,
            icon: const Icon(Icons.copy_rounded, size: 15),
            label: Text('Copy → ${widget.otherController.label}'),
          ),
          FilledButton.tonalIcon(
            onPressed: widget.onMoveToOther,
            icon: const Icon(Icons.drive_file_move_outline, size: 15),
            label: Text('Move → ${widget.otherController.label}'),
          ),
          if (hasFile)
            OutlinedButton.icon(
              onPressed: widget.onZipSelection,
              icon: const Icon(Icons.folder_zip_outlined, size: 15),
              label: const Text('Zip'),
            ),
          if (!Platform.isWindows)
            OutlinedButton.icon(
              onPressed: () => _permissions(selected),
              icon: const Icon(Icons.lock_outline_rounded, size: 15),
              label: const Text('Permissions'),
            ),
          if (single != null && !single.isDirectory && Platform.isAndroid) ...[
            OutlinedButton.icon(
              onPressed: () => _share(single),
              icon: const Icon(Icons.share_outlined, size: 15),
              label: const Text('Share'),
            ),
            if (single.name.toLowerCase().endsWith('.apk'))
              OutlinedButton.icon(
                onPressed: () => _installApk(single),
                icon: const Icon(Icons.install_mobile_rounded, size: 15),
                label: const Text('Install'),
              ),
          ],
          IconButton(
            tooltip: 'Delete selected',
            onPressed: () => _delete(selected),
            icon: Icon(Icons.delete_outline_rounded, color: scheme.error, size: 20),
          ),
          IconButton(
            tooltip: 'Clear selection',
            onPressed: c.clearSelection,
            icon: const Icon(Icons.close_rounded, size: 18),
          ),
        ],
      ),
    );
  }

  Widget _buildItemRow(BuildContext context, FileItem item, {bool isSearchResult = false}) {
    final scheme = Theme.of(context).colorScheme;
    final selected = c.selected.contains(item.path);
    final subtitleParts = <String>[
      if (isSearchResult) p.dirname(item.path) else if (item.isDirectory) 'Folder' else formatBytes(item.size),
      if (!isSearchResult) formatTimestamp(item.modified),
      if (item.isSymlink) 'symlink',
    ];
    return Material(
      color: selected ? scheme.primaryContainer.withValues(alpha: 0.45) : Colors.transparent,
      child: InkWell(
        onTap: () => _openItem(item),
        onLongPress: () => c.toggleSelect(item.path),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
          child: Row(
            children: [
              Checkbox(
                value: selected,
                visualDensity: VisualDensity.compact,
                onChanged: (_) => c.toggleSelect(item.path),
              ),
              FileIconTile(name: item.name, isDirectory: item.isDirectory, isSymlink: item.isSymlink, size: 32),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    Text(item.name, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    const SizedBox(height: 1),
                    Text(
                      subtitleParts.join(' · '),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
              _itemMenu(item),
            ],
          ),
        ),
      ),
    );
  }

  Widget _itemMenu(FileItem item) {
    final lower = item.name.toLowerCase();
    final isAndroid = Platform.isAndroid;
    return PopupMenuButton<String>(
      tooltip: 'Actions',
      padding: EdgeInsets.zero,
      icon: const Icon(Icons.more_horiz_rounded, size: 19),
      onSelected: (v) async {
        switch (v) {
          case 'open':
            await _openItem(item);
          case 'hex':
            await _openHex(item);
          case 'copy':
            if (!c.selected.contains(item.path)) c.toggleSelect(item.path);
            widget.onCopyToOther();
          case 'move':
            if (!c.selected.contains(item.path)) c.toggleSelect(item.path);
            widget.onMoveToOther();
          case 'rename':
            await _rename(item);
          case 'delete':
            await _delete([item.path]);
          case 'properties':
            await _properties(item);
          case 'permissions':
            await _permissions([item.path]);
          case 'share':
            await _share(item);
          case 'install':
            await _installApk(item);
          case 'system':
            await _openWithSystem(item);
        }
      },
      itemBuilder: (ctx) => [
        const PopupMenuItem(value: 'open', child: ListTile(leading: Icon(Icons.open_in_new_rounded), title: Text('Open'), dense: true, contentPadding: EdgeInsets.zero)),
        if (!item.isDirectory) ...[
          const PopupMenuItem(value: 'hex', child: ListTile(leading: Icon(Icons.memory_rounded), title: Text('Open in hex editor'), dense: true, contentPadding: EdgeInsets.zero)),
          const PopupMenuItem(value: 'system', child: ListTile(leading: Icon(Icons.launch_rounded), title: Text('Open with system app'), dense: true, contentPadding: EdgeInsets.zero)),
        ],
        const PopupMenuDivider(),
        PopupMenuItem(value: 'copy', child: ListTile(leading: const Icon(Icons.copy_rounded), title: Text('Copy to panel ${widget.otherController.label}'), dense: true, contentPadding: EdgeInsets.zero)),
        PopupMenuItem(value: 'move', child: ListTile(leading: const Icon(Icons.drive_file_move_outline), title: Text('Move to panel ${widget.otherController.label}'), dense: true, contentPadding: EdgeInsets.zero)),
        const PopupMenuDivider(),
        const PopupMenuItem(value: 'rename', child: ListTile(leading: Icon(Icons.drive_file_rename_outline), title: Text('Rename'), dense: true, contentPadding: EdgeInsets.zero)),
        if (!Platform.isWindows)
          const PopupMenuItem(value: 'permissions', child: ListTile(leading: Icon(Icons.lock_outline_rounded), title: Text('Permissions'), dense: true, contentPadding: EdgeInsets.zero)),
        if (isAndroid && !item.isDirectory)
          const PopupMenuItem(value: 'share', child: ListTile(leading: Icon(Icons.share_outlined), title: Text('Share'), dense: true, contentPadding: EdgeInsets.zero)),
        if (isAndroid && lower.endsWith('.apk'))
          const PopupMenuItem(value: 'install', child: ListTile(leading: Icon(Icons.install_mobile_rounded), title: Text('Install APK'), dense: true, contentPadding: EdgeInsets.zero)),
        const PopupMenuDivider(),
        const PopupMenuItem(value: 'properties', child: ListTile(leading: Icon(Icons.info_outline_rounded), title: Text('Properties'), dense: true, contentPadding: EdgeInsets.zero)),
        PopupMenuItem(
          value: 'delete',
          child: ListTile(
            leading: Icon(Icons.delete_outline_rounded, color: Theme.of(ctx).colorScheme.error),
            title: Text('Delete', style: TextStyle(color: Theme.of(ctx).colorScheme.error)),
            dense: true,
            contentPadding: EdgeInsets.zero,
          ),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final showSearch = c.showingSearch;
    final list = showSearch ? c.searchResults : c.items;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildHeader(context),
        if (!widget.state.storageAccessGranted)
          Padding(
            padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
            child: BannerNote(
              color: KsColors.amber,
              icon: Icons.sd_storage_rounded,
              message: 'Android storage access is limited. Grant "All files access" to manage shared storage.',
              action: FilledButton.tonal(
                onPressed: () => widget.state.requestStorageAccess(),
                child: const Text('Grant'),
              ),
            ),
          ),
        _buildSelectionBar(context),
        if (showSearch)
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            color: scheme.surfaceContainer.withValues(alpha: 0.6),
            child: Row(
              children: [
                Icon(c.searchRunning ? Icons.hourglass_top_rounded : Icons.search_rounded, size: 15, color: scheme.onSurfaceVariant),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    c.searchRunning ? 'Searching…' : '${c.searchResults.length} result(s) for "${c.searchQuery}" in ${p.basename(c.path)}',
                    style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
                  ),
                ),
                TextButton(onPressed: c.exitSearch, child: const Text('Exit search')),
              ],
            ),
          ),
        Expanded(
          child: c.loading
              ? const Center(child: CircularProgressIndicator())
              : c.error != null && list.isEmpty
                  ? EmptyState(
                      icon: Icons.folder_off_rounded,
                      title: 'Cannot open this folder',
                      message: c.error,
                      action: Wrap(
                        spacing: 8,
                        children: [
                          OutlinedButton.icon(onPressed: c.load, icon: const Icon(Icons.refresh_rounded, size: 17), label: const Text('Retry')),
                          if (Platform.isAndroid)
                            FilledButton.icon(
                              onPressed: () => widget.state.requestStorageAccess(),
                              icon: const Icon(Icons.lock_open_rounded, size: 17),
                              label: const Text('Grant access'),
                            ),
                        ],
                      ),
                    )
                  : list.isEmpty && showSearch && !c.searchRunning
                      ? const EmptyState(
                          icon: Icons.search_off_rounded,
                          title: 'No matching files',
                          message: 'Try a different name, or use * and ? wildcards.',
                        )
                      : list.isEmpty
                          ? EmptyState(
                              icon: Icons.folder_open_rounded,
                              title: 'Empty folder',
                              message: 'Create a folder, paste files here, or open another location from the toolbar.',
                              action: OutlinedButton.icon(onPressed: _newFolder, icon: const Icon(Icons.create_new_folder_outlined, size: 17), label: const Text('New folder')),
                            )
                          : Scrollbar(
                              child: ListView.builder(
                                padding: const EdgeInsets.symmetric(vertical: 4),
                                itemExtent: 52,
                                itemCount: list.length,
                                itemBuilder: (ctx, i) => _buildItemRow(ctx, list[i], isSearchResult: showSearch),
                              ),
                            ),
        ),
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(top: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Row(
            children: [
              Icon(Icons.folder_outlined, size: 13, color: scheme.onSurfaceVariant),
              const SizedBox(width: 5),
              Expanded(
                child: Text(
                  '${list.length} item(s)${c.selected.isNotEmpty ? ' · ${c.selected.length} selected' : ''} · Other panel: ${widget.otherController.label} → ${widget.otherController.path}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _Breadcrumbs extends StatelessWidget {
  const _Breadcrumbs({required this.path, required this.onTap});
  final String path;
  final ValueChanged<String> onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final normalized = p.normalize(path);
    final sep = Platform.isWindows ? '\\' : '/';
    final isAbs = normalized.startsWith(sep);
    final parts = normalized.split(RegExp(r'[/\\]')).where((s) => s.isNotEmpty).toList();
    final crumbs = <(String label, String target)>[];
    if (Platform.isWindows) {
      if (parts.isNotEmpty) crumbs.add((parts.first, parts.first));
      var acc = parts.isEmpty ? '' : parts.first;
      for (var i = 1; i < parts.length; i++) {
        acc = '$acc\\${parts[i]}';
        crumbs.add((parts[i], acc));
      }
    } else {
      if (isAbs) crumbs.add(('/', '/'));
      var acc = '';
      for (final part in parts) {
        acc = '$acc/$part';
        crumbs.add((part, acc));
      }
    }
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      reverse: true,
      child: Row(
        children: [
          for (var i = 0; i < crumbs.length; i++) ...[
            if (i > 0)
              Icon(Icons.chevron_right_rounded, size: 16, color: scheme.onSurfaceVariant.withValues(alpha: 0.6)),
            InkWell(
              borderRadius: BorderRadius.circular(6),
              onTap: () => onTap(crumbs[i].$2),
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
                child: Text(
                  i == crumbs.length - 1 ? path : crumbs[i].$1,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontFamily: i == crumbs.length - 1 ? 'monospace' : null,
                    fontWeight: i == crumbs.length - 1 ? FontWeight.w700 : FontWeight.w500,
                    color: i == crumbs.length - 1 ? scheme.onSurface : scheme.primary,
                  ),
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

class ClipboardBridge {
  static Future<void> copy(String text) async {
    await Clipboard.setData(ClipboardData(text: text));
  }
}
