import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:share_plus/share_plus.dart';
import '../models/media_item.dart';
import '../services/history_db.dart';
import '../services/ytdlp_service.dart';

class HomeScreen extends StatefulWidget {
  final bool autoPasteEnabled;
  final VoidCallback onDownloadCompleted;
  const HomeScreen({super.key, required this.autoPasteEnabled, required this.onDownloadCompleted});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with WidgetsBindingObserver {
  final _urlCtrl = TextEditingController();
  String _mode = 'best_mp4';
  bool _fetching = false;
  bool _downloading = false;
  double _progress = 0.0;
  String _status = '';
  String? _error;
  MediaInfo? _preview;
  DownloadOutcome? _lastSaved;
  String? _lastAuto;
  StreamSubscription<DownloadProgress>? _sub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _sub = YtDlpService.progressStream.listen((evt) {
      if (!mounted || !_downloading) return;
      setState(() {
        if (evt.progress >= 0) _progress = evt.progress / 100.0;
        final pct = evt.progress.toStringAsFixed(0);
        if (evt.line.isNotEmpty && evt.progress <= 0) {
          _status = evt.line;
        } else {
          _status = evt.etaSeconds > 0
              ? 'Downloading $pct% • ETA ${evt.etaSeconds}s'
              : (evt.progress > 0 ? 'Downloading $pct%' : _status);
        }
      });
    });
    _checkShared();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _sub?.cancel();
    _urlCtrl.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _checkShared();
      if (widget.autoPasteEnabled) _tryAutoPaste();
    }
  }

  Future<void> _checkShared() async {
    final shared = await YtDlpService.getSharedUrl();
    final url = shared != null ? _extractUrl(shared) : null;
    if (url != null && mounted) {
      setState(() {
        _urlCtrl.text = url;
        _preview = null;
        _error = null;
        _lastSaved = null;
      });
    }
  }

  Future<void> _tryAutoPaste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final url = _extractUrl((data?.text ?? '').trim());
    if (url != null && url != _lastAuto && url != _urlCtrl.text.trim()) {
      _lastAuto = url;
      if (mounted) {
        setState(() {
          _urlCtrl.text = url;
          _preview = null;
          _error = null;
          _lastSaved = null;
        });
      }
    }
  }

  Future<void> _paste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final raw = (data?.text ?? '').trim();
    final url = _extractUrl(raw) ?? raw;
    if (url.isEmpty) return;
    setState(() {
      _urlCtrl.text = url;
      _error = null;
      _preview = null;
      _lastSaved = null;
    });
  }

  String? _extractUrl(String s) {
    final raw = RegExp(r'https?://[^\s]+').firstMatch(s)?.group(0);
    if (raw == null) return null;
    return raw.replaceFirst(RegExp(r"""[\)\].,!?"';:]+$"""), '');
  }

  String _platform(String url) {
    final u = url.toLowerCase();
    if (u.contains('tiktok')) return 'TikTok';
    if (u.contains('instagram') || u.contains('instagr.am')) return 'Instagram';
    if (u.contains('facebook') || u.contains('fb.watch')) return 'Facebook';
    if (u.contains('youtube') || u.contains('youtu.be')) return 'YouTube';
    if (u.contains('x.com') || u.contains('twitter.com')) return 'X / Twitter';
    return 'Direct Link';
  }

  Future<void> _fetchInfo() async {
    final url = _extractUrl(_urlCtrl.text.trim());
    if (url == null) {
      setState(() => _error = 'Please paste a valid http:// or https:// link.');
      return;
    }
    FocusScope.of(context).unfocus();
    setState(() {
      _fetching = true;
      _error = null;
      _preview = null;
    });
    try {
      final info = await YtDlpService.fetchInfo(url);
      if (mounted) setState(() => _preview = info);
    } on PlatformException catch (e) {
      if (mounted) setState(() => _error = e.message ?? e.code);
    } catch (e) {
      if (mounted) setState(() => _error = e.toString());
    } finally {
      if (mounted) setState(() => _fetching = false);
    }
  }

  Future<void> _download() async {
    final url = _extractUrl(_urlCtrl.text.trim());
    if (url == null) {
      setState(() => _error = 'Please paste a valid media link first.');
      return;
    }
    FocusScope.of(context).unfocus();
    setState(() {
      _downloading = true;
      _progress = 0.0;
      _status = 'Extracting media on device...';
      _error = null;
      _lastSaved = null;
    });
    try {
      final out = await YtDlpService.download(url: url, mode: _mode);
      for (final saved in out.files) {
        await HistoryDb.insert(DownloadRecord(
          title: saved.title.isNotEmpty ? saved.title : (_preview?.title ?? out.title),
          sourceUrl: url,
          filePath: saved.filePath,
          platform: _preview?.platform ?? out.platform,
          format: saved.format,
          thumbnail: _preview?.thumbnail ?? out.thumbnail,
          fileSizeBytes: saved.fileSizeBytes,
          createdAt: DateTime.now().millisecondsSinceEpoch,
        ));
      }
      widget.onDownloadCompleted();
      if (mounted) {
        final count = out.files.length;
        final folderLabel = (out.hasPhoto && out.hasVideo)
            ? 'Pictures/MediaDrop & Downloads/MediaDrop'
            : (out.hasPhoto ? 'Pictures/MediaDrop' : 'Downloads/MediaDrop');
        setState(() {
          _progress = 1.0;
          _status = count > 1 ? 'Saved $count items to $folderLabel' : 'Saved to $folderLabel';
          _lastSaved = out;
        });
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          behavior: SnackBarBehavior.floating,
          content: Text(count > 1 ? 'Saved $count items (${out.displayName}...)' : 'Saved: ${out.displayName}'),
          action: SnackBarAction(
            label: 'Share',
            onPressed: () {
              final paths = out.files.map((f) => f.filePath).where((p) => p.isNotEmpty).map((p) => XFile(p)).toList();
              if (paths.isNotEmpty) Share.shareXFiles(paths);
            },
          ),
        ));
      }
    } on PlatformException catch (e) {
      if (mounted) setState(() => _error = e.message ?? e.code);
    } catch (e) {
      if (mounted) setState(() => _error = e.toString());
    } finally {
      if (mounted) setState(() => _downloading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final cardBg = isDark ? const Color(0xFF1A202C) : Colors.white;
    final border = isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0);
    final urlText = _urlCtrl.text.trim();
    final hasUrl = _extractUrl(urlText) != null;

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.fromLTRB(20, 18, 20, 28),
        children: [
          Row(
            children: [
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  gradient: const LinearGradient(colors: [Color(0xFF00A4EF), Color(0xFF0078D4)]),
                  borderRadius: BorderRadius.circular(14),
                ),
                child: const Icon(Icons.download_rounded, color: Colors.white, size: 24),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'MediaDrop',
                      style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
                    ),
                    Text(
                      'Instagram Photos + YouTube Videos',
                      style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                decoration: BoxDecoration(
                  color: cs.primaryContainer,
                  borderRadius: BorderRadius.circular(999),
                ),
                child: Text(
                  'v1.3.0',
                  style: TextStyle(
                    color: cs.onPrimaryContainer,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 18),
          Container(
            padding: const EdgeInsets.all(18),
            decoration: BoxDecoration(
              color: cardBg,
              borderRadius: BorderRadius.circular(22),
              border: Border.all(color: border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Text('Media Link', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                    const Spacer(),
                    if (hasUrl)
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                        decoration: BoxDecoration(color: cs.primary.withAlpha(28), borderRadius: BorderRadius.circular(20)),
                        child: Text(_platform(urlText), style: TextStyle(color: cs.primary, fontSize: 11.5, fontWeight: FontWeight.w600)),
                      ),
                  ],
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: _urlCtrl,
                  onChanged: (_) => setState(() {
                    _preview = null;
                    _error = null;
                    _lastSaved = null;
                  }),
                  keyboardType: TextInputType.url,
                  decoration: InputDecoration(
                    hintText: 'Paste Instagram photo/carousel/reel or YouTube URL',
                    filled: true,
                    fillColor: isDark ? const Color(0xFF121721) : const Color(0xFFF4F7FC),
                    border: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                    enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                    suffixIcon: urlText.isNotEmpty
                        ? IconButton(
                            icon: const Icon(Icons.close_rounded, size: 20),
                            onPressed: () => setState(() {
                              _urlCtrl.clear();
                              _preview = null;
                              _error = null;
                              _lastSaved = null;
                            }),
                          )
                        : IconButton(icon: const Icon(Icons.content_paste_rounded, size: 20), onPressed: _paste),
                  ),
                ),
                const SizedBox(height: 14),
                Text('Output Format', style: Theme.of(context).textTheme.labelMedium?.copyWith(color: cs.onSurfaceVariant)),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    _FormatChip(
                      label: 'Original MKV',
                      hint: 'Max res / HDR',
                      icon: Icons.high_quality_rounded,
                      selected: _mode == 'best_mkv',
                      onTap: () => setState(() => _mode = 'best_mkv'),
                    ),
                    _FormatChip(
                      label: 'Best MP4',
                      hint: 'Compatible',
                      icon: Icons.hd_rounded,
                      selected: _mode == 'best_mp4',
                      onTap: () => setState(() => _mode = 'best_mp4'),
                    ),
                    _FormatChip(
                      label: '720p MP4',
                      hint: 'Smaller file',
                      icon: Icons.sd_rounded,
                      selected: _mode == 'hd_720',
                      onTap: () => setState(() => _mode = 'hd_720'),
                    ),
                    _FormatChip(
                      label: 'Orig Audio',
                      hint: 'Opus / M4A',
                      icon: Icons.graphic_eq_rounded,
                      selected: _mode == 'audio_orig',
                      onTap: () => setState(() => _mode = 'audio_orig'),
                    ),
                    _FormatChip(
                      label: 'Audio MP3',
                      hint: 'Compatible',
                      icon: Icons.music_note_rounded,
                      selected: _mode == 'audio_mp3',
                      onTap: () => setState(() => _mode = 'audio_mp3'),
                    ),
                    _FormatChip(
                      label: 'IG Photos',
                      hint: 'Images/carousel',
                      icon: Icons.photo_library_rounded,
                      selected: _mode == 'photo',
                      onTap: () => setState(() => _mode = 'photo'),
                    ),
                  ],
                ),
                const SizedBox(height: 16),
                Row(
                  children: [
                    OutlinedButton.icon(
                      onPressed: (_fetching || _downloading) ? null : _fetchInfo,
                      icon: _fetching
                          ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                          : const Icon(Icons.preview_rounded, size: 18),
                      label: const Text('Preview'),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: FilledButton.icon(
                        onPressed: (_downloading || _fetching) ? null : _download,
                        icon: _downloading
                            ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
                            : const Icon(Icons.download_rounded, size: 19),
                        label: Text(_downloading ? 'Downloading...' : 'Download'),
                      ),
                    ),
                  ],
                ),
                if (_downloading || _status.isNotEmpty) ...[
                  const SizedBox(height: 14),
                  ClipRRect(
                    borderRadius: BorderRadius.circular(8),
                    child: LinearProgressIndicator(
                      value: _downloading && _progress <= 0 ? null : _progress,
                      minHeight: 8,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          _status,
                          style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant),
                        ),
                      ),
                      if (_progress > 0)
                        Text(
                          '${(_progress * 100).round()}%',
                          style: TextStyle(color: cs.primary, fontWeight: FontWeight.w700, fontSize: 12),
                        ),
                    ],
                  ),
                ],
                if (_lastSaved != null && _lastSaved!.filePath.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: cs.primary.withAlpha(20),
                      borderRadius: BorderRadius.circular(14),
                      border: Border.all(color: cs.primary.withAlpha(65)),
                    ),
                    child: Row(
                      children: [
                        Icon(Icons.check_circle_rounded, color: cs.primary, size: 20),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            _lastSaved!.files.length > 1
                                ? '${_lastSaved!.files.length} items saved (${_lastSaved!.displayName})'
                                : _lastSaved!.displayName,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
                          ),
                        ),
                        TextButton(
                          onPressed: () => YtDlpService.openFile(_lastSaved!.filePath),
                          child: const Text('Open'),
                        ),
                        IconButton(
                          tooltip: 'Share',
                          icon: const Icon(Icons.share_rounded, size: 19),
                          onPressed: () {
                            final paths = _lastSaved!.files
                                .map((f) => f.filePath)
                                .where((p) => p.isNotEmpty)
                                .map((p) => XFile(p))
                                .toList();
                            if (paths.isNotEmpty) Share.shareXFiles(paths);
                          },
                        ),
                      ],
                    ),
                  ),
                ],
                if (_error != null) ...[
                  const SizedBox(height: 12),
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(color: cs.errorContainer, borderRadius: BorderRadius.circular(12)),
                    child: Text(_error!, style: TextStyle(color: cs.onErrorContainer, fontSize: 12.5)),
                  ),
                ],
              ],
            ),
          ),
          if (_preview != null) ...[
            const SizedBox(height: 16),
            Container(
              clipBehavior: Clip.antiAlias,
              decoration: BoxDecoration(
                color: cardBg,
                borderRadius: BorderRadius.circular(20),
                border: Border.all(color: border),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Stack(
                    children: [
                      AspectRatio(
                        aspectRatio: 16 / 9,
                        child: _preview!.thumbnail.isNotEmpty
                            ? Image.network(
                                _preview!.thumbnail,
                                fit: BoxFit.cover,
                                errorBuilder: (_, __, ___) => _ph(cs),
                              )
                            : _ph(cs),
                      ),
                      Positioned(
                        left: 12,
                        bottom: 10,
                        child: Container(
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                          decoration: BoxDecoration(
                            color: Colors.black.withAlpha(175),
                            borderRadius: BorderRadius.circular(999),
                          ),
                          child: Text(
                            '${_preview!.platform} • ${_preview!.ext.toUpperCase()}',
                            style: const TextStyle(color: Colors.white, fontSize: 11.5, fontWeight: FontWeight.w600),
                          ),
                        ),
                      ),
                      if (_preview!.duration > 0)
                        Positioned(
                          right: 12,
                          bottom: 10,
                          child: Container(
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                            decoration: BoxDecoration(
                              color: Colors.black.withAlpha(175),
                              borderRadius: BorderRadius.circular(999),
                            ),
                            child: Text(
                              _preview!.formattedDuration,
                              style: const TextStyle(color: Colors.white, fontSize: 11.5, fontWeight: FontWeight.w600),
                            ),
                          ),
                        ),
                    ],
                  ),
                  Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          _preview!.title,
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 15),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          _preview!.uploader,
                          style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _ph(ColorScheme cs) => Container(
        color: cs.primary.withAlpha(24),
        child: Center(child: Icon(Icons.movie_rounded, color: cs.primary, size: 36)),
      );
}

class _FormatChip extends StatelessWidget {
  final String label;
  final String hint;
  final IconData icon;
  final bool selected;
  final VoidCallback onTap;
  const _FormatChip({
    required this.label,
    required this.hint,
    required this.icon,
    required this.selected,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(14),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
        decoration: BoxDecoration(
          color: selected ? cs.primary.withAlpha(28) : (isDark ? const Color(0xFF121721) : const Color(0xFFF4F7FC)),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: selected ? cs.primary : (isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0))),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 17, color: selected ? cs.primary : cs.onSurfaceVariant),
            const SizedBox(width: 7),
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  label,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: selected ? FontWeight.w700 : FontWeight.w600,
                    color: selected ? cs.primary : cs.onSurface,
                  ),
                ),
                Text(
                  hint,
                  style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
