import 'package:material_ui/material_ui.dart';

import '../../core/apk/apk_project.dart';
import '../../core/apk/apk_signer.dart';
import '../../core/apk/signing_keys.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ApkOverviewTab extends StatelessWidget {
  const ApkOverviewTab({
    super.key,
    required this.project,
    required this.info,
    required this.onOpenBuild,
    required this.onOpenManifest,
  });

  final ApkProject project;
  final ApkInfo info;
  final VoidCallback onOpenBuild;
  final VoidCallback onOpenManifest;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final signature = info.signature;
    return LayoutBuilder(
      builder: (context, constraints) {
        final twoCol = constraints.maxWidth >= 980;
        final left = Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            _identityCard(context),
            const SizedBox(height: 12),
            _signatureCard(context, signature),
            const SizedBox(height: 12),
            _permissionsCard(context),
          ],
        );
        final right = Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            _componentsCard(context),
            const SizedBox(height: 12),
            _nativeCard(context),
            const SizedBox(height: 12),
            _dexCard(context),
            if (info.declaredFeatures.isNotEmpty || info.usesLibraries.isNotEmpty) ...[
              const SizedBox(height: 12),
              _featuresCard(context),
            ],
            const SizedBox(height: 12),
            _attributesCard(context),
          ],
        );
        return SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: twoCol
              ? Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(flex: 5, child: left),
                    const SizedBox(width: 12),
                    Expanded(flex: 6, child: right),
                  ],
                )
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [left, const SizedBox(height: 12), right],
                ),
        );
      },
    );
  }

  Widget _identityCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'Application identity',
      subtitle: 'Decoded from the binary AndroidManifest.xml',
      icon: Icons.android_rounded,
      actions: [
        OutlinedButton.icon(
          onPressed: onOpenManifest,
          icon: const Icon(Icons.code_rounded, size: 16),
          label: const Text('Edit manifest'),
        ),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          InfoRow('Application', info.displayLabel, copyable: true),
          InfoRow('Package', info.packageName.isEmpty ? '—' : info.packageName, mono: true, copyable: true),
          InfoRow('Version', '${info.versionName.isEmpty ? '—' : info.versionName}  (code ${info.versionCode ?? '—'})', mono: true),
          if (info.splitName != null && info.splitName!.isNotEmpty) InfoRow('Split name', info.splitName!, mono: true),
          if (info.mainActivity != null && info.mainActivity!.isNotEmpty) InfoRow('Main activity', info.mainActivity!, mono: true, copyable: true),
          const SizedBox(height: 8),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              Pill(info.sdkSummary, color: scheme.primary, icon: Icons.layers_rounded),
              Pill(info.sizeSummary, color: scheme.secondary, icon: Icons.inventory_2_outlined),
              Pill('${info.fileCount} entries', color: const Color(0xFF6B7C8F), icon: Icons.folder_zip_outlined),
              if (info.debuggable) const Pill('Debuggable', color: Color(0xFFD98E04), icon: Icons.bug_report_outlined),
              if (info.allowBackup == true) const Pill('allowBackup', color: Color(0xFF2F8F5B)),
              if (info.extractNativeLibs == false) const Pill('extractNativeLibs=false', color: Color(0xFF2F8F5B)),
              if (info.abis.isNotEmpty) Pill('ABI: ${info.abis.join(', ')}', color: const Color(0xFF4C6FBF)),
            ],
          ),
          if (info.parseError != null) ...[
            const SizedBox(height: 10),
            BannerNote(message: info.parseError!, icon: Icons.warning_amber_rounded, color: const Color(0xFFC27C0E)),
          ],
        ],
      ),
    );
  }

  Widget _signatureCard(BuildContext context, ApkVerifyResult? sig) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'Signature',
      subtitle: project.isDirty
          ? 'Showing the original file signature. Rebuild & re-sign after editing.'
          : 'Cryptographic verification of the APK signing schemes',
      icon: Icons.verified_user_outlined,
      actions: [
        OutlinedButton.icon(
          onPressed: onOpenBuild,
          icon: const Icon(Icons.key_rounded, size: 16),
          label: const Text('Build & sign'),
        ),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (project.isDirty) ...[
            BannerNote(
              message: 'The workspace has unsaved-to-APK edits. The output of the Build tab is unsigned until you sign it.',
              icon: Icons.edit_note_rounded,
              color: const Color(0xFFC27C0E),
            ),
            const SizedBox(height: 10),
          ],
          if (sig == null || (!sig.hasV1 && !sig.hasV2Block && !sig.hasV3Block && sig.v1Signers.isEmpty))
            Text('No APK signature block detected. This APK is unsigned or was rebuilt from sources.', style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13))
          else ...[
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                if (sig.hasV1 || sig.v1Signers.isNotEmpty) StatusPill('v1 JAR ${sig.v1Verified ? 'valid' : 'invalid'}', ok: sig.v1Verified),
                if (sig.hasV2Block) StatusPill('v2 ${sig.v2Verified ? 'valid' : 'invalid'}', ok: sig.v2Verified),
                if (sig.hasV3Block) StatusPill('v3 ${sig.v3Verified ? 'valid' : 'invalid'}', ok: sig.v3Verified),
              ],
            ),
            const SizedBox(height: 10),
            for (final cert in sig.signerCertificates) _CertSummary(cert: cert),
            if (sig.signerCertificates.isEmpty)
              Text('No verified signer certificate found.', style: TextStyle(color: scheme.error, fontSize: 12.5)),
            for (final w in sig.warnings) Padding(padding: const EdgeInsets.only(top: 6), child: Text('⚠ $w', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant))),
            for (final e in sig.errors) Padding(padding: const EdgeInsets.only(top: 6), child: Text('✕ $e', style: TextStyle(fontSize: 12, color: scheme.error))),
          ],
        ],
      ),
    );
  }

  Widget _permissionsCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'Permissions',
      subtitle: '${info.permissions.length} declared in the manifest',
      icon: Icons.security_rounded,
      child: info.permissions.isEmpty
          ? Text('No uses-permission entries.', style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13))
          : Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final perm in info.permissions)
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                    decoration: BoxDecoration(
                      color: scheme.surfaceContainerHigh,
                      borderRadius: BorderRadius.circular(7),
                      border: Border.all(color: scheme.outlineVariant),
                    ),
                    child: Text(
                      perm.replaceFirst('android.permission.', ''),
                      style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurface),
                    ),
                  ),
              ],
            ),
    );
  }

  Widget _componentsCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    if (info.components.isEmpty) {
      return SectionCard(
        title: 'Components',
        icon: Icons.widgets_outlined,
        child: Text('No activities, services, receivers or providers declared.', style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13)),
      );
    }
    final groups = <String, List<ApkComponent>>{};
    for (final c in info.components) {
      groups.putIfAbsent(c.kind, () => []).add(c);
    }
    IconData iconFor(String kind) => switch (kind) {
          'activity' => Icons.web_asset_rounded,
          'activity-alias' => Icons.link_rounded,
          'service' => Icons.settings_suggest_outlined,
          'receiver' => Icons.cell_tower_rounded,
          'provider' => Icons.storage_rounded,
          _ => Icons.widgets_outlined,
        };
    return SectionCard(
      title: 'Components',
      subtitle: '${info.components.length} declared components',
      icon: Icons.widgets_outlined,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final entry in groups.entries) ...[
            Padding(
              padding: const EdgeInsets.only(top: 6, bottom: 4),
              child: Row(
                children: [
                  Icon(iconFor(entry.key), size: 15, color: scheme.primary),
                  const SizedBox(width: 6),
                  Text('${entry.key} (${entry.value.length})', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5, color: scheme.primary)),
                ],
              ),
            ),
            for (final comp in entry.value)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 3),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(child: SelectableText(comp.name, style: KsTheme.mono.copyWith(fontSize: 12, color: scheme.onSurface))),
                    if (comp.main) const Padding(padding: EdgeInsets.only(left: 6), child: Pill('MAIN', color: Color(0xFF2F8F5B))),
                    if (comp.exported) const Padding(padding: EdgeInsets.only(left: 4), child: Pill('exported', color: Color(0xFF4C6FBF))),
                  ],
                ),
              ),
            if (entry.key != groups.keys.last) const SizedBox(height: 6),
          ],
        ],
      ),
    );
  }

  Widget _nativeCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'Native libraries',
      subtitle: info.abis.isEmpty ? 'No JNI libraries bundled' : 'ABIs: ${info.abis.join(', ')}',
      icon: Icons.memory_rounded,
      child: info.nativeLibs.isEmpty
          ? Text('This APK contains no lib/*/*.so files.', style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13))
          : Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final lib in info.nativeLibs.take(48))
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 2),
                    child: Text(lib, style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                  ),
                if (info.nativeLibs.length > 48)
                  Padding(
                    padding: const EdgeInsets.only(top: 4),
                    child: Text('…and ${info.nativeLibs.length - 48} more in the Files tab', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
                  ),
              ],
            ),
    );
  }

  Widget _dexCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SectionCard(
      title: 'DEX bytecode',
      subtitle: info.dexNames.isEmpty ? 'No DEX files found' : '${info.dexNames.length} DEX file(s)',
      icon: Icons.developer_board_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final name in info.dexNames)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Row(
                children: [
                  const Icon(Icons.description_outlined, size: 16),
                  const SizedBox(width: 8),
                  Expanded(child: Text(name, style: KsTheme.mono.copyWith(fontSize: 12.5, color: scheme.onSurface))),
                  Text(formatBytes(project.entryBytes(name)?.length ?? 0), style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _featuresCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final chips = <String>[...info.declaredFeatures, ...info.usesLibraries];
    return SectionCard(
      title: 'Features & libraries',
      icon: Icons.extension_outlined,
      child: Wrap(
        spacing: 6,
        runSpacing: 6,
        children: [
          for (final c in chips)
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              decoration: BoxDecoration(color: scheme.surfaceContainerHigh, borderRadius: BorderRadius.circular(7)),
              child: Text(c, style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurface)),
            ),
        ],
      ),
    );
  }

  Widget _attributesCard(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    if (info.applicationAttributes.isEmpty && info.manifestAttributes.isEmpty) return const SizedBox.shrink();
    final attrs = <MapEntry<String, String>>[
      ...info.manifestAttributes.entries.map((e) => MapEntry('manifest:${e.key}', e.value)),
      ...info.applicationAttributes.entries.map((e) => MapEntry('application:${e.key}', e.value)),
    ];
    return SectionCard(
      title: 'Manifest attributes',
      subtitle: '${attrs.length} decoded attribute(s)',
      icon: Icons.tune_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final e in attrs.take(40))
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SizedBox(
                    width: 180,
                    child: Text(e.key, style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                  ),
                  Expanded(child: SelectableText(e.value, style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurface))),
                ],
              ),
            ),
          if (attrs.length > 40)
            Text('…and ${attrs.length - 40} more attributes', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
        ],
      ),
    );
  }
}

class _CertSummary extends StatelessWidget {
  const _CertSummary({required this.cert});
  final KsCertificate cert;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLowest,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: scheme.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(Icons.workspace_premium_outlined, size: 16, color: scheme.primary),
              const SizedBox(width: 6),
              Expanded(child: Text(cert.commonName.isEmpty ? cert.subject : cert.commonName, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13))),
              Pill(cert.signatureAlgorithm, color: scheme.primary),
            ],
          ),
          const SizedBox(height: 6),
          InfoRow('Subject', cert.subject, mono: true),
          InfoRow('Issuer', cert.issuer, mono: true),
          InfoRow('Serial', cert.serialHex, mono: true),
          InfoRow('Validity', '${formatDateOnly(cert.notBefore)} → ${formatDateOnly(cert.notAfter)}'),
          InfoRow('SHA-256', cert.fingerprintSha256, mono: true, copyable: true),
        ],
      ),
    );
  }
}
