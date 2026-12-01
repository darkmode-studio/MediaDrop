import 'dart:async';
import 'package:flutter/services.dart';
import '../models/media_item.dart';

class DownloadProgress {
  final double progress;
  final int etaSeconds;
  final String line;
  const DownloadProgress({required this.progress, required this.etaSeconds, required this.line});
}

class DownloadOutcome {
  final String filePath;
  final String displayName;
  final int fileSizeBytes;
  final String title;
  final String platform;
  final String thumbnail;
  const DownloadOutcome({
    required this.filePath,
    required this.displayName,
    required this.fileSizeBytes,
    required this.title,
    required this.platform,
    required this.thumbnail,
  });
}

class YtDlpService {
  static const _channel = MethodChannel('com.darkmodestudio.mediadrop/ytdlp');
  static const _progressChannel = EventChannel('com.darkmodestudio.mediadrop/ytdlp_progress');
  static Stream<DownloadProgress>? _progressStream;

  static Stream<DownloadProgress> get progressStream {
    _progressStream ??= _progressChannel.receiveBroadcastStream().map((event) {
      if (event is Map) {
        final p = (event['progress'] as num?)?.toDouble() ?? 0.0;
        final eta = (event['eta'] as num?)?.toInt() ?? 0;
        final line = (event['line'] as String?) ?? '';
        return DownloadProgress(progress: p.clamp(0.0, 100.0), etaSeconds: eta, line: line);
      }
      return const DownloadProgress(progress: 0, etaSeconds: 0, line: '');
    });
    return _progressStream!;
  }

  static Future<bool> init() async {
    try { return (await _channel.invokeMethod<bool>('init')) ?? false; } catch (_) { return false; }
  }

  static Future<String?> getSharedUrl() async {
    try { return await _channel.invokeMethod<String>('getSharedUrl'); } catch (_) { return null; }
  }

  static Future<String> getVersion() async {
    try { return (await _channel.invokeMethod<String>('getVersion')) ?? 'Unknown'; } catch (_) { return 'Not initialized'; }
  }

  static Future<MediaInfo> fetchInfo(String url) async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>('fetchInfo', {'url': url});
    if (map == null) throw Exception('Unable to extract media info from this link.');
    return MediaInfo.fromMap(map, url);
  }

  static Future<DownloadOutcome> download({required String url, required String mode}) async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>('download', {'url': url, 'mode': mode});
    if (map == null) throw Exception('Download failed without output.');
    return DownloadOutcome(
      filePath: (map['filePath'] as String?) ?? '',
      displayName: (map['displayName'] as String?) ?? 'media',
      fileSizeBytes: (map['fileSizeBytes'] as num?)?.toInt() ?? 0,
      title: (map['title'] as String?) ?? 'Downloaded Media',
      platform: (map['platform'] as String?) ?? 'Media',
      thumbnail: (map['thumbnail'] as String?) ?? '',
    );
  }

  static Future<String> updateYtDlp() async {
    return (await _channel.invokeMethod<String>('updateYtDlp')) ?? 'Update check finished';
  }

  static Future<bool> openFile(String path) async {
    try { return (await _channel.invokeMethod<bool>('openFile', {'path': path})) ?? false; } catch (_) { return false; }
  }
}
