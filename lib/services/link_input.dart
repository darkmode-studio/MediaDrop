String? extractLink(String text) {
  final matches = RegExp(
    r'https?://[^\s]+',
    caseSensitive: false,
  ).allMatches(text);
  for (final match in matches) {
    final raw = match.group(0)!;
    final uri = Uri.tryParse(raw);
    if (uri != null && uri.host.isNotEmpty && uri.userInfo.isEmpty) return raw;
  }
  return null;
}

bool isInstagramLink(String text) {
  final host = Uri.tryParse(extractLink(text) ?? '')?.host
      .toLowerCase()
      .replaceFirst(RegExp(r'\.$'), '');
  if (host == null) return false;
  return [
    'instagram.com',
    'instagr.am',
  ].any((domain) => host == domain || host.endsWith('.$domain'));
}

String saveSummary(Iterable<String> formats, int failed, int historyErrors) {
  final folders = formats
      .map((f) => f == 'Photo' ? 'Pictures/MediaDrop' : 'Downloads/MediaDrop')
      .toSet();
  final saved = formats.length;
  final parts = [
    'Saved $saved of ${saved + failed} to ${folders.join(' and ')}',
  ];
  if (failed > 0) parts.add('$failed failed');
  if (historyErrors > 0) parts.add('$historyErrors missing from history');
  return parts.join(' • ');
}
