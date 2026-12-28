import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'theme.dart';

/// Formats a byte count in a compact human readable form.
String formatBytes(int bytes) {
  if (bytes < 0) return '0 B';
  if (bytes < 1024) return '$bytes B';
  if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
  if (bytes < 1024 * 1024 * 1024) return '${(bytes / (1024 * 1024)).toStringAsFixed(2)} MB';
  return '${(bytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
}

String formatTimestamp(DateTime d) {
  if (d.millisecondsSinceEpoch <= 0) return '—';
  String two(int n) => n.toString().padLeft(2, '0');
  return '${d.year}-${two(d.month)}-${two(d.day)} ${two(d.hour)}:${two(d.minute)}';
}

String formatDateOnly(DateTime d) {
  if (d.millisecondsSinceEpoch <= 0) return '—';
  String two(int n) => n.toString().padLeft(2, '0');
  return '${d.year}-${two(d.month)}-${two(d.day)}';
}

/// Original KS Files mark: an angular shield-fold with a stylized K/S glyph.
/// Drawn with a custom painter so it stays crisp at any size and needs no
/// bundled raster asset.
class KsMark extends StatelessWidget {
  const KsMark({super.key, this.size = 36});
  final double size;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return SizedBox(
      width: size,
      height: size,
      child: CustomPaint(painter: _KsMarkPainter(dark ? KsColors.tealBright : KsColors.teal)),
    );
  }
}

class _KsMarkPainter extends CustomPainter {
  _KsMarkPainter(this.accent);
  final Color accent;

  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width;
    final h = size.height;
    final rect = Offset.zero & size;
    final rrect = RRect.fromRectAndRadius(rect, Radius.circular(w * 0.24));
    final bg = Paint()
      ..shader = LinearGradient(
        begin: Alignment.topLeft,
        end: Alignment.bottomRight,
        colors: [const Color(0xFF0B2533), const Color(0xFF0A444A)],
      ).createShader(rect);
    canvas.drawRRect(rrect, bg);

    // Folded page corner.
    final fold = Path()
      ..moveTo(w * 0.66, 0)
      ..lineTo(w, h * 0.32)
      ..lineTo(w * 0.66, h * 0.32)
      ..close();
    canvas.drawPath(fold, Paint()..color = accent.withValues(alpha: 0.45));

    final stroke = Paint()
      ..color = accent
      ..style = PaintingStyle.stroke
      ..strokeWidth = w * 0.085
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;

    // K vertical spine.
    final spine = Path()
      ..moveTo(w * 0.27, h * 0.3)
      ..lineTo(w * 0.27, h * 0.76);
    canvas.drawPath(spine, stroke);

    // K arms.
    final armTop = Path()
      ..moveTo(w * 0.53, h * 0.36)
      ..lineTo(w * 0.3, h * 0.53);
    final armBottom = Path()
      ..moveTo(w * 0.37, h * 0.49)
      ..lineTo(w * 0.56, h * 0.75);
    canvas.drawPath(armTop, stroke);
    canvas.drawPath(armBottom, stroke);

    // S accent bar.
    final wave = Path()
      ..moveTo(w * 0.6, h * 0.52)
      ..cubicTo(w * 0.72, h * 0.46, w * 0.76, h * 0.55, w * 0.66, h * 0.59)
      ..cubicTo(w * 0.57, h * 0.63, w * 0.62, h * 0.71, w * 0.75, h * 0.65);
    canvas.drawPath(
      wave,
      Paint()
        ..color = KsColors.amber
        ..style = PaintingStyle.stroke
        ..strokeWidth = w * 0.075
        ..strokeCap = StrokeCap.round,
    );
  }

  @override
  bool shouldRepaint(covariant _KsMarkPainter oldDelegate) => oldDelegate.accent != accent;
}

class KsBrand extends StatelessWidget {
  const KsBrand({super.key, this.compact = false, this.size = 36});
  final bool compact;
  final double size;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        KsMark(size: size),
        if (!compact) ...[
          const SizedBox(width: 10),
          Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('KS Files', style: t.titleMedium?.copyWith(fontWeight: FontWeight.w800, letterSpacing: -0.2)),
              Text(
                'File & APK toolkit',
                style: t.labelSmall?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant, fontSize: 10.5),
              ),
            ],
          ),
        ],
      ],
    );
  }
}

class SectionCard extends StatelessWidget {
  const SectionCard({
    super.key,
    this.title,
    this.subtitle,
    this.icon,
    this.actions = const [],
    this.padding = const EdgeInsets.all(16),
    this.child,
  });

  final String? title;
  final String? subtitle;
  final IconData? icon;
  final List<Widget> actions;
  final EdgeInsetsGeometry padding;
  final Widget? child;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final t = Theme.of(context).textTheme;
    return Card(
      child: Padding(
        padding: padding,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          mainAxisSize: MainAxisSize.min,
          children: [
            if (title != null) ...[
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (icon != null) ...[
                    Container(
                      width: 32,
                      height: 32,
                      decoration: BoxDecoration(
                        color: scheme.primaryContainer,
                        borderRadius: BorderRadius.circular(9),
                      ),
                      child: Icon(icon, size: 18, color: scheme.onPrimaryContainer),
                    ),
                    const SizedBox(width: 10),
                  ],
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(title!, style: t.titleSmall),
                        if (subtitle != null)
                          Padding(
                            padding: const EdgeInsets.only(top: 2),
                            child: Text(subtitle!, style: t.bodySmall?.copyWith(color: scheme.onSurfaceVariant)),
                          ),
                      ],
                    ),
                  ),
                  ...actions,
                ],
              ),
              if (child != null) const SizedBox(height: 14),
            ],
            if (child != null) child!,
          ],
        ),
      ),
    );
  }
}

class InfoRow extends StatelessWidget {
  const InfoRow(this.label, this.value, {super.key, this.mono = false, this.copyable = false, this.valueColor});
  final String label;
  final String value;
  final bool mono;
  final bool copyable;
  final Color? valueColor;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final t = Theme.of(context).textTheme;
    final valueWidget = SelectableText(
      value.isEmpty ? '—' : value,
      style: (mono ? KsTheme.mono.copyWith(fontSize: 12.5) : t.bodyMedium)?.copyWith(color: valueColor ?? scheme.onSurface),
    );
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 132,
            child: Text(label, style: t.bodySmall?.copyWith(color: scheme.onSurfaceVariant)),
          ),
          Expanded(child: valueWidget),
          if (copyable && value.isNotEmpty)
            InkWell(
              borderRadius: BorderRadius.circular(6),
              onTap: () => copyText(context, value),
              child: Padding(
                padding: const EdgeInsets.all(4),
                child: Icon(Icons.copy_rounded, size: 15, color: scheme.onSurfaceVariant),
              ),
            ),
        ],
      ),
    );
  }
}

class Pill extends StatelessWidget {
  const Pill(this.label, {super.key, this.color, this.icon});
  final String label;
  final Color? color;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    final c = color ?? Theme.of(context).colorScheme.primary;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: c.withValues(alpha: 0.13),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: c.withValues(alpha: 0.3)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (icon != null) ...[
            Icon(icon, size: 12.5, color: c),
            const SizedBox(width: 4),
          ],
          Text(
            label,
            style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: c, height: 1.2),
          ),
        ],
      ),
    );
  }
}

class StatusPill extends StatelessWidget {
  const StatusPill(this.label, {super.key, required this.ok});
  final String label;
  final bool ok;

  @override
  Widget build(BuildContext context) {
    final color = ok ? KsColors.green : KsColors.red;
    return Pill(label, color: Theme.of(context).brightness == Brightness.dark ? color.withValues(alpha: 0.9) : color, icon: ok ? Icons.check_circle_rounded : Icons.error_rounded);
  }
}

class EmptyState extends StatelessWidget {
  const EmptyState({super.key, required this.icon, required this.title, this.message, this.action, this.compact = false});
  final IconData icon;
  final String title;
  final String? message;
  final Widget? action;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final t = Theme.of(context).textTheme;
    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(compact ? 16 : 28),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 440),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Container(
                width: compact ? 52 : 64,
                height: compact ? 52 : 64,
                decoration: BoxDecoration(
                  color: scheme.primaryContainer.withValues(alpha: 0.7),
                  borderRadius: BorderRadius.circular(compact ? 16 : 20),
                ),
                child: Icon(icon, size: compact ? 26 : 32, color: scheme.onPrimaryContainer),
              ),
              SizedBox(height: compact ? 12 : 16),
              Text(title, textAlign: TextAlign.center, style: t.titleMedium),
              if (message != null) ...[
                const SizedBox(height: 6),
                Text(
                  message!,
                  textAlign: TextAlign.center,
                  style: t.bodySmall?.copyWith(color: scheme.onSurfaceVariant, height: 1.45),
                ),
              ],
              if (action != null) ...[
                const SizedBox(height: 16),
                action!,
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class CopyableCode extends StatelessWidget {
  const CopyableCode(this.text, {super.key, this.maxHeight, this.padding = const EdgeInsets.all(12)});
  final String text;
  final double? maxHeight;
  final EdgeInsets padding;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      constraints: maxHeight != null ? BoxConstraints(maxHeight: maxHeight!) : null,
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLowest,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: scheme.outlineVariant),
      ),
      child: Stack(
        children: [
          Padding(
            padding: padding.add(const EdgeInsets.only(right: 40)),
            child: SingleChildScrollView(
              child: SelectableText(text, style: KsTheme.mono.copyWith(color: scheme.onSurface)),
            ),
          ),
          Positioned(
            top: 4,
            right: 4,
            child: IconButton(
              visualDensity: VisualDensity.compact,
              iconSize: 16,
              tooltip: 'Copy',
              onPressed: () => copyText(context, text),
              icon: const Icon(Icons.copy_rounded),
            ),
          ),
        ],
      ),
    );
  }
}

class BannerNote extends StatelessWidget {
  const BannerNote({super.key, required this.message, this.icon = Icons.info_outline_rounded, this.color, this.action});
  final String message;
  final IconData icon;
  final Color? color;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    final c = color ?? Theme.of(context).colorScheme.primary;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        color: c.withValues(alpha: 0.1),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: c.withValues(alpha: 0.3)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.only(top: 1),
            child: Icon(icon, size: 17, color: c),
          ),
          const SizedBox(width: 9),
          Expanded(
            child: Text(
              message,
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Theme.of(context).colorScheme.onSurface, height: 1.4),
            ),
          ),
          if (action != null) ...[const SizedBox(width: 8), action!],
        ],
      ),
    );
  }
}

class MonoBadge extends StatelessWidget {
  const MonoBadge(this.text, {super.key, this.color});
  final String text;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2.5),
      decoration: BoxDecoration(
        color: (color ?? scheme.primary).withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(6),
      ),
      child: Text(
        text,
        style: KsTheme.mono.copyWith(fontSize: 11, fontWeight: FontWeight.w700, color: color ?? scheme.primary, height: 1.25),
      ),
    );
  }
}

/// Icon + accent colour for a file based on extension or directory flag.
({IconData icon, Color color}) iconForFile(String name, {bool isDirectory = false, bool isSymlink = false}) {
  if (isSymlink) return (icon: Icons.link_rounded, color: KsColors.blue);
  if (isDirectory) return (icon: Icons.folder_rounded, color: KsColors.amber);
  final lower = name.toLowerCase();
  String ext = '';
  final dot = lower.lastIndexOf('.');
  if (dot > 0) ext = lower.substring(dot + 1);
  if (ext == 'apk' || ext == 'apks' || ext == 'xapk' || ext == 'apkm' || ext == 'aab') {
    return (icon: Icons.android_rounded, color: KsColors.green);
  }
  if (ext == 'dex' || ext == 'smali') return (icon: Icons.memory_rounded, color: KsColors.violet);
  if (['zip', 'tar', 'gz', 'tgz', 'bz2', 'xz', 'zst', '7z', 'rar'].contains(ext)) {
    return (icon: Icons.folder_zip_rounded, color: KsColors.amber);
  }
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'svg', 'ico'].contains(ext)) {
    return (icon: Icons.image_rounded, color: KsColors.blue);
  }
  if (['mp3', 'wav', 'flac', 'ogg', 'm4a', 'aac'].contains(ext)) {
    return (icon: Icons.audio_file_rounded, color: KsColors.violet);
  }
  if (['mp4', 'mkv', 'mov', 'avi', 'webm'].contains(ext)) {
    return (icon: Icons.video_file_rounded, color: KsColors.red);
  }
  if (['xml', 'json', 'yaml', 'yml', 'toml', 'properties'].contains(ext)) {
    return (icon: Icons.data_object_rounded, color: KsColors.teal);
  }
  if (['dart', 'kt', 'java', 'smali', 'js', 'ts', 'py', 'c', 'cpp', 'h', 'rs', 'sh'].contains(ext)) {
    return (icon: Icons.code_rounded, color: KsColors.teal);
  }
  if (['txt', 'md', 'log', 'csv', 'ini', 'conf'].contains(ext)) {
    return (icon: Icons.description_rounded, color: KsColors.blue);
  }
  return (icon: Icons.insert_drive_file_rounded, color: const Color(0xFF7C8B9A));
}

class FileIconTile extends StatelessWidget {
  const FileIconTile({super.key, required this.name, this.isDirectory = false, this.isSymlink = false, this.size = 34});
  final String name;
  final bool isDirectory;
  final bool isSymlink;
  final double size;

  @override
  Widget build(BuildContext context) {
    final info = iconForFile(name, isDirectory: isDirectory, isSymlink: isSymlink);
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: info.color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(size * 0.28),
      ),
      child: Icon(info.icon, size: size * 0.56, color: info.color),
    );
  }
}

Future<void> copyText(BuildContext context, String text) async {
  await Clipboard.setData(ClipboardData(text: text));
  if (context.mounted) {
    showKsSnack(context, 'Copied to clipboard');
  }
}

void showKsSnack(BuildContext context, String message, {bool error = false, SnackBarAction? action, int? seconds}) {
  final messenger = ScaffoldMessenger.maybeOf(context);
  if (messenger == null) return;
  messenger
    ..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(
      content: Row(
        children: [
          Icon(error ? Icons.error_rounded : Icons.check_circle_rounded, color: error ? const Color(0xFFFF9A94) : KsColors.tealBright, size: 18),
          const SizedBox(width: 9),
          Expanded(child: Text(message)),
        ],
      ),
      action: action,
      duration: Duration(seconds: seconds ?? (error ? 5 : 3)),
      showCloseIcon: action == null,
      closeIconColor: Colors.white70,
    ));
}

Future<bool> showConfirmDialog(
  BuildContext context, {
  required String title,
  required String message,
  String confirmLabel = 'Continue',
  bool destructive = false,
}) async {
  final result = await showDialog<bool>(
    context: context,
    builder: (ctx) {
      final scheme = Theme.of(ctx).colorScheme;
      return AlertDialog(
        title: Text(title),
        content: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 440),
          child: Text(message, style: TextStyle(color: scheme.onSurfaceVariant, height: 1.45)),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.of(ctx).pop(false), child: const Text('Cancel')),
          FilledButton(
            style: destructive ? FilledButton.styleFrom(backgroundColor: scheme.error, foregroundColor: scheme.onError) : null,
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(confirmLabel),
          ),
        ],
      );
    },
  );
  return result ?? false;
}

Future<String?> showTextInputDialog(
  BuildContext context, {
  required String title,
  String? message,
  required String label,
  String initial = '',
  String confirmLabel = 'OK',
  bool obscure = false,
  int maxLines = 1,
  String? helper,
  String? Function(String value)? validator,
}) async {
  final controller = TextEditingController(text: initial);
  String? error;
  final result = await showDialog<String>(
    context: context,
    builder: (ctx) {
      return StatefulBuilder(builder: (ctx, setDialogState) {
        void submit() {
          final value = controller.text;
          final err = validator?.call(value);
          if (err != null) {
            setDialogState(() => error = err);
            return;
          }
          Navigator.of(ctx).pop(value);
        }

        return AlertDialog(
          title: Text(title),
          content: SizedBox(
            width: 420,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (message != null) ...[
                  Text(message, style: Theme.of(ctx).textTheme.bodySmall?.copyWith(color: Theme.of(ctx).colorScheme.onSurfaceVariant)),
                  const SizedBox(height: 12),
                ],
                TextField(
                  controller: controller,
                  autofocus: true,
                  obscureText: obscure,
                  maxLines: obscure ? 1 : maxLines,
                  onSubmitted: maxLines == 1 ? (_) => submit() : null,
                  decoration: InputDecoration(labelText: label, helperText: helper, errorText: error),
                ),
              ],
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Cancel')),
            FilledButton(onPressed: submit, child: Text(confirmLabel)),
          ],
        );
      });
    },
  );
  controller.dispose();
  return result;
}

Future<void> showMessageDialog(BuildContext context, {required String title, required String message, bool error = false}) {
  return showDialog<void>(
    context: context,
    builder: (ctx) => AlertDialog(
      title: Row(
        children: [
          Icon(error ? Icons.error_rounded : Icons.info_rounded, color: error ? Theme.of(ctx).colorScheme.error : Theme.of(ctx).colorScheme.primary),
          const SizedBox(width: 9),
          Expanded(child: Text(title)),
        ],
      ),
      content: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 480),
        child: SingleChildScrollView(
          child: SelectableText(message, style: Theme.of(ctx).textTheme.bodyMedium?.copyWith(height: 1.45)),
        ),
      ),
      actions: [
        FilledButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Close')),
      ],
    ),
  );
}

Future<Uint8List?> showBytesEditorDialog(
  BuildContext context, {
  required String title,
  required Uint8List initialBytes,
  bool readOnly = false,
}) {
  return showDialog<Uint8List>(
    context: context,
    builder: (ctx) => _BytesEditorDialog(title: title, initialBytes: initialBytes, readOnly: readOnly),
  );
}

class _BytesEditorDialog extends StatefulWidget {
  const _BytesEditorDialog({required this.title, required this.initialBytes, required this.readOnly});
  final String title;
  final Uint8List initialBytes;
  final bool readOnly;

  @override
  State<_BytesEditorDialog> createState() => _BytesEditorDialogState();
}

class _BytesEditorDialogState extends State<_BytesEditorDialog> {
  late final TextEditingController _controller;
  String? _error;
  bool _binary = false;

  @override
  void initState() {
    super.initState();
    const limit = 1024 * 1024;
    if (widget.initialBytes.length > limit) {
      _controller = TextEditingController();
      _error = 'File is ${formatBytes(widget.initialBytes.length)} — larger than the ${formatBytes(limit)} text editor limit. Use the Hex editor instead.';
      return;
    }
    try {
      var text = utf8.decode(widget.initialBytes);
      if (text.contains('\u0000')) _binary = true;
      _controller = TextEditingController(text: text);
    } on FormatException {
      _binary = true;
      _controller = TextEditingController(text: latin1.decode(widget.initialBytes, allowInvalid: true));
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
    final canSave = !widget.readOnly && _error == null;
    return AlertDialog(
      title: Row(
        children: [
          const Icon(Icons.edit_document, size: 20),
          const SizedBox(width: 8),
          Expanded(child: Text(widget.title, overflow: TextOverflow.ellipsis)),
        ],
      ),
      content: SizedBox(
        width: 720,
        height: 480,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (_error != null) ...[
              BannerNote(message: _error!, icon: Icons.warning_amber_rounded, color: KsColors.amber),
            ] else ...[
              if (_binary)
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: BannerNote(
                    message: 'This file contains binary data. Saving converts it using Latin-1 byte mapping.',
                    icon: Icons.warning_amber_rounded,
                    color: KsColors.amber,
                  ),
                ),
              Expanded(
                child: TextField(
                  controller: _controller,
                  readOnly: widget.readOnly,
                  maxLines: null,
                  expands: true,
                  textAlignVertical: TextAlignVertical.top,
                  style: KsTheme.mono,
                  decoration: const InputDecoration(
                    filled: true,
                    alignLabelWithHint: true,
                    contentPadding: EdgeInsets.all(12),
                  ),
                ),
              ),
            ],
            const SizedBox(height: 8),
            Text(
              '${formatBytes(widget.initialBytes.length)} · UTF-8 text editing. Originals are never modified until you save.',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Close')),
        if (canSave)
          FilledButton(
            onPressed: () {
              final text = _controller.text;
              final Uint8List out;
              try {
                out = _binary ? Uint8List.fromList(latin1.encode(text)) : Uint8List.fromList(utf8.encode(text));
              } catch (e) {
                setState(() => _error = 'Encoding failed: $e');
                return;
              }
              Navigator.of(context).pop(out);
            },
            child: const Text('Apply changes'),
          ),
      ],
    );
  }
}
