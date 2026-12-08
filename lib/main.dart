import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

void main() => runApp(const MixerApp());

const _ch = MethodChannel('app_mixer/control');

bool get _tr => WidgetsBinding.instance.platformDispatcher.locale.languageCode == 'tr';
String t(String en, String tr) => _tr ? tr : en;

class MixerApp extends StatelessWidget {
  const MixerApp({super.key});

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
      home: const MixerPage(),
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
  const MixerPage({super.key});
  @override
  State<MixerPage> createState() => _MixerPageState();
}

class _MixerPageState extends State<MixerPage> with WidgetsBindingObserver {
  bool running = false, dump = false, earpiece = false, panel = false;
  String pkg = '';
  String? error;
  List<AppEntry> apps = [];
  final Map<String, double> dragging = {};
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
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.resumed) {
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

  Future<void> _toggle(bool on) async {
    await _ch.invokeMethod(on ? 'start' : 'stop');
    await Future.delayed(const Duration(milliseconds: 400));
    _refresh();
  }

  void _setVolume(String p, double v) {
    setState(() => dragging[p] = v);
    _ch.invokeMethod('setVolume', {'pkg': p, 'value': v});
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(title: Text(t('App Mixer', 'Ses Mikseri'))),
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
                  ? t('On — volumes below are applied', 'Açık — aşağıdaki sesler uygulanıyor')
                  : t('Off — apps play at normal volume', 'Kapalı — uygulamalar normal seste')),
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
          const SizedBox(height: 8),
          Card(
            child: ListTile(
              leading: Icon(panel ? Icons.volume_up : Icons.volume_off_outlined),
              title: Text(t('Volume key panel', 'Ses tuşu paneli')),
              subtitle: Text(panel
                  ? t('On — press a volume key to see every app’s slider.',
                      'Açık — ses tuşuna basınca her uygulamanın kaydırıcısı çıkar.')
                  : t('Off — tap, then turn on "App Mixer volume panel" under Accessibility.',
                      'Kapalı — dokun, Erişilebilirlik’te "Ses Mikseri ses paneli"ni aç.')),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => _ch.invokeMethod('openAccessibility'),
            ),
          ),
          const SizedBox(height: 8),
          _modeCard(cs),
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

  Widget _modeCard(ColorScheme cs) {
    if (dump) {
      return Card(
        color: cs.secondaryContainer,
        child: ListTile(
          leading: const Icon(Icons.check_circle_outline),
          title: Text(t('Full mode', 'Tam mod')),
          subtitle: Text(t('Every app that plays sound is found automatically.',
              'Ses çalan her uygulama otomatik bulunur.')),
        ),
      );
    }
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
                Text('${(v * 100).round()}%',
                    style: const TextStyle(fontFeatures: [FontFeature.tabularFigures()])),
                IconButton(
                  tooltip: v == 0 ? t('Unmute', 'Sesi aç') : t('Mute', 'Sessize al'),
                  icon: Icon(v == 0 ? Icons.volume_off : Icons.volume_up),
                  onPressed: () => _setVolume(a.pkg, v == 0 ? 1.0 : 0.0),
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
              label: '${(v * 100).round()}%',
              onChanged: (x) => _setVolume(a.pkg, x),
              onChangeEnd: (x) => Future.delayed(
                  const Duration(milliseconds: 1500), () => dragging.remove(a.pkg)),
            ),
          ],
        ),
      ),
    );
  }
}
