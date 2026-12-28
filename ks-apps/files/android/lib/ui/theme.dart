import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

/// KS Files visual identity: deep graphite surfaces, teal/cyan accents and
/// warm amber highlights. Light and dark palettes are intentionally balanced
/// for long file-management sessions and code inspection.
class KsColors {
  KsColors._();

  static const Color teal = Color(0xFF0E8C8C);
  static const Color tealBright = Color(0xFF43D9CE);
  static const Color navy = Color(0xFF0B1622);
  static const Color slate = Color(0xFF131F2D);
  static const Color amber = Color(0xFFF2B451);
  static const Color green = Color(0xFF3BB273);
  static const Color red = Color(0xFFE05D5D);
  static const Color violet = Color(0xFF8C7CF0);
  static const Color blue = Color(0xFF4C9AF5);
}

class KsTheme {
  KsTheme._();

  static ThemeData light() {
    final scheme = ColorScheme.fromSeed(
      seedColor: KsColors.teal,
      brightness: Brightness.light,
    ).copyWith(
      primary: const Color(0xFF0B6F74),
      onPrimary: Colors.white,
      primaryContainer: const Color(0xFFCBEFEC),
      onPrimaryContainer: const Color(0xFF04383B),
      secondary: const Color(0xFF2F6B8F),
      onSecondary: Colors.white,
      secondaryContainer: const Color(0xFFD6E9F7),
      onSecondaryContainer: const Color(0xFF113247),
      tertiary: const Color(0xFFA66A0A),
      surface: const Color(0xFFF7F9FB),
      onSurface: const Color(0xFF121C24),
      surfaceContainerLowest: Colors.white,
      surfaceContainerLow: const Color(0xFFF1F5F8),
      surfaceContainer: const Color(0xFFEAF0F5),
      surfaceContainerHigh: const Color(0xFFE2EAF1),
      surfaceContainerHighest: const Color(0xFFD9E3EC),
      outline: const Color(0xFF9AAAB9),
      outlineVariant: const Color(0xFFD3DEE7),
      error: const Color(0xFFB3261E),
    );
    return _base(scheme, Brightness.light);
  }

  static ThemeData dark() {
    final scheme = ColorScheme.fromSeed(
      seedColor: KsColors.tealBright,
      brightness: Brightness.dark,
    ).copyWith(
      primary: KsColors.tealBright,
      onPrimary: const Color(0xFF00312F),
      primaryContainer: const Color(0xFF0C4A4A),
      onPrimaryContainer: const Color(0xFFB8F4EF),
      secondary: const Color(0xFF7CC4F2),
      onSecondary: const Color(0xFF05283D),
      secondaryContainer: const Color(0xFF173A52),
      onSecondaryContainer: const Color(0xFFCDE9FC),
      tertiary: KsColors.amber,
      onTertiary: const Color(0xFF3A2600),
      surface: const Color(0xFF0C141D),
      onSurface: const Color(0xFFE3EBF2),
      surfaceContainerLowest: const Color(0xFF080E15),
      surfaceContainerLow: const Color(0xFF101A25),
      surfaceContainer: const Color(0xFF142130),
      surfaceContainerHigh: const Color(0xFF1A2A3B),
      surfaceContainerHighest: const Color(0xFF213447),
      outline: const Color(0xFF54687C),
      outlineVariant: const Color(0xFF27394B),
      error: const Color(0xFFFF8A80),
      onError: const Color(0xFF4B0A08),
    );
    return _base(scheme, Brightness.dark);
  }

  static ThemeData _base(ColorScheme scheme, Brightness brightness) {
    final dark = brightness == Brightness.dark;
    final base = ThemeData(
      useMaterial3: true,
      brightness: brightness,
      colorScheme: scheme,
      scaffoldBackgroundColor: scheme.surface,
      visualDensity: VisualDensity.standard,
      splashFactory: InkSparkle.splashFactory,
    );
    final textTheme = base.textTheme.apply(
      bodyColor: scheme.onSurface,
      displayColor: scheme.onSurface,
    ).copyWith(
      titleLarge: base.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700, letterSpacing: -0.2),
      titleMedium: base.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w600),
      titleSmall: base.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600),
      labelLarge: base.textTheme.labelLarge?.copyWith(fontWeight: FontWeight.w600, letterSpacing: 0.1),
    );
    final shape = RoundedRectangleBorder(borderRadius: BorderRadius.circular(12));
    return base.copyWith(
      textTheme: textTheme,
      appBarTheme: AppBarTheme(
        backgroundColor: scheme.surface,
        foregroundColor: scheme.onSurface,
        elevation: 0,
        scrolledUnderElevation: 0,
        centerTitle: false,
      ),
      cardTheme: CardThemeData(
        color: scheme.surfaceContainerLow,
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(16),
          side: BorderSide(color: scheme.outlineVariant.withValues(alpha: dark ? 0.65 : 0.9)),
        ),
      ),
      dividerTheme: DividerThemeData(
        color: scheme.outlineVariant.withValues(alpha: dark ? 0.55 : 0.8),
        thickness: 1,
        space: 1,
      ),
      inputDecorationTheme: InputDecorationTheme(
        isDense: true,
        filled: true,
        fillColor: scheme.surfaceContainerLow,
        contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: BorderSide(color: scheme.outlineVariant),
        ),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: BorderSide(color: scheme.outlineVariant),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: BorderSide(color: scheme.primary, width: 1.6),
        ),
        errorBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: BorderSide(color: scheme.error),
        ),
        labelStyle: TextStyle(color: scheme.onSurfaceVariant),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          shape: shape,
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
          textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 14),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          shape: shape,
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 13),
          side: BorderSide(color: scheme.outline.withValues(alpha: 0.7)),
          textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 14),
        ),
      ),
      textButtonTheme: TextButtonThemeData(
        style: TextButton.styleFrom(shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(9))),
      ),
      iconButtonTheme: IconButtonThemeData(
        style: IconButton.styleFrom(
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        ),
      ),
      chipTheme: ChipThemeData(
        backgroundColor: scheme.surfaceContainer,
        selectedColor: scheme.primaryContainer,
        labelStyle: TextStyle(color: scheme.onSurface, fontSize: 12.5, fontWeight: FontWeight.w500),
        side: BorderSide(color: scheme.outlineVariant),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(9)),
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
        visualDensity: VisualDensity.compact,
      ),
      listTileTheme: ListTileThemeData(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 2),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: scheme.surfaceContainerLow,
        surfaceTintColor: Colors.transparent,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        titleTextStyle: textTheme.titleLarge?.copyWith(fontSize: 20),
      ),
      snackBarTheme: SnackBarThemeData(
        behavior: SnackBarBehavior.floating,
        backgroundColor: dark ? const Color(0xFF1E3042) : const Color(0xFF18313B),
        contentTextStyle: const TextStyle(color: Colors.white, fontSize: 13.5),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        insetPadding: const EdgeInsets.all(16),
      ),
      navigationRailTheme: NavigationRailThemeData(
        backgroundColor: dark ? const Color(0xFF0A1118) : Colors.white,
        selectedIconTheme: IconThemeData(color: scheme.primary),
        unselectedIconTheme: IconThemeData(color: scheme.onSurfaceVariant),
        selectedLabelTextStyle: TextStyle(color: scheme.primary, fontWeight: FontWeight.w700, fontSize: 13),
        unselectedLabelTextStyle: TextStyle(color: scheme.onSurfaceVariant, fontWeight: FontWeight.w500, fontSize: 13),
        indicatorColor: scheme.primaryContainer.withValues(alpha: dark ? 0.9 : 0.85),
        indicatorShape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
      ),
      navigationBarTheme: NavigationBarThemeData(
        backgroundColor: dark ? const Color(0xFF0A1118) : Colors.white,
        indicatorColor: scheme.primaryContainer,
        height: 66,
        labelTextStyle: WidgetStateProperty.resolveWith((states) {
          final selected = states.contains(WidgetState.selected);
          return TextStyle(
            fontSize: 11.5,
            fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
            color: selected ? scheme.primary : scheme.onSurfaceVariant,
          );
        }),
      ),
      tooltipTheme: TooltipThemeData(
        waitDuration: const Duration(milliseconds: 450),
        decoration: BoxDecoration(
          color: dark ? const Color(0xFF263A4D) : const Color(0xFF21323F),
          borderRadius: BorderRadius.circular(8),
        ),
        textStyle: const TextStyle(color: Colors.white, fontSize: 12),
      ),
      progressIndicatorTheme: ProgressIndicatorThemeData(color: scheme.primary),
      scrollbarTheme: ScrollbarThemeData(
        thickness: WidgetStateProperty.all(8),
        radius: const Radius.circular(8),
        thumbColor: WidgetStateProperty.all(scheme.outline.withValues(alpha: 0.5)),
      ),
      pageTransitionsTheme: const PageTransitionsTheme(
        builders: {
          TargetPlatform.android: PredictiveBackPageTransitionsBuilder(),
          TargetPlatform.iOS: CupertinoPageTransitionsBuilder(),
          TargetPlatform.macOS: CupertinoPageTransitionsBuilder(),
          TargetPlatform.windows: FadeForwardsPageTransitionsBuilder(),
          TargetPlatform.linux: FadeForwardsPageTransitionsBuilder(),
        },
      ),
    );
  }

  static const TextStyle mono = TextStyle(
    fontFamily: 'monospace',
    fontFamilyFallback: ['Menlo', 'Consolas', 'DejaVu Sans Mono'],
    fontSize: 12.5,
    height: 1.35,
  );

  static TextStyle monoStyle(BuildContext context, {double size = 12.5, Color? color, FontWeight? weight}) {
    return mono.copyWith(
      fontSize: size,
      color: color ?? Theme.of(context).colorScheme.onSurface,
      fontWeight: weight,
    );
  }

  static Color accentForType(String kind) {
    switch (kind) {
      case 'teal':
        return KsColors.teal;
      case 'amber':
        return KsColors.amber;
      case 'green':
        return KsColors.green;
      case 'red':
        return KsColors.red;
      case 'violet':
        return KsColors.violet;
      case 'blue':
        return KsColors.blue;
      default:
        return KsColors.teal;
    }
  }
}

const SystemUiOverlayStyle ksSystemOverlayStyle = SystemUiOverlayStyle(
  statusBarColor: Colors.transparent,
  systemNavigationBarColor: Colors.transparent,
);
