import 'package:flutter_test/flutter_test.dart';
import 'package:mediadrop/services/link_input.dart';

void main() {
  test('shared text accepts genuine subdomains and rejects impostors', () {
    expect(isInstagramLink('See https://www.instagram.com/p/a/'), isTrue);
    expect(isInstagramLink('https://instagr.am/p/b/'), isTrue);
    for (final url in [
      'https://notinstagram.com/',
      'https://instagram.com.other.com/',
      'https://other.com/?x=instagram.com',
      'https://instagram.com@other.com/',
    ]) {
      expect(isInstagramLink(url), isFalse);
    }
    expect(extractLink('https:///'), isNull);
  });
  test(
    'mixed carousel counts partial saves and history failure separately',
    () {
      final text = saveSummary(['Photo', 'MP4'], 1, 1);
      expect(text, contains('2 of 3'));
      expect(text, contains('Pictures/MediaDrop and Downloads/MediaDrop'));
      expect(text, contains('1 failed'));
      expect(text, contains('1 missing from history'));
    },
  );
}
