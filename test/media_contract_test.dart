import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mediadrop/models/media_item.dart';
import 'package:mediadrop/services/ytdlp_service.dart';

const channel = MethodChannel('com.darkmodestudio.mediadrop/ytdlp');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  Map<String, Object> response(String format, String path, int size, {bool video = false}) =>
      {'filePath': path, 'displayName': path, 'fileSizeBytes': size, 'format': format, 'hasPhoto': format == 'Photo', 'hasVideo': video};
  void mock(Map<String, Object> reply) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (_) async => reply);
  }
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
  test('cover cannot be returned as video or audio', () async {
    mock(response('Photo', '/sample.jpg', 1024));
    await expectLater(YtDlpService.download(url: 'https://example.test/reel', mode: 'best_mp4'), throwsFormatException);
    await expectLater(YtDlpService.download(url: 'https://example.test/reel', mode: 'audio_mp3'), throwsFormatException);
  });
  test('photo mode permits a verified photo', () async {
    mock(response('Photo', '/sample.jpg', 1024));
    expect((await YtDlpService.download(url: 'https://example.test/photo', mode: 'photo')).hasPhoto, isTrue);
  });
  test('empty and invalid output are rejected', () async {
    mock(response('MP4', '/sample.mp4', 0, video: true));
    await expectLater(YtDlpService.download(url: 'https://example.test/clip', mode: 'best_mp4'), throwsFormatException);
  });
  test('audio is not labelled as video', () async {
    mock(response('MP3', '/sample.mp3', 1024));
    expect((await YtDlpService.download(url: 'https://example.test/clip', mode: 'audio_mp3')).hasVideo, isFalse);
  });
  test('valid video stays valid', () async {
    mock(response('MP4', '/sample.mp4', 1024, video: true));
    expect((await YtDlpService.download(url: 'https://example.test/clip', mode: 'best_mp4')).hasVideo, isTrue);
  });
  test('preview metadata cannot masquerade as a photo', () {
    final item = MediaInfo.fromMap({'ext': 'preview', 'previewOnly': true, 'hasPhoto': false, 'hasVideo': false}, 'https://example.test/reel');
    expect(item.previewOnly, isTrue);
    expect(item.hasPhoto, isFalse);
    expect(item.hasVideo, isFalse);
  });
  test('smart selector recommends photo, audio and high-resolution video from metadata', () {
    MediaInfo from(Map<String, Object> fields) => MediaInfo.fromMap(fields, 'https://example.test/media');
    expect(from({'hasPhoto': true, 'hasVideo': false}).recommendedMode, 'photo');
    expect(from({'hasPhoto': false, 'hasVideo': false, 'hasAudio': true}).recommendedMode, 'audio_orig');
    final video = from({'hasVideo': true, 'width': 2160, 'height': 3840, 'hasAudio': true});
    expect(video.shortSide, 2160);
    expect(video.recommendedMode, 'best_mkv');
    expect(video.detectedLabel, contains('4K'));
    expect(video.detectedLabel, contains('audio advertised'));
    final instagram = from({'extractor': 'Instagram', 'hasVideo': true, 'width': 2160, 'height': 3840});
    expect(instagram.recommendedMode, 'best_mp4');
  });
  test('mixed media, covers and unknown types never force an auto selection', () {
    MediaInfo from(Map<String, Object> fields) => MediaInfo.fromMap(fields, 'https://example.test/media');
    expect(from({'hasVideo': true, 'hasPhoto': true, 'mediaCount': 3}).recommendedMode, isNull);
    expect(from({'previewOnly': true, 'hasPhoto': false, 'hasVideo': false}).recommendedMode, isNull);
    expect(from({}).recommendedMode, isNull);
    final unknownAudio = from({'hasVideo': true, 'width': 1920, 'height': 1080});
    expect(unknownAudio.detectedLabel, contains('audio not confirmed'));
    final noAudio = from({'hasVideo': true, 'hasAudio': false});
    expect(noAudio.detectedLabel, contains('no audio advertised'));
  });

  test('Instagram audio catalog is distinct from an audio file', () {
    final item = MediaInfo.fromMap({'audioPage': true, 'hasVideo': false, 'hasPhoto': false}, 'https://www.instagram.com/reels/audio/123/');
    expect(item.audioPage, isTrue);
    expect(item.recommendedMode, isNull);
    expect(item.detectedLabel, contains('no verified downloadable track'));
  });

}
