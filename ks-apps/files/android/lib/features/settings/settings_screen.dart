import 'dart:io';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/app_info.dart';
import '../../core/platform/platform_bridge.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({super.key, required this.state});
  final AppState state;

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  bool _statsLoading = true;
  int _workspaceTotal = 0;
  int _keystoreSize = 0;
  Map<String, int> _subdirSizes = const {};
  bool _storageBusy = false;

  @override
  void initState() {
    super.initState();
    widget.state.addListener(_onStateChanged);
    WidgetsBinding.instance.addPostFrameCallback((_) => _refreshStats());
  }

  @override
  void dispose() {
    widget.state.removeListener(_onStateChanged);
    super.dispose();
  }

  void _onStateChanged() {
    if (mounted) setState(() {});
  }

  Future<int> _dirSize(Directory dir) async {
    var total = 0;
    try {
      if (!await dir.exists()) return 0;
      await for (final entity in dir.list(recursive: true, followLinks: false)) {
        if (entity is File) {
          try {
            total += await entity.length();
          } catch (_) {}
        }
      }
    } catch (_) {}
    return total;
  }

  Future<void> _refreshStats() async {
    if (!mounted) return;
    setState(() => _statsLoading = true);
    final workspace = widget.state.workspaceDir;
    final total = await _dirSize(workspace);
    final subs = <String, int>{};
    try {
      if (await workspace.exists()) {
        await for (final entity in workspace.list(followLinks: false)) {
          if (entity is Directory) {
            subs[p.basename(entity.path)] = await _dirSize(entity);
          }
        }
      }
    } catch (_) {}
    final keySize = await _dirSize(widget.state.keystoreDir);
    if (!mounted) return;
    setState(() {
      _workspaceTotal = total;
      _subdirSizes = subs;
      _keystoreSize = keySize;
      _statsLoading = false;
    });
  }

  Future<void> _clearWorkspace() async {
    final ok = await showConfirmDialog(
      context,
      title: 'Clear workspace?',
      message:
          'Deletes every file inside the private KS Workspace, including extracted APKs, edited copies, signed APKs, archives and exports. Originals outside the workspace and your keystore are not touched. This cannot be undone.',
      confirmLabel: 'Clear workspace',
      destructive: true,
    );
    if (!ok || !mounted) return;
    var removed = 0;
    try {
      final dir = widget.state.workspaceDir;
      if (await dir.exists()) {
        await for (final entity in dir.list(followLinks: false)) {
          try {
            await entity.delete(recursive: true);
            removed++;
          } catch (_) {}
        }
      }
      await widget.state.extractedDir.create(recursive: true);
      if (mounted) showKsSnack(context, 'Workspace cleared · $removed item(s) removed');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Could not clear workspace', message: '$e', error: true);
    }
    await _refreshStats();
  }

  Future<void> _requestAccess() async {
    if (_storageBusy) return;
    setState(() => _storageBusy = true);
    try {
      final granted = await widget.state.requestStorageAccess();
      if (!mounted) return;
      if (granted) {
        showKsSnack(context, 'Storage access granted');
      } else {
        showKsSnack(context, 'Storage access not granted yet. You can enable "All files access" in App settings.', error: true);
      }
    } catch (e) {
      if (mounted) showKsSnack(context, 'Could not request storage access: $e', error: true);
    } finally {
      if (mounted) setState(() => _storageBusy = false);
    }
  }

  Future<void> _refreshRoots() async {
    await widget.state.refreshRoots();
    if (mounted) showKsSnack(context, 'Storage locations refreshed');
  }

  Future<void> _showLegalNotices() async {
    await showDialog<void>(
      context: context,
      builder: (ctx) {
        final scheme = Theme.of(ctx).colorScheme;
        return AlertDialog(
          title: Text('${AppInfo.name} · legal notices'),
          content: SizedBox(
            width: 600,
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: [
                  const BannerNote(message: AppInfo.mtManagerNotice, icon: Icons.balance_rounded),
                  const SizedBox(height: 10),
                  const BannerNote(message: AppInfo.craftAnythingNotice, icon: Icons.handshake_outlined),
                  const SizedBox(height: 12),
                  Text(
                    '${AppInfo.name} ${AppInfo.version} (${AppInfo.buildNumber}) — ${AppInfo.copyright}. Licensed under the ${AppInfo.license}.',
                    style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant, height: 1.4),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
          ],
        );
      },
    );
  }

  void _openLicenses() {
    showLicensePage(
      context: context,
      applicationName: AppInfo.name,
      applicationVersion: '${AppInfo.version} (${AppInfo.buildNumber})',
      applicationLegalese: AppInfo.copyright,
      applicationIcon: const Padding(padding: EdgeInsets.all(6), child: KsMark(size: 46)),
    );
  }

  @override
  Widget build(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 28),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1040),
          child: LayoutBuilder(
            builder: (context, constraints) {
              final wide = constraints.maxWidth >= 860;
              final appearance = Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _appearanceCard(context),
                  const SizedBox(height: 12),
                  _filePrefsCard(context),
                ],
              );
              final storage = Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _storageCard(context),
                  const SizedBox(height: 12),
                  _workspaceCard(context),
                ],
              );
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      const KsMark(size: 42),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text('Settings', style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w800)),
                            const SizedBox(height: 2),
                            Text(
                              'Appearance, file browsing, storage access, workspace and legal information.',
                              style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 12.5),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  if (wide)
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(child: appearance),
                        const SizedBox(width: 12),
                        Expanded(child: storage),
                      ],
                    )
                  else ...[
                    appearance,
                    const SizedBox(height: 12),
                    storage,
                  ],
                  const SizedBox(height: 12),
                  _recentCard(context),
                  const SizedBox(height: 12),
                  _aboutCard(context),
                ],
              );
            },
          ),
        ),
      ),
    );
  }

  Widget _appearanceCard(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'Appearance',
      subtitle: 'Theme applies immediately and is remembered on this device',
      icon: Icons.palette_outlined,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SegmentedButton<ThemeMode>(
            showSelectedIcon: false,
            segments: const [
              ButtonSegment(value: ThemeMode.system, icon: Icon(Icons.brightness_auto_rounded, size: 17), label: Text('System')),
              ButtonSegment(value: ThemeMode.light, icon: Icon(Icons.light_mode_outlined, size: 17), label: Text('Light')),
              ButtonSegment(value: ThemeMode.dark, icon: Icon(Icons.dark_mode_outlined, size: 17), label: Text('Dark')),
            ],
            selected: {state.themeMode},
            onSelectionChanged: (s) => state.setThemeMode(s.first),
          ),
          const SizedBox(height: 10),
          Text(
            'KS Files uses a graphite, teal and amber palette tuned for long file-management and code-inspection sessions. Both themes are fully offline and system-font based.',
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.4),
          ),
        ],
      ),
    );
  }

  Widget _filePrefsCard(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'File manager',
      subtitle: 'Defaults for both file panels',
      icon: Icons.folder_managed_outlined,
      padding: const EdgeInsets.fromLTRB(16, 16, 16, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('Show hidden files', style: TextStyle(fontSize: 13.5)),
            subtitle: Text('Names starting with a dot, such as .nomedia and .gitignore', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
            value: state.showHidden,
            onChanged: (v) => state.setFilePrefs(showHidden: v),
          ),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('Folders first', style: TextStyle(fontSize: 13.5)),
            subtitle: Text('Group directories above files in listings', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
            value: state.directoriesFirst,
            onChanged: (v) => state.setFilePrefs(directoriesFirst: v),
          ),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('Ascending sort', style: TextStyle(fontSize: 13.5)),
            subtitle: Text('A → Z when enabled, Z → A when disabled', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
            value: state.sortAscending,
            onChanged: (v) => state.setFilePrefs(sortAscending: v),
          ),
        ],
      ),
    );
  }

  Widget _storageCard(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    final isAndroid = Platform.isAndroid;
    return SectionCard(
      title: 'Storage & access',
      subtitle: isAndroid
          ? 'Broad file access lets KS Files browse shared storage; managed folders work without it'
          : 'Filesystem locations available on this device',
      icon: Icons.sd_storage_outlined,
      actions: [
        IconButton(
          tooltip: 'Refresh locations',
          onPressed: _refreshRoots,
          icon: const Icon(Icons.refresh_rounded, size: 19),
        ),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (isAndroid) ...[
            Row(
              children: [
                StatusPill(
                  state.storageAccessGranted ? 'Broad storage access granted' : 'Limited storage access',
                  ok: state.storageAccessGranted,
                ),
              ],
            ),
            const SizedBox(height: 8),
            if (!state.storageAccessGranted) ...[
              Text(
                'On Android 11+, "All files access" is required to list and modify files in shared storage (Download, Documents, SD cards). Without it, KS Files can still use its private workspace and app-specific folders. You can also grant access from system App info → Permissions.',
                style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.4),
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  FilledButton.icon(
                    onPressed: _storageBusy ? null : _requestAccess,
                    icon: _storageBusy
                        ? const SizedBox(width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                        : const Icon(Icons.folder_shared_outlined, size: 17),
                    label: const Text('Grant storage access'),
                  ),
                  OutlinedButton.icon(
                    onPressed: () => PlatformBridge.instance.openAppSettings(),
                    icon: const Icon(Icons.settings_applications_outlined, size: 17),
                    label: const Text('Open app settings'),
                  ),
                ],
              ),
              const SizedBox(height: 10),
            ] else ...[
              const SizedBox(height: 2),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  OutlinedButton.icon(
                    onPressed: () => PlatformBridge.instance.openAppSettings(),
                    icon: const Icon(Icons.settings_applications_outlined, size: 17),
                    label: const Text('Open app settings'),
                  ),
                  OutlinedButton.icon(
                    onPressed: _refreshRoots,
                    icon: const Icon(Icons.refresh_rounded, size: 17),
                    label: const Text('Re-check access'),
                  ),
                ],
              ),
            ],
            const SizedBox(height: 12),
          ],
          Text('Storage locations', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: scheme.onSurfaceVariant)),
          const SizedBox(height: 6),
          if (state.roots.isEmpty)
            BannerNote(
              message: 'No storage locations were reported yet. Tap refresh, or grant storage access on Android.',
              icon: Icons.info_outline_rounded,
            )
          else
            for (final root in state.roots)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                  decoration: BoxDecoration(
                    color: scheme.surfaceContainerLowest,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: scheme.outlineVariant),
                  ),
                  child: Row(
                    children: [
                      Icon(root.kind == 'workspace' ? Icons.workspace_premium_outlined : Icons.folder_outlined, size: 18, color: scheme.primary),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(root.label, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                            Text(root.path, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant)),
                          ],
                        ),
                      ),
                      const SizedBox(width: 6),
                      Pill(root.kind),
                      const SizedBox(width: 4),
                      IconButton(
                        tooltip: 'Open in Files',
                        visualDensity: VisualDensity.compact,
                        onPressed: () => state.openInFiles(root.path),
                        icon: const Icon(Icons.arrow_forward_rounded, size: 18),
                      ),
                    ],
                  ),
                ),
              ),
        ],
      ),
    );
  }

  Widget _workspaceCard(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    final subs = _subdirSizes.entries.toList()..sort((a, b) => b.value.compareTo(a.value));
    return SectionCard(
      title: 'Workspace',
      subtitle: 'Private scratch area for rebuilt APKs, extracts, signed output and exports',
      icon: Icons.workspaces_outline,
      actions: [
        IconButton(
          tooltip: 'Recalculate sizes',
          onPressed: _statsLoading ? null : _refreshStats,
          icon: const Icon(Icons.refresh_rounded, size: 19),
        ),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          InfoRow('Location', state.workspaceDir.path, mono: true, copyable: true),
          InfoRow('Total size', _statsLoading ? 'Calculating…' : formatBytes(_workspaceTotal)),
          InfoRow('Keystore', _statsLoading ? 'Calculating…' : '${formatBytes(_keystoreSize)} · ${state.keystore.list().length} key(s)'),
          if (_statsLoading) ...[
            const SizedBox(height: 6),
            const LinearProgressIndicator(minHeight: 3),
          ] else if (subs.isNotEmpty) ...[
            const SizedBox(height: 6),
            Text('Contents by folder', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: scheme.onSurfaceVariant)),
            const SizedBox(height: 4),
            for (final e in subs)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 3),
                child: Row(
                  children: [
                    const Icon(Icons.folder_outlined, size: 15),
                    const SizedBox(width: 6),
                    Expanded(child: Text(e.key, style: KsTheme.mono.copyWith(fontSize: 12, color: scheme.onSurface))),
                    Text(formatBytes(e.value), style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
                  ],
                ),
              ),
          ],
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              OutlinedButton.icon(
                onPressed: () => state.openInFiles(state.workspaceDir.path),
                icon: const Icon(Icons.folder_open_rounded, size: 17),
                label: const Text('Open workspace in Files'),
              ),
              OutlinedButton.icon(
                onPressed: _statsLoading ? null : _refreshStats,
                icon: const Icon(Icons.calculate_outlined, size: 17),
                label: const Text('Recalculate'),
              ),
              OutlinedButton.icon(
                onPressed: _clearWorkspace,
                style: OutlinedButton.styleFrom(foregroundColor: scheme.error, side: BorderSide(color: scheme.error.withValues(alpha: 0.5))),
                icon: const Icon(Icons.delete_sweep_outlined, size: 17),
                label: const Text('Clear workspace'),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            'Original files are never edited in place by APK Studio, signing, archive editing or container conversion. Outputs are written here first and then offered as Save As copies.',
            style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant, height: 1.4),
          ),
        ],
      ),
    );
  }

  Widget _recentCard(BuildContext context) {
    final state = widget.state;
    final scheme = Theme.of(context).colorScheme;
    final recent = state.recentFiles;
    return SectionCard(
      title: 'Recent files',
      subtitle: 'Files opened or produced during recent sessions (${recent.length}/15)',
      icon: Icons.history_rounded,
      actions: [
        if (recent.isNotEmpty)
          TextButton.icon(
            onPressed: state.clearRecent,
            icon: const Icon(Icons.clear_all_rounded, size: 17),
            label: const Text('Clear'),
          ),
      ],
      child: recent.isEmpty
          ? Text('No recent files yet. Open an APK, archive, container or exported workspace file to see it here.', style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant))
          : Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final path in recent)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 2),
                    child: Row(
                      children: [
                        const Icon(Icons.insert_drive_file_outlined, size: 16, color: Color(0xFF6B7F94)),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(p.basename(path), maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600)),
                              Text(path, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant)),
                            ],
                          ),
                        ),
                        IconButton(
                          tooltip: 'Show in Files',
                          visualDensity: VisualDensity.compact,
                          onPressed: () => state.openInFiles(p.dirname(path)),
                          icon: const Icon(Icons.folder_open_rounded, size: 17),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
    );
  }

  Widget _aboutCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'About ${AppInfo.name}',
      subtitle: AppInfo.tagline,
      icon: Icons.info_outline_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(AppInfo.description, style: TextStyle(fontSize: 13, color: scheme.onSurfaceVariant, height: 1.45)),
          const SizedBox(height: 10),
          InfoRow('Version', '${AppInfo.version} (${AppInfo.buildNumber})'),
          InfoRow('License', '${AppInfo.license} · ${AppInfo.copyright}'),
          InfoRow('Android ID', 'com.ks.android.files', mono: true),
          InfoRow('iOS ID', 'com.ks.ios.files', mono: true),
          InfoRow('Windows ID', 'com.ks.windows.files', mono: true),
          InfoRow('macOS ID', 'com.ks.macos.files', mono: true),
          InfoRow('Linux ID', 'com.ks.linux.files', mono: true),
          InfoRow('Network', AppLinks.privacy),
          const SizedBox(height: 8),
          const BannerNote(
            message:
                'Format and algorithm research for AXML, ARSC, DEX, PKCS#7 and APK Signature Scheme v1/v2/v3 was informed by Craft Anything (Apache-2.0 / MIT). KS Files is an independent implementation with original code, UI and branding. No code, assets, icons or branding from MT Manager are included.',
            icon: Icons.verified_outlined,
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton.tonalIcon(
                onPressed: _openLicenses,
                icon: const Icon(Icons.article_outlined, size: 17),
                label: const Text('Open-source licenses'),
              ),
              OutlinedButton.icon(
                onPressed: _showLegalNotices,
                icon: const Icon(Icons.balance_rounded, size: 17),
                label: const Text('Legal & attribution notices'),
              ),
            ],
          ),
          const SizedBox(height: 10),
          Text(
            'Project documentation lives in the repository docs/ folder: architecture, feature matrix, security model, reference analysis, Craft Anything reuse notes and known limitations. Bundled license texts are registered offline in the license page.',
            style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant, height: 1.4),
          ),
        ],
      ),
    );
  }
}
