import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'screens/home_screen.dart';
import 'screens/history_screen.dart';
import 'screens/settings_screen.dart';
import 'services/ytdlp_service.dart';

void main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final prefs = await SharedPreferences.getInstance();
  final savedTheme = prefs.getString('theme_mode') ?? 'system';
  final autoPaste = prefs.getBool('auto_paste') ?? true;
  runApp(MediaDropApp(initialTheme: savedTheme, initialAutoPaste: autoPaste));
}

class MediaDropApp extends StatefulWidget {
  final String initialTheme;
  final bool initialAutoPaste;
  const MediaDropApp({super.key, required this.initialTheme, required this.initialAutoPaste});

  @override
  State<MediaDropApp> createState() => _MediaDropAppState();
}

class _MediaDropAppState extends State<MediaDropApp> {
  late ThemeMode _themeMode;
  late bool _autoPaste;

  @override
  void initState() {
    super.initState();
    _themeMode = _parseTheme(widget.initialTheme);
    _autoPaste = widget.initialAutoPaste;
    YtDlpService.init();
  }

  ThemeMode _parseTheme(String v) =>
      v == 'light' ? ThemeMode.light : v == 'dark' ? ThemeMode.dark : ThemeMode.system;

  Future<void> _updateTheme(ThemeMode mode) async {
    setState(() => _themeMode = mode);
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString('theme_mode', mode == ThemeMode.light ? 'light' : mode == ThemeMode.dark ? 'dark' : 'system');
  }

  Future<void> _updateAutoPaste(bool enabled) async {
    setState(() => _autoPaste = enabled);
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool('auto_paste', enabled);
  }

  @override
  Widget build(BuildContext context) {
    const fluentBlue = Color(0xFF0078D4);
    return MaterialApp(
      title: 'MediaDrop',
      debugShowCheckedModeBanner: false,
      themeMode: _themeMode,
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(seedColor: fluentBlue, brightness: Brightness.light),
        scaffoldBackgroundColor: const Color(0xFFF0F3F9),
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xFFF0F3F9),
          elevation: 0,
          scrolledUnderElevation: 0,
          systemOverlayStyle: SystemUiOverlayStyle.dark,
        ),
      ),
      darkTheme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(seedColor: fluentBlue, brightness: Brightness.dark),
        scaffoldBackgroundColor: const Color(0xFF10141C),
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xFF10141C),
          elevation: 0,
          scrolledUnderElevation: 0,
          systemOverlayStyle: SystemUiOverlayStyle.light,
        ),
      ),
      home: MainShell(
        themeMode: _themeMode,
        autoPaste: _autoPaste,
        onThemeChanged: _updateTheme,
        onAutoPasteChanged: _updateAutoPaste,
      ),
    );
  }
}

class MainShell extends StatefulWidget {
  final ThemeMode themeMode;
  final bool autoPaste;
  final ValueChanged<ThemeMode> onThemeChanged;
  final ValueChanged<bool> onAutoPasteChanged;
  const MainShell({
    super.key,
    required this.themeMode,
    required this.autoPaste,
    required this.onThemeChanged,
    required this.onAutoPasteChanged,
  });

  @override
  State<MainShell> createState() => _MainShellState();
}

class _MainShellState extends State<MainShell> {
  int _idx = 0;
  int _refreshToken = 0;

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final pages = [
      HomeScreen(
        autoPasteEnabled: widget.autoPaste,
        onDownloadCompleted: () => setState(() => _refreshToken++),
      ),
      HistoryScreen(refreshToken: _refreshToken),
      SettingsScreen(
        themeMode: widget.themeMode,
        autoPaste: widget.autoPaste,
        onThemeChanged: widget.onThemeChanged,
        onAutoPasteChanged: widget.onAutoPasteChanged,
      ),
    ];
    return Scaffold(
      body: IndexedStack(index: _idx, children: pages),
      bottomNavigationBar: SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 8, 20, 14),
          child: Container(
            height: 62,
            decoration: BoxDecoration(
              color: isDark ? const Color(0xFF1B212D) : Colors.white,
              borderRadius: BorderRadius.circular(32),
              border: Border.all(color: isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0)),
              boxShadow: [
                BoxShadow(
                  color: Colors.black.withAlpha(isDark ? 70 : 18),
                  blurRadius: 18,
                  offset: const Offset(0, 6),
                ),
              ],
            ),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.spaceEvenly,
              children: [
                _NavPill(icon: Icons.download_rounded, label: 'Drop', selected: _idx == 0, accent: cs.primary, onTap: () => setState(() => _idx = 0)),
                _NavPill(icon: Icons.history_rounded, label: 'History', selected: _idx == 1, accent: cs.primary, onTap: () => setState(() { _idx = 1; _refreshToken++; })),
                _NavPill(icon: Icons.tune_rounded, label: 'Settings', selected: _idx == 2, accent: cs.primary, onTap: () => setState(() => _idx = 2)),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _NavPill extends StatelessWidget {
  final IconData icon;
  final String label;
  final bool selected;
  final Color accent;
  final VoidCallback onTap;
  const _NavPill({required this.icon, required this.label, required this.selected, required this.accent, required this.onTap});

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final fg = selected ? Colors.white : (isDark ? const Color(0xFF9AA7BD) : const Color(0xFF5A6578));
    return GestureDetector(
      onTap: onTap,
      behavior: HitTestBehavior.opaque,
      child: AnimatedContainer(
        duration: const Duration(milliseconds: 200),
        padding: EdgeInsets.symmetric(horizontal: selected ? 20 : 14, vertical: 10),
        decoration: BoxDecoration(
          color: selected ? accent : Colors.transparent,
          borderRadius: BorderRadius.circular(24),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 20, color: fg),
            if (selected) ...[
              const SizedBox(width: 8),
              Text(label, style: TextStyle(color: fg, fontWeight: FontWeight.w600, fontSize: 13.5)),
            ],
          ],
        ),
      ),
    );
  }
}
