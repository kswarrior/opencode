import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/containers/container_service.dart';
import '../../core/files/file_service.dart';
import '../../core/zip/zip_archive.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ContainersScreen extends StatefulWidget {
  const ContainersScreen({super.key, required this.state});
  final AppState state;

  @override
  State<ContainersScreen> createState() => _ContainersScreenState();
}

class _ContainersScreenState extends State<ContainersScreen> {
  Uint8List? _bytes;
  String _fileName = '';
  String? _sourcePath;
  ContainerInfo? _info;
  String? _error;
  int _view = 0; // 0 overview, 1 apks, 2 files, 3 convert
  ContainerFormat _target = ContainerFormat.xapk;
  String _query = '';
  final TextEditingController _search = TextEditingController();
  final TextEditingController _pkg = TextEditingController();
  final TextEditingController _verName = TextEditingController();
  final TextEditingController _verCode = TextEditingController();
  final TextEditingController _appName = TextEditingController();
  bool _busy = false;
  String _busyLabel = '';
  String? _busyProgress;

  @override
  void initState() {
    super.initState();
    widget.state.containerRequest.addListener(_onRequest);
    WidgetsBinding.instance.addPostFrameCallback((_) => _onRequest());
  }

  @override
  void dispose() {
    widget.state.containerRequest.removeListener(_onRequest);
    _search.dispose();
    _pkg.dispose();
    _verName.dispose();
    _verCode.dispose();
    _appName.dispose();
    super.dispose();
  }

  void _onRequest() {
    final payload = widget.state.containerRequest.value;
    if (payload == null) return;
    widget.state.containerRequest.value = null;
    _openBytes(payload.bytes, payload.name, payload.path);
  }

  Future<void> _openBytes(Uint8List bytes, String name, String? path) async {
    setState(() {
      _error = null;
      _busyProgress = null;
    });
    try {
      final info = ContainerService.inspect(bytes, fileName: name);
      if (!mounted) return;
      _pkg.text = info.packageName ?? '';
      _verName.text = info.versionName ?? '';
      _verCode.text = info.versionCode ?? '';
      _appName.text = info.appName ?? '';
      setState(() {
        _bytes = bytes;
        _fileName = name;
        _sourcePath = path;
        _info = info;
        _view = 0;
        _query = '';
        _search.clear();
        _target = info.format == ContainerFormat.apk ? ContainerFormat.xapk : ContainerFormat.xapk;
      });
      if (path != null) widget.state.recordRecent(path);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _bytes = null;
        _info = null;
        _error = '$e';
      });
      await showMessageDialog(context, title: 'Cannot open container', message: '$e', error: true);
    }
  }

  Future<void> _pickAndOpen() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Open Android container', allowedExtensions: apkLikeExtensions);
      if (picked == null || !mounted) return;
      await _openBytes(picked.bytes, picked.name, picked.path);
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'File picker failed', message: '$e', error: true);
    }
  }

  Future<void> _runBusy(String label, Future<void> Function() task) async {
    if (_busy) {
      showKsSnack(context, 'Another operation is running: $_busyLabel');
      return;
    }
    setState(() {
      _busy = true;
      _busyLabel = label;
      _busyProgress = null;
    });
    try {
      await task();
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Container operation failed', message: '$e', error: true);
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _busyLabel = '';
          _busyProgress = null;
        });
      }
    }
  }

  String get _baseName {
    final n = p.basenameWithoutExtension(_fileName);
    return n.isEmpty ? 'container' : n;
  }

  Future<void> _openApk(ContainedApk apk) async {
    final bytes = _bytes;
    final info = _info;
    if (bytes == null || info == null) return;
    try {
      Uint8List apkBytes;
      if (info.format == ContainerFormat.apk) {
        apkBytes = bytes;
      } else {
        final archive = ZipArchive.read(bytes);
        final entry = archive.find(apk.path);
        if (entry == null) throw ContainerException('APK entry not found inside container: ${apk.path}');
        apkBytes = archive.readEntry(entry, verifyCrc: true);
      }
      if (!mounted) return;
      widget.state.requestApk(apkBytes, p.basename(apk.path));
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Cannot open embedded APK', message: '$e', error: true);
    }
  }

  Future<void> _extractAll({required bool onlyApks}) async {
    final bytes = _bytes;
    final info = _info;
    if (bytes == null || info == null || _busy) return;
    if (onlyApks && info.format == ContainerFormat.aab) {
      await showMessageDialog(
        context,
        title: 'AAB does not contain APKs',
        message: 'An Android App Bundle stores modules, not installable APKs. Extract the AAB modules/files instead, or build split APKs with Android bundletool outside KS Files.',
      );
      return;
    }
    final start = widget.state.workspaceDir.path;
    if (!mounted) return;
    final parent = await pickDirectoryInteractive(context, initialPath: start, title: onlyApks ? 'Extract embedded APKs to…' : 'Extract container files to…');
    if (parent == null || !mounted) return;
    final folderName = onlyApks ? '$_baseName-apks' : _baseName;
    final dest = Directory(FileService.uniquePath(p.join(parent, folderName)));
    await _runBusy(onlyApks ? 'Extracting APKs…' : 'Extracting container files…', () async {
      final written = onlyApks
          ? await ContainerService.extractApks(bytes, dest, fileName: _fileName)
          : await ContainerService.extractAll(bytes, dest);
      if (!mounted) return;
      showKsSnack(
        context,
        onlyApks ? 'Extracted ${written.length} APK(s) to ${dest.path}' : 'Extracted ${written.length} file(s) to ${dest.path}',
        action: SnackBarAction(label: 'Open folder', onPressed: () => widget.state.openInFiles(dest.path)),
      );
    });
  }

  Map<String, String> _currentOverrides() {
    final out = <String, String>{};
    final pkg = _pkg.text.trim();
    final ver = _verName.text.trim();
    final code = _verCode.text.trim();
    final name = _appName.text.trim();
    if (pkg.isNotEmpty) out['packageName'] = pkg;
    if (ver.isNotEmpty) out['versionName'] = ver;
    if (code.isNotEmpty) out['versionCode'] = code;
    if (name.isNotEmpty) out['appName'] = name;
    return out;
  }

  Future<void> _convert() async {
    final bytes = _bytes;
    final info = _info;
    if (bytes == null || info == null || _busy) return;
    if (info.format == ContainerFormat.aab) {
      await showMessageDialog(
        context,
        title: 'AAB conversion is not supported',
        message: 'Android App Bundles must be compiled into split APKs by Google bundletool (protobuf resources, manifest and signing). KS Files inspects and extracts AAB contents, but does not fabricate AABs or convert them to APKs.',
      );
      return;
    }
    if (_target == ContainerFormat.aab) return;
    if (_target == ContainerFormat.apk && info.apkCount != 1) {
      final ok = info.apkCount == 0;
      if (!ok) {
        await showMessageDialog(
          context,
          title: 'Multiple split APKs cannot be merged',
          message: 'This container has ${info.apkCount} APKs. Merging splits into a single installable APK requires merging manifests and resource tables; KS Files does not perform lossy split merging. Extract the APKs or repackage as XAPK, APKS or APKM instead.',
        );
        return;
      }
    }
    final ext = _target.extension;
    final same = info.format == _target;
    final outName = same ? '$_baseName-repacked.$ext' : '$_baseName.$ext';
    await _runBusy('Converting to ${_target.label}…', () async {
      final result = ContainerService.convert(
        bytes,
        target: _target,
        fileName: _fileName,
        overrides: _target == ContainerFormat.xapk || _target == ContainerFormat.apkm || _target == ContainerFormat.apks ? _currentOverrides() : null,
      );
      if (!mounted) return;
      final workspacePath = await deliverOutput(context, widget.state, result, outName, subdir: 'containers');
      if (!mounted) return;
      showKsSnack(context, 'Converted to ${_target.label} · ${formatBytes(result.length)} · saved in workspace (${p.basename(workspacePath)})');
    });
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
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
                label: const Text('Open container'),
              ),
              const SizedBox(width: 6),
              if (_info != null) ...[
                const SizedBox(width: 4),
                if (_sourcePath != null)
                  Expanded(
                    child: Text(
                      _sourcePath!,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant),
                    ),
                  )
                else
                  const Spacer(),
                if (_info!.format == ContainerFormat.apk)
                  OutlinedButton.icon(
                    onPressed: () => _openApk(_info!.apks.first),
                    icon: const Icon(Icons.android_rounded, size: 16),
                    label: const Text('APK Studio'),
                  ),
              ] else
                const Spacer(),
            ],
          ),
        ),
        if (_busy)
          Material(
            color: scheme.primaryContainer,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
              child: Row(
                children: [
                  const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                  const SizedBox(width: 12),
                  Expanded(child: Text(_busyProgress == null ? _busyLabel : '$_busyLabel · $_busyProgress', maxLines: 1, overflow: TextOverflow.ellipsis, style: Theme.of(context).textTheme.bodySmall)),
                ],
              ),
            ),
          ),
        Expanded(
          child: _info == null ? _buildEmpty(context) : _buildLoaded(context, _info!),
        ),
      ],
    );
  }

  Widget _buildEmpty(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SingleChildScrollView(
      padding: const EdgeInsets.all(24),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 820),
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
                        Text('Android containers', style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w800)),
                        const SizedBox(height: 4),
                        Text(
                          'Inspect APK, APKS, XAPK, APKM and AAB packages, open embedded APKs in APK Studio, extract their files and repackage split bundles losslessly.',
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
                  FilledButton.icon(onPressed: _pickAndOpen, icon: const Icon(Icons.folder_open_rounded, size: 18), label: const Text('Open container')),
                  OutlinedButton.icon(onPressed: () => widget.state.openInFiles(widget.state.workspaceDir.path), icon: const Icon(Icons.folder_outlined, size: 18), label: const Text('Browse Files')),
                ],
              ),
              const SizedBox(height: 22),
              LayoutBuilder(
                builder: (context, constraints) {
                  final wide = constraints.maxWidth >= 640;
                  final items = [
                    _feature(context, Icons.inventory_2_outlined, 'APKS · XAPK · APKM', 'Read metadata, list embedded APKs and splits, extract everything, and repackage between split-bundle formats.'),
                    _feature(context, Icons.android_rounded, 'Embedded APK studio', 'Tap any APK inside a container to open it directly in APK Studio for inspection, editing, rebuilding and signing.'),
                    _feature(context, Icons.extension_outlined, 'AAB inspection', 'List app bundle modules and files and extract them. AAB compilation to APKs is honestly declined because it requires bundletool.'),
                    _feature(context, Icons.merge_type_rounded, 'Lossless conversion', 'Wrap single APKs and repackage split containers as ZIP, XAPK, APKM or APKS with generated metadata. Multi-split merging into one APK is intentionally refused.'),
                  ];
                  if (!wide) {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [for (final c in items) Padding(padding: const EdgeInsets.only(bottom: 10), child: c)],
                    );
                  }
                  return Column(
                    children: [
                      Row(crossAxisAlignment: CrossAxisAlignment.start, children: [Expanded(child: items[0]), const SizedBox(width: 10), Expanded(child: items[1])]),
                      const SizedBox(height: 10),
                      Row(crossAxisAlignment: CrossAxisAlignment.start, children: [Expanded(child: items[2]), const SizedBox(width: 10), Expanded(child: items[3])]),
                    ],
                  );
                },
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _feature(BuildContext context, IconData icon, String title, String body) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      padding: const EdgeInsets.all(14),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 34,
            height: 34,
            decoration: BoxDecoration(color: scheme.primaryContainer, borderRadius: BorderRadius.circular(10)),
            child: Icon(icon, size: 19, color: scheme.onPrimaryContainer),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                const SizedBox(height: 3),
                Text(body, style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.4)),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildLoaded(BuildContext context, ContainerInfo info) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 8),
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
                    width: 40,
                    height: 40,
                    decoration: BoxDecoration(color: scheme.primaryContainer.withValues(alpha: 0.85), borderRadius: BorderRadius.circular(12)),
                    child: Icon(_formatIcon(info.format), size: 23, color: scheme.onPrimaryContainer),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(info.displayName, maxLines: 1, overflow: TextOverflow.ellipsis, style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800)),
                        const SizedBox(height: 2),
                        Text(
                          '${info.packageName ?? 'Package unknown'}${info.versionName == null ? '' : '  ·  v${info.versionName}${info.versionCode == null ? '' : ' (${info.versionCode})'}'}',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurfaceVariant),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  Pill(info.format.label, color: scheme.primary),
                  const SizedBox(width: 6),
                  Pill(formatBytes(info.archiveSize)),
                ],
              ),
              const SizedBox(height: 8),
              SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: Row(
                  children: [
                    for (var i = 0; i < 4; i++) ...[
                      _TabChip(
                        label: switch (i) {
                          0 => 'Overview',
                          1 => 'APKs (${info.apkCount})',
                          2 => 'Files (${info.entries.length})',
                          _ => 'Convert',
                        },
                        icon: switch (i) {
                          0 => Icons.dashboard_outlined,
                          1 => Icons.android_rounded,
                          2 => Icons.folder_zip_outlined,
                          _ => Icons.swap_horiz_rounded,
                        },
                        selected: _view == i,
                        onTap: () => setState(() => _view = i),
                      ),
                      if (i < 3) const SizedBox(width: 4),
                    ],
                  ],
                ),
              ),
            ],
          ),
        ),
        if (info.warnings.isNotEmpty && _view != 3)
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 10, 14, 0),
            child: BannerNote(message: info.warnings.join('\n'), icon: Icons.warning_amber_rounded, color: const Color(0xFFC27C0E)),
          ),
        Expanded(
          child: switch (_view) {
            0 => _buildOverview(context, info),
            1 => _buildApkList(context, info),
            2 => _buildFileList(context, info),
            _ => _buildConvert(context, info),
          },
        ),
      ],
    );
  }

  IconData _formatIcon(ContainerFormat format) => switch (format) {
        ContainerFormat.apk => Icons.android_rounded,
        ContainerFormat.apks => Icons.inventory_2_outlined,
        ContainerFormat.xapk => Icons.extension_outlined,
        ContainerFormat.apkm => Icons.widgets_outlined,
        ContainerFormat.aab => Icons.auto_awesome_mosaic_outlined,
        ContainerFormat.zip => Icons.folder_zip_outlined,
        ContainerFormat.unknown => Icons.help_outline_rounded,
      };

  Widget _buildOverview(BuildContext context, ContainerInfo info) {
    final scheme = Theme.of(context).colorScheme;
    final left = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'Package identity',
          subtitle: 'Decoded from container metadata and embedded APK manifests',
          icon: Icons.info_outline_rounded,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              InfoRow('Application', info.displayName, copyable: true),
              InfoRow('Package', info.packageName ?? '—', mono: true, copyable: info.packageName != null),
              InfoRow('Version', '${info.versionName ?? '—'}${info.versionCode == null ? '' : '  (code ${info.versionCode})'}'),
              InfoRow('Min SDK', info.minSdk ?? '—'),
              InfoRow('Target SDK', info.targetSdk ?? '—'),
              InfoRow('Container', '${info.format.label} · ${formatBytes(info.archiveSize)}'),
              InfoRow('Source file', _fileName, mono: true),
            ],
          ),
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            FilledButton.icon(
              onPressed: _busy ? null : () => _extractAll(onlyApks: false),
              icon: const Icon(Icons.unarchive_outlined, size: 17),
              label: const Text('Extract all files'),
            ),
            OutlinedButton.icon(
              onPressed: _busy || info.format == ContainerFormat.aab ? null : () => _extractAll(onlyApks: true),
              icon: const Icon(Icons.android_rounded, size: 17),
              label: const Text('Extract APKs'),
            ),
            OutlinedButton.icon(
              onPressed: () => setState(() => _view = 3),
              icon: const Icon(Icons.swap_horiz_rounded, size: 17),
              label: const Text('Convert / repackage'),
            ),
          ],
        ),
      ],
    );

    final right = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'Contents',
          icon: Icons.account_tree_outlined,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Row(
                  children: [
                    const Icon(Icons.android_rounded, size: 16),
                    const SizedBox(width: 8),
                    const Expanded(child: Text('Embedded APKs', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
                    Pill('${info.apkCount}', color: scheme.primary),
                  ],
                ),
              ),
              if (info.modules.isNotEmpty) ...[
                const SizedBox(height: 6),
                Text('Modules', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: scheme.onSurfaceVariant)),
                const SizedBox(height: 4),
                for (final m in info.modules)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 3),
                    child: Row(
                      children: [
                        const Icon(Icons.extension_outlined, size: 16),
                        const SizedBox(width: 8),
                        Expanded(child: Text(m.name, style: KsTheme.mono.copyWith(fontSize: 12.5))),
                        Text('${m.fileCount} files · ${formatBytes(m.totalSize)}', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                      ],
                    ),
                  ),
              ],
              if (info.format == ContainerFormat.aab) ...[
                const SizedBox(height: 10),
                BannerNote(
                  message: 'AAB is an upload/compile format with protobuf manifests and resource tables. KS Files lists and extracts modules; compiling AAB → APKs requires Android bundletool and is not performed here.',
                  icon: Icons.info_outline_rounded,
                  color: const Color(0xFFC27C0E),
                ),
              ],
              if (info.apkCount > 1) ...[
                const SizedBox(height: 10),
                BannerNote(
                  message: 'This bundle contains ${info.apkCount} APKs (base + splits). Use the APKs tab to open each one in APK Studio, or extract them for installation with a split-aware installer. Merging splits into one APK is refused as lossy.',
                  icon: Icons.layers_outlined,
                ),
              ],
            ],
          ),
        ),
        const SizedBox(height: 12),
        SectionCard(
          title: 'Warnings & notes',
          icon: Icons.flag_outlined,
          child: info.warnings.isEmpty
              ? Text('No issues detected while parsing this container.', style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant))
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (final w in info.warnings)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 6),
                        child: Text('• $w', style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant, height: 1.35)),
                      ),
                  ],
                ),
        ),
      ],
    );

    return LayoutBuilder(
      builder: (context, constraints) {
        final wide = constraints.maxWidth >= 940;
        final content = wide
            ? Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(flex: 5, child: left),
                  const SizedBox(width: 12),
                  Expanded(flex: 6, child: right),
                ],
              )
            : Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [left, const SizedBox(height: 12), right]);
        return SingleChildScrollView(padding: const EdgeInsets.all(16), child: content);
      },
    );
  }

  Widget _buildApkList(BuildContext context, ContainerInfo info) {
    final scheme = Theme.of(context).colorScheme;
    if (info.apks.isEmpty) {
      return EmptyState(
        icon: Icons.android_rounded,
        title: 'No APKs in this container',
        message: info.format == ContainerFormat.aab
            ? 'AAB modules are compiled by bundletool, not shipped as APKs. Switch to the Files tab to inspect module contents.'
            : 'No *.apk entries were found in $_fileName.',
        action: OutlinedButton.icon(
          onPressed: () => setState(() => _view = 2),
          icon: const Icon(Icons.folder_zip_outlined, size: 17),
          label: const Text('Browse files'),
        ),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 4),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  '${info.apks.length} APK(s). Tap one to open it in APK Studio. Splits are sorted with the base APK first.',
                  style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
                ),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: _busy || info.format == ContainerFormat.aab ? null : () => _extractAll(onlyApks: true),
                icon: const Icon(Icons.unarchive_outlined, size: 16),
                label: const Text('Extract APKs'),
              ),
            ],
          ),
        ),
        Expanded(
          child: ListView.builder(
            padding: const EdgeInsets.fromLTRB(10, 4, 10, 14),
            itemCount: info.apks.length,
            itemExtent: 68,
            itemBuilder: (ctx, i) {
              final a = info.apks[i];
              final apkInfo = a.info;
              return Padding(
                padding: const EdgeInsets.symmetric(vertical: 2),
                child: Material(
                  color: scheme.surfaceContainerLowest,
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10), side: BorderSide(color: scheme.outlineVariant)),
                  child: InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: a.info == null ? null : () => _openApk(a),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 10),
                      child: Row(
                        children: [
                          const FileIconTile(name: 'base.apk', size: 34),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              mainAxisAlignment: MainAxisAlignment.center,
                              children: [
                                Row(
                                  children: [
                                    Flexible(
                                      child: Text(
                                        a.label,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
                                      ),
                                    ),
                                    const SizedBox(width: 6),
                                    Pill(a.isSplit ? 'split · ${a.splitName}' : 'base', color: a.isSplit ? const Color(0xFF4C6FBF) : const Color(0xFF2F8F5B)),
                                    if (apkInfo != null && apkInfo.debuggable) const Padding(padding: EdgeInsets.only(left: 4), child: Pill('debuggable', color: Color(0xFFC27C0E))),
                                  ],
                                ),
                                const SizedBox(height: 2),
                                Text(
                                  '${a.path} · ${formatBytes(a.size)}${apkInfo != null && apkInfo.abis.isNotEmpty ? ' · ${apkInfo.abis.join(', ')}' : ''}',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant),
                                ),
                                if (a.error != null)
                                  Text('⚠ ${a.error}', maxLines: 1, overflow: TextOverflow.ellipsis, style: TextStyle(fontSize: 11, color: scheme.error)),
                              ],
                            ),
                          ),
                          if (a.info != null)
                            FilledButton.tonalIcon(
                              onPressed: () => _openApk(a),
                              icon: const Icon(Icons.open_in_new_rounded, size: 16),
                              label: const Text('APK Studio'),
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

  Widget _buildFileList(BuildContext context, ContainerInfo info) {
    final scheme = Theme.of(context).colorScheme;
    final q = _query.trim().toLowerCase();
    final entries = info.entries.where((e) => q.isEmpty || e.path.toLowerCase().contains(q)).toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
          child: Row(
            children: [
              Expanded(
                child: TextField(
                  controller: _search,
                  onChanged: (v) => setState(() => _query = v),
                  decoration: InputDecoration(
                    hintText: 'Filter container entries…',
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
                onPressed: _busy ? null : () => _extractAll(onlyApks: false),
                icon: const Icon(Icons.unarchive_outlined, size: 16),
                label: const Text('Extract all'),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14),
          child: Text('${entries.length} of ${info.entries.length} entries', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
        ),
        Expanded(
          child: entries.isEmpty
              ? const EmptyState(compact: true, icon: Icons.search_off_rounded, title: 'No matching entries')
              : ListView.builder(
                  padding: const EdgeInsets.fromLTRB(10, 6, 10, 14),
                  itemExtent: 46,
                  itemCount: entries.length,
                  itemBuilder: (ctx, i) {
                    final e = entries[i];
                    return Padding(
                      padding: const EdgeInsets.symmetric(vertical: 1.5),
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10),
                        decoration: BoxDecoration(
                          color: scheme.surfaceContainerLowest,
                          borderRadius: BorderRadius.circular(9),
                          border: Border.all(color: scheme.outlineVariant),
                        ),
                        child: Row(
                          children: [
                            FileIconTile(name: e.path, isDirectory: false, size: 26),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                e.path,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: e.isApk ? FontWeight.w700 : FontWeight.w500, color: scheme.onSurface),
                              ),
                            ),
                            const SizedBox(width: 8),
                            Text(formatBytes(e.size), style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                          ],
                        ),
                      ),
                    );
                  },
                ),
        ),
      ],
    );
  }

  Widget _buildConvert(BuildContext context, ContainerInfo info) {
    final scheme = Theme.of(context).colorScheme;
    final isAab = info.format == ContainerFormat.aab;
    final targets = const [ContainerFormat.zip, ContainerFormat.xapk, ContainerFormat.apkm, ContainerFormat.apks, ContainerFormat.apk];
    final apkDisabled = info.apkCount != 1;
    if (_target == ContainerFormat.apk && apkDisabled) {
      // Keep the selected state valid without calling setState during build.
      _target = ContainerFormat.xapk;
    }
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (isAab) ...[
            BannerNote(
              message: 'AAB input: Android App Bundles are compiled into split APKs by bundletool. KS Files cannot convert AAB to APK/APKS/XAPK/APKM and will not fabricate an AAB from other containers. Use the APKs/Files tabs to extract modules and files.',
              icon: Icons.info_outline_rounded,
              color: const Color(0xFFC27C0E),
            ),
            const SizedBox(height: 12),
          ],
          LayoutBuilder(
            builder: (context, constraints) {
              final wide = constraints.maxWidth >= 900;
              final targetCard = SectionCard(
                title: 'Target format',
                subtitle: 'Input: ${info.format.label} · ${_fileName}',
                icon: Icons.swap_horiz_rounded,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: [
                        for (final t in targets)
                          ChoiceChip(
                            label: Text(t.label),
                            selected: _target == t,
                            onSelected: isAab || (t == ContainerFormat.apk && apkDisabled)
                                ? null
                                : (sel) {
                                    if (sel) setState(() => _target = t);
                                  },
                          ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: scheme.surfaceContainerLow,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(color: scheme.outlineVariant),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          InfoRow('Output name', '$_baseName.${_target.extension}', mono: true),
                          InfoRow(
                            'Result',
                            switch (_target) {
                              ContainerFormat.zip => 'ZIP containing the unchanged APK(s) and preserved extras (OBBs).',
                              ContainerFormat.xapk => 'XAPK v2 bundle with generated manifest.json and unchanged APKs.',
                              ContainerFormat.apkm => 'APKM bundle with info.json and unchanged APKs.',
                              ContainerFormat.apks => 'APKS bundle with BundleTool toc.pb and split APKs under splits/.',
                              ContainerFormat.apk => 'Base APK extracted unchanged (single-APK input or bundles with one APK only).',
                              _ => '—',
                            },
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 10),
                    BannerNote(
                      message: 'Repackaging is lossless: embedded APK bytes are never modified. Split APKs are stored without recompression so they stay aligned and installable. A copy is always kept in the KS Workspace before offering a Save As dialog.',
                    ),
                    const SizedBox(height: 12),
                    Align(
                      alignment: Alignment.centerLeft,
                      child: FilledButton.icon(
                        onPressed: _busy || isAab ? null : _convert,
                        icon: const Icon(Icons.play_arrow_rounded, size: 18),
                        label: Text(_busy ? _busyLabel : 'Convert to ${_target.label}'),
                      ),
                    ),
                  ],
                ),
              );
              final metaCard = SectionCard(
                title: 'Metadata overrides',
                subtitle: 'Used when generating XAPK manifest.json / APKM info.json / APKS toc.pb',
                icon: Icons.tune_rounded,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    TextField(
                      controller: _appName,
                      decoration: const InputDecoration(labelText: 'Application name'),
                    ),
                    const SizedBox(height: 8),
                    TextField(
                      controller: _pkg,
                      style: KsTheme.mono,
                      decoration: const InputDecoration(labelText: 'Package name'),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: _verName,
                            style: KsTheme.mono,
                            decoration: const InputDecoration(labelText: 'Version name'),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: TextField(
                            controller: _verCode,
                            style: KsTheme.mono,
                            keyboardType: TextInputType.number,
                            decoration: const InputDecoration(labelText: 'Version code'),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    Text(
                      'Leave fields empty to fall back to metadata decoded from the base APK. Overrides affect only the generated container metadata, not the APK contents.',
                      style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.35),
                    ),
                    const SizedBox(height: 10),
                    if (info.apkCount > 1)
                      BannerNote(
                        message: 'This container has ${info.apkCount} APKs. Converting to APK is disabled because merging splits requires manifest/resource merging. Repackage as XAPK, APKM, APKS or ZIP instead.',
                        icon: Icons.layers_outlined,
                        color: const Color(0xFF4C6FBF),
                      ),
                    if (info.format == ContainerFormat.apk)
                      BannerNote(
                        message: 'Single APK input: wrapping as XAPK/APKM/APKS creates an installable split bundle containing the original APK unchanged.',
                        icon: Icons.android_rounded,
                      ),
                  ],
                ),
              );
              if (!wide) {
                return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [targetCard, const SizedBox(height: 12), metaCard]);
              }
              return Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(flex: 5, child: targetCard),
                  const SizedBox(width: 12),
                  Expanded(flex: 4, child: metaCard),
                ],
              );
            },
          ),
        ],
      ),
    );
  }
}

class _TabChip extends StatelessWidget {
  const _TabChip({required this.label, required this.icon, required this.selected, required this.onTap});
  final String label;
  final IconData icon;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Material(
      color: selected ? scheme.primaryContainer : Colors.transparent,
      borderRadius: BorderRadius.circular(9),
      child: InkWell(
        borderRadius: BorderRadius.circular(9),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 8),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, size: 16, color: selected ? scheme.onPrimaryContainer : scheme.onSurfaceVariant),
              const SizedBox(width: 6),
              Text(
                label,
                style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                  color: selected ? scheme.onPrimaryContainer : scheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
