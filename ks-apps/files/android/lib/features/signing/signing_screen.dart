import 'dart:convert';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:path/path.dart' as p;

import '../../app/app_state.dart';
import '../../core/apk/apk_signer.dart';
import '../../core/apk/keystore.dart';
import '../../core/apk/signing_keys.dart';
import '../../ui/file_actions.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class _SignedApk {
  _SignedApk({required this.bytes, required this.verify, required this.fileName, required this.workspacePath});
  final Uint8List bytes;
  final ApkVerifyResult verify;
  final String fileName;
  final String workspacePath;
}

class _GenerateForm {
  _GenerateForm({required this.alias, required this.commonName, required this.organization, required this.password});
  final String alias;
  final String commonName;
  final String organization;
  final String password;
}

class SigningScreen extends StatefulWidget {
  const SigningScreen({super.key, required this.state});
  final AppState state;

  @override
  State<SigningScreen> createState() => _SigningScreenState();
}

class _SigningScreenState extends State<SigningScreen> {
  int _view = 0;
  List<KeystoreRecord> _keys = const [];
  bool _busy = false;
  String _busyLabel = '';

  // Verify tab
  Uint8List? _verifyBytes;
  String? _verifyName;
  ApkVerifyResult? _verifyResult;

  // Sign tab
  Uint8List? _signBytes;
  String? _signName;
  String? _signAlias;
  final TextEditingController _signPassword = TextEditingController();
  final TextEditingController _minSdk = TextEditingController(text: '24');
  bool _v1 = true;
  bool _v2 = true;
  bool _v3 = true;
  _SignedApk? _signResult;
  String? _signError;

  @override
  void initState() {
    super.initState();
    _reloadKeys();
  }

  @override
  void dispose() {
    _signPassword.dispose();
    _minSdk.dispose();
    super.dispose();
  }

  void _reloadKeys() {
    final keys = widget.state.keystore.list();
    _keys = keys;
    if (_signAlias == null || !keys.any((k) => k.alias == _signAlias)) {
      _signAlias = keys.isEmpty ? null : keys.first.alias;
    }
  }

  void _notifyKeysChanged() {
    widget.state.keysChanged();
    if (mounted) setState(_reloadKeys);
  }

  Future<void> _runKeysTask(String label, Future<void> Function() task) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _busyLabel = label;
    });
    try {
      await task();
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Keystore error', message: '$e', error: true);
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _busyLabel = '';
          _reloadKeys();
        });
      }
    }
  }

  // -------------------------------------------------------------------------
  // Key management

  Future<void> _generateKey() async {
    final existing = _keys.map((k) => k.alias.toLowerCase()).toSet();
    final form = await _showGenerateDialog(existing);
    if (form == null || !mounted) return;
    await _runKeysTask('Generating RSA 2048 key "${form.alias}"…', () async {
      // Allow the busy banner to paint before the CPU-heavy RSA generation.
      await Future<void>.delayed(const Duration(milliseconds: 20));
      final pair = KsKeyPair.generate(commonName: form.commonName, organization: form.organization);
      widget.state.keystore.save(form.alias, pair, password: form.password.isEmpty ? null : form.password);
      if (mounted) showKsSnack(context, 'Created signing key "${form.alias}"');
      _notifyKeysChanged();
    });
  }

  Future<_GenerateForm?> _showGenerateDialog(Set<String> existingAliases) {
    final aliasCtrl = TextEditingController();
    final cnCtrl = TextEditingController(text: 'KS Files Signing');
    final orgCtrl = TextEditingController(text: 'KS Files');
    final pwCtrl = TextEditingController();
    final pw2Ctrl = TextEditingController();
    String? error;
    bool obscure = true;
    return showDialog<_GenerateForm>(
      context: context,
      builder: (ctx) {
        return StatefulBuilder(
          builder: (ctx, setDialogState) {
            void submit() {
              final alias = aliasCtrl.text.trim();
              final cn = cnCtrl.text.trim();
              final org = orgCtrl.text.trim();
              final pw = pwCtrl.text;
              if (alias.isEmpty) {
                setDialogState(() => error = 'Alias is required');
                return;
              }
              if (!RegExp(r'^[A-Za-z0-9._-]+$').hasMatch(alias)) {
                setDialogState(() => error = 'Use only letters, digits, dot, underscore or hyphen');
                return;
              }
              if (existingAliases.contains(alias.toLowerCase())) {
                setDialogState(() => error = 'A key with this alias already exists');
                return;
              }
              if (cn.isEmpty) {
                setDialogState(() => error = 'Common name is required');
                return;
              }
              if (pw != pw2Ctrl.text) {
                setDialogState(() => error = 'Passwords do not match');
                return;
              }
              Navigator.of(ctx).pop(_GenerateForm(alias: alias, commonName: cn, organization: org.isEmpty ? 'KS Files' : org, password: pw));
            }

            return AlertDialog(
              title: const Text('Generate signing key'),
              content: SizedBox(
                width: 480,
                child: SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      const Text(
                        'Creates a self-signed RSA 2048-bit signing certificate stored locally in the KS keystore. The private key never leaves the device.',
                        style: TextStyle(fontSize: 12.5, height: 1.4),
                      ),
                      const SizedBox(height: 12),
                      TextField(controller: aliasCtrl, autofocus: true, decoration: const InputDecoration(labelText: 'Key alias', helperText: 'e.g. release-key')),
                      const SizedBox(height: 8),
                      TextField(controller: cnCtrl, decoration: const InputDecoration(labelText: 'Common name (CN)')),
                      const SizedBox(height: 8),
                      TextField(controller: orgCtrl, decoration: const InputDecoration(labelText: 'Organization (O)')),
                      const SizedBox(height: 8),
                      TextField(
                        controller: pwCtrl,
                        obscureText: obscure,
                        decoration: InputDecoration(
                          labelText: 'Password (optional)',
                          helperText: 'Encrypts the private key with PBKDF2 + AES-256-CBC',
                          suffixIcon: IconButton(
                            tooltip: obscure ? 'Show passwords' : 'Hide passwords',
                            onPressed: () => setDialogState(() => obscure = !obscure),
                            icon: Icon(obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined, size: 18),
                          ),
                        ),
                      ),
                      const SizedBox(height: 8),
                      TextField(controller: pw2Ctrl, obscureText: obscure, decoration: const InputDecoration(labelText: 'Confirm password')),
                      if (error != null) ...[
                        const SizedBox(height: 10),
                        Text(error!, style: TextStyle(color: Theme.of(ctx).colorScheme.error, fontSize: 12.5)),
                      ],
                    ],
                  ),
                ),
              ),
              actions: [
                TextButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Cancel')),
                FilledButton.icon(onPressed: submit, icon: const Icon(Icons.key_rounded, size: 17), label: const Text('Generate key')),
              ],
            );
          },
        );
      },
    ).whenComplete(() {
      aliasCtrl.dispose();
      cnCtrl.dispose();
      orgCtrl.dispose();
      pwCtrl.dispose();
      pw2Ctrl.dispose();
    });
  }

  Future<void> _importKey() async {
    try {
      final keyFile = await pickBytesInteractive(dialogTitle: 'Select private key PEM (PKCS#8)', allowedExtensions: const ['pem', 'key', 'txt']);
      if (keyFile == null || !mounted) return;
      final certFile = await pickBytesInteractive(dialogTitle: 'Select certificate PEM', allowedExtensions: const ['pem', 'crt', 'cer', 'txt']);
      if (certFile == null || !mounted) return;
      final aliasCtrl = TextEditingController();
      final pwCtrl = TextEditingController();
      final alias = await showDialog<String>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('Import signing key'),
          content: SizedBox(
            width: 440,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('Private key: ${keyFile.name}\nCertificate: ${certFile.name}', style: const TextStyle(fontSize: 12.5)),
                const SizedBox(height: 12),
                TextField(controller: aliasCtrl, autofocus: true, decoration: const InputDecoration(labelText: 'Key alias')),
                const SizedBox(height: 8),
                TextField(controller: pwCtrl, obscureText: true, decoration: const InputDecoration(labelText: 'Password (optional)')),
              ],
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Cancel')),
            FilledButton(
              onPressed: () {
                final a = aliasCtrl.text.trim();
                if (a.isEmpty) return;
                Navigator.of(ctx).pop(a);
              },
              child: const Text('Import'),
            ),
          ],
        ),
      );
      final password = pwCtrl.text;
      aliasCtrl.dispose();
      pwCtrl.dispose();
      if (alias == null || !mounted) return;
      if (_keys.any((k) => k.alias.toLowerCase() == alias.toLowerCase())) {
        await showMessageDialog(context, title: 'Alias already exists', message: 'Choose a different alias or delete the existing key first.', error: true);
        return;
      }
      await _runKeysTask('Importing key "$alias"…', () async {
        widget.state.keystore.importPem(
          alias: alias,
          privateKeyPem: utf8.decode(keyFile.bytes),
          certificatePem: utf8.decode(certFile.bytes),
          password: password.isEmpty ? null : password,
        );
        if (mounted) showKsSnack(context, 'Imported key "$alias"');
        _notifyKeysChanged();
      });
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Import failed', message: '$e', error: true);
    }
  }

  Future<void> _showPemDialog(String title, String fileName, String pem, {String? warning, bool secret = false}) async {
    await showDialog<void>(
      context: context,
      builder: (ctx) {
        final scheme = Theme.of(ctx).colorScheme;
        return AlertDialog(
          title: Text(title),
          content: SizedBox(
            width: 620,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (warning != null) ...[
                  BannerNote(message: warning, icon: Icons.warning_amber_rounded, color: const Color(0xFFC27C0E)),
                  const SizedBox(height: 10),
                ],
                CopyableCode(pem, maxHeight: 280),
                const SizedBox(height: 8),
                Text('$fileName · ${pem.length} characters', style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant)),
              ],
            ),
          ),
          actions: [
            TextButton.icon(
              onPressed: () => copyText(context, pem),
              icon: const Icon(Icons.copy_rounded, size: 16),
              label: const Text('Copy'),
            ),
            OutlinedButton.icon(
              onPressed: () async {
                Navigator.of(ctx).pop();
                try {
                  final outcome = await saveBytesInteractive(Uint8List.fromList(utf8.encode(pem)), fileName, mimeType: 'application/x-pem-file');
                  if (outcome.savedToDevice && mounted) showKsSnack(context, 'Saved $fileName');
                } catch (e) {
                  if (mounted) showKsSnack(context, 'Save failed: $e', error: true);
                }
              },
              icon: const Icon(Icons.save_alt_rounded, size: 16),
              label: const Text('Save .pem'),
            ),
            FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
          ],
        );
      },
    );
  }

  Future<void> _exportCertificate(KeystoreRecord record) async {
    try {
      final pem = widget.state.keystore.exportCertificatePem(record.alias);
      if (!mounted) return;
      await _showPemDialog('Certificate · ${record.alias}', '${record.alias}-cert.pem', pem);
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Export failed', message: '$e', error: true);
    }
  }

  Future<void> _exportPrivateKey(KeystoreRecord record) async {
    String? password;
    if (record.encrypted) {
      password = await showTextInputDialog(
        context,
        title: 'Unlock private key',
        message: 'Enter the password for "${record.alias}" to export its PKCS#8 private key.',
        label: 'Key password',
        obscure: true,
        confirmLabel: 'Unlock',
      );
      if (password == null || !mounted) return;
    }
    try {
      final pem = widget.state.keystore.exportPrivateKeyPem(record.alias, password: password);
      if (!mounted) return;
      await _showPemDialog(
        'Private key · ${record.alias}',
        '${record.alias}-key.pem',
        pem,
        secret: true,
        warning: 'This unencrypted PKCS#8 private key is sensitive. Anyone with this file can sign APKs as this identity. Store it securely and never share it.',
      );
    } on KeystoreException catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Cannot export key', message: e.message, error: true);
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Cannot export key', message: '$e', error: true);
    }
  }

  Future<void> _changePassword(KeystoreRecord record) async {
    String? oldPassword;
    if (record.encrypted) {
      oldPassword = await showTextInputDialog(
        context,
        title: 'Current password',
        message: 'Enter the current password for "${record.alias}".',
        label: 'Current password',
        obscure: true,
        confirmLabel: 'Next',
      );
      if (oldPassword == null || !mounted) return;
    }
    final newPassword = await showTextInputDialog(
      context,
      title: record.encrypted ? 'New password' : 'Add password',
      message: 'Leave empty to remove password protection and store the private key unencrypted.',
      label: 'New password',
      obscure: true,
      confirmLabel: 'Change password',
    );
    if (newPassword == null || !mounted) return;
    await _runKeysTask('Updating key protection…', () async {
      widget.state.keystore.changePassword(record.alias, oldPassword, newPassword.isEmpty ? null : newPassword);
      if (mounted) showKsSnack(context, newPassword.isEmpty ? 'Password removed for "${record.alias}"' : 'Password changed for "${record.alias}"');
      _notifyKeysChanged();
    });
  }

  Future<void> _deleteKey(KeystoreRecord record) async {
    final ok = await showConfirmDialog(
      context,
      title: 'Delete signing key?',
      message: 'Delete "${record.alias}" and its private key from the local keystore? APKs already signed with this key are not affected, but you will not be able to sign updates as the same identity unless you exported the key.',
      confirmLabel: 'Delete key',
      destructive: true,
    );
    if (!ok || !mounted) return;
    try {
      widget.state.keystore.delete(record.alias);
      if (mounted) showKsSnack(context, 'Deleted key "${record.alias}"');
      _notifyKeysChanged();
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Delete failed', message: '$e', error: true);
    }
  }

  Future<void> _showKeyDetails(KeystoreRecord record) async {
    final c = record.certificate;
    await showDialog<void>(
      context: context,
      builder: (ctx) {
        final scheme = Theme.of(ctx).colorScheme;
        return AlertDialog(
          title: Row(
            children: [
              const Icon(Icons.workspace_premium_outlined, size: 20),
              const SizedBox(width: 8),
              Expanded(child: Text(record.alias, overflow: TextOverflow.ellipsis)),
            ],
          ),
          content: SizedBox(
            width: 560,
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: [
                  InfoRow('Algorithm', '${c.signatureAlgorithm} · RSA ${c.publicKeyBits}-bit'),
                  InfoRow('Subject', c.subject, mono: true),
                  InfoRow('Issuer', c.issuer, mono: true),
                  InfoRow('Serial', c.serialHex, mono: true),
                  InfoRow('Validity', '${c.notBefore == null ? '—' : formatDateOnly(c.notBefore!)} → ${c.notAfter == null ? '—' : formatDateOnly(c.notAfter!)}'),
                  InfoRow('Currently valid', c.isCurrentlyValid ? 'Yes' : 'No — certificate expired or not yet valid', valueColor: c.isCurrentlyValid ? null : scheme.error),
                  InfoRow('Self-signed', c.selfSigned ? 'Yes' : 'No'),
                  InfoRow('Certificate signature', c.signatureValid ? 'Valid' : 'Invalid'),
                  InfoRow('SHA-256', c.sha256FingerprintColonized, mono: true, copyable: true),
                  InfoRow('Protection', record.encrypted ? 'Password-encrypted (PBKDF2 + AES-256-CBC + HMAC)' : 'Unencrypted PKCS#8 in local keystore'),
                  InfoRow('Created', formatTimestamp(record.createdAt)),
                  InfoRow('Stored at', record.path, mono: true, copyable: true),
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

  // -------------------------------------------------------------------------
  // APK verification

  Future<void> _pickVerifyApk() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Select APK to verify', allowedExtensions: const ['apk']);
      if (picked == null || !mounted) return;
      final result = verifyApk(picked.bytes);
      if (!mounted) return;
      setState(() {
        _verifyBytes = picked.bytes;
        _verifyName = picked.name;
        _verifyResult = result;
      });
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Verification failed', message: '$e', error: true);
    }
  }

  void _sendToSign(Uint8List bytes, String name) {
    setState(() {
      _signBytes = bytes;
      _signName = name;
      _signResult = null;
      _signError = null;
      _view = 2;
    });
  }

  // -------------------------------------------------------------------------
  // APK signing

  Future<void> _pickSignApk() async {
    try {
      final picked = await pickBytesInteractive(dialogTitle: 'Select APK to sign', allowedExtensions: const ['apk']);
      if (picked == null || !mounted) return;
      setState(() {
        _signBytes = picked.bytes;
        _signName = picked.name;
        _signResult = null;
        _signError = null;
      });
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'File picker failed', message: '$e', error: true);
    }
  }

  Future<void> _signApk() async {
    final bytes = _signBytes;
    final alias = _signAlias;
    if (bytes == null) {
      showKsSnack(context, 'Choose an APK to sign first', error: true);
      return;
    }
    if (alias == null) {
      showKsSnack(context, 'No signing key available. Generate or import one in the Keys tab.', error: true);
      return;
    }
    if (!_v1 && !_v2 && !_v3) {
      showKsSnack(context, 'Enable at least one signature scheme (v1, v2 or v3)', error: true);
      return;
    }
    final minSdk = int.tryParse(_minSdk.text.trim());
    if (minSdk == null || minSdk < 21 || minSdk > 36) {
      showKsSnack(context, 'Minimum SDK must be a number between 21 and 36', error: true);
      return;
    }
    if (_busy) return;
    setState(() {
      _busy = true;
      _busyLabel = 'Signing ${_signName ?? 'APK'}…';
      _signError = null;
      _signResult = null;
    });
    try {
      final record = _keys.firstWhere((k) => k.alias == alias);
      final key = widget.state.keystore.load(alias, password: record.encrypted ? _signPassword.text : null);
      final signed = signApk(
        bytes,
        key,
        options: ApkSignOptions(v1: _v1, v2: _v2, v3: _v3, minSdk: minSdk),
      );
      final verify = verifyApk(signed);
      final base = (_signName ?? 'app.apk').toLowerCase().endsWith('.apk')
          ? _signName!.substring(0, _signName!.length - 4)
          : (_signName ?? 'app');
      final fileName = '$base-signed.apk';
      if (!mounted) return;
      final workspacePath = await deliverOutput(context, widget.state, signed, fileName, subdir: 'signed');
      if (!mounted) return;
      setState(() {
        _signResult = _SignedApk(bytes: signed, verify: verify, fileName: fileName, workspacePath: workspacePath);
        _busy = false;
      });
    } on KeystoreException catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _signError = e.message;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _signError = '$e';
      });
    }
  }

  Future<void> _saveSignedCopy(_SignedApk result) async {
    try {
      final outcome = await saveBytesInteractive(result.bytes, result.fileName);
      if (!mounted) return;
      if (outcome.savedToDevice) {
        showKsSnack(context, 'Saved to ${outcome.location ?? 'selected location'}');
      }
    } catch (e) {
      if (mounted) showKsSnack(context, 'Save failed: $e', error: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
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
              Container(
                width: 38,
                height: 38,
                decoration: BoxDecoration(color: scheme.primaryContainer.withValues(alpha: 0.85), borderRadius: BorderRadius.circular(11)),
                child: Icon(Icons.verified_user_outlined, size: 21, color: scheme.onPrimaryContainer),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Signing & verification', style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800)),
                    Text(
                      'Local RSA keystore · APK Signature Scheme v1 / v2 / v3',
                      style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
              SegmentedButton<int>(
                showSelectedIcon: false,
                segments: [
                  ButtonSegment(value: 0, icon: const Icon(Icons.key_rounded, size: 16), label: Text('Keys (${_keys.length})')),
                  const ButtonSegment(value: 1, icon: Icon(Icons.fact_check_outlined, size: 16), label: Text('Verify')),
                  const ButtonSegment(value: 2, icon: Icon(Icons.draw_outlined, size: 16), label: Text('Sign')),
                ],
                selected: {_view},
                onSelectionChanged: (s) => setState(() {
                  _view = s.first;
                  _reloadKeys();
                }),
              ),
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
                  Expanded(child: Text(_busyLabel, style: Theme.of(context).textTheme.bodySmall)),
                ],
              ),
            ),
          ),
        Expanded(
          child: switch (_view) {
            0 => _buildKeys(context),
            1 => _buildVerify(context),
            _ => _buildSign(context),
          },
        ),
      ],
    );
  }

  // -------------------------------------------------------------------------
  // Keys view

  Widget _buildKeys(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 6),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  'Keys are stored as PEM material in the app-private keystore folder. Password-protected keys use PBKDF2-HMAC-SHA256 (120,000 iterations) + AES-256-CBC with HMAC integrity.',
                  style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.35),
                ),
              ),
              const SizedBox(width: 10),
              FilledButton.icon(
                onPressed: _busy ? null : _generateKey,
                icon: const Icon(Icons.add_rounded, size: 17),
                label: const Text('Generate key'),
              ),
              const SizedBox(width: 6),
              OutlinedButton.icon(
                onPressed: _busy ? null : _importKey,
                icon: const Icon(Icons.file_upload_outlined, size: 17),
                label: const Text('Import PEM'),
              ),
            ],
          ),
        ),
        Expanded(
          child: _keys.isEmpty
              ? EmptyState(
                  icon: Icons.vpn_key_off_rounded,
                  title: 'No signing keys yet',
                  message: 'Generate a self-signed RSA key pair or import an existing RSA private key (PKCS#8) with its certificate. Keys are used to sign APKs in the Sign tab and in APK Studio.',
                  action: Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    alignment: WrapAlignment.center,
                    children: [
                      FilledButton.icon(onPressed: _generateKey, icon: const Icon(Icons.add_rounded, size: 17), label: const Text('Generate key')),
                      OutlinedButton.icon(onPressed: _importKey, icon: const Icon(Icons.file_upload_outlined, size: 17), label: const Text('Import PEM')),
                    ],
                  ),
                )
              : ListView.builder(
                  padding: const EdgeInsets.fromLTRB(12, 4, 12, 16),
                  itemCount: _keys.length,
                  itemExtent: 150,
                  itemBuilder: (ctx, i) {
                    final k = _keys[i];
                    final cert = k.certificate;
                    return Padding(
                      padding: const EdgeInsets.symmetric(vertical: 3),
                      child: Card(
                        margin: EdgeInsets.zero,
                        child: Padding(
                          padding: const EdgeInsets.fromLTRB(12, 10, 10, 8),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              Row(
                                children: [
                                  Container(
                                    width: 34,
                                    height: 34,
                                    decoration: BoxDecoration(
                                      color: scheme.primaryContainer.withValues(alpha: 0.8),
                                      borderRadius: BorderRadius.circular(10),
                                    ),
                                    child: Icon(Icons.vpn_key_rounded, size: 18, color: scheme.onPrimaryContainer),
                                  ),
                                  const SizedBox(width: 9),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment: CrossAxisAlignment.start,
                                      children: [
                                        Text(k.alias, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14)),
                                        Text(
                                          cert.subject,
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                          style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant),
                                        ),
                                      ],
                                    ),
                                  ),
                                  Pill('RSA ${cert.publicKeyBits}', color: scheme.primary),
                                  const SizedBox(width: 4),
                                  Pill(k.encrypted ? 'encrypted' : 'unencrypted', color: k.encrypted ? KsColors.green : const Color(0xFFC27C0E), icon: k.encrypted ? Icons.lock_rounded : Icons.lock_open_rounded),
                                  if (!cert.isCurrentlyValid)
                                    const Padding(padding: EdgeInsets.only(left: 4), child: Pill('expired', color: Color(0xFFC27C0E))),
                                ],
                              ),
                              const SizedBox(height: 6),
                              Text(
                                'SHA-256 ${cert.fingerprintSha256}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant),
                              ),
                              Row(
                                children: [
                                  Expanded(
                                    child: Text(
                                      'Created ${formatTimestamp(k.createdAt)}${cert.notAfter == null ? '' : ' · valid to ${formatDateOnly(cert.notAfter!)}'}',
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
                                    ),
                                  ),
                                  TextButton(onPressed: () => _showKeyDetails(k), child: const Text('Details')),
                                  TextButton(onPressed: () => _exportCertificate(k), child: const Text('Export cert')),
                                  TextButton(onPressed: () => _exportPrivateKey(k), child: const Text('Export key')),
                                  TextButton(onPressed: () => _changePassword(k), child: const Text('Password')),
                                  IconButton(
                                    tooltip: 'Delete key',
                                    onPressed: () => _deleteKey(k),
                                    icon: Icon(Icons.delete_outline_rounded, size: 19, color: scheme.error),
                                  ),
                                ],
                              ),
                            ],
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

  // -------------------------------------------------------------------------
  // Verify view

  Widget _buildVerify(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final bytes = _verifyBytes;
    final result = _verifyResult;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 10),
          child: Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              FilledButton.icon(onPressed: _pickVerifyApk, icon: const Icon(Icons.folder_open_rounded, size: 17), label: const Text('Verify APK')),
              if (_verifyName != null) Pill(_verifyName!, color: scheme.primary, icon: Icons.android_rounded),
              if (bytes != null) ...[
                OutlinedButton.icon(
                  onPressed: () => widget.state.requestApk(bytes, _verifyName ?? 'app.apk'),
                  icon: const Icon(Icons.dashboard_outlined, size: 17),
                  label: const Text('Open in APK Studio'),
                ),
                OutlinedButton.icon(
                  onPressed: () => _sendToSign(bytes, _verifyName ?? 'app.apk'),
                  icon: const Icon(Icons.draw_outlined, size: 17),
                  label: const Text('Re-sign this APK'),
                ),
              ],
            ],
          ),
        ),
        Expanded(
          child: result == null
              ? EmptyState(
                  icon: Icons.fact_check_outlined,
                  title: 'Verify an APK signature',
                  message: 'Checks v1 (JAR), v2 and v3 APK Signature Schemes against the actual ZIP contents, validates the signing block and displays signer certificates and SHA-256 fingerprints. Verification is performed locally.',
                  action: FilledButton.icon(onPressed: _pickVerifyApk, icon: const Icon(Icons.folder_open_rounded, size: 18), label: const Text('Choose APK')),
                )
              : SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(14, 4, 14, 18),
                  child: _VerifyReport(result: result),
                ),
        ),
      ],
    );
  }

  // -------------------------------------------------------------------------
  // Sign view

  Widget _buildSign(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final bytes = _signBytes;
    KeystoreRecord? selected;
    for (final k in _keys) {
      if (k.alias == _signAlias) selected = k;
    }
    final left = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'APK to sign',
          icon: Icons.android_rounded,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (bytes == null)
                BannerNote(
                  message: 'Choose an APK. The signature schemes are applied to a rebuilt aligned copy; your original APK is never modified.',
                  icon: Icons.info_outline_rounded,
                )
              else ...[
                InfoRow('File', _signName ?? 'app.apk', mono: true),
                InfoRow('Size', formatBytes(bytes.length)),
                const SizedBox(height: 8),
                const BannerNote(
                  message: 'Signing rewrites the ZIP alignment and removes any previous v1 signature files, then applies the selected v2/v3 signing block entries.',
                  icon: Icons.info_outline_rounded,
                ),
              ],
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  FilledButton.tonalIcon(onPressed: _busy ? null : _pickSignApk, icon: const Icon(Icons.folder_open_rounded, size: 17), label: Text(bytes == null ? 'Choose APK' : 'Choose another APK')),
                  if (bytes != null)
                    OutlinedButton.icon(
                      onPressed: () => setState(() {
                        _signBytes = null;
                        _signName = null;
                        _signResult = null;
                        _signError = null;
                      }),
                      icon: const Icon(Icons.close_rounded, size: 16),
                      label: const Text('Clear'),
                    ),
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 12),
        SectionCard(
          title: 'Signature schemes',
          icon: Icons.verified_user_outlined,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              _SchemeRow(
                value: _v1,
                title: 'v1 · JAR signing',
                subtitle: 'META-INF/MANIFEST.MF + CERT.SF + PKCS#7 block',
                onChanged: (v) => setState(() => _v1 = v),
              ),
              _SchemeRow(
                value: _v2,
                title: 'v2 · APK Signature Scheme v2',
                subtitle: 'Whole-file signing block before the central directory',
                onChanged: (v) => setState(() => _v2 = v),
              ),
              _SchemeRow(
                value: _v3,
                title: 'v3 · APK Signature Scheme v3',
                subtitle: 'SDK-range signature block; min SDK range starts at 28 when minSdk < 28',
                onChanged: (v) => setState(() => _v3 = v),
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  SizedBox(
                    width: 120,
                    child: TextField(
                      controller: _minSdk,
                      keyboardType: TextInputType.number,
                      decoration: const InputDecoration(labelText: 'Min SDK', helperText: '21–36'),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      'Used for the v1 digest set and the v2/v3 signing-block SDK range. It does not change AndroidManifest.xml.',
                      style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant, height: 1.35),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ],
    );

    final right = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SectionCard(
          title: 'Signing identity',
          icon: Icons.key_rounded,
          actions: [
            TextButton(
              onPressed: () => setState(() {
                _view = 0;
                _reloadKeys();
              }),
              child: const Text('Manage keys'),
            ),
          ],
          child: _keys.isEmpty
              ? BannerNote(
                  message: 'No signing keys available. Generate or import an RSA key in the Keys tab first.',
                  icon: Icons.key_off_rounded,
                  color: const Color(0xFFC27C0E),
                  action: FilledButton.tonal(
                    onPressed: () => setState(() => _view = 0),
                    child: const Text('Go to Keys'),
                  ),
                )
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    DropdownButtonFormField<String>(
                      key: ValueKey('sign-key-$_signAlias-${_keys.length}'),
                      initialValue: _signAlias,
                      isExpanded: true,
                      decoration: const InputDecoration(labelText: 'Keystore key'),
                      items: [
                        for (final k in _keys)
                          DropdownMenuItem(
                            value: k.alias,
                            child: Text('${k.alias} · ${k.algorithm}${k.encrypted ? ' · encrypted' : ''}', overflow: TextOverflow.ellipsis),
                          ),
                      ],
                      onChanged: (v) => setState(() {
                        _signAlias = v;
                        _signPassword.clear();
                      }),
                    ),
                    if (selected != null) ...[
                      const SizedBox(height: 10),
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: scheme.surfaceContainerLowest,
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: scheme.outlineVariant),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            Text(selected.certificate.subject, style: KsTheme.mono.copyWith(fontSize: 11.5, fontWeight: FontWeight.w700, color: scheme.onSurface)),
                            const SizedBox(height: 3),
                            Text('SHA-256 ${selected.certificate.fingerprintSha256}', style: KsTheme.mono.copyWith(fontSize: 10.5, color: scheme.onSurfaceVariant)),
                            if (selected.certificate.notAfter != null)
                              Padding(
                                padding: const EdgeInsets.only(top: 3),
                                child: Text(
                                  selected.certificate.isCurrentlyValid ? 'Certificate valid until ${formatDateOnly(selected.certificate.notAfter!)}' : 'Certificate expired on ${formatDateOnly(selected.certificate.notAfter!)}',
                                  style: TextStyle(fontSize: 11, color: selected.certificate.isCurrentlyValid ? scheme.onSurfaceVariant : scheme.error),
                                ),
                              ),
                          ],
                        ),
                      ),
                      if (selected.encrypted) ...[
                        const SizedBox(height: 8),
                        TextField(
                          controller: _signPassword,
                          obscureText: true,
                          decoration: const InputDecoration(labelText: 'Key password', helperText: 'Required to decrypt this private key'),
                          onSubmitted: (_) => _signApk(),
                        ),
                      ],
                    ],
                    const SizedBox(height: 12),
                    FilledButton.icon(
                      onPressed: _busy || bytes == null || _signAlias == null ? null : _signApk,
                      icon: _busy
                          ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                          : const Icon(Icons.verified_rounded, size: 18),
                      label: Text(_busy ? _busyLabel : 'Sign APK'),
                    ),
                    if (_signError != null) ...[
                      const SizedBox(height: 10),
                      BannerNote(message: _signError!, icon: Icons.error_outline_rounded, color: scheme.error),
                    ],
                  ],
                ),
        ),
        if (_signResult != null) ...[
          const SizedBox(height: 12),
          SectionCard(
            title: _signResult!.verify.verified ? 'Signed & verified' : 'Signed — verification issues',
            subtitle: _signResult!.fileName,
            icon: _signResult!.verify.verified ? Icons.verified_rounded : Icons.warning_amber_rounded,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                InfoRow('Workspace copy', _signResult!.workspacePath, mono: true, copyable: true),
                InfoRow('Size', formatBytes(_signResult!.bytes.length)),
                const SizedBox(height: 6),
                _VerifyReport(result: _signResult!.verify, compact: true),
                const SizedBox(height: 10),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    FilledButton.icon(
                      onPressed: () {
                        final result = _signResult;
                        if (result != null) _saveSignedCopy(result);
                      },
                      icon: const Icon(Icons.save_alt_rounded, size: 17),
                      label: const Text('Save As…'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => widget.state.requestApk(_signResult!.bytes, _signResult!.fileName),
                      icon: const Icon(Icons.dashboard_outlined, size: 17),
                      label: const Text('Open in APK Studio'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => widget.state.openInFiles(p.dirname(_signResult!.workspacePath)),
                      icon: const Icon(Icons.folder_open_rounded, size: 17),
                      label: const Text('Show in Files'),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
        if (bytes != null && _keys.isNotEmpty) ...[
          const SizedBox(height: 12),
          SectionCard(
            title: 'Signing process',
            icon: Icons.info_outline_rounded,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                InfoRow('Steps', 'Rebuild aligned ZIP → add v1 META-INF (if enabled) → append v2/v3 signing block → verify'),
                InfoRow('Private key', 'Never leaves this device. Keystore files live in app-private storage.'),
                InfoRow('Original', 'Kept untouched. Output is saved to the workspace and offered via Save As.'),
              ],
            ),
          ),
        ],
      ],
    );

    return LayoutBuilder(
      builder: (context, constraints) {
        final wide = constraints.maxWidth >= 980;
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
}

class _SchemeRow extends StatelessWidget {
  const _SchemeRow({required this.value, required this.title, required this.subtitle, required this.onChanged});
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
                padding: const EdgeInsets.only(top: 6),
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

class _VerifyReport extends StatelessWidget {
  const _VerifyReport({required this.result, this.compact = false});
  final ApkVerifyResult result;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final unsigned = !result.hasV1 && !result.hasV2Block && !result.hasV3Block && result.v1Signers.isEmpty && result.v2Signers.isEmpty && result.v3Signers.isEmpty;
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            StatusPill(unsigned ? 'Unsigned APK' : (result.verified ? 'Signature verified' : 'Verification failed'), ok: result.verified),
            if (result.hasV1 || result.v1Signers.isNotEmpty) StatusPill('v1 JAR ${result.v1Verified ? 'valid' : 'invalid'}', ok: result.v1Verified),
            if (result.hasV2Block) StatusPill('v2 ${result.v2Verified ? 'valid' : 'invalid'}', ok: result.v2Verified),
            if (result.hasV3Block) StatusPill('v3 ${result.v3Verified ? 'valid' : 'invalid'}', ok: result.v3Verified),
          ],
        ),
        if (unsigned) ...[
          const SizedBox(height: 8),
          Text(
            'No APK signature block or JAR signature files were found. This APK is unsigned (or was rebuilt without signing).',
            style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant, height: 1.4),
          ),
        ],
        const SizedBox(height: 10),
        if (result.signingBlock != null)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Text(
              'APK Signing Block: ${formatBytes(result.signingBlock!.size)} at offset 0x${result.signingBlock!.offset.toRadixString(16)} · ${result.signingBlock!.entries.length} entry(ies)',
              style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant),
            ),
          ),
        for (final s in result.v1Signers)
          _signerCard(
            context,
            scheme: 'v1 JAR',
            ok: s.verified,
            algorithm: s.digestAlgorithm,
            detail: '${s.signerName.isEmpty ? 'JAR signer' : s.signerName} · ${s.verifiedEntries}/${s.totalEntries} entries verified',
            cert: s.certificate,
            errors: s.errors,
          ),
        for (final s in result.v2Signers)
          _signerCard(
            context,
            scheme: 'v2',
            ok: s.verified,
            algorithm: s.algorithmIds.map(ApkSigAlgorithm.name).join(', '),
            detail: 'SDK ${s.minSdk ?? '?'}–${s.maxSdk ?? '?'} · signature ${s.signatureValid ? 'OK' : 'invalid'} · digest ${s.contentDigestValid ? 'OK' : 'invalid'} · key ${s.publicKeyMatches ? 'OK' : 'mismatch'}',
            cert: s.certificate,
            errors: s.errors,
          ),
        for (final s in result.v3Signers)
          _signerCard(
            context,
            scheme: 'v3',
            ok: s.verified,
            algorithm: s.algorithmIds.map(ApkSigAlgorithm.name).join(', '),
            detail: 'SDK ${s.minSdk ?? '?'}–${s.maxSdk ?? '?'} · signature ${s.signatureValid ? 'OK' : 'invalid'} · digest ${s.contentDigestValid ? 'OK' : 'invalid'} · key ${s.publicKeyMatches ? 'OK' : 'mismatch'}',
            cert: s.certificate,
            errors: s.errors,
          ),
        for (final w in result.warnings)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text('⚠ $w', style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant)),
          ),
        for (final e in result.errors)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text('✕ $e', style: TextStyle(fontSize: 12, color: scheme.error)),
          ),
        if (result.signingBlock == null && !unsigned && !compact) ...[
          const SizedBox(height: 8),
          Text(
            'Only v1 (JAR) signing metadata was found — there is no v2/v3 signing block.',
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
          ),
        ],
      ],
    );
    if (compact) return content;
    return SectionCard(
      title: 'Verification report',
      subtitle: 'Signer certificates and per-scheme results',
      icon: Icons.fact_check_outlined,
      child: content,
    );
  }

  Widget _signerCard(
    BuildContext context, {
    required String scheme,
    required bool ok,
    required String algorithm,
    required String detail,
    required KsCertificate? cert,
    required List<String> errors,
  }) {
    final s = Theme.of(context).colorScheme;
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: s.surfaceContainerLowest,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: s.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(ok ? Icons.check_circle_rounded : Icons.cancel_rounded, size: 16, color: ok ? KsColors.green : s.error),
              const SizedBox(width: 6),
              Expanded(child: Text('$scheme · ${algorithm.isEmpty ? 'signature' : algorithm}', style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5))),
              Pill(ok ? 'valid' : 'invalid', color: ok ? KsColors.green : s.error),
            ],
          ),
          const SizedBox(height: 4),
          Text(detail, style: TextStyle(fontSize: 11.5, color: s.onSurfaceVariant)),
          if (cert != null) ...[
            const SizedBox(height: 6),
            InfoRow('Subject', cert.subject, mono: true),
            InfoRow('Issuer', cert.issuer, mono: true),
            InfoRow('Validity', '${cert.notBefore == null ? '—' : formatDateOnly(cert.notBefore!)} → ${cert.notAfter == null ? '—' : formatDateOnly(cert.notAfter!)}'),
            InfoRow('SHA-256', cert.sha256FingerprintColonized, mono: true, copyable: true),
          ],
          for (final e in errors)
            Padding(
              padding: const EdgeInsets.only(top: 4),
              child: Text('✕ $e', style: TextStyle(fontSize: 11.5, color: s.error)),
            ),
        ],
      ),
    );
  }
}
