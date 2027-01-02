class MediaInfo {
  final String title;
  final String uploader;
  final int duration;
  final String thumbnail;
  final String platform;
  final String ext;
  final String url;
  final bool previewOnly;
  final bool audioPage;
  final bool? hasVideo;
  final bool? hasPhoto;
  final bool? hasAudio;
  final int width;
  final int height;
  final int mediaCount;

  const MediaInfo({
    required this.title,
    required this.uploader,
    required this.duration,
    required this.thumbnail,
    required this.platform,
    required this.ext,
    required this.url,
    this.previewOnly = false,
    this.audioPage = false,
    this.hasVideo,
    this.hasPhoto,
    this.hasAudio,
    this.width = 0,
    this.height = 0,
    this.mediaCount = 1,
  });

  factory MediaInfo.fromMap(Map<dynamic, dynamic> map, String originalUrl) {
    final rawTitle = (map['title'] as String?)?.trim() ?? '';
    return MediaInfo(
      title: rawTitle.isNotEmpty ? rawTitle : 'Untitled Media',
      uploader: (map['uploader'] as String?) ?? 'Unknown Creator',
      duration: (map['duration'] as num?)?.toInt() ?? 0,
      thumbnail: (map['thumbnail'] as String?) ?? '',
      platform: (map['extractor'] as String?) ?? 'Media',
      ext: (map['ext'] as String?) ?? 'mp4',
      url: originalUrl,
      previewOnly: map['previewOnly'] == true,
      audioPage: map['audioPage'] == true,
      hasVideo: map['hasVideo'] is bool ? map['hasVideo'] as bool : null,
      hasPhoto: map['hasPhoto'] is bool ? map['hasPhoto'] as bool : null,
      hasAudio: map['hasAudio'] is bool ? map['hasAudio'] as bool : null,
      width: (map['width'] as num?)?.toInt() ?? 0,
      height: (map['height'] as num?)?.toInt() ?? 0,
      mediaCount: (map['mediaCount'] as num?)?.toInt() ?? 1,
    );
  }

  int get shortSide => width > 0 && height > 0 ? (width < height ? width : height) : 0;

  String? get recommendedMode {
    if (previewOnly || audioPage) return null;
    if (hasPhoto == true && hasVideo == true) return null; // Mixed carousel: let the user choose.
    if (hasPhoto == true && hasVideo == false) return 'photo';
    if (hasVideo == false && hasAudio == true) return 'audio_orig';
    if (hasVideo == true) {
      // Instagram's direct source is MP4; don't promise a different container.
      if (platform.toLowerCase().contains('instagram')) return 'best_mp4';
      return shortSide >= 1440 ? 'best_mkv' : 'best_mp4';
    }
    return null;
  }

  String get detectedLabel {
    if (audioPage) return 'Instagram audio page • no verified downloadable track';
    if (previewOnly) return 'Cover only • media not confirmed';
    if (hasPhoto == true && hasVideo == true) return 'Mixed post • $mediaCount items';
    if (hasPhoto == true && hasVideo == false) return mediaCount > 1 ? 'Photo carousel • $mediaCount photos' : 'Photo';
    if (hasVideo == false && hasAudio == true) return 'Audio';
    if (hasVideo == true) {
      final quality = shortSide >= 2160 ? '4K' : shortSide >= 1440 ? '1440p' :
        shortSide >= 1080 ? '1080p' : shortSide >= 720 ? '720p' : shortSide > 0 ? '${shortSide}p' : 'resolution unknown';
      final audio = hasAudio == null ? 'audio not confirmed' : hasAudio! ? 'audio advertised' : 'no audio advertised';
      return 'Video • $quality • $audio';
    }
    return 'Media type not confirmed';
  }

  String get formattedDuration {
    if (duration <= 0) return '--:--';
    final mins = duration ~/ 60;
    final secs = duration % 60;
    return '${mins.toString().padLeft(2, '0')}:${secs.toString().padLeft(2, '0')}';
  }
}

class DownloadRecord {
  final int? id;
  final String title;
  final String sourceUrl;
  final String filePath;
  final String platform;
  final String format;
  final String thumbnail;
  final int fileSizeBytes;
  final int createdAt;

  const DownloadRecord({
    this.id,
    required this.title,
    required this.sourceUrl,
    required this.filePath,
    required this.platform,
    required this.format,
    required this.thumbnail,
    required this.fileSizeBytes,
    required this.createdAt,
  });

  Map<String, Object?> toMap() => {
        if (id != null) 'id': id,
        'title': title,
        'source_url': sourceUrl,
        'file_path': filePath,
        'platform': platform,
        'format': format,
        'thumbnail': thumbnail,
        'file_size_bytes': fileSizeBytes,
        'created_at': createdAt,
      };

  factory DownloadRecord.fromMap(Map<String, Object?> map) => DownloadRecord(
        id: map['id'] as int?,
        title: (map['title'] as String?) ?? 'Media',
        sourceUrl: (map['source_url'] as String?) ?? '',
        filePath: (map['file_path'] as String?) ?? '',
        platform: (map['platform'] as String?) ?? 'Media',
        format: (map['format'] as String?) ?? 'MP4',
        thumbnail: (map['thumbnail'] as String?) ?? '',
        fileSizeBytes: (map['file_size_bytes'] as int?) ?? 0,
        createdAt: (map['created_at'] as int?) ?? 0,
      );

  String get formattedSize {
    if (fileSizeBytes <= 0) return '';
    final mb = fileSizeBytes / (1024 * 1024);
    if (mb >= 1) return '${mb.toStringAsFixed(1)} MB';
    return '${(fileSizeBytes / 1024).toStringAsFixed(0)} KB';
  }
}
