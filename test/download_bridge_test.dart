import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mediadrop/services/ytdlp_service.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.darkmodestudio.mediadrop/ytdlp');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  test('denying storage prevents the download from starting', () async {
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      return false;
    });
    await expectLater(
      YtDlpService.download(url: 'https://example.com/file', mode: 'best_mp4'),
      throwsA(isA<PlatformException>()),
    );
    expect(calls, ['ensureStorage']);
  });

  test('partial download retains successful paths and failure count', () async {
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'ensureStorage') return true;
      return {
        'failedCount': 1,
        'files': [
          {'filePath': '/photos/a.jpg', 'format': 'Photo'},
          {'filePath': '/photos/a (1).jpg', 'format': 'Photo'},
        ],
      };
    });
    final result = await YtDlpService.download(
      url: 'https://instagram.com/p/a/',
      mode: 'photo',
    );
    expect(result.failedCount, 1);
    expect(result.files.map((file) => file.filePath), [
      '/photos/a.jpg',
      '/photos/a (1).jpg',
    ]);
  });
}
