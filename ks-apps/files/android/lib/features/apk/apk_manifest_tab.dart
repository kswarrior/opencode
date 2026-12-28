import 'package:material_ui/material_ui.dart';
import 'package:xml/xml.dart';

import '../../core/apk/apk_project.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ApkManifestTab extends StatefulWidget {
  const ApkManifestTab({
    super.key,
    required this.project,
    required this.revision,
    required this.onChanged,
  });

  final ApkProject project;
  final int revision;
  final VoidCallback onChanged;

  @override
  State<ApkManifestTab> createState() => _ApkManifestTabState();
}

class _ApkManifestTabState extends State<ApkManifestTab> {
  final TextEditingController _controller = TextEditingController();
  String _baseline = '';
  String? _loadError;
  bool _applying = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant ApkManifestTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.project != widget.project || oldWidget.revision != widget.revision) {
      _load();
    }
  }

  void _load() {
    try {
      final xml = widget.project.manifestXml;
      _baseline = xml;
      _controller.text = xml;
      _loadError = null;
    } catch (e) {
      _baseline = '';
      _controller.text = '';
      _loadError = e.toString();
    }
  }

  bool get _dirty => _controller.text != _baseline;

  void _format() {
    try {
      final doc = XmlDocument.parse(_controller.text);
      final formatted = doc.toXmlString(pretty: true, indent: '  ');
      setState(() => _controller.text = formatted);
    } catch (e) {
      showKsSnack(context, 'Cannot format: $e', error: true);
    }
  }

  Future<void> _revert() async {
    if (!_dirty) return;
    final ok = await showConfirmDialog(
      context,
      title: 'Discard manifest edits?',
      message: 'Your changes to the manifest XML will be reverted to the last decoded state.',
      confirmLabel: 'Discard',
      destructive: true,
    );
    if (ok && mounted) {
      setState(_load);
    }
  }

  Future<void> _apply() async {
    if (_applying) return;
    setState(() => _applying = true);
    try {
      widget.project.setManifestXml(_controller.text);
      if (!mounted) return;
      setState(() {
        _load();
        _applying = false;
      });
      widget.onChanged();
      showKsSnack(context, 'AndroidManifest.xml encoded to binary AXML');
    } catch (e) {
      if (!mounted) return;
      setState(() => _applying = false);
      await showMessageDialog(context, title: 'Manifest not applied', message: '$e', error: true);
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              const Pill('Binary AXML ⇄ XML', icon: Icons.swap_horiz_rounded, color: Color(0xFF0B6F74)),
              if (_dirty) const Pill('Unsaved XML edits', color: Color(0xFFC27C0E), icon: Icons.edit_rounded),
              const Spacer(),
              OutlinedButton.icon(
                onPressed: _loadError == null ? _format : null,
                icon: const Icon(Icons.auto_fix_high_rounded, size: 16),
                label: const Text('Format'),
              ),
              OutlinedButton.icon(
                onPressed: _dirty ? _revert : null,
                icon: const Icon(Icons.undo_rounded, size: 16),
                label: const Text('Revert'),
              ),
              FilledButton.icon(
                onPressed: _dirty && !_applying && _loadError == null ? _apply : null,
                icon: const Icon(Icons.check_rounded, size: 17),
                label: Text(_applying ? 'Encoding…' : 'Apply changes'),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 8, 14, 0),
          child: Row(
            children: [
              Icon(Icons.info_outline_rounded, size: 15, color: scheme.onSurfaceVariant),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  'Edit the decoded manifest as readable XML. Resource references such as @string/app_name are resolved through resources.arsc when re-encoding to binary AXML.',
                  style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 8),
        Expanded(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(14, 0, 14, 14),
            child: _loadError != null
                ? EmptyState(
                    icon: Icons.code_off_rounded,
                    title: 'Manifest could not be decoded',
                    message: _loadError,
                  )
                : Container(
                    decoration: BoxDecoration(
                      color: scheme.surfaceContainerLowest,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: scheme.outlineVariant),
                    ),
                    clipBehavior: Clip.antiAlias,
                    child: TextField(
                      controller: _controller,
                      maxLines: null,
                      expands: true,
                      textAlignVertical: TextAlignVertical.top,
                      style: KsTheme.monoStyle(context, size: 12.5),
                      onChanged: (_) => setState(() {}),
                      decoration: const InputDecoration(
                        border: InputBorder.none,
                        enabledBorder: InputBorder.none,
                        focusedBorder: InputBorder.none,
                        filled: true,
                        fillColor: Colors.transparent,
                        contentPadding: EdgeInsets.all(14),
                      ),
                    ),
                  ),
          ),
        ),
      ],
    );
  }
}
