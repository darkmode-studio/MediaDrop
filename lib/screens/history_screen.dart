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
    final rows = await HistoryDb.listAll();
    if (mounted) setState(() { _items = rows; _loading = false; });
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final cardBg = isDark ? const Color(0xFF1A202C) : Colors.white;
    final border = isDark ? const Color(0xFF2B3445) : const Color(0xFFDCE3F0);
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
                  TextButton(onPressed: () async { await HistoryDb.clearAll(); await _load(); }, child: const Text('Clear All')),
              ],
            ),
          ),
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : _items.isEmpty
                    ? Center(child: Text('No downloads yet', style: TextStyle(color: cs.onSurfaceVariant)))
                    : ListView.separated(
                        padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
                        itemCount: _items.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 10),
                        itemBuilder: (context, i) {
                          final item = _items[i];
                          final exists = item.filePath.isNotEmpty && File(item.filePath).existsSync();
                          return Container(
                            padding: const EdgeInsets.all(14),
                            decoration: BoxDecoration(color: cardBg, borderRadius: BorderRadius.circular(16), border: Border.all(color: border)),
                            child: Row(
                              children: [
                                Icon(item.format == 'MP3' ? Icons.music_note_rounded : Icons.video_file_rounded, color: cs.primary),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Text(item.title, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontWeight: FontWeight.w600)),
                                      Text('${item.platform} • ${item.format} ${item.formattedSize}', style: Theme.of(context).textTheme.bodySmall?.copyWith(color: cs.onSurfaceVariant)),
                                    ],
                                  ),
                                ),
                                IconButton(icon: const Icon(Icons.play_arrow_rounded), onPressed: exists ? () => YtDlpService.openFile(item.filePath) : null),
                                IconButton(icon: const Icon(Icons.share_rounded, size: 20), onPressed: exists ? () => Share.shareXFiles([XFile(item.filePath)]) : null),
                                IconButton(icon: const Icon(Icons.delete_outline_rounded, size: 20), onPressed: () async { if (item.id != null) await HistoryDb.deleteById(item.id!); await _load(); }),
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
