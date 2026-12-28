import 'package:material_ui/material_ui.dart';

import '../../core/apk/apk_project.dart';
import '../../core/apk/arsc.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ApkResourcesTab extends StatefulWidget {
  const ApkResourcesTab({
    super.key,
    required this.project,
    required this.revision,
    required this.onChanged,
  });

  final ApkProject project;
  final int revision;
  final VoidCallback onChanged;

  @override
  State<ApkResourcesTab> createState() => _ApkResourcesTabState();
}

class _ApkResourcesTabState extends State<ApkResourcesTab> {
  int _view = 0; // 0 strings, 1 entries
  final TextEditingController _search = TextEditingController();
  String _query = '';

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  Future<void> _editString(int index, String current) async {
    final controller = TextEditingController(text: current);
    final result = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Edit string #$index'),
        content: SizedBox(
          width: 520,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'The string is replaced at the same index, so compiled references to resource ids remain valid. Values are stored UTF-8 or UTF-16 automatically.',
                style: TextStyle(fontSize: 12.5, height: 1.4),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: controller,
                maxLines: 5,
                minLines: 2,
                autofocus: true,
                style: KsTheme.mono,
                decoration: const InputDecoration(labelText: 'String value'),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.of(ctx).pop(), child: const Text('Cancel')),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(controller.text),
            child: const Text('Apply string'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (result == null || !mounted) return;
    try {
      widget.project.editResourceString(index, result);
      widget.onChanged();
      if (mounted) showKsSnack(context, 'String #$index updated in resources.arsc');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Could not update resource string', message: '$e', error: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final table = widget.project.resources;
    if (table == null) {
      final err = widget.project.parseErrorFor('resources.arsc');
      return EmptyState(
        icon: Icons.layers_clear_rounded,
        title: 'No readable resources.arsc',
        message: err == null ? 'This APK does not contain a resources.arsc table.' : '$err',
      );
    }
    final query = _query.trim().toLowerCase();
    final strings = table.globalStrings.strings;
    final filteredStrings = <int>[
      for (var i = 0; i < strings.length; i++)
        if (query.isEmpty || strings[i].toLowerCase().contains(query)) i,
    ];
    final entries = table.entries;
    final filteredEntries = <ArscEntry>[
      for (final e in entries)
        if (query.isEmpty || e.fullName.toLowerCase().contains(query) || e.configLabel.toLowerCase().contains(query) || table.displayEntry(e).toLowerCase().contains(query)) e,
    ];
    final displayCount = _view == 0 ? filteredStrings.length : filteredEntries.length;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 10),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              SegmentedButton<int>(
                showSelectedIcon: false,
                segments: [
                  ButtonSegment(value: 0, icon: const Icon(Icons.text_fields_rounded, size: 16), label: Text('Strings (${strings.length})')),
                  ButtonSegment(value: 1, icon: const Icon(Icons.category_outlined, size: 16), label: Text('Resources (${entries.length})')),
                ],
                selected: {_view},
                onSelectionChanged: (s) => setState(() => _view = s.first),
              ),
              SizedBox(
                width: 260,
                child: TextField(
                  controller: _search,
                  onChanged: (v) => setState(() => _query = v),
                  decoration: InputDecoration(
                    hintText: _view == 0 ? 'Filter strings…' : 'Filter resources…',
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
                  ),
                ),
              ),
              Pill('$displayCount shown', color: scheme.primary, icon: Icons.filter_list_rounded),
              if (table.packages.isNotEmpty) Pill('packages: ${table.packages.map((p) => p.name).join(', ')}', color: const Color(0xFF4C6FBF)),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(14, 8, 14, 4),
          child: Text(
            _view == 0
                ? 'Global string pool from resources.arsc. Tap the edit button to replace a string in place; other binary tables are preserved.'
                : 'Resource entries resolved across configurations. Values resolve through the global string pool; edit strings in the Strings view or use the Hex editor for raw tables.',
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
          ),
        ),
        Expanded(
          child: displayCount == 0
              ? const EmptyState(
                  icon: Icons.search_off_rounded,
                  title: 'No matching resources',
                  message: 'Clear the filter to see the full table.',
                )
              : _view == 0
                  ? ListView.builder(
                      padding: const EdgeInsets.fromLTRB(10, 4, 10, 14),
                      itemCount: filteredStrings.length,
                      itemBuilder: (ctx, i) {
                        final index = filteredStrings[i];
                        final value = strings[index];
                        return Padding(
                          padding: const EdgeInsets.symmetric(vertical: 2),
                          child: Container(
                            padding: const EdgeInsets.fromLTRB(10, 6, 4, 6),
                            decoration: BoxDecoration(
                              color: scheme.surfaceContainerLowest,
                              borderRadius: BorderRadius.circular(9),
                              border: Border.all(color: scheme.outlineVariant.withValues(alpha: 0.8)),
                            ),
                            child: Row(
                              crossAxisAlignment: CrossAxisAlignment.center,
                              children: [
                                SizedBox(
                                  width: 56,
                                  child: Text('#$index', style: KsTheme.mono.copyWith(fontSize: 11.5, color: scheme.onSurfaceVariant)),
                                ),
                                Expanded(
                                  child: Text(
                                    value.isEmpty ? '(empty string)' : value,
                                    maxLines: 3,
                                    overflow: TextOverflow.ellipsis,
                                    style: KsTheme.mono.copyWith(fontSize: 12.5, color: value.isEmpty ? scheme.onSurfaceVariant : scheme.onSurface),
                                  ),
                                ),
                                IconButton(
                                  visualDensity: VisualDensity.compact,
                                  tooltip: 'Edit string',
                                  onPressed: () => _editString(index, value),
                                  icon: const Icon(Icons.edit_outlined, size: 18),
                                ),
                              ],
                            ),
                          ),
                        );
                      },
                    )
                  : ListView.builder(
                      padding: const EdgeInsets.fromLTRB(10, 4, 10, 14),
                      itemCount: filteredEntries.length,
                      itemBuilder: (ctx, i) {
                        final e = filteredEntries[i];
                        final value = table.displayEntry(e);
                        return Container(
                          margin: const EdgeInsets.symmetric(vertical: 2),
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                          decoration: BoxDecoration(
                            color: scheme.surfaceContainerLowest,
                            borderRadius: BorderRadius.circular(9),
                            border: Border.all(color: scheme.outlineVariant.withValues(alpha: 0.8)),
                          ),
                          child: Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              SizedBox(
                                width: 86,
                                child: Text('0x${e.id.toRadixString(16).padLeft(8, '0')}', style: KsTheme.mono.copyWith(fontSize: 11, color: scheme.onSurfaceVariant)),
                              ),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Wrap(
                                      spacing: 6,
                                      runSpacing: 4,
                                      crossAxisAlignment: WrapCrossAlignment.center,
                                      children: [
                                        Text('@${e.typeName}/${e.keyName}', style: KsTheme.mono.copyWith(fontSize: 12.5, fontWeight: FontWeight.w700, color: scheme.onSurface)),
                                        Pill(e.configLabel, color: scheme.primary),
                                        if (e.isPublic) const Pill('public', color: Color(0xFF2F8F5B)),
                                      ],
                                    ),
                                    const SizedBox(height: 3),
                                    SelectableText(
                                      value.isEmpty ? '(empty)' : value,
                                      style: KsTheme.mono.copyWith(fontSize: 12, color: scheme.onSurfaceVariant),
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                        );
                      },
                    ),
        ),
      ],
    );
  }
}
