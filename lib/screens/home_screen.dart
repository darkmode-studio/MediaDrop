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
  Timer? _autoCheckTimer;
  bool _pendingCheck = false;
  bool _autoCheckPending = false;
  bool _smartSelected = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _sub = YtDlpService.progressStream.listen((evt) {
      if (!mounted || !_downloading) return;
      setState(() {
        if (evt.progress >= 0) _progress = evt.progress / 100.0;
        final pct = evt.progress.toStringAsFixed(0);
        if (evt.line.isNotEmpty && !evt.line.startsWith("[") && evt.line.length < 100) {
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
    _autoCheckTimer?.cancel();
    _urlCtrl.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _checkShared().then((shared) {
        if (!shared && mounted && widget.autoPasteEnabled) _tryAutoPaste();
      });
    }
  }

  void _resetLinkState() {
    _preview = null;
    _error = null;
    _lastSaved = null;
    _progress = 0;
    _status = '';
    _smartSelected = false;
    _mode = 'best_mp4';
  }

  void _setLink(String url) {
    if (!mounted || _downloading || _urlCtrl.text == url) return;
    setState(() {
      _urlCtrl.text = url;
      _resetLinkState();
    });
    _scheduleAutoCheck();
  }

  Future<bool> _checkShared() async {
    if (_downloading) return false;
    final shared = await YtDlpService.getSharedUrl();
    final url = shared != null ? _extractUrl(shared) : null;
    if (url != null) _setLink(url);
    return url != null;
  }

  Future<void> _tryAutoPaste() async {
    if (_downloading) return;
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final url = _extractUrl((data?.text ?? '').trim());
    if (url != null && url != _lastAuto && url != _urlCtrl.text.trim()) {
      _lastAuto = url;
      _setLink(url);
    }
  }

  Future<void> _paste() async {
    if (_downloading) return;
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final raw = (data?.text ?? '').trim();
    final url = _extractUrl(raw);
    if (url != null) _setLink(url);
  }

  void _scheduleAutoCheck() {
    _autoCheckTimer?.cancel();
    final url = _extractUrl(_urlCtrl.text);
    // Do not contact unrelated websites just because a URL happened to be pasted.
    final path = url == null ? '' : Uri.tryParse(url)?.path.toLowerCase() ?? '';
    final mediaLink = url != null && (_platform(url) != 'Direct Link' ||
        RegExp(r'\.(mp4|mov|mkv|webm|mp3|m4a|opus|ogg|wav|flac)$').hasMatch(path));
    if (!mediaLink || _downloading) {
      _pendingCheck = false;
      if (mounted) setState(() => _autoCheckPending = false);
      return;
    }
    if (mounted) setState(() => _autoCheckPending = true);
    _autoCheckTimer = Timer(const Duration(milliseconds: 750), () {
      if (!mounted || _downloading) return;
      if (_fetching) {
        _pendingCheck = true;
      } else {
        _fetchInfo(automatic: true);
      }
    });
  }

  String? _extractUrl(String s) {
    final raw = RegExp(r'https?://[^\s]+').firstMatch(s)?.group(0);
    if (raw == null) return null;
    final cleaned = raw.replaceFirst(RegExp(r"""[\)\].,!?"';:]+$"""), '');
    final uri = Uri.tryParse(cleaned);
    return uri != null && uri.host.isNotEmpty && uri.userInfo.isEmpty ? cleaned : null;
  }

  String _platform(String url) {
    final host = Uri.tryParse(_extractUrl(url) ?? '')?.host.toLowerCase() ?? '';
    bool matches(String suffix) => host == suffix || host.endsWith('.$suffix');
    if (matches('tiktok.com')) return 'TikTok';
    if (matches('instagram.com') || matches('instagr.am')) return 'Instagram';
    if (matches('facebook.com') || matches('fb.watch')) return 'Facebook';
    if (matches('youtube.com') || matches('youtu.be')) return 'YouTube';
    if (matches('x.com') || matches('twitter.com')) return 'X / Twitter';
    return 'Direct Link';
  }

  Future<void> _fetchInfo({bool automatic = false}) async {
    if (_downloading || _fetching) return;
    _autoCheckTimer?.cancel();
    _pendingCheck = false;
    final url = _extractUrl(_urlCtrl.text.trim());
    if (url == null) {
      if (!automatic) setState(() => _error = 'Please paste a valid media link.');
      return;
    }
    if (!automatic) FocusScope.of(context).unfocus();
    setState(() {
      _fetching = true;
      _autoCheckPending = false;
      _error = null;
      _preview = null;
      _lastSaved = null;
      _progress = 0;
      _status = '';
      _smartSelected = false;
    });
    bool current() => mounted && _extractUrl(_urlCtrl.text.trim()) == url && !_downloading;
    try {
      final info = await YtDlpService.fetchInfo(url);
      if (current()) setState(() {
        _preview = info;
        final recommended = info.recommendedMode;
        if (recommended != null) {
          _mode = recommended;
          _smartSelected = true;
        }
      });
    } on PlatformException catch (e) {
      if (current()) setState(() => _error = e.message ?? e.code);
    } catch (e) {
      if (current()) setState(() => _error = e.toString());
    } finally {
      if (mounted) {
        setState(() => _fetching = false);
        if (_pendingCheck || _extractUrl(_urlCtrl.text.trim()) != url) {
          _pendingCheck = false;
          _scheduleAutoCheck();
        }
      }
    }
  }

  Future<void> _download() async {
    if (_downloading || _fetching || _autoCheckPending) return;
    final url = _extractUrl(_urlCtrl.text.trim());
    if (url == null) {
      setState(() => _error = 'Please paste a valid media link first.');
      return;
    }
    _autoCheckTimer?.cancel();
    _pendingCheck = false;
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
      var historyFailed = false;
      for (final saved in out.files) {
        try {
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
        } catch (_) {
          historyFailed = true;
        }
      }
      if (mounted) {
        widget.onDownloadCompleted();
        final count = out.files.length;
        final folderLabel = (out.hasPhoto && out.hasVideo)
            ? 'Pictures/MediaDrop & Downloads/MediaDrop'
            : (out.hasPhoto ? 'Pictures/MediaDrop' : 'Downloads/MediaDrop');
        setState(() {
          _progress = 1.0;
          _status = count > 1 ? 'Saved $count items to $folderLabel' : 'Saved to $folderLabel';
          _lastSaved = out;
          if (historyFailed) _status += ' • History could not be updated';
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
      if (mounted) setState(() {
        _error = e.message ?? e.code;
        _progress = 0;
        _status = '';
      });
    } catch (e) {
      if (mounted) setState(() {
        _error = e.toString();
        _progress = 0;
        _status = '';
      });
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
    final busy = _downloading || _fetching || _autoCheckPending;
    final instagram = hasUrl && _platform(urlText) == 'Instagram';
    final audioPage = _preview?.audioPage == true;
    final photoOnly = _preview?.previewOnly == false && _preview?.hasVideo == false && _preview?.hasPhoto == true;
    final videoOnly = _preview?.hasVideo == true && _preview?.hasPhoto == false;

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
                      'Save media you have permission to use',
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
                  'v1.3.2',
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
                    Text('1. Add a link', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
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
                  enabled: !_downloading,
                  onChanged: (_) {
                    setState(_resetLinkState);
                    _scheduleAutoCheck();
                  },
                  keyboardType: TextInputType.url,
                  decoration: InputDecoration(
                    hintText: 'Paste a media link',
                    filled: true,
                    fillColor: isDark ? const Color(0xFF121721) : const Color(0xFFF4F7FC),
                    border: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                    enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                    suffixIcon: urlText.isNotEmpty
                        ? IconButton(
                            icon: const Icon(Icons.close_rounded, size: 20),
                            onPressed: _downloading ? null : () {
                              setState(() { _urlCtrl.clear(); _resetLinkState(); });
                              _scheduleAutoCheck();
                            },
                          )
                        : IconButton(icon: const Icon(Icons.content_paste_rounded, size: 20), onPressed: _paste),
                  ),
                ),
                const SizedBox(height: 14),
                if (_fetching || _autoCheckPending) ...[
                  const Row(children: [
                    SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                    SizedBox(width: 12),
                    Expanded(child: Text('Detecting media and available quality…')),
                  ]),
                  const SizedBox(height: 14),
                ],
                if (_preview != null) ...[
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(color: cs.surfaceContainerHighest, borderRadius: BorderRadius.circular(12)),
                    child: Row(children: [
                      Icon(_preview!.previewOnly ? Icons.image_outlined : Icons.info_outline, color: cs.primary),
                      const SizedBox(width: 10),
                      Expanded(child: Text('${_preview!.detectedLabel}${_smartSelected ? " • Auto selected" : ""}', maxLines: 4, overflow: TextOverflow.ellipsis)),
                    ]),
                  ),
                  const SizedBox(height: 14),
                ],
                if (audioPage)
                  const Text('An Instagram audio page is a catalog entry, not a verified source file. Download is unavailable for this link.')
                else ...[
                Text('2. Recommended output', style: Theme.of(context).textTheme.titleSmall),
                const SizedBox(height: 8),
                Wrap(spacing: 8, runSpacing: 8, children: [
                  ChoiceChip(label: const Text('Video'), avatar: const Icon(Icons.movie_outlined, size: 18),
                    selected: !_mode.startsWith('audio_') && _mode != 'photo',
                    onSelected: busy || photoOnly ? null : (_) => setState(() { _mode = 'best_mp4'; _smartSelected = false; })),
                  ChoiceChip(label: const Text('Audio'), avatar: const Icon(Icons.graphic_eq, size: 18),
                    selected: _mode.startsWith('audio_'),
                    onSelected: busy || photoOnly ? null : (_) => setState(() { _mode = 'audio_orig'; _smartSelected = false; })),
                  if (instagram)
                    ChoiceChip(label: const Text('Photos'), avatar: const Icon(Icons.photo_outlined, size: 18),
                      selected: _mode == 'photo',
                      onSelected: busy || videoOnly ? null : (_) => setState(() { _mode = 'photo'; _smartSelected = false; })),
                ]),
                const SizedBox(height: 12),
                if (_mode != 'photo')
                  DropdownButtonFormField<String>(
                    key: ValueKey(_mode),
                    value: _mode,
                    isExpanded: true,
                    decoration: const InputDecoration(labelText: 'Output format', border: OutlineInputBorder()),
                    items: (_mode.startsWith('audio_')
                      ? const [
                          DropdownMenuItem(value: 'audio_orig', child: Text('Source audio / M4A')),
                          DropdownMenuItem(value: 'audio_mp3', child: Text('MP3 • Compatible')),
                        ]
                      : const [
                          DropdownMenuItem(value: 'best_mp4', child: Text('Best available MP4')),
                          DropdownMenuItem(value: 'hd_720', child: Text('Up to 720p (when available)')),
                          DropdownMenuItem(value: 'best_mkv', child: Text('Original quality (MKV where supported)')),
                        ]),
                    onChanged: busy ? null : (value) { if (value != null) setState(() { _mode = value; _smartSelected = false; }); },
                  )
                else
                  const Text('Save verified photos; Reel covers are not treated as photos.'),
                ],
                const SizedBox(height: 16),
                Row(
                  children: [
                    OutlinedButton.icon(
                      onPressed: busy || !hasUrl ? null : () => _fetchInfo(),
                      icon: _fetching
                          ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                          : const Icon(Icons.preview_rounded, size: 18),
                      label: const Text('Check link'),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: FilledButton.icon(
                        onPressed: busy || !hasUrl || audioPage || (_mode == 'photo' && !instagram) ? null : _download,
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
                            _preview!.previewOnly ? 'Preview only' : '${_preview!.platform} • ${_preview!.ext.toUpperCase()}',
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
