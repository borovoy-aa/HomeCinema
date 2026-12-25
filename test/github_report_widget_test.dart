import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/github_report.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  const channel = MethodChannel('node01/test/github_report');
  testWidgets('Opening reports reads local setup only; send needs an explicit tap', (tester) async {
    final calls = <String>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'githubReportStatus') return true;
      if (call.method == 'githubReportSend') {
        expect(call.arguments, {'publicConsent': true});
        return {'status': 'ok', 'sent': 1, 'total': 1, 'summary': 'numeric test', 'url': '$githubIssue#issuecomment-1'};
      }
      if (call.method == 'githubReportForget') return true;
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home: GithubReportScreen(native: channel)));
    await tester.pumpAndSettle();
    expect(calls, ['githubReportStatus']);
    final send = find.text('Отправить диагностику в публичный issue #1');
    await tester.ensureVisible(send);
    await tester.tap(send);
    await tester.pumpAndSettle();
    expect(calls, ['githubReportStatus', 'githubReportSend']);
    expect(find.textContaining('Отчёт опубликован'), findsOneWidget);
    final forget = find.text('Отключить и удалить токен');
    await tester.ensureVisible(forget);
    await tester.tap(forget);
    await tester.pumpAndSettle();
    expect(calls.last, 'githubReportForget');
    expect(find.text('Настроить GitHub'), findsOneWidget);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });
}
