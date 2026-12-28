import 'package:material_ui/material_ui.dart';

import '../../core/apk/apk_project.dart';
import '../../core/dex/dex_file.dart';
import '../../core/dex/dex_smali.dart';
import '../../ui/theme.dart';
import '../../ui/widgets.dart';

class ApkDexTab extends StatefulWidget {
  const ApkDexTab({
    super.key,
    required this.project,
    required this.revision,
    required this.onChanged,
  });

  final ApkProject project;
  final int revision;
  final VoidCallback onChanged;

  @override
  State<ApkDexTab> createState() => _ApkDexTabState();
}

class _ApkDexTabState extends State<ApkDexTab> {
  final TextEditingController _classSearch = TextEditingController();
  final TextEditingController _body = TextEditingController();
  String _query = '';
  String? _dexName;
  int? _classIndex;
  int? _editingMethodIdx;
  String _view = 'methods';
  String _bodyBaseline = '';
  String? _applyError;

  @override
  void initState() {
    super.initState();
    _sync();
  }

  @override
  void didUpdateWidget(covariant ApkDexTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.project != widget.project || oldWidget.revision != widget.revision) {
      _sync();
    }
  }

  @override
  void dispose() {
    _classSearch.dispose();
    _body.dispose();
    super.dispose();
  }

  DexFile? get _dex => _dexName == null ? null : widget.project.dex(_dexName!);

  void _sync() {
    final names = widget.project.dexNames;
    if (_dexName == null || !names.contains(_dexName)) {
      _dexName = names.isEmpty ? null : names.first;
      _classIndex = null;
      _editingMethodIdx = null;
    }
    final dex = _dex;
    if (dex != null && (_classIndex == null || _classIndex! >= dex.classes.length)) {
      _classIndex = null;
      _editingMethodIdx = null;
    }
    _reloadBodyFromSelection();
  }

  DexClassDef? _selectedClass(DexFile dex) {
    final i = _classIndex;
    if (i == null || i < 0 || i >= dex.classes.length) return null;
    return dex.classes[i];
  }

  DexEncodedMethod? _editingMethod(DexFile dex) {
    final cls = _selectedClass(dex);
    final idx = _editingMethodIdx;
    if (cls == null || idx == null) return null;
    for (final m in cls.allMethods) {
      if (m.methodIdx == idx) return m;
    }
    return null;
  }

  void _reloadBodyFromSelection() {
    _applyError = null;
    final dex = _dex;
    if (dex == null) {
      _body.text = '';
      _bodyBaseline = '';
      return;
    }
    final method = _editingMethod(dex);
    if (method == null) {
      _body.text = '';
      _bodyBaseline = '';
      return;
    }
    if (method.code == null) {
      _body.text = '';
      _bodyBaseline = '';
      return;
    }
    final text = disassembleSmaliMethodBody(dex, method);
    _body.text = text;
    _bodyBaseline = text;
  }

  void _selectMethod(DexEncodedMethod m) {
    setState(() {
      _editingMethodIdx = m.methodIdx;
      _reloadBodyFromSelection();
    });
  }

  Future<void> _applyBody() async {
    final dex = _dex;
    if (dex == null || _dexName == null) return;
    final method = _editingMethod(dex);
    if (method == null) return;
    final err = applySmaliMethodBody(dex, method, _body.text);
    if (err != null) {
      // Restore a clean parsed DEX so partial mutations (e.g. interned
      // strings) never leak into the project.
      final fresh = widget.project.reloadDex(_dexName!);
      setState(() {
        _applyError = err;
        if (fresh != null) _reloadBodyFromSelection();
      });
      if (mounted) {
        await showMessageDialog(context, title: 'Smali was not applied', message: err, error: true);
      }
      return;
    }
    widget.project.saveDex(_dexName!, dex);
    widget.onChanged();
    if (!mounted) return;
    setState(() {
      _applyError = null;
      _reloadBodyFromSelection();
    });
    showKsSnack(context, 'Method body reassembled and saved to $_dexName');
  }

  Future<void> _addString() async {
    final dex = _dex;
    if (dex == null || _dexName == null) return;
    final value = await showTextInputDialog(
      context,
      title: 'Add string literal',
      message: 'Adds a string to the DEX string pool, keeps it sorted and remaps every existing string reference. Reference it from Smali with const-string or const-string/jumbo.',
      label: 'String value',
      confirmLabel: 'Add string',
      validator: (v) => v.isEmpty ? 'String must not be empty' : null,
    );
    if (value == null || !mounted) return;
    final current = _dex;
    if (current == null) return;
    try {
      final map = current.addStrings([value]);
      widget.project.saveDex(_dexName!, current);
      widget.onChanged();
      if (mounted) showKsSnack(context, 'Added string at index ${map[value]}');
    } catch (e) {
      if (mounted) await showMessageDialog(context, title: 'Could not add string', message: '$e', error: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final names = widget.project.dexNames;
    if (names.isEmpty) {
      return const EmptyState(
        icon: Icons.memory_rounded,
        title: 'No DEX bytecode',
        message: 'This APK does not contain classes.dex files.',
      );
    }
    final dex = _dex;
    final parseError = _dexName == null ? null : widget.project.parseErrorFor(_dexName!);
    final cls = dex == null ? null : _selectedClass(dex);
    final editingMethod = dex == null ? null : _editingMethod(dex);
    final wide = MediaQuery.sizeOf(context).width >= 960;

    Widget classList() {
      final filtered = <int>[];
      if (dex != null) {
        final q = _query.trim().toLowerCase();
        for (var i = 0; i < dex.classes.length; i++) {
          final c = dex.classes[i];
          final name = dex.typeName(c.classIdx);
          if (q.isEmpty || name.toLowerCase().contains(q)) filtered.add(i);
        }
      }
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(10, 10, 10, 6),
            child: TextField(
              controller: _classSearch,
              onChanged: (v) => setState(() => _query = v),
              decoration: InputDecoration(
                hintText: 'Filter classes…',
                prefixIcon: const Icon(Icons.search_rounded, size: 17),
                suffixIcon: _query.isEmpty
                    ? null
                    : IconButton(
                        icon: const Icon(Icons.close_rounded, size: 16),
                        onPressed: () {
                          _classSearch.clear();
                          setState(() => _query = '');
                        },
                      ),
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 2),
            child: Text(
              '${filtered.length} of ${dex?.classes.length ?? 0} classes',
              style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
            ),
          ),
          Expanded(
            child: dex == null
                ? const SizedBox.shrink()
                : filtered.isEmpty
                    ? const EmptyState(compact: true, icon: Icons.search_off_rounded, title: 'No matching classes')
                    : ListView.builder(
                        padding: const EdgeInsets.fromLTRB(6, 4, 6, 10),
                        itemCount: filtered.length,
                        itemExtent: 50,
                        itemBuilder: (ctx, i) {
                          final idx = filtered[i];
                          final c = dex.classes[idx];
                          final name = dex.typeName(c.classIdx);
                          final selected = _classIndex == idx;
                          final source = c.sourceFileIdx >= 0 && c.sourceFileIdx < dex.strings.length ? dex.strings[c.sourceFileIdx] : null;
                          return Padding(
                            padding: const EdgeInsets.symmetric(vertical: 1.5),
                            child: Material(
                              color: selected ? scheme.primaryContainer.withValues(alpha: 0.8) : scheme.surfaceContainerLowest,
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(9),
                                side: BorderSide(color: selected ? scheme.primary.withValues(alpha: 0.5) : scheme.outlineVariant),
                              ),
                              child: InkWell(
                                borderRadius: BorderRadius.circular(9),
                                onTap: () => setState(() {
                                  _classIndex = idx;
                                  _editingMethodIdx = null;
                                  _view = 'methods';
                                  _reloadBodyFromSelection();
                                }),
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    mainAxisAlignment: MainAxisAlignment.center,
                                    children: [
                                      Text(name, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w700, color: scheme.onSurface)),
                                      const SizedBox(height: 2),
                                      Text(
                                        '${c.allMethods.length} methods${source != null ? ' · $source' : ''}',
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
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

    Widget buildMethodList(BuildContext context, DexFile dex, List<DexEncodedMethod> methods) {
      if (methods.isEmpty) {
        return const EmptyState(compact: true, icon: Icons.functions_rounded, title: 'No methods', message: 'This class declares no methods.');
      }
      return ListView.builder(
        padding: const EdgeInsets.fromLTRB(10, 8, 10, 12),
        itemCount: methods.length,
        itemExtent: 54,
        itemBuilder: (ctx, i) {
          final m = methods[i];
          final ref = dex.methodRef(m.methodIdx);
          final hasCode = m.code != null;
          return Padding(
            padding: const EdgeInsets.symmetric(vertical: 2),
            child: Material(
              color: scheme.surfaceContainerLowest,
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(9), side: BorderSide(color: scheme.outlineVariant)),
              child: InkWell(
                borderRadius: BorderRadius.circular(9),
                onTap: () => _selectMethod(m),
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                  child: Row(
                    children: [
                      Icon(hasCode ? Icons.code_rounded : Icons.block_rounded, size: 17, color: hasCode ? scheme.primary : scheme.onSurfaceVariant),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Text(ref, maxLines: 1, overflow: TextOverflow.ellipsis, style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w600, color: scheme.onSurface)),
                            Text(
                              '${dexMethodAccessFlags(m.accessFlags)}${hasCode ? ' · ${m.code!.insns.length} insns' : ' · no code'}',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
                            ),
                          ],
                        ),
                      ),
                      const Icon(Icons.chevron_right_rounded, size: 18),
                    ],
                  ),
                ),
              ),
            ),
          );
        },
      );
    }

    Widget buildMethodEditor(BuildContext context, DexFile dex, DexEncodedMethod method) {
      final hasCode = method.code != null;
      final dirty = hasCode && _body.text != _bodyBaseline;
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.fromLTRB(10, 7, 10, 7),
            decoration: BoxDecoration(
              color: scheme.surfaceContainer,
              border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    IconButton(
                      tooltip: 'Back to methods',
                      visualDensity: VisualDensity.compact,
                      onPressed: () => setState(() {
                        _editingMethodIdx = null;
                        _applyError = null;
                        _reloadBodyFromSelection();
                      }),
                      icon: const Icon(Icons.arrow_back_rounded, size: 19),
                    ),
                    Expanded(
                      child: SelectableText(
                        dex.methodRef(method.methodIdx),
                        style: KsTheme.mono.copyWith(fontSize: 12, fontWeight: FontWeight.w700, color: scheme.onSurface),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Pill(dexMethodAccessFlags(method.accessFlags), color: scheme.primary),
                    if (dirty) const Pill('Unsaved body edits', color: Color(0xFFC27C0E)),
                    if (!hasCode) const Pill('No code item', color: Color(0xFF6B7C8F)),
                    const SizedBox(width: 2),
                    if (hasCode) ...[
                      OutlinedButton.icon(
                        onPressed: () {
                          setState(() {
                            _body.text = _bodyBaseline;
                            _applyError = null;
                          });
                        },
                        icon: const Icon(Icons.undo_rounded, size: 15),
                        label: const Text('Revert'),
                      ),
                      FilledButton.icon(
                        onPressed: dirty ? _applyBody : null,
                        icon: const Icon(Icons.build_circle_outlined, size: 17),
                        label: const Text('Apply & reassemble'),
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
          if (_applyError != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
              child: BannerNote(message: _applyError!, icon: Icons.error_outline_rounded, color: scheme.error),
            ),
          Expanded(
            child: !hasCode
                ? const EmptyState(
                    compact: true,
                    icon: Icons.block_rounded,
                    title: 'No code item',
                    message: 'Abstract and native methods have no Dalvik bytecode to edit.',
                  )
                : Padding(
                    padding: const EdgeInsets.all(10),
                    child: Container(
                      decoration: BoxDecoration(
                        color: scheme.surfaceContainerLowest,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(color: scheme.outlineVariant),
                      ),
                      child: TextField(
                        controller: _body,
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
                          contentPadding: EdgeInsets.all(12),
                        ),
                      ),
                    ),
                  ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 0, 12, 8),
            child: Text(
              'Edit the method body Smali (registers, labels, instructions, payloads). Instructions must remain valid Dalvik; new string literals are added to the pool automatically.',
              style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
            ),
          ),
        ],
      );
    }
    Widget classDetails() {
      if (dex == null || cls == null) {
        return const EmptyState(
          icon: Icons.touch_app_rounded,
          title: 'Select a class',
          message: 'Choose a class from the list to inspect its Smali and edit method bodies.',
        );
      }
      final methods = cls.allMethods.toList();
      final className = dex.typeName(cls.classIdx);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.fromLTRB(12, 8, 10, 8),
            decoration: BoxDecoration(
              color: scheme.surfaceContainerLow,
              border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    if (!wide)
                      IconButton(
                        tooltip: 'All classes',
                        onPressed: () => setState(() {
                          _classIndex = null;
                          _editingMethodIdx = null;
                          _reloadBodyFromSelection();
                        }),
                        icon: const Icon(Icons.arrow_back_rounded, size: 19),
                      ),
                    Expanded(
                      child: SelectableText(
                        className,
                        maxLines: 2,
                        style: KsTheme.mono.copyWith(fontSize: 12.5, fontWeight: FontWeight.w700, color: scheme.onSurface),
                      ),
                    ),
                    const SizedBox(width: 6),
                    SegmentedButton<String>(
                      showSelectedIcon: false,
                      segments: const [
                        ButtonSegment(value: 'methods', label: Text('Methods')),
                        ButtonSegment(value: 'class', label: Text('Class Smali')),
                      ],
                      selected: {_view},
                      onSelectionChanged: (s) => setState(() => _view = s.first),
                    ),
                  ],
                ),
                const SizedBox(height: 5),
                Wrap(
                  spacing: 6,
                  runSpacing: 4,
                  children: [
                    Pill(dexClassAccessFlags(cls.accessFlags), color: scheme.primary),
                    if (cls.superclassIdx != dexNoIndex) Pill('extends ${dex.typeName(cls.superclassIdx)}', color: const Color(0xFF4C6FBF)),
                    Pill('${methods.length} methods', color: const Color(0xFF6B7C8F)),
                  ],
                ),
              ],
            ),
          ),
          Expanded(
            child: _view == 'class'
                ? Padding(
                    padding: const EdgeInsets.all(10),
                    child: CopyableCode(disassembleSmaliClass(dex, cls)),
                  )
                : editingMethod != null
                    ? buildMethodEditor(context, dex, editingMethod)
                    : buildMethodList(context, dex, methods),
          ),
        ],
      );
    }


    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerLow,
            border: Border(bottom: BorderSide(color: scheme.outlineVariant)),
          ),
          child: Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              SizedBox(
                width: 190,
                child: DropdownButtonFormField<String>(
                  key: ValueKey('dex-$_dexName'),
                  initialValue: _dexName,
                  isDense: true,
                  decoration: const InputDecoration(labelText: 'DEX file'),
                  items: [for (final n in names) DropdownMenuItem(value: n, child: Text(n, style: KsTheme.mono))],
                  onChanged: (v) {
                    if (v == null) return;
                    setState(() {
                      _dexName = v;
                      _classIndex = null;
                      _editingMethodIdx = null;
                      _view = 'methods';
                      _sync();
                    });
                  },
                ),
              ),
              if (dex != null) ...[
                Pill('${dex.classes.length} classes', color: scheme.primary),
                Pill('${dex.methods.length} method refs', color: const Color(0xFF4C6FBF)),
                Pill('${dex.strings.length} strings', color: const Color(0xFF6B7C8F)),
              ],
              OutlinedButton.icon(
                onPressed: dex == null ? null : _addString,
                icon: const Icon(Icons.add_rounded, size: 16),
                label: const Text('Add string'),
              ),
            ],
          ),
        ),
        Expanded(
          child: dex == null
              ? EmptyState(
                  icon: Icons.error_outline_rounded,
                  title: 'Unable to parse $_dexName',
                  message: parseError?.toString() ?? 'Unsupported or corrupted DEX file.',
                )
              : Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (wide) ...[
                      SizedBox(width: 340, child: classList()),
                      VerticalDivider(width: 1, color: scheme.outlineVariant),
                    ],
                    Expanded(
                      child: (!wide && cls == null) ? classList() : classDetails(),
                    ),
                  ],
                ),
        ),
      ],
    );
  }
}
