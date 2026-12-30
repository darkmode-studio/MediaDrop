import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mediadrop/screens/home_screen.dart';

void main() {
  testWidgets('a late preview cannot replace the edited link', (tester) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const channel = MethodChannel('com.darkmodestudio.mediadrop/ytdlp');
    const progress = MethodChannel(
      'com.darkmodestudio.mediadrop/ytdlp_progress',
    );
    final response = Completer<Map<String, dynamic>>();
    messenger.setMockMethodCallHandler(progress, (call) async => null);
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getSharedUrl') return 'https://example.com/first';
      if (call.method == 'fetchInfo') return response.future;
      return null;
    });
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: HomeScreen(autoPasteEnabled: true, onDownloadCompleted: () {}),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('https://example.com/first'), findsOneWidget);
    await tester.ensureVisible(find.text('Preview'));
    await tester.tap(find.text('Preview'));
    await tester.pump();
    await tester.enterText(find.byType(TextField), 'https://example.com/new');
    response.complete({'title': 'Old preview'});
    await tester.pumpAndSettle();
    expect(find.text('Old preview'), findsNothing);
    expect(find.text('https://example.com/new'), findsOneWidget);
  });
}
