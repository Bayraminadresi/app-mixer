import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import 'main.dart';

/// First-run tour, in the same style as the other apps: a big drawing per page,
/// a short title and text. The first page also picks the language.
class OnboardingScreen extends StatefulWidget {
  const OnboardingScreen({super.key, required this.onDone, required this.onLanguageChanged});
  final VoidCallback onDone;
  final VoidCallback onLanguageChanged;

  @override
  State<OnboardingScreen> createState() => _OnboardingScreenState();
}

class _OnboardingScreenState extends State<OnboardingScreen> {
  final PageController _pages = PageController();
  int _index = 0;
  static const int _count = 4;

  @override
  void dispose() {
    _pages.dispose();
    super.dispose();
  }

  void _next() {
    if (_index == _count - 1) {
      widget.onDone();
    } else {
      _pages.nextPage(duration: const Duration(milliseconds: 350), curve: Curves.easeOutCubic);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final cs = theme.colorScheme;
    final last = _index == _count - 1;
    final pages = <_TourPage>[
      _TourPage(
        panel: cs.primaryContainer,
        art: const _WelcomeArt(),
        title: t('Every app at its own volume', 'Her uygulama kendi sesinde'),
        text: t(
            'Two apps playing at once? Turn one down and the other up, separately. No root needed.',
            'İki uygulama aynı anda mı çalıyor? Birini kıs, diğerini aç, ayrı ayrı. Root gerekmez.'),
        extra: _languageChoice(cs, theme),
      ),
      _TourPage(
        panel: cs.secondaryContainer,
        art: const _ListArt(),
        title: t('Turn on, then slide', 'Aç, sonra kaydır'),
        text: t(
            'Turn the mixer on. Every app that plays sound shows up with a slider from 0% to 200%. '
                'Volumes are remembered for each app.',
            'Mikseri aç. Ses çalan her uygulama %0 ile %200 arası bir kaydırıcıyla listede çıkar. '
                'Her uygulamanın sesi hatırlanır.'),
      ),
      _TourPage(
        panel: cs.tertiaryContainer,
        art: const _PanelArt(),
        title: t('Right from the volume keys', 'Doğrudan ses tuşlarından'),
        text: t(
            'Optional: turn on the volume panel in Accessibility. Then the volume keys show a panel '
                'with every playing app next to the media slider. ">" shows ring, alarm and call volume.',
            'İsteğe bağlı: Erişilebilirlik\'te ses panelini aç. Ses tuşlarına basınca medya sesinin '
                'yanında çalan her uygulama çıkar. ">" zil, alarm ve arama sesini gösterir.'),
      ),
      _TourPage(
        panel: cs.primaryContainer,
        art: const _BatteryArt(),
        title: t('Only when you want it', 'Yalnız sen istediğinde'),
        text: t(
            'The mixer runs only after you turn it on, and turns itself off after 10 minutes with no sound. '
                'No internet permission, no ads, no tracking.',
            'Mikser yalnız sen açınca çalışır, 10 dakika ses olmazsa kendini kapatır. '
                'İnternet izni yok, reklam yok, takip yok.'),
      ),
    ];
    return Scaffold(
      body: SafeArea(
        child: Column(
          children: [
            SizedBox(
              height: 56,
              child: Align(
                alignment: Alignment.centerRight,
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 8),
                  child: AnimatedOpacity(
                    opacity: last ? 0 : 1,
                    duration: const Duration(milliseconds: 200),
                    child: TextButton(
                        onPressed: last ? null : widget.onDone, child: Text(t('Skip', 'Geç'))),
                  ),
                ),
              ),
            ),
            Expanded(
              child: PageView.builder(
                controller: _pages,
                itemCount: _count,
                onPageChanged: (i) => setState(() => _index = i),
                itemBuilder: (context, i) => _buildPage(theme, cs, pages[i]),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(28, 8, 20, 20),
              child: Row(
                children: [
                  for (var i = 0; i < _count; i++)
                    AnimatedContainer(
                      duration: const Duration(milliseconds: 250),
                      margin: const EdgeInsets.only(right: 6),
                      width: i == _index ? 28 : 8,
                      height: 8,
                      decoration: BoxDecoration(
                        color: i == _index ? cs.primary : cs.outlineVariant,
                        borderRadius: BorderRadius.circular(4),
                      ),
                    ),
                  const Spacer(),
                  FilledButton.icon(
                    style: FilledButton.styleFrom(
                        minimumSize: const Size(0, 52),
                        padding: const EdgeInsets.symmetric(horizontal: 24)),
                    onPressed: _next,
                    iconAlignment: IconAlignment.end,
                    icon: Icon(last ? Icons.tune : Icons.arrow_forward),
                    label: Text(last ? t('Start', 'Başla') : t('Next', 'İleri')),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildPage(ThemeData theme, ColorScheme cs, _TourPage p) {
    return LayoutBuilder(
      builder: (context, c) {
        final textHeight = p.extra == null ? 200.0 : 260.0;
        final artHeight = math.max(c.maxHeight * 0.34, c.maxHeight - textHeight - 24);
        return SingleChildScrollView(
          physics: const ClampingScrollPhysics(),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Container(
                  height: artHeight,
                  width: double.infinity,
                  decoration: BoxDecoration(color: p.panel, borderRadius: BorderRadius.circular(32)),
                  padding: const EdgeInsets.all(24),
                  child: FittedBox(child: SizedBox(width: 280, height: 230, child: p.art)),
                ),
                const SizedBox(height: 28),
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 8),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(p.title,
                          style: theme.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w600)),
                      const SizedBox(height: 10),
                      Text(p.text,
                          style: theme.textTheme.bodyLarge
                              ?.copyWith(color: cs.onSurfaceVariant, height: 1.45)),
                      if (p.extra != null) ...[const SizedBox(height: 16), p.extra!],
                    ],
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _languageChoice(ColorScheme cs, ThemeData theme) {
    Widget option(String lang, String label) {
      final selected = appLang == lang;
      return Expanded(
        child: Material(
          color: selected ? cs.primaryContainer : cs.surfaceContainerHighest,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
            side: BorderSide(color: selected ? cs.primary : Colors.transparent, width: 2),
          ),
          child: InkWell(
            borderRadius: BorderRadius.circular(16),
            onTap: () async {
              await prefs.setString('lang', lang);
              widget.onLanguageChanged();
              setState(() {});
            },
            child: SizedBox(
              height: 56,
              child: Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Icon(selected ? Icons.check_circle : Icons.circle_outlined,
                      size: 20, color: selected ? cs.primary : cs.onSurfaceVariant),
                  const SizedBox(width: 8),
                  Text(label, style: theme.textTheme.titleMedium),
                ],
              ),
            ),
          ),
        ),
      );
    }

    return Row(children: [
      option('en', 'English'),
      const SizedBox(width: 12),
      option('tr', 'Türkçe'),
    ]);
  }
}

class _TourPage {
  const _TourPage(
      {required this.panel, required this.art, required this.title, required this.text, this.extra});
  final Color panel;
  final Widget art;
  final String title, text;
  final Widget? extra;
}

// Drawings, each on a 280 x 230 canvas scaled to its panel.

/// A Nothing-style volume pill: dots for the empty part, a dark bar for the level.
class _Pill extends StatelessWidget {
  const _Pill({required this.level, this.width = 44, this.height = 170, this.icon, this.mark = false});
  final double level, width, height;
  final IconData? icon;
  final bool mark;

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Container(
      width: width,
      height: height,
      decoration: BoxDecoration(
        color: cs.surface,
        borderRadius: BorderRadius.circular(width / 2),
        boxShadow: const [BoxShadow(color: Color(0x22000000), blurRadius: 10, offset: Offset(0, 4))],
      ),
      child: CustomPaint(painter: _PillPainter(level, cs.onSurface, cs.outlineVariant, mark, icon != null),
          child: icon == null
              ? null
              : Align(
                  alignment: Alignment.bottomCenter,
                  child: Padding(
                    padding: EdgeInsets.only(bottom: width * 0.32),
                    child: Icon(icon, size: width * 0.42, color: cs.onSurface.withValues(alpha: 0.8)),
                  ),
                )),
    );
  }
}

class _PillPainter extends CustomPainter {
  _PillPainter(this.level, this.ink, this.dots, this.mark, this.hasIcon);
  final double level;
  final Color ink, dots;
  final bool mark, hasIcon;

  @override
  void paint(Canvas c, Size s) {
    final cx = s.width / 2;
    final top = s.width * 0.5;
    final bottom = s.height - (hasIcon ? s.width * 1.25 : s.width * 0.5);
    final h = bottom - top;
    final fillTop = bottom - level * h;
    final bar = s.width * 0.22;
    if (level > 0) {
      c.drawRRect(
          RRect.fromLTRBR(cx - bar / 2, math.min(fillTop, bottom - bar), cx + bar / 2, bottom,
              Radius.circular(bar / 2)),
          Paint()..color = ink);
    }
    final dot = Paint()..color = dots;
    for (var y = fillTop - s.width * 0.18; y >= top; y -= s.width * 0.17) {
      c.drawCircle(Offset(cx, y), s.width * 0.04, dot);
    }
    if (mark) {
      final my = bottom - 0.5 * h;
      c.drawCircle(Offset(cx, my), s.width * (my < fillTop ? 0.05 : 0.035), Paint()..color = const Color(0xFFD71921));
    }
  }

  @override
  bool shouldRepaint(covariant _PillPainter o) => o.level != level || o.ink != ink;
}

class _Bubble extends StatelessWidget {
  const _Bubble({required this.color, required this.icon, this.size = 44});
  final Color color;
  final IconData icon;
  final double size;

  @override
  Widget build(BuildContext context) => Container(
        width: size,
        height: size,
        decoration: BoxDecoration(
          color: Theme.of(context).colorScheme.surface,
          shape: BoxShape.circle,
          boxShadow: const [BoxShadow(color: Color(0x22000000), blurRadius: 10, offset: Offset(0, 4))],
        ),
        child: Center(
          child: Container(
            width: size * 0.62,
            height: size * 0.62,
            decoration: BoxDecoration(color: color, borderRadius: BorderRadius.circular(size * 0.18)),
            child: Icon(icon, size: size * 0.38, color: Colors.white),
          ),
        ),
      );
}

class _WelcomeArt extends StatelessWidget {
  const _WelcomeArt();

  @override
  Widget build(BuildContext context) {
    Widget col(Color c, IconData i, double level) => Column(children: [
          _Bubble(color: c, icon: i),
          const SizedBox(height: 8),
          _Pill(level: level, mark: true),
        ]);
    return Row(
      mainAxisAlignment: MainAxisAlignment.center,
      crossAxisAlignment: CrossAxisAlignment.end,
      children: [
        col(const Color(0xFF2D8CFF), Icons.videocam, 0.12),
        const SizedBox(width: 28),
        col(const Color(0xFF1DB954), Icons.music_note, 0.78),
      ],
    );
  }
}

class _ListArt extends StatelessWidget {
  const _ListArt();

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    Widget row(Color c, IconData i, double v) => Container(
          margin: const EdgeInsets.symmetric(vertical: 6),
          padding: const EdgeInsets.fromLTRB(12, 10, 14, 10),
          decoration: BoxDecoration(
            color: cs.surface,
            borderRadius: BorderRadius.circular(18),
            boxShadow: const [BoxShadow(color: Color(0x1A000000), blurRadius: 8, offset: Offset(0, 3))],
          ),
          child: Row(children: [
            Container(
              width: 32,
              height: 32,
              decoration: BoxDecoration(color: c, borderRadius: BorderRadius.circular(9)),
              child: Icon(i, size: 18, color: Colors.white),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Stack(alignment: Alignment.centerLeft, children: [
                Container(height: 6, decoration: BoxDecoration(color: cs.outlineVariant, borderRadius: BorderRadius.circular(3))),
                FractionallySizedBox(
                  widthFactor: v / 2,
                  child: Container(height: 6, decoration: BoxDecoration(color: cs.primary, borderRadius: BorderRadius.circular(3))),
                ),
              ]),
            ),
            const SizedBox(width: 12),
            SizedBox(
              width: 44,
              child: Text(pct(v),
                  textAlign: TextAlign.right,
                  style: TextStyle(fontWeight: FontWeight.w600, color: cs.onSurface)),
            ),
          ]),
        );
    return Column(mainAxisAlignment: MainAxisAlignment.center, children: [
      row(const Color(0xFF2D8CFF), Icons.videocam, 0.2),
      row(const Color(0xFF1DB954), Icons.music_note, 1.5),
      row(const Color(0xFFFF0033), Icons.play_arrow, 1.0),
    ]);
  }
}

class _PanelArt extends StatelessWidget {
  const _PanelArt();

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Center(
      child: Container(
        width: 210,
        height: 230,
        padding: const EdgeInsets.fromLTRB(12, 14, 12, 0),
        decoration: BoxDecoration(
          color: cs.surfaceContainerHighest,
          borderRadius: const BorderRadius.vertical(top: Radius.circular(28)),
          border: Border.all(color: cs.outline, width: 2),
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Column(children: [
              const _Bubble(color: Color(0xFF2D8CFF), icon: Icons.videocam, size: 38),
              const SizedBox(height: 6),
              const _Pill(level: 0.35, width: 38, height: 150, icon: Icons.music_note),
            ]),
            const SizedBox(width: 8),
            Column(children: [
              const _Bubble(color: Color(0xFF2D8CFF), icon: Icons.videocam, size: 38),
              const SizedBox(height: 6),
              const _Pill(level: 0.1, width: 38, height: 150, mark: true),
            ]),
            const SizedBox(width: 8),
            Column(children: [
              const _Bubble(color: Color(0xFF1DB954), icon: Icons.music_note, size: 38),
              const SizedBox(height: 6),
              const _Pill(level: 0.75, width: 38, height: 150, mark: true),
            ]),
          ],
        ),
      ),
    );
  }
}

class _BatteryArt extends StatelessWidget {
  const _BatteryArt();

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    Widget badge(IconData i, String label) => Column(mainAxisSize: MainAxisSize.min, children: [
          Container(
            width: 76,
            height: 76,
            decoration: BoxDecoration(
              color: cs.surface,
              shape: BoxShape.circle,
              boxShadow: const [BoxShadow(color: Color(0x22000000), blurRadius: 10, offset: Offset(0, 4))],
            ),
            child: Icon(i, size: 36, color: cs.primary),
          ),
          const SizedBox(height: 10),
          Text(label, style: TextStyle(fontWeight: FontWeight.w600, color: cs.onPrimaryContainer)),
        ]);
    return Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
      badge(Icons.power_settings_new, t('On / off', 'Aç / kapat')),
      badge(Icons.timer_outlined, '10 min'.replaceAll('min', appLang == 'tr' ? 'dk' : 'min')),
      badge(Icons.wifi_off, t('Offline', 'Çevrimdışı')),
    ]);
  }
}
