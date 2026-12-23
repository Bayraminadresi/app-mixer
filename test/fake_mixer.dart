import 'package:app_mixer/main.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Stands in for the Android side of the app: it answers the same calls
/// and remembers them.
class FakeMixer {
  bool running = false, dump = true, earpiece = false, panel = true;
  String? error;
  List<Map<String, Object?>> apps = [];
  final List<MethodCall> calls = [];

  /// Calls that do something, without the once-a-second reads.
  List<String> get actions => [
        for (final c in calls)
          if (!const {'status', 'apps', 'icon', 'version'}.contains(c.method)) c.method,
      ];

  MethodCall last(String method) => calls.lastWhere((c) => c.method == method);

  int count(String method) => calls.where((c) => c.method == method).length;

  void addApp(String pkg, String label,
          {double volume = 1, bool active = true, bool playing = true, bool controlled = true}) =>
      apps.add({
        'pkg': pkg,
        'label': label,
        'volume': volume,
        'active': active,
        'playing': playing,
        'controlled': controlled,
      });

  Future<Object?> handle(MethodCall call) async {
    calls.add(call);
    final pkg = call.arguments is Map ? call.arguments['pkg'] : null;
    switch (call.method) {
      case 'status':
        return {
          'running': running,
          'dump': dump,
          'package': 'io.github.bayraminadresi.app_mixer',
          'error': error,
          'earpiece': earpiece,
          'panel': panel,
        };
      case 'apps':
        return apps;
      case 'icon':
        return null;
      case 'version':
        return '9.8.7';
      case 'start':
        running = true;
      case 'stop':
        running = false;
      case 'setVolume':
        apps.firstWhere((a) => a['pkg'] == pkg)['volume'] = call.arguments['value'];
      case 'forget':
        apps.removeWhere((a) => a['pkg'] == pkg);
    }
    return true;
  }
}

/// Opens the app on a phone-sized screen with [mixer] behind it.
Future<void> openApp(WidgetTester tester, FakeMixer mixer,
    {String? lang = 'en', bool tourDone = true}) async {
  tester.view.physicalSize = const Size(1080, 2400);
  tester.view.devicePixelRatio = 2.625;
  addTearDown(tester.view.reset);
  SharedPreferences.setMockInitialValues({'lang': ?lang, 'tourDone': tourDone});
  prefs = await SharedPreferences.getInstance();
  final messenger = tester.binding.defaultBinaryMessenger;
  const channel = MethodChannel('app_mixer/control');
  messenger.setMockMethodCallHandler(channel, mixer.handle);
  addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  await tester.pumpWidget(const MixerApp());
  await tester.pumpAndSettle();
}

/// Lets the once-a-second refresh run.
Future<void> waitForRefresh(WidgetTester tester) async {
  await tester.pump(const Duration(milliseconds: 1100));
  await tester.pumpAndSettle();
}

/// Closes the app, which has to stop its refresh timer.
Future<void> closeApp(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox());
  await tester.pump(const Duration(seconds: 2));
}
