import 'package:app_mixer/main.dart';
import 'package:app_mixer/onboarding.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'fake_mixer.dart';

void main() {
  late FakeMixer mixer;
  setUp(() => mixer = FakeMixer());

  group('language', () {
    for (final (phone, expected) in [('tr', 'tr'), ('en', 'en'), ('de', 'en')]) {
      testWidgets('a phone in "$phone" starts in "$expected"', (tester) async {
        tester.platformDispatcher.localeTestValue = Locale(phone);
        addTearDown(tester.platformDispatcher.clearLocaleTestValue);
        await openApp(tester, mixer, lang: null);
        expect(appLang, expected);
        await closeApp(tester);
      });
    }

    testWidgets('the chosen language wins over the phone', (tester) async {
      tester.platformDispatcher.localeTestValue = const Locale('tr');
      addTearDown(tester.platformDispatcher.clearLocaleTestValue);
      await openApp(tester, mixer);
      expect(appLang, 'en');
      await closeApp(tester);
    });

    testWidgets('percent sign is written the way each language does', (tester) async {
      await openApp(tester, mixer);
      expect([pct(0), pct(0.555), pct(2)], ['0%', '56%', '200%']);
      await prefs.setString('lang', 'tr');
      expect([pct(0), pct(0.555), pct(2)], ['%0', '%56', '%200']);
      await closeApp(tester);
    });

    testWidgets('switching in Settings changes the screen and is remembered', (tester) async {
      await openApp(tester, mixer);
      await tester.tap(find.byTooltip('Settings'));
      await tester.pumpAndSettle();
      expect(find.text('9.8.7 · MIT'), findsOneWidget);
      await tester.tap(find.text('Türkçe'));
      await tester.pumpAndSettle();
      expect(find.text('Dil'), findsOneWidget);
      expect(find.text('Mikser'), findsOneWidget);
      expect(prefs.getString('lang'), 'tr');
      await closeApp(tester);
    });
  });

  group('Settings fits', () {
    for (final (name, size, scale) in [
      ('a small phone', const Size(360, 640), 1.0),
      ('a phone on its side', const Size(914, 411), 1.0),
      ('large text', const Size(411, 914), 2.0),
    ]) {
      testWidgets(name, (tester) async {
        await openApp(tester, mixer);
        tester.view.physicalSize = size * tester.view.devicePixelRatio;
        tester.platformDispatcher.textScaleFactorTestValue = scale;
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        await tester.pumpAndSettle();
        await tester.tap(find.byTooltip('Settings'));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tester.ensureVisible(find.text('9.8.7 · MIT'));
        await tester.pumpAndSettle();
        expect(tester.getBottomLeft(find.text('9.8.7 · MIT')).dy, lessThanOrEqualTo(size.height));
        await closeApp(tester);
      });
    }
  });

  group('tour', () {
    testWidgets('shows four pages, then the mixer, and does not come back', (tester) async {
      await openApp(tester, mixer, tourDone: false);
      expect(find.byType(OnboardingScreen), findsOneWidget);
      for (final title in [
        'Every app at its own volume',
        'Turn on, then slide',
        'Right from the volume keys',
      ]) {
        expect(find.text(title), findsOneWidget);
        await tester.tap(find.text('Next'));
        await tester.pumpAndSettle();
      }
      expect(find.text('Only when you want it'), findsOneWidget);
      await tester.tap(find.text('Start'));
      await tester.pumpAndSettle();
      expect(find.byType(MixerPage), findsOneWidget);
      expect(prefs.getBool('tourDone'), isTrue);
      expect(mixer.actions, isEmpty, reason: 'the tour must not start the mixer');
      await closeApp(tester);
    });

    testWidgets('can be skipped', (tester) async {
      await openApp(tester, mixer, tourDone: false);
      await tester.tap(find.text('Skip'));
      await tester.pumpAndSettle();
      expect(find.byType(MixerPage), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('changes language on its first page', (tester) async {
      await openApp(tester, mixer, tourDone: false);
      await tester.tap(find.text('Türkçe'));
      await tester.pumpAndSettle();
      expect(find.text('Her uygulama kendi sesinde'), findsOneWidget);
      expect(find.text('İleri'), findsOneWidget);
      await closeApp(tester);
    });

    testWidgets('can be opened again from Settings', (tester) async {
      await openApp(tester, mixer);
      await tester.tap(find.byTooltip('Settings'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Show the tour again'));
      await tester.pumpAndSettle();
      expect(find.byType(OnboardingScreen), findsOneWidget);
      await closeApp(tester);
    });
  });
}
