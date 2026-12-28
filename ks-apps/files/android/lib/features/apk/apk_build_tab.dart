import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/apk/apk_project.dart';
import '../../core/apk/apk_signer.dart';
import '../../core/apk/keystore.dart';
import '../../core/apk/signing_keys.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class _BuiltApk {
  _BuiltApk({required this.bytes, required this.verify, required this.workspacePath, required this.fileName});
  final Uint8List bytes;
  final ApkVerifyResult verify;
  final String workspacePath;
  final String fileName;
}

class ApkBuildTab extends StatefulWidget {
  const ApkBuildTab({
    super.key,
    required this.project,
    required this.info,
    required this.originalVerify,
    required this.state,
    required this.onChanged,
  });

  final ApkProject project;
  final ApkInfo info;
  final ApkVerifyResult originalVerify;
  final AppState state;
  final VoidCallback onChanged;

  @override
  State<ApkBuildTab> createState() => _ApkBuildTabState();
}

class _ApkBuildTabState extends State<ApkBuildTab> {
  bool _v1 = true;
  bool _v2 = true;
  bool _v3 = true;
  late final TextEditingController _minSdk;
  final TextEditingController _password = TextEditingController();
  String? _alias;
  bool _busy = false;
  String _busyLabel = '';
  _BuiltApk? _last;
  String? _lastError;

  @override
  void initState() {
    super.initState();
    _minSdk = TextEditingController(text: '24');
  }

  @override
  void dispose() {
    _minSdk.dispose();
    _password.dispose();
    super.dispose();
  }

  String _defaultOutputName(String suffix) {
    final base = widget.project.name.toLowerCase().endsWith('.apk') ? widget.project.name.substring(0, widget.project.name.length - 4) : widget.project.name;
    return '$base-$suffix.apk';
  }

  Future<void> _buildUnsigned() async {
    setState(() {
      _busy = true;
      _busyLabel = 'Building aligned APK…';
      _lastError = null;
    });
    try {
      final bytes = widget.project.buildUnsignedApk();
      final verify = verifyApk(bytes);
      final fileName = _defaultOutputName('unsigned');
      if (!mounted) return;
      final workspacePath = await deliverOutput(context, widget.state, bytes, fileName, subdir: 'apk');
      if (!mounted) return;
      setState(() {
        _last = _BuiltApk(bytes: bytes, verify: verify, workspacePath: workspacePath, fileName: fileName);
        _busy = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _lastError = '$e';
      });
      await showMessageDialog(context, title: 'Build failed', message: '$e', error: true);
    }
  }

  Future<void> _signAndExport(String alias) async {
    if (!_v1 && !_v2 && !_v3) {
      showKsSnack(context, 'Enable at least one signature scheme', error: true);
      return;
    }
    final minSdk = int.tryParse(_minSdk.text.trim());
    if (minSdk == null || minSdk < 21 || minSdk > 36) {
      showKsSnack(context, 'Minimum SDK must be a number between 21 and 36', error: true);
      return;
    }
    setState(() {
      _alias = alias;
      _busy = true;
      _busyLabel = 'Signing APK…';
      _lastError = null;
    });
    try {
      final record = widget.state.keystore.list().firstWhere((k) => k.alias == alias);
      final key = widget.state.keystore.load(alias, password: record.encrypted ? _password.text : null);
      final options = ApkSignOptions(v1: _v1, v2: _v2, v3: _v3, minSdk: minSdk);
      final bytes = widget.project.exportSignedApk(key, options: options);
      final verify = verifyApk(bytes);
      final fileName = _defaultOutputName('signed');
      if (!mounted) return;
      final workspacePath = await deliverOutput(context, widget.state, bytes, fileName, subdir: 'apk');
      if (!mounted) return;
      setState(() {
        _last = _BuiltApk(bytes: bytes, verify: verify, workspacePath: workspacePath, fileName: fileName);
        _busy = false;
      });
      if (!verify.verified) {
        showKsSnack(context, 'Signed APK was written but verification reported problems', error: true);
      }
    } on KeystoreException catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _lastError = e.message;
      });
      await showMessageDialog(context, title: 'Signing failed', message: e.message, error: true);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _lastError = '$e';
      });
      await showMessageDialog(context, title: 'Signing failed', message: '$e', error: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final keys = widget.state.keystore.list();
    final effectiveAlias = (_alias != null && keys.any((k) => k.alias == _alias)) ? _alias : (keys.isEmpty ? null : keys.first.alias);
    KeystoreRecord? selectedKey;
    if (effectiveAlias != null) {
      for (final k in keys) {
        if (k.alias == effectiveAlias) selectedKey = k;
      }
    }
    final left = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'Build & sign',
          subtitle: 'Rebuild an aligned APK from the workspace and apply v1/v2/v3 signatures',
          icon: Icons.build_circle_outlined,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (widget.project.isDirty) ...[
                const BannerNote(
                  message: 'Workspace contains edits. Building creates a new APK; the original source file is never overwritten.',
                  icon: Icons.edit_note_rounded,
                  color: Color(0xFFC27C0E),
                ),
                const SizedBox(height: 10),
              ],
              Text('Signature schemes', style: Theme.of(context).textTheme.titleSmall),
              const SizedBox(height: 4),
              _SchemeToggle(
                value: _v1,
                title: 'v1 — JAR signing',
                subtitle: 'MANIFEST.MF / CERT.SF / PKCS#7. Required for Android 6 and below.',
                onChanged: (v) => setState(() => _v1 = v),
              ),
              _SchemeToggle(
                value: _v2,
                title: 'v2 — APK Signature Scheme v2',
                subtitle: 'Whole-file signature block, fast verification on Android 7+.',
                onChanged: (v) => setState(() => _v2 = v),
              ),
              _SchemeToggle(
                value: _v3,
                title: 'v3 — APK Signature Scheme v3',
                subtitle: 'Adds key rotation support (SDK range starts at 28 when minSdk < 28).',
                onChanged: (v) => setState(() => _v3 = v),
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  SizedBox(
                    width: 130,
                    child: TextField(
                      controller: _minSdk,
                      keyboardType: TextInputType.number,
                      decoration: const InputDecoration(labelText: 'Min SDK', helperText: '21–36'),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      'Digest and signing block ranges follow the supplied minimum SDK. The manifest itself is not modified.',
                      style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.35),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 14),
              Text('Signing identity', style: Theme.of(context).textTheme.titleSmall),
              const SizedBox(height: 6),
              if (keys.isEmpty)
                BannerNote(
                  message: 'No signing keys yet. Generate or import an RSA key in the Signing tab, then return here to sign.',
                  icon: Icons.key_off_rounded,
                  color: const Color(0xFFC27C0E),
                  action: FilledButton.tonal(
                    onPressed: () => widget.state.setTab(AppTab.signing),
                    child: const Text('Manage keys'),
                  ),
                )
              else ...[
                DropdownButtonFormField<String>(
                  key: ValueKey('alias-$effectiveAlias-${keys.length}'),
                  initialValue: effectiveAlias,
                  decoration: const InputDecoration(labelText: 'Keystore key'),
                  items: [
                    for (final k in keys)
                      DropdownMenuItem(
                        value: k.alias,
                        child: Text('${k.alias} · ${k.algorithm}${k.encrypted ? ' · encrypted' : ''}', overflow: TextOverflow.ellipsis),
                      ),
                  ],
                  onChanged: (v) => setState(() => _alias = v),
                ),
                const SizedBox(height: 8),
                if (selectedKey != null && selectedKey.encrypted) ...[
                  TextField(
                    controller: _password,
                    obscureText: true,
                    decoration: const InputDecoration(labelText: 'Key password', helperText: 'Required to decrypt this signing key'),
                  ),
                  const SizedBox(height: 8),
                ],
                if (selectedKey != null)
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          '${selectedKey.certificate.subject}\nSHA-256 ${selectedKey.certificate.fingerprintSha256}',
                          style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant, height: 1.35),
                        ),
                      ),
                      TextButton(
                        onPressed: () => widget.state.setTab(AppTab.signing),
                        child: const Text('Manage keys'),
                      ),
                    ],
                  ),
              ],
              const SizedBox(height: 14),
              Wrap(
                spacing: 10,
                runSpacing: 8,
                children: [
                  OutlinedButton.icon(
                    onPressed: _busy ? null : _buildUnsigned,
                    icon: const Icon(Icons.inventory_2_outlined, size: 17),
                    label: const Text('Build unsigned APK'),
                  ),
                  FilledButton.icon(
                    onPressed: _busy || effectiveAlias == null ? null : () => _signAndExport(effectiveAlias!),
                    icon: _busy
                        ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                        : const Icon(Icons.verified_rounded, size: 17),
                    label: Text(_busy ? _busyLabel : 'Sign & export APK'),
                  ),
                ],
              ),
              if (_lastError != null) ...[
                const SizedBox(height: 10),
                BannerNote(message: _lastError!, icon: Icons.error_outline_rounded, color: scheme.error),
              ],
            ],
          ),
        ),
        if (_last != null) ...[
          const SizedBox(height: 12),
          _BuiltResultCard(
            result: _last!,
            onSaveAs: () async {
              try {
                final outcome = await saveBytesInteractive(_last!.bytes, _last!.fileName);
                if (outcome.savedToDevice && mounted) {
                  showKsSnack(context, 'Saved ${_last!.fileName} to ${outcome.location}');
                }
              } catch (e) {
                if (mounted) showKsSnack(context, 'Save failed: $e', error: true);
              }
            },
            onOpenFiles: () => widget.state.openInFiles(p.dirname(_last!.workspacePath)),
            onOpenHex: () => widget.state.requestHex(_last!.bytes, _last!.fileName, path: _last!.workspacePath, returnTab: AppTab.apk),
          ),
        ],
      ],
    );
    final right = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'Target APK',
          subtitle: widget.project.name,
          icon: Icons.android_rounded,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              InfoRow('Original file', widget.project.sourcePath ?? 'Opened from memory / picker'),
              InfoRow('Workspace entries', '${widget.project.entries.length}'),
              InfoRow('Workspace edits', widget.project.isDirty ? 'Unsaved to APK — rebuild required' : 'None (matches opened APK)'),
              InfoRow('APK minSdk', widget.info.minSdk?.toString() ?? 'unknown'),
              if (widget.info.sizeSummary.isNotEmpty) InfoRow('Source size', widget.info.sizeSummary),
            ],
          ),
        ),
        const SizedBox(height: 12),
        _VerifyPanel(
          title: 'Original APK signature',
          subtitle: widget.project.sourcePath == null ? 'Origin bytes as opened' : 'Read-only verification of the source file',
          result: widget.originalVerify,
        ),
      ],
    );
    return LayoutBuilder(
      builder: (context, constraints) {
        return SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: constraints.maxWidth >= 1020
              ? Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(flex: 6, child: left),
                    const SizedBox(width: 12),
                    Expanded(flex: 5, child: right),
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
}

class _SchemeToggle extends StatelessWidget {
  const _SchemeToggle({required this.value, required this.title, required this.subtitle, required this.onChanged});
  final bool value;
  final String title;
  final String subtitle;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      borderRadius: BorderRadius.circular(9),
      onTap: () => onChanged(!value),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Checkbox(value: value, onChanged: (v) => onChanged(v ?? false)),
            const SizedBox(width: 4),
            Expanded(
              child: Padding(
                padding: const EdgeInsets.only(top: 7),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(title, style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13)),
                    Text(subtitle, style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant, height: 1.3)),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _BuiltResultCard extends StatelessWidget {
  const _BuiltResultCard({required this.result, required this.onSaveAs, required this.onOpenFiles, required this.onOpenHex});
  final _BuiltApk result;
  final VoidCallback onSaveAs;
  final VoidCallback onOpenFiles;
  final VoidCallback onOpenHex;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final ok = result.verify.verified;
    final unsigned = result.verify.signingBlock == null && result.verify.v1Signers.isEmpty && !result.verify.hasV2Block && !result.verify.hasV3Block;
    return SectionCard(
      title: unsigned ? 'Unsigned APK built' : (ok ? 'Signed APK built & verified' : 'APK built — verification issues'),
      subtitle: result.fileName,
      icon: ok ? Icons.verified_rounded : (unsigned ? Icons.inventory_2_outlined : Icons.warning_amber_rounded),
      actions: [
        Pill('${formatBytes(result.bytes.length)}', color: scheme.primary),
      ],
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          InfoRow('Workspace copy', result.workspacePath, mono: true, copyable: true),
          if (!unsigned) ...[
            const SizedBox(height: 6),
            _VerifySummary(result: result.verify),
          ],
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton.icon(onPressed: onSaveAs, icon: const Icon(Icons.save_alt_rounded, size: 17), label: const Text('Save As…')),
              OutlinedButton.icon(onPressed: onOpenFiles, icon: const Icon(Icons.folder_open_rounded, size: 17), label: const Text('Show in Files')),
              OutlinedButton.icon(onPressed: onOpenHex, icon: const Icon(Icons.memory_rounded, size: 17), label: const Text('Hex editor')),
            ],
          ),
        ],
      ),
    );
  }
}

class _VerifyPanel extends StatelessWidget {
  const _VerifyPanel({required this.title, required this.subtitle, required this.result});
  final String title;
  final String subtitle;
  final ApkVerifyResult result;

  @override
  Widget build(BuildContext context) {
    return SectionCard(
      title: title,
      subtitle: subtitle,
      icon: Icons.fact_check_outlined,
      child: _VerifySummary(result: result),
    );
  }
}

class _VerifySummary extends StatelessWidget {
  const _VerifySummary({required this.result});
  final ApkVerifyResult result;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final unsigned = !result.hasV1 && !result.hasV2Block && !result.hasV3Block && result.v1Signers.isEmpty && result.v2Signers.isEmpty && result.v3Signers.isEmpty;
    if (unsigned) {
      return Text('No signature found (unsigned APK).', style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13));
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            StatusPill(result.verified ? 'Signature verified' : 'Verification failed', ok: result.verified),
            if (result.hasV1 || result.v1Signers.isNotEmpty) StatusPill('v1 ${result.v1Verified ? 'valid' : 'invalid'}', ok: result.v1Verified),
            if (result.hasV2Block) StatusPill('v2 ${result.v2Verified ? 'valid' : 'invalid'}', ok: result.v2Verified),
            if (result.hasV3Block) StatusPill('v3 ${result.v3Verified ? 'valid' : 'invalid'}', ok: result.v3Verified),
          ],
        ),
        const SizedBox(height: 8),
        for (final s in result.v1Signers) _signerLine(context, 'v1', s.verified, s.signerName.isEmpty ? 'JAR signer' : s.signerName, s.digestAlgorithm, s.certificate, s.errors, extra: '${s.verifiedEntries}/${s.totalEntries} entries'),
        for (final s in result.v2Signers) _signerLine(context, 'v2', s.verified, s.algorithmIds.map(ApkSigAlgorithm.name).join(', '), 'SDK ${s.minSdk ?? '?'}–${s.maxSdk ?? '?'}', s.certificate, [...s.errors, ...s.warnings]),
        for (final s in result.v3Signers) _signerLine(context, 'v3', s.verified, s.algorithmIds.map(ApkSigAlgorithm.name).join(', '), 'SDK ${s.minSdk ?? '?'}–${s.maxSdk ?? '?'}', s.certificate, [...s.errors, ...s.warnings]),
        for (final w in result.warnings) Padding(padding: const EdgeInsets.only(top: 4), child: Text('⚠ $w', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant))),
        for (final e in result.errors) Padding(padding: const EdgeInsets.only(top: 4), child: Text('✕ $e', style: TextStyle(fontSize: 12, color: scheme.error))),
      ],
    );
  }

  Widget _signerLine(BuildContext context, String scheme, bool ok, String algorithm, String detail, KsCertificate? cert, List<String> errors, {String? extra}) {
    final s = Theme.of(context).colorScheme;
    return Container(
      margin: const EdgeInsets.only(bottom: 6),
      padding: const EdgeInsets.all(9),
      decoration: BoxDecoration(
        color: s.surfaceContainerLowest,
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: s.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(ok ? Icons.check_circle_rounded : Icons.cancel_rounded, size: 16, color: ok ? const Color(0xFF2F8F5B) : s.error),
              const SizedBox(width: 6),
              Expanded(child: Text('$scheme · $algorithm', style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5))),
              if (extra != null) Pill(extra, color: s.primary),
            ],
          ),
          const SizedBox(height: 4),
          Text(detail, style: TextStyle(fontSize: 11.5, color: s.onSurfaceVariant)),
          if (cert != null) ...[
            const SizedBox(height: 4),
            Text('${cert.subject}', style: KsTheme.mono.copyWith(fontSize: 11, color: s.onSurface)),
            Text('SHA-256 ${cert.fingerprintSha256}', style: KsTheme.mono.copyWith(fontSize: 10.5, color: s.onSurfaceVariant)),
          ],
          for (final e in errors) Padding(padding: const EdgeInsets.only(top: 3), child: Text('✕ $e', style: TextStyle(fontSize: 11.5, color: s.error))),
        ],
      ),
    );
  }
}
