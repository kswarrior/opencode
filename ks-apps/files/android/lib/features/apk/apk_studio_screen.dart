import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/apk/apk_project.dart';
import '../../core/apk/apk_signer.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';
import 'apk_build_tab.dart';
import 'apk_dex_tab.dart';
import 'apk_files_tab.dart';
import 'apk_manifest_tab.dart';
import 'apk_overview_tab.dart';
import 'apk_resources_tab.dart';

class ApkStudioScreen extends StatefulWidget {
  const ApkStudioScreen({super.key, required this.state});
  final AppState state;

  @override
  State<ApkStudioScreen> createState() => _ApkStudioScreenState();
}

class _ApkStudioScreenState extends State<ApkStudioScreen> {
  ApkProject? _project;
  Uint8List? _originalBytes;
  ApkInfo? _info;
  ApkVerifyResult? _originalVerify;
  String? _error;
  int _revision = 0;
  int _tab = 0;
  bool _opening = false;

  static const _tabs = [
    (label: 'Overview', icon: Icons.dashboard_outlined),
    (label: 'Manifest', icon: Icons.data_object_rounded),
    (label: 'Resources', icon: Icons.palette_outlined),
    (label: 'DEX & Smali', icon: Icons.memory_rounded),
    (label: 'Files', icon: Icons.folder_zip_outlined),
    (label: 'Build & Sign', icon: Icons.verified_user_outlined),
  ];

  @override
  void initState() {
    super.initState();
    widget.state.apkRequest.addListener(_onRequest);
    WidgetsBinding.instance.addPostFrameCallback((_) => _onRequest());
  }

  @override
  void dispose() {
    widget.state.apkRequest.removeListener(_onRequest);
    super.dispose();
  }

  void _onRequest() {
    final payload = widget.state.apkRequest.value;
    if (payload == null) return;
    widget.state.apkRequest.value = null;
    _requestOpen(payload.bytes, payload.name, payload.path);
  }

  Future<void> _requestOpen(Uint8List bytes, String name, String? path) async {
    if (_project != null && _project!.isDirty) {
      final ok = await showConfirmDialog(
        context,
        title: 'Discard workspace edits?',
        message: 'The current APK workspace "${_project!.name}" has edits that have not been built. Opening another APK discards them.',
        confirmLabel: 'Discard & open',
        destructive: true,
      );
      if (!ok || !mounted) return;
    }
    await _load(bytes, name, path);
  }

  Future<void> _load(Uint8List bytes, String name, String? path) async {
    setState(() {
      _opening = true;
      _error = null;
    });
    // Let the progress indicator paint before heavy parsing.
    await Future<void>.delayed(const Duration(milliseconds: 16));
    try {
      final project = ApkProject.openBytes(bytes, name: name, sourcePath: path);
      if (project.findEntry('AndroidManifest.xml') == null) {
        throw ApkProjectException('This archive has no AndroidManifest.xml, so it is not an APK. Use the Archive manager to browse ZIP files.');
      }
      ApkVerifyResult verify;
      try {
        verify = verifyApk(bytes);
      } catch (e) {
        verify = ApkVerifyResult()..errors.add('Verification could not run: $e');
      }
      final info = ApkInspector.inspect(bytes);
      if (!mounted) return;
      setState(() {
        _project = project;
        _originalBytes = bytes;
        _info = info;
        _originalVerify = verify;
        _revision++;
        _tab = 0;
        _opening = false;
        _error = null;
      });
      if (path != null) widget.state.recordRecent(path);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _opening = false;
        _error = '$e';
        _project = null;
        _originalBytes = null;
        _info = null;
        _originalVerify = null;
      });
      await showMessageDialog(context, title: 'Could not open APK', message: '$e', error: true);
    }
  }

  Future<void> _pickAndOpen() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Open APK', allowedExtensions: const ['apk']);
      if (picked == null || !mounted) return;
      await _requestOpen(picked.bytes, picked.name, picked.path);
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'File picker failed', message: '$e', error: true);
    }
  }

  Future<void> _revertWorkspace() async {
    final project = _project;
    final original = _originalBytes;
    if (project == null || original == null || !project.isDirty) return;
    final ok = await showConfirmDialog(
      context,
      title: 'Revert workspace edits?',
      message: 'All manifest, resource, DEX and file edits in this workspace are discarded and replaced by the original APK contents.',
      confirmLabel: 'Revert edits',
      destructive: true,
    );
    if (ok && mounted) await _load(original, project.name, project.sourcePath);
  }

  void _recomputeInfo() {
    final project = _project;
    if (project == null) return;
    try {
      if (!project.isDirty && _originalBytes != null) {
        _info = ApkInspector.inspect(_originalBytes!);
      } else {
        _info = ApkInspector.inspect(project.buildUnsignedApk());
      }
    } catch (e) {
      // Keep the last good info; tab-level UI surfaces the actual error.
      _info ??= ApkInfo()..parseError = '$e';
    }
    _revision++;
  }

  void _onProjectChanged() {
    if (!mounted) return;
    setState(_recomputeInfo);
  }

  void _openEntryInHex(String entryName, Uint8List data) {
    final target = _project;
    if (target == null) return;
    widget.state.requestHex(
      data,
      entryName,
      apply: (bytes) {
        if (!identical(target, _project)) return;
        target.setEntry(entryName, bytes);
        if (mounted) setState(_recomputeInfo);
      },
      returnTab: AppTab.apk,
    );
  }

  @override
  Widget build(BuildContext context) {
    if (_opening) {
      return const Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            CircularProgressIndicator(),
            SizedBox(height: 14),
            Text('Reading APK…'),
          ],
        ),
      );
    }
    final project = _project;
    final info = _info;
    if (project == null || info == null) {
      return _buildEmpty(context);
    }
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
                    decoration: BoxDecoration(
                      color: scheme.primaryContainer.withValues(alpha: 0.8),
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: Icon(Icons.android_rounded, size: 23, color: scheme.onPrimaryContainer),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Flexible(
                              child: Text(
                                info.displayLabel,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
                              ),
                            ),
                            if (project.isDirty) ...[
                              const SizedBox(width: 8),
                              const Pill('Modified', color: Color(0xFFC27C0E), icon: Icons.edit_rounded),
                            ],
                          ],
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '${info.packageName.isEmpty ? project.name : info.packageName}  ·  ${info.sdkSummary}',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurfaceVariant),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  if (project.isDirty)
                    IconButton(
                      tooltip: 'Revert workspace edits',
                      onPressed: _revertWorkspace,
                      icon: const Icon(Icons.restore_rounded),
                    ),
                  OutlinedButton.icon(
                    onPressed: _pickAndOpen,
                    icon: const Icon(Icons.folder_open_rounded, size: 17),
                    label: const Text('Open APK'),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: Row(
                  children: [
                    for (var i = 0; i < _tabs.length; i++) ...[
                      _StudioTabButton(
                        label: _tabs[i].label,
                        icon: _tabs[i].icon,
                        selected: _tab == i,
                        onTap: () => setState(() => _tab = i),
                      ),
                      if (i < _tabs.length - 1) const SizedBox(width: 4),
                    ],
                  ],
                ),
              ),
            ],
          ),
        ),
        Expanded(
          child: IndexedStack(
            index: _tab,
            children: [
              ApkOverviewTab(
                key: ValueKey('overview-${identityHashCode(project)}'),
                project: project,
                info: info,
                onOpenBuild: () => setState(() => _tab = 5),
                onOpenManifest: () => setState(() => _tab = 1),
              ),
              ApkManifestTab(
                key: ValueKey('manifest-${identityHashCode(project)}'),
                project: project,
                revision: _revision,
                onChanged: _onProjectChanged,
              ),
              ApkResourcesTab(
                key: ValueKey('resources-${identityHashCode(project)}'),
                project: project,
                revision: _revision,
                onChanged: _onProjectChanged,
              ),
              ApkDexTab(
                key: ValueKey('dex-${identityHashCode(project)}'),
                project: project,
                revision: _revision,
                onChanged: _onProjectChanged,
              ),
              ApkFilesTab(
                key: ValueKey('files-${identityHashCode(project)}'),
                project: project,
                revision: _revision,
                state: widget.state,
                onChanged: _onProjectChanged,
                onOpenHex: _openEntryInHex,
              ),
              ApkBuildTab(
                key: ValueKey('build-${identityHashCode(project)}'),
                project: project,
                info: info,
                originalVerify: _originalVerify ?? ApkVerifyResult(),
                state: widget.state,
                onChanged: _onProjectChanged,
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildEmpty(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final recent = widget.state.recentFiles.where((f) => f.toLowerCase().endsWith('.apk') && File(f).existsSync()).take(6).toList();
    return SingleChildScrollView(
      padding: const EdgeInsets.all(24),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 820),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const SizedBox(height: 12),
              Row(
                children: [
                  const KsMark(size: 56),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('APK Studio', style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w800)),
                        const SizedBox(height: 4),
                        Text(
                          'Inspect, edit, rebuild and sign Android packages entirely offline. Original files are never modified.',
                          style: TextStyle(color: scheme.onSurfaceVariant, height: 1.4),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              if (_error != null) ...[
                const SizedBox(height: 16),
                BannerNote(message: _error!, icon: Icons.error_outline_rounded, color: scheme.error),
              ],
              const SizedBox(height: 18),
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: [
                  FilledButton.icon(
                    onPressed: _pickAndOpen,
                    icon: const Icon(Icons.folder_open_rounded, size: 18),
                    label: const Text('Open APK'),
                  ),
                  OutlinedButton.icon(
                    onPressed: () => widget.state.openInFiles(widget.state.workspaceDir.path),
                    icon: const Icon(Icons.folder_outlined, size: 18),
                    label: const Text('Browse Files'),
                  ),
                ],
              ),
              const SizedBox(height: 22),
              LayoutBuilder(
                builder: (context, constraints) {
                  final two = constraints.maxWidth >= 640;
                  final cards = [
                    _feature(context, Icons.dashboard_outlined, 'Overview & verification', 'Package metadata, SDK levels, components, permissions, native ABIs and v1/v2/v3 signature verification.'),
                    _feature(context, Icons.data_object_rounded, 'Manifest & resources', 'Decode binary AXML to readable XML and re-encode edits. Browse and edit the resources.arsc global string pool.'),
                    _feature(context, Icons.memory_rounded, 'DEX & Smali editing', 'Browse classes, disassemble to Smali, edit method bodies, reassemble and add string literals with full index remapping.'),
                    _feature(context, Icons.verified_user_outlined, 'Rebuild & sign', 'Repack an aligned APK from the workspace and sign with v1, v2 and v3 schemes using keys stored locally.'),
                  ];
                  if (!two) {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [for (final c in cards) Padding(padding: const EdgeInsets.only(bottom: 10), child: c)],
                    );
                  }
                  return Column(
                    children: [
                      Row(crossAxisAlignment: CrossAxisAlignment.start, children: [Expanded(child: cards[0]), const SizedBox(width: 10), Expanded(child: cards[1])]),
                      const SizedBox(height: 10),
                      Row(crossAxisAlignment: CrossAxisAlignment.start, children: [Expanded(child: cards[2]), const SizedBox(width: 10), Expanded(child: cards[3])]),
                    ],
                  );
                },
              ),
              if (recent.isNotEmpty) ...[
                const SizedBox(height: 20),
                Text('Recent APKs', style: Theme.of(context).textTheme.titleSmall),
                const SizedBox(height: 8),
                for (final f in recent)
                  Card(
                    margin: const EdgeInsets.only(bottom: 6),
                    child: ListTile(
                      dense: true,
                      leading: const FileIconTile(name: 'app.apk', size: 34),
                      title: Text(p.basename(f), maxLines: 1, overflow: TextOverflow.ellipsis),
                      subtitle: Text(f, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant)),
                      trailing: const Icon(Icons.chevron_right_rounded),
                      onTap: () async {
                        try {
                          final bytes = await File(f).readAsBytes();
                          if (mounted) await _requestOpen(bytes, p.basename(f), f);
                        } catch (e) {
                          if (context.mounted) showKsSnack(context, '$e', error: true);
                        }
                      },
                    ),
                  ),
              ],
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
}

class _StudioTabButton extends StatelessWidget {
  const _StudioTabButton({required this.label, required this.icon, required this.selected, required this.onTap});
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
