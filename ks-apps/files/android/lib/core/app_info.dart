/// Static application identity and legal attribution.
class AppInfo {
  AppInfo._();

  static const String name = 'KS Files';
  static const String version = '1.0.0';
  static const String buildNumber = '1';
  static const String tagline = 'Offline file manager & Android APK toolkit';
  static const String description =
      'A cross-platform, offline-first file manager with dual-pane browsing, a hex editor, archive tools and a complete Android APK workshop: inspect, edit manifests and resources, disassemble and reassemble Smali, rebuild, sign and verify APKs.';
  static const String packageName = 'ks_files';
  static const String copyright = 'Copyright © 2026 KS Files contributors';
  static const String license = 'MIT License';

  static const String craftAnythingNotice =
      'Format and algorithm research for AXML, ARSC, DEX, PKCS#7 and APK Signature Scheme v1/v2/v3 was informed by Craft Anything (https://github.com/storytold/craft-anything), licensed under Apache-2.0 / MIT. KS Files is an independent implementation and does not include Craft Anything source code, assets or branding. See THIRD_PARTY_NOTICES.md and docs/CRAFT_ANYTHING_REUSE.md.';

  static const String mtManagerNotice =
      'KS Files is inspired by the feature set of advanced Android file managers but is an independent product. It contains no code, assets, icons, branding or resources from MT Manager.';
}

class AppLinks {
  AppLinks._();
  static const String docs = 'docs/';
  static const String privacy = 'Offline by design — KS Files makes no network connections.';
}
