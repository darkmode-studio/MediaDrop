import 'dart:async';
import 'package:flutter/services.dart';
import '../models/media_item.dart';

class DownloadProgress {
  final double progress;
  final int etaSeconds;
  final String line;
  const DownloadProgress({required this.progress, required this.etaSeconds, required this.line});
}

class SavedMediaItem {
  final String filePath;
  final String displayName;
  final int fileSizeBytes;
  final String format;
  final String title;
  const SavedMediaItem({
    required this.filePath,
    required this.displayName,
    required this.fileSizeBytes,
    required this.format,
    required this.title,
  });
}

class DownloadOutcome {
  final String filePath;
  final String displayName;
  final int fileSizeBytes;
  final String title;
  final String platform;
  final String thumbnail;
  final String format;
  final bool hasPhoto;
  final bool hasVideo;
  final List<SavedMediaItem> files;
  const DownloadOutcome({
    required this.filePath,
    required this.displayName,
    required this.fileSizeBytes,
    required this.title,
    required this.platform,
    required this.thumbnail,
    required this.format,
    this.hasPhoto = false,
    this.hasVideo = false,
    required this.files,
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
    try {
      return (await _channel.invokeMethod<bool>('init')) ?? false;
    } catch (_) {
      return false;
    }
  }

  static Future<String?> getSharedUrl() async {
    try {
      return await _channel.invokeMethod<String>('getSharedUrl');
    } catch (_) {
      return null;
    }
  }

  static Future<bool> loginInstagram() async {
    try {
      return (await _channel.invokeMethod<bool>('loginInstagram')) ?? false;
    } catch (_) {
      return false;
    }
  }

  static Future<Map<String, dynamic>> getInstagramAuthStatus() async {
    try {
      final res = await _channel.invokeMethod<Map<dynamic, dynamic>>('getInstagramAuthStatus');
      return {
        'loggedIn': res?['loggedIn'] == true,
        'userId': (res?['userId'] as String?) ?? '',
      };
    } catch (_) {
      return {'loggedIn': false, 'userId': ''};
    }
  }

  static Future<bool> logoutInstagram() async {
    try {
      return (await _channel.invokeMethod<bool>('logoutInstagram')) ?? false;
    } catch (_) {
      return false;
    }
  }

  static Future<String> getVersion() async {
    try {
      return (await _channel.invokeMethod<String>('getVersion')) ?? 'Unknown';
    } catch (_) {
      return 'Not initialized';
    }
  }

  static Future<MediaInfo> fetchInfo(String url) async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>('fetchInfo', {'url': url});
    if (map == null) throw Exception('Unable to extract media info from this link.');
    return MediaInfo.fromMap(map, url);
  }

  static Future<DownloadOutcome> download({required String url, required String mode}) async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>('download', {'url': url, 'mode': mode});
    if (map == null) throw Exception('Download failed without output.');
    final rawFiles = (map['files'] as List<dynamic>?) ?? const [];
    final parsedFiles = rawFiles.whereType<Map<dynamic, dynamic>>().map((f) {
      return SavedMediaItem(
        filePath: (f['filePath'] as String?) ?? '',
        displayName: (f['displayName'] as String?) ?? 'media',
        fileSizeBytes: (f['fileSizeBytes'] as num?)?.toInt() ?? 0,
        format: (f['format'] as String?) ?? 'MP4',
        title: (f['title'] as String?) ?? 'Media',
      );
    }).toList();

    final primaryPath = (map['filePath'] as String?) ?? '';
    final primaryName = (map['displayName'] as String?) ?? 'media';
    final primarySize = (map['fileSizeBytes'] as num?)?.toInt() ?? 0;
    final primaryTitle = (map['title'] as String?) ?? 'Downloaded Media';
    final primaryFormat = (map['format'] as String?) ?? 'Best MP4';

    final files = parsedFiles.isNotEmpty ? parsedFiles : [
      SavedMediaItem(filePath: primaryPath, displayName: primaryName, fileSizeBytes: primarySize, format: primaryFormat, title: primaryTitle),
    ];
    if (files.any((f) => f.filePath.isEmpty || f.fileSizeBytes <= 0)) {
      throw const FormatException('No verified media file was saved.');
    }
    final photo = mode == 'photo';
    final audio = mode.startsWith('audio_');
    if (files.any((f) => (f.format == 'Photo') != photo ||
        (audio && !(f.format == 'MP3' || f.format.startsWith('Audio'))))) {
      throw const FormatException('The saved file does not match your selected format.');
    }
    if (!photo && !audio && map['hasVideo'] != true) {
      throw const FormatException('No verified video file was saved.');
    }
    return DownloadOutcome(
      filePath: primaryPath,
      displayName: primaryName,
      fileSizeBytes: primarySize,
      title: primaryTitle,
      platform: (map['platform'] as String?) ?? 'Media',
      thumbnail: (map['thumbnail'] as String?) ?? '',
      format: primaryFormat,
      hasPhoto: map['hasPhoto'] == true || primaryFormat == 'Photo',
      hasVideo: map['hasVideo'] == true,
      files: files,
    );
  }

  static Future<String> updateYtDlp() async {
    return (await _channel.invokeMethod<String>('updateYtDlp')) ?? 'Update check finished';
  }

  static Future<bool> cancelDownload() async {
    try {
      return (await _channel.invokeMethod<bool>('cancelDownload')) ?? false;
    } catch (_) {
      return false;
    }
  }

  static Future<bool> openFile(String path) async {
    try {
      return (await _channel.invokeMethod<bool>('openFile', {'path': path})) ?? false;
    } catch (_) {
      return false;
    }
  }
}
