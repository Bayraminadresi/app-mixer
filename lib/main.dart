import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'onboarding.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  prefs = await SharedPreferences.getInstance();
  runApp(const MixerApp());
}

const _ch = MethodChannel('app_mixer/control');

late SharedPreferences prefs;

/// 'en' or 'tr'. Until the user picks one, the phone's language decides.
String get appLang =>
    prefs.getString('lang') ??
    (WidgetsBinding.instance.platformDispatcher.locale.languageCode == 'tr' ? 'tr' : 'en');
String t(String en, String tr) => appLang == 'tr' ? tr : en;

/// 1.5 → "150%" in English, "%150" in Turkish.
String pct(double v) => appLang == 'tr' ? '%${(v * 100).round()}' : '${(v * 100).round()}%';

class MixerApp extends StatefulWidget {
  const MixerApp({super.key});

  @override
  State<MixerApp> createState() => _MixerAppState();
}

class _MixerAppState extends State<MixerApp> {
  bool get _tourDone => prefs.getBool('tourDone') ?? false;

  void _changed() => setState(() {});

  @override
  Widget build(BuildContext context) {
    ThemeData theme(Brightness b) => ThemeData(
          colorSchemeSeed: const Color(0xFF3D5AFE),
          brightness: b,
          useMaterial3: true,
        );
    return MaterialApp(
      title: 'App Mixer',
      debugShowCheckedModeBanner: false,
      theme: theme(Brightness.light),
      darkTheme: theme(Brightness.dark),
      home: _tourDone
          ? MixerPage(onLanguageChanged: _changed)
          : OnboardingScreen(
              onLanguageChanged: _changed,
              onDone: () async {
                await prefs.setBool('tourDone', true);
                _changed();
              },
            ),
    );
  }
}

class AppEntry {
  AppEntry(Map m)
      : pkg = m['pkg'] as String,
        label = m['label'] as String,
        volume = (m['volume'] as num).toDouble(),
        active = m['active'] as bool,
        playing = m['playing'] as bool,
        controlled = m['controlled'] as bool;
  final String pkg, label;
  final double volume;
  final bool active, playing, controlled;
}

class MixerPage extends StatefulWidget {
  const MixerPage({super.key, required this.onLanguageChanged});
  final VoidCallback onLanguageChanged;
  @override
  State<MixerPage> createState() => _MixerPageState();
}

class _MixerPageState extends State<MixerPage> with WidgetsBindingObserver {
  bool running = false, dump = false, earpiece = false, panel = false;
  String pkg = '';
  String? error;
  List<AppEntry> apps = [];
  /// Volumes just set on this screen. They hide the polled value until the
  /// polling has caught up; see [_release].
  final Map<String, double> dragging = {};
  final Map<String, Timer> _releases = {};
  final Map<String, Uint8List?> icons = {};
  Timer? timer;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _startPolling();
  }

  void _startPolling() {
    timer?.cancel();
    _refresh();
    timer = Timer.periodic(const Duration(seconds: 1), (_) => _refresh());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    timer?.cancel();
    for (final r in _releases.values) {
      r.cancel();
    }
    super.dispose();
  }

  /// Set when the user went to Accessibility from the "turn on" dialog:
  /// the mixer starts as soon as they come back.
  bool _startOnReturn = false;

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.resumed) {
      if (_startOnReturn) {
        _startOnReturn = false;
        _start();
      }
      _startPolling();
    } else {
      timer?.cancel();
    }
  }

  Future<void> _refresh() async {
    final st = await _ch.invokeMapMethod<String, dynamic>('status');
    final list = await _ch.invokeListMethod<Map>('apps') ?? [];
    for (final m in list) {
      final p = m['pkg'] as String;
      if (!icons.containsKey(p)) {
        icons[p] = null;
        _ch.invokeMethod<Uint8List>('icon', {'pkg': p}).then((b) {
          if (mounted) setState(() => icons[p] = b);
        });
      }
    }
    if (!mounted) return;
    setState(() {
      running = st?['running'] == true;
      dump = st?['dump'] == true;
      earpiece = st?['earpiece'] == true;
      panel = st?['panel'] == true;
      pkg = st?['package'] as String? ?? '';
      error = st?['error'] as String?;
      apps = list.map(AppEntry.new).toList();
    });
  }

  Future<void> _start() async {
    await _ch.invokeMethod('start');
    await Future.delayed(const Duration(milliseconds: 400));
    _refresh();
  }

  Future<void> _toggle(bool on) async {
    if (!on) {
      await _ch.invokeMethod('stop');
      await Future.delayed(const Duration(milliseconds: 400));
      _refresh();
      return;
    }
    // The volume key panel needs Accessibility. Ask before starting, while it is off.
    final st = await _ch.invokeMapMethod<String, dynamic>('status');
    if (st?['panel'] == true || !mounted) return _start();
    final go = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        icon: const Icon(Icons.volume_up_outlined),
        title: Text(t('Turn on the volume panel', 'Ses panelini aç')),
        content: Text(t(
            'To change each app\'s volume with the volume keys, turn on "App Mixer volume panel" in '
                'Accessibility. Then come back: the mixer starts by itself.\n\n'
                'If the switch is grey: open App info for App Mixer, tap ⋮ and choose '
                '"Allow restricted settings".',
            'Her uygulamanın sesini ses tuşlarıyla ayarlamak için Erişilebilirlik\'te '
                '"App Mixer ses paneli"ni aç. Sonra geri dön: mikser kendiliğinden başlar.\n\n'
                'Anahtar griyse: App Mixer\'ın Uygulama bilgisi sayfasında ⋮\'ye dokunup '
                '"Kısıtlanmış ayarlara izin ver"i seç.')),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text(t('Start without it', 'Panelsiz başlat')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(t('OK', 'Tamam')),
          ),
        ],
      ),
    );
    if (go == null) return; // dismissed: stay off
    if (go) {
      _startOnReturn = true;
      await _ch.invokeMethod('openAccessibility');
    } else {
      await _start();
    }
  }

  void _setVolume(String p, double v) {
    _releases.remove(p)?.cancel();
    setState(() => dragging[p] = v);
    _ch.invokeMethod('setVolume', {'pkg': p, 'value': v});
  }

  /// Shows the polled volume of [p] again shortly after the last change here.
  void _release(String p) {
    _releases.remove(p)?.cancel();
    _releases[p] = Timer(const Duration(milliseconds: 1500), () {
      _releases.remove(p);
      setState(() => dragging.remove(p));
    });
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(
        title: Text('App Mixer'),
        actions: [
          IconButton(
            tooltip: t('Settings', 'Ayarlar'),
            icon: const Icon(Icons.settings_outlined),
            onPressed: _openSettings,
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
        children: [
          Card(
            child: SwitchListTile(
              value: running,
              onChanged: _toggle,
              title: Text(t('Mixer', 'Mikser'),
                  style: const TextStyle(fontWeight: FontWeight.w600)),
              subtitle: Text(running
                  ? t('On — turns itself off after 10 minutes with no sound',
                      'Açık — 10 dakika ses olmazsa kendini kapatır')
                  : t('Off — apps play at normal volume. Nothing runs in the background.',
                      'Kapalı — uygulamalar normal seste. Arka planda hiçbir şey çalışmaz.')),
            ),
          ),
          if (earpiece) ...[
            const SizedBox(height: 8),
            Card(
              color: cs.errorContainer,
              child: ListTile(
                leading: const Icon(Icons.phone_in_talk),
                title: Text(t('Sound is going to the earpiece', 'Ses ahizeden geliyor')),
                subtitle: Text(t(
                    'A call or meeting app (Zoom, WhatsApp…) sent all sound to the earpiece. '
                        'Tap the speaker button in that app. Android does not let other apps change this.',
                    'Bir görüşme/toplantı uygulaması (Zoom, WhatsApp…) tüm sesi ahizeye verdi. '
                        'O uygulamadaki hoparlör düğmesine dokun. Android bunu başka uygulamanın değiştirmesine izin vermiyor.')),
              ),
            ),
          ],
          if (!panel) ...[
            const SizedBox(height: 8),
            Card(
              child: ListTile(
                leading: const Icon(Icons.volume_off_outlined),
                title: Text(t('Volume key panel is off', 'Ses tuşu paneli kapalı')),
                subtitle: Text(t('Tap, then turn on "App Mixer volume panel" in Accessibility.',
                    'Dokun, Erişilebilirlik’te "App Mixer ses paneli"ni aç.')),
                trailing: const Icon(Icons.chevron_right),
                onTap: () => _ch.invokeMethod('openAccessibility'),
              ),
            ),
          ],
          if (!dump) ...[const SizedBox(height: 8), _modeCard(cs)],
          if (error != null && running)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text('${t('Last error', 'Son hata')}: $error',
                  style: TextStyle(color: cs.error, fontSize: 12)),
            ),
          const SizedBox(height: 16),
          if (running && apps.isEmpty)
            Padding(
              padding: const EdgeInsets.all(24),
              child: Text(
                t('Start playing something in two apps. They will show up here.',
                    'İki uygulamada bir şey çalmaya başla. Burada görünecekler.'),
                textAlign: TextAlign.center,
                style: TextStyle(color: cs.onSurfaceVariant),
              ),
            ),
          ...apps.map((a) => _appTile(a, cs)),
        ],
      ),
    );
  }

  Future<void> _openSettings() async {
    final version = await _ch.invokeMethod<String>('version') ?? '';
    if (!mounted) return;
    await showModalBottomSheet(
      context: context,
      showDragHandle: true,
      // As tall as it needs to be, and it scrolls when the screen is too short.
      isScrollControlled: true,
      useSafeArea: true,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setSheet) {
          final cs = Theme.of(ctx).colorScheme;
          return SafeArea(
            child: SingleChildScrollView(
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 16),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(t('Language', 'Dil'), style: Theme.of(ctx).textTheme.titleSmall),
                  const SizedBox(height: 8),
                  SizedBox(
                    width: double.infinity,
                    child: SegmentedButton<String>(
                      segments: const [
                        ButtonSegment(value: 'en', label: Text('English')),
                        ButtonSegment(value: 'tr', label: Text('Türkçe')),
                      ],
                      selected: {appLang},
                      onSelectionChanged: (v) async {
                        await prefs.setString('lang', v.first);
                        setSheet(() {});
                        widget.onLanguageChanged();
                      },
                    ),
                  ),
                  const SizedBox(height: 12),
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: const Icon(Icons.volume_up_outlined),
                    title: Text(t('Volume key panel', 'Ses tuşu paneli')),
                    subtitle: Text(panel ? t('On', 'Açık') : t('Off', 'Kapalı')),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => _ch.invokeMethod('openAccessibility'),
                  ),
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: Icon(dump ? Icons.check_circle_outline : Icons.usb),
                    title: Text(t('Full mode', 'Tam mod')),
                    subtitle: Text(dump
                        ? t('On — every app that plays sound is found.', 'Açık — ses çalan her uygulama bulunur.')
                        : t('Off — see the main screen to turn it on.', 'Kapalı — açmak için ana ekrana bak.')),
                  ),
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: const Icon(Icons.slideshow_outlined),
                    title: Text(t('Show the tour again', 'Tanıtımı tekrar göster')),
                    onTap: () async {
                      Navigator.pop(ctx);
                      await prefs.setBool('tourDone', false);
                      widget.onLanguageChanged();
                    },
                  ),
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: const Icon(Icons.code),
                    title: Text(t('Source code', 'Kaynak kodu')),
                    subtitle: const Text('github.com/Bayraminadresi/app-mixer'),
                    onTap: () => _ch.invokeMethod('openUrl', {'url': 'https://github.com/Bayraminadresi/app-mixer'}),
                  ),
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    leading: const Icon(Icons.info_outline),
                    title: Text(t('Version', 'Sürüm')),
                    subtitle: Text('$version · MIT', style: TextStyle(color: cs.onSurfaceVariant)),
                  ),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  Widget _modeCard(ColorScheme cs) {
    final cmd = 'adb shell pm grant $pkg android.permission.DUMP';
    return Card(
      color: cs.tertiaryContainer,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(t('Limited mode', 'Sınırlı mod'),
                style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16)),
            const SizedBox(height: 6),
            Text(t(
                'Only music players that announce their audio (Spotify, VLC, Poweramp…) are found. '
                    'Turn the mixer on before you press play. For every app (YouTube, Chrome, games), '
                    'connect the phone to a computer with a USB cable once and run:',
                'Yalnız sesini duyuran müzik çalarlar (Spotify, VLC, Poweramp…) bulunur. '
                    'Mikseri çalmaya basmadan önce aç. Her uygulama (YouTube, Chrome, oyunlar) için '
                    'telefonu bir kez USB kabloyla bilgisayara bağlayıp şunu çalıştır:')),
            const SizedBox(height: 8),
            InkWell(
              onTap: () {
                Clipboard.setData(ClipboardData(text: cmd));
                ScaffoldMessenger.of(context)
                    .showSnackBar(SnackBar(content: Text(t('Copied', 'Kopyalandı'))));
              },
              child: Container(
                width: double.infinity,
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: cs.surface,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Text(cmd,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 12)),
              ),
            ),
            const SizedBox(height: 6),
            Text(
                t('Wireless debugging is not needed. The permission survives restarts.',
                    'Kablosuz hata ayıklama gerekmez. İzin yeniden başlatmada kalır.'),
                style: TextStyle(fontSize: 12, color: cs.onTertiaryContainer)),
          ],
        ),
      ),
    );
  }

  Widget _appTile(AppEntry a, ColorScheme cs) {
    final v = dragging[a.pkg] ?? a.volume;
    final icon = icons[a.pkg];
    final status = a.playing
        ? t('Playing', 'Çalıyor')
        : a.active
            ? t('Paused', 'Duraklatıldı')
            : t('Not playing — volume is saved', 'Çalmıyor — ses kaydedildi');
    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(12, 12, 4, 4),
        child: Column(
          children: [
            Row(
              children: [
                SizedBox(
                  width: 40,
                  height: 40,
                  child: icon != null ? Image.memory(icon) : const Icon(Icons.apps),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(a.label, style: const TextStyle(fontWeight: FontWeight.w600)),
                      Text(
                        a.active && !a.controlled ? t('Could not attach', 'Bağlanamadı') : status,
                        style: TextStyle(
                            fontSize: 12,
                            color: a.playing ? cs.primary : cs.onSurfaceVariant),
                      ),
                    ],
                  ),
                ),
                Text(pct(v),
                    style: const TextStyle(fontFeatures: [FontFeature.tabularFigures()])),
                IconButton(
                  tooltip: v == 0 ? t('Unmute', 'Sesi aç') : t('Mute', 'Sessize al'),
                  icon: Icon(v == 0 ? Icons.volume_off : Icons.volume_up),
                  onPressed: () {
                    _setVolume(a.pkg, v == 0 ? 1.0 : 0.0);
                    _release(a.pkg);
                  },
                ),
                if (!a.active)
                  IconButton(
                    tooltip: t('Forget', 'Unut'),
                    icon: const Icon(Icons.close),
                    onPressed: () async {
                      await _ch.invokeMethod('forget', {'pkg': a.pkg});
                      dragging.remove(a.pkg);
                      _refresh();
                    },
                  ),
              ],
            ),
            Slider(
              value: v.clamp(0, 2).toDouble(),
              min: 0,
              max: 2,
              divisions: 40,
              label: pct(v),
              onChanged: (x) => _setVolume(a.pkg, x),
              onChangeStart: (_) => _releases.remove(a.pkg)?.cancel(),
              onChangeEnd: (_) => _release(a.pkg),
            ),
          ],
        ),
      ),
    );
  }
}
