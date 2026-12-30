import 'dart:io';
import 'package:flutter/material.dart';
import 'package:share_plus/share_plus.dart';
import '../models/media_item.dart';
import '../services/history_db.dart';
import '../services/ytdlp_service.dart';

class HistoryScreen extends StatefulWidget {
  final int refreshToken;
  const HistoryScreen({super.key, required this.refreshToken});

  @override
  State<HistoryScreen> createState() => _HistoryScreenState();
}

class _HistoryScreenState extends State<HistoryScreen> {
  List<DownloadRecord> _items = [];
  bool _loading = true;
  bool _loadFailed = false;
  int _revision = 0;
  String _query = '';
  String _filter = 'All';

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant HistoryScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.refreshToken != widget.refreshToken) _load();
  }

  Future<void> _load() async {
    final revision = ++_revision;
    try {
      final rows = await HistoryDb.listAll();
      if (!mounted || revision != _revision) return;
      setState(() {
        _items = rows;
        _loading = false;
        _loadFailed = false;
      });
    } catch (_) {
      if (!mounted || revision != _revision) return;
      setState(() {
        _loading = false;
        _loadFailed = true;
      });
    }
  }

  Future<void> _remove(Future<void> Function() action) async {
    try {
      await action();
      if (mounted) await _load();
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Could not update history. Please retry.')),
        );
      }
    }
  }

  Future<void> _confirmClearAll() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Clear download history?'),
        content: const Text('This removes history entries from MediaDrop. Saved files remain on your device.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Clear All')),
        ],
      ),
    );
    if (confirmed == true) {
      await _remove(HistoryDb.clearAll);
    }
  }

  List<DownloadRecord> get _filteredItems {
    final q = _query.trim().toLowerCase();
    return _items.where((item) {
      final matchesFilter = _filter == 'All' ||
          (_filter == 'Audio' && item.format == 'MP3') ||
          (_filter == 'Photo' && item.format == 'Photo') ||
          (_filter == 'Video' && item.format != 'MP3' && item.format != 'Photo');
      final matchesQuery = q.isEmpty ||
          item.title.toLowerCase().contains(q) ||
          item.platform.toLowerCase().contains(q);
      return matchesFilter && matchesQuery;
    }).toList();
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final cardBg = isDark ? const Color(0xFF1A202C) : Colors.white;
    final border = isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0);
    final visible = _filteredItems;

    return SafeArea(
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 18, 12, 10),
            child: Row(
              children: [
                Text('Download History', style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700)),
                const Spacer(),
                if (_items.isNotEmpty)
                  TextButton(onPressed: _confirmClearAll, child: const Text('Clear All')),
              ],
            ),
          ),
          if (_items.isNotEmpty) ...[
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 20),
              child: TextField(
                onChanged: (v) => setState(() => _query = v),
                decoration: InputDecoration(
                  hintText: 'Search downloads or platform...',
                  prefixIcon: const Icon(Icons.search_rounded, size: 20),
                  isDense: true,
                  filled: true,
                  fillColor: cardBg,
                  border: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                  enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide(color: border)),
                ),
              ),
            ),
            const SizedBox(height: 10),
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              padding: const EdgeInsets.symmetric(horizontal: 20),
              child: Row(
                children: ['All', 'Video', 'Photo', 'Audio'].map((label) {
                  return Padding(
                    padding: const EdgeInsets.only(right: 8),
                    child: ChoiceChip(
                      label: Text(label),
                      selected: _filter == label,
                      onSelected: (_) => setState(() => _filter = label),
                    ),
                  );
                }).toList(),
              ),
            ),
            const SizedBox(height: 8),
          ],
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : _loadFailed
                    ? Center(child: TextButton(
                        onPressed: _load,
                        child: const Text('History unavailable. Tap to retry.'),
                      ))
                : visible.isEmpty
                    ? Center(
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(Icons.history_rounded, size: 42, color: cs.onSurfaceVariant.withAlpha(140)),
                            const SizedBox(height: 8),
                            Text(
                              _items.isEmpty ? 'No downloads yet' : 'No matching downloads',
                              style: TextStyle(color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
                            ),
                          ],
                        ),
                      )
                    : ListView.separated(
                        padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
                        itemCount: visible.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 10),
                        itemBuilder: (context, i) {
                          final item = visible[i];
                          final exists = item.filePath.isNotEmpty && File(item.filePath).existsSync();
                          final icon = item.format == 'MP3'
                              ? Icons.music_note_rounded
                              : (item.format == 'Photo' ? Icons.image_rounded : Icons.video_file_rounded);
                          return Container(
                            padding: const EdgeInsets.all(14),
                            decoration: BoxDecoration(
                              color: cardBg,
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(color: border),
                            ),
                            child: Row(
                              children: [
                                Container(
                                  width: 40,
                                  height: 40,
                                  decoration: BoxDecoration(
                                    color: cs.primary.withAlpha(24),
                                    borderRadius: BorderRadius.circular(11),
                                  ),
                                  child: Icon(icon, color: cs.primary),
                                ),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Text(item.title, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontWeight: FontWeight.w600)),
                                      Text(
                                        exists
                                            ? '${item.platform} • ${item.format} ${item.formattedSize}'
                                            : '${item.platform} • ${item.format} • File missing',
                                        style: Theme.of(context).textTheme.bodySmall?.copyWith(
                                              color: exists ? cs.onSurfaceVariant : cs.error,
                                            ),
                                      ),
                                    ],
                                  ),
                                ),
                                IconButton(
                                  icon: const Icon(Icons.open_in_new_rounded, size: 20),
                                  onPressed: exists ? () => YtDlpService.openFile(item.filePath) : null,
                                ),
                                IconButton(
                                  icon: const Icon(Icons.share_rounded, size: 20),
                                  onPressed: exists ? () => Share.shareXFiles([XFile(item.filePath)]) : null,
                                ),
                                IconButton(
                                  icon: const Icon(Icons.delete_outline_rounded, size: 20),
                                  onPressed: () async {
                                    if (item.id != null) await _remove(() => HistoryDb.deleteById(item.id!));
                                  },
                                ),
                              ],
                            ),
                          );
                        },
                      ),
          ),
        ],
      ),
    );
  }
}
