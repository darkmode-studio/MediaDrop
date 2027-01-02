class MediaInfo {
  final String title;
  final String uploader;
  final int duration;
  final String thumbnail;
  final String platform;
  final String ext;
  final String url;
  final bool previewOnly;
  final bool? hasVideo;
  final bool? hasPhoto;

  const MediaInfo({
    required this.title,
    required this.uploader,
    required this.duration,
    required this.thumbnail,
    required this.platform,
    required this.ext,
    required this.url,
    this.previewOnly = false,
    this.hasVideo,
    this.hasPhoto,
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
      hasVideo: map['hasVideo'] is bool ? map['hasVideo'] as bool : null,
      hasPhoto: map['hasPhoto'] is bool ? map['hasPhoto'] as bool : null,
    );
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
