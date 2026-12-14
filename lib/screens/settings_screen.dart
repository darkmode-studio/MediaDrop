import 'package:flutter/material.dart';
import '../services/ytdlp_service.dart';

class SettingsScreen extends StatefulWidget {
  final ThemeMode themeMode;
  final bool autoPaste;
  final ValueChanged<ThemeMode> onThemeChanged;
  final ValueChanged<bool> onAutoPasteChanged;
  const SettingsScreen({
    super.key,
    required this.themeMode,
    required this.autoPaste,
    required this.onThemeChanged,
    required this.onAutoPasteChanged,
  });

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  String _ver = 'Checking...';
  bool _updating = false;
  String? _msg;
  bool _igLoggedIn = false;
  String _igUserId = '';
  bool _igBusy = false;

  @override
  void initState() {
    super.initState();
    _loadVer();
    _loadIgAuth();
  }

  Future<void> _loadVer() async {
    final v = await YtDlpService.getVersion();
    if (mounted) setState(() => _ver = v);
  }

  Future<void> _loadIgAuth() async {
    final st = await YtDlpService.getInstagramAuthStatus();
    if (mounted) {
      setState(() {
        _igLoggedIn = st['loggedIn'] == true;
        _igUserId = (st['userId'] as String?) ?? '';
      });
    }
  }

  Future<void> _toggleIgLogin() async {
    setState(() => _igBusy = true);
    try {
      if (_igLoggedIn) {
        await YtDlpService.logoutInstagram();
      } else {
        await YtDlpService.loginInstagram();
      }
      await _loadIgAuth();
    } finally {
      if (mounted) setState(() => _igBusy = false);
    }
  }

  Future<void> _update() async {
    setState(() {
      _updating = true;
      _msg = null;
    });
    try {
      final res = await YtDlpService.updateYtDlp();
      await _loadVer();
      if (mounted) setState(() => _msg = res);
    } catch (e) {
      if (mounted) setState(() => _msg = 'Update failed: $e');
    } finally {
      if (mounted) setState(() => _updating = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final cardBg = isDark ? const Color(0xFF1A202C) : Colors.white;
    final border = isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0);
    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
        children: [
          Text('Settings', style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700)),
          const SizedBox(height: 18),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(color: cardBg, borderRadius: BorderRadius.circular(18), border: Border.all(color: border)),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Appearance', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                const SizedBox(height: 12),
                SegmentedButton<ThemeMode>(
                  segments: const [
                    ButtonSegment(value: ThemeMode.system, label: Text('System')),
                    ButtonSegment(value: ThemeMode.light, label: Text('Light')),
                    ButtonSegment(value: ThemeMode.dark, label: Text('Dark')),
                  ],
                  selected: {widget.themeMode},
                  onSelectionChanged: (s) => widget.onThemeChanged(s.first),
                ),
                const SizedBox(height: 12),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Auto-paste clipboard links'),
                  value: widget.autoPaste,
                  onChanged: widget.onAutoPasteChanged,
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(color: cardBg, borderRadius: BorderRadius.circular(18), border: Border.all(color: border)),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Instagram Account (Stories & Highlights)', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                const SizedBox(height: 6),
                Text(
                  _igLoggedIn
                      ? (_igUserId.isNotEmpty ? 'Connected (User ID: $_igUserId)' : 'Connected — ready for /s/ highlights & stories')
                      : 'Not connected — sign in to download /s/ highlights & stories',
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(color: _igLoggedIn ? cs.primary : cs.onSurfaceVariant),
                ),
                const SizedBox(height: 12),
                FilledButton.tonalIcon(
                  onPressed: _igBusy ? null : _toggleIgLogin,
                  icon: _igBusy
                      ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                      : Icon(_igLoggedIn ? Icons.logout_rounded : Icons.login_rounded, size: 18),
                  label: Text(_igLoggedIn ? 'Sign out of Instagram' : 'Sign in to Instagram'),
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(color: cardBg, borderRadius: BorderRadius.circular(18), border: Border.all(color: border)),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('On-Device Engine (yt-dlp)', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                const SizedBox(height: 6),
                Text('Installed version: $_ver', style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant)),
                const SizedBox(height: 12),
                FilledButton.tonalIcon(
                  onPressed: _updating ? null : _update,
                  icon: _updating
                      ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                      : const Icon(Icons.system_update_alt_rounded, size: 18),
                  label: Text(_updating ? 'Updating yt-dlp...' : 'Update yt-dlp Engine'),
                ),
                if (_msg != null) ...[
                  const SizedBox(height: 8),
                  Text(_msg!, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.primary)),
                ],
              ],
            ),
          ),
          const SizedBox(height: 14),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(color: cardBg, borderRadius: BorderRadius.circular(18), border: Border.all(color: border)),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('About MediaDrop', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                const SizedBox(height: 6),
                Text(
                  'Version 1.2.0 • Powered by Seal/youtubedl-android 0.17.3 (YouTube & video/audio) + Cobalt-inspired Instagram photo, carousel & story/highlight extractor.',
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
