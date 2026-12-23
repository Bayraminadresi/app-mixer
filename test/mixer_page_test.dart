import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'fake_mixer.dart';

void main() {
  late FakeMixer mixer;
  setUp(() => mixer = FakeMixer());

  bool switchIsOn(WidgetTester tester) =>
      tester.widget<SwitchListTile>(find.byType(SwitchListTile)).value;

  group('main switch', () {
    testWidgets('starts and stops the mixer when the panel is on', (tester) async {
      await openApp(tester, mixer);
      expect(switchIsOn(tester), isFalse);

      await tester.tap(find.byType(Switch));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pumpAndSettle();
      expect(find.byType(AlertDialog), findsNothing);
      expect(mixer.actions, ['start']);
      expect(switchIsOn(tester), isTrue);

      await tester.tap(find.byType(Switch));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pumpAndSettle();
      expect(mixer.actions, ['start', 'stop']);
      expect(switchIsOn(tester), isFalse);
      await closeApp(tester);
    });

    testWidgets('asks first when the panel is off; dismissing starts nothing', (tester) async {
      mixer.panel = false;
      await openApp(tester, mixer);
      await tester.tap(find.byType(Switch));
      await tester.pumpAndSettle();
      expect(find.text('Turn on the volume panel'), findsOneWidget);

      await tester.tapAt(const Offset(5, 5));
      await tester.pumpAndSettle();
      expect(find.byType(AlertDialog), findsNothing);
      expect(mixer.actions, isEmpty);
      await closeApp(tester);
    });

    testWidgets('"Start without it" starts the mixer without opening Settings', (tester) async {
      mixer.panel = false;
      await openApp(tester, mixer);
      await tester.tap(find.byType(Switch));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Start without it'));
      await tester.pumpAndSettle();
      await tester.pump(const Duration(milliseconds: 500));
      expect(mixer.actions, ['start']);
      await closeApp(tester);
    });

    testWidgets('"OK" opens Accessibility and the mixer starts once on return', (tester) async {
      mixer.panel = false;
      await openApp(tester, mixer);
      await tester.tap(find.byType(Switch));
      await tester.pumpAndSettle();
      await tester.tap(find.text('OK'));
      await tester.pumpAndSettle();
      expect(mixer.actions, ['openAccessibility']);

      for (var i = 0; i < 2; i++) {
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
        await tester.pump(const Duration(milliseconds: 500));
      }
      expect(mixer.actions, ['openAccessibility', 'start']);
      await closeApp(tester);
    });
  });

  testWidgets('does not ask Android for anything while in the background', (tester) async {
    await openApp(tester, mixer);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump(const Duration(seconds: 1));
    final before = mixer.count('status');
    await tester.pump(const Duration(seconds: 5));
    expect(mixer.count('status'), before);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump(const Duration(seconds: 2));
    expect(mixer.count('status'), greaterThan(before));
    await closeApp(tester);
  });

  group('cards', () {
    testWidgets('no warnings when everything is set up', (tester) async {
      await openApp(tester, mixer);
      expect(find.text('Volume key panel is off'), findsNothing);
      expect(find.text('Limited mode'), findsNothing);
      expect(find.text('Sound is going to the earpiece'), findsNothing);
      await closeApp(tester);
    });

    testWidgets('panel card opens Accessibility and goes away once it is on', (tester) async {
      mixer.panel = false;
      await openApp(tester, mixer);
      await tester.tap(find.text('Volume key panel is off'));
      expect(mixer.actions, ['openAccessibility']);

      mixer.panel = true;
      await waitForRefresh(tester);
      expect(find.text('Volume key panel is off'), findsNothing);
      await closeApp(tester);
    });

    testWidgets('limited mode card copies the full command', (tester) async {
      mixer.dump = false;
      String? copied;
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform,
          (call) async {
        if (call.method == 'Clipboard.setData') copied = call.arguments['text'] as String;
        return null;
      });
      addTearDown(() => tester.binding.defaultBinaryMessenger
          .setMockMethodCallHandler(SystemChannels.platform, null));
      await openApp(tester, mixer);
      await tester.tap(find.textContaining('adb shell'));
      await tester.pumpAndSettle();
      expect(copied,
          'adb shell pm grant io.github.bayraminadresi.app_mixer android.permission.DUMP');
      await closeApp(tester);
    });

    testWidgets('earpiece warning follows the phone', (tester) async {
      mixer.earpiece = true;
      await openApp(tester, mixer);
      expect(find.text('Sound is going to the earpiece'), findsOneWidget);
      mixer.earpiece = false;
      await waitForRefresh(tester);
      expect(find.text('Sound is going to the earpiece'), findsNothing);
      await closeApp(tester);
    });

    testWidgets('the last error shows only while the mixer runs', (tester) async {
      mixer.error = 'boom';
      await openApp(tester, mixer);
      expect(find.textContaining('boom'), findsNothing);
      mixer.running = true;
      await waitForRefresh(tester);
      expect(find.text('Last error: boom'), findsOneWidget);
      await closeApp(tester);
    });
  });

  group('app list', () {
    setUp(() => mixer.running = true);

    testWidgets('shows a hint until an app plays sound', (tester) async {
      await openApp(tester, mixer);
      expect(find.textContaining('Start playing something'), findsOneWidget);
      mixer.addApp('a', 'Music');
      await waitForRefresh(tester);
      expect(find.textContaining('Start playing something'), findsNothing);
      expect(find.text('Music'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('says what each app is doing', (tester) async {
      mixer
        ..addApp('a', 'Music')
        ..addApp('b', 'Video', playing: false)
        ..addApp('c', 'Radio', active: false, playing: false, controlled: false)
        ..addApp('d', 'Game', controlled: false);
      await openApp(tester, mixer);
      expect(find.text('Playing'), findsOneWidget);
      expect(find.text('Paused'), findsOneWidget);
      expect(find.text('Not playing — volume is saved'), findsOneWidget);
      expect(find.text('Could not attach'), findsOneWidget);
      // Only an app that is gone can be forgotten.
      expect(find.byTooltip('Forget'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('asks for each icon once', (tester) async {
      mixer.addApp('a', 'Music');
      await openApp(tester, mixer);
      await waitForRefresh(tester);
      await waitForRefresh(tester);
      expect(mixer.count('icon'), 1);
      await closeApp(tester);
    });

    testWidgets('the slider goes from 0% to 200% and changes only its own app', (tester) async {
      mixer
        ..addApp('a', 'Music')
        ..addApp('b', 'Video');
      await openApp(tester, mixer);
      final slider = find.byType(Slider).first;

      await tester.drag(slider, const Offset(600, 0));
      await tester.pumpAndSettle();
      expect(mixer.last('setVolume').arguments, {'pkg': 'a', 'value': 2.0});
      expect(find.text('200%'), findsOneWidget);
      expect(find.text('100%'), findsOneWidget);

      await tester.drag(slider, const Offset(-900, 0));
      await tester.pumpAndSettle();
      expect(mixer.last('setVolume').arguments, {'pkg': 'a', 'value': 0.0});
      expect(find.text('0%'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('follows a volume set elsewhere after the slider is let go', (tester) async {
      mixer.addApp('a', 'Music');
      await openApp(tester, mixer);
      await tester.drag(find.byType(Slider), const Offset(600, 0));
      await tester.pump(const Duration(seconds: 2));
      mixer.apps.first['volume'] = 0.5;
      await waitForRefresh(tester);
      expect(find.text('50%'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('mute sets 0%, unmute sets 100%', (tester) async {
      mixer.addApp('a', 'Music', volume: 1.5);
      await openApp(tester, mixer);
      expect(find.text('150%'), findsOneWidget);
      await tester.tap(find.byTooltip('Mute'));
      await tester.pumpAndSettle();
      expect(mixer.last('setVolume').arguments, {'pkg': 'a', 'value': 0.0});
      expect(find.text('0%'), findsOneWidget);
      await tester.tap(find.byTooltip('Unmute'));
      await tester.pumpAndSettle();
      expect(mixer.last('setVolume').arguments, {'pkg': 'a', 'value': 1.0});
      expect(find.text('100%'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('follows a volume set elsewhere after mute', (tester) async {
      mixer.addApp('a', 'Music');
      await openApp(tester, mixer);
      await tester.tap(find.byTooltip('Mute'));
      await tester.pump(const Duration(seconds: 2));
      mixer.apps.first['volume'] = 0.5;
      await waitForRefresh(tester);
      expect(find.text('50%'), findsOneWidget);
      expect(find.byTooltip('Mute'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('a slider that is held again keeps its place', (tester) async {
      mixer.addApp('a', 'Music');
      await openApp(tester, mixer);
      await tester.drag(find.byType(Slider), const Offset(600, 0));
      await tester.pump(const Duration(milliseconds: 1000));
      final finger = await tester.startGesture(tester.getCenter(find.byType(Slider)));
      await finger.moveBy(const Offset(-30, 0));
      await finger.moveBy(const Offset(-400, 0));
      await tester.pump();
      expect(find.text('0%'), findsOneWidget);
      mixer.apps.first['volume'] = 0.5;
      await tester.pump(const Duration(milliseconds: 1000));
      await tester.pump(const Duration(milliseconds: 1000));
      expect(find.text('0%'), findsOneWidget);
      await finger.up();
      await closeApp(tester);
    });

    testWidgets('a volume above the limit does not break the slider', (tester) async {
      mixer.addApp('a', 'Music', volume: 2.5);
      await openApp(tester, mixer);
      expect(tester.takeException(), isNull);
      expect(tester.widget<Slider>(find.byType(Slider)).value, 2.0);
      await closeApp(tester);
    });

    testWidgets('forget removes the app from the list', (tester) async {
      mixer
        ..addApp('a', 'Music')
        ..addApp('b', 'Radio', active: false, playing: false);
      await openApp(tester, mixer);
      await tester.tap(find.byTooltip('Forget'));
      await tester.pumpAndSettle();
      expect(mixer.last('forget').arguments, {'pkg': 'b'});
      expect(find.text('Radio'), findsNothing);
      expect(find.text('Music'), findsOneWidget);
      await closeApp(tester);
    });
  });
}
