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
}
