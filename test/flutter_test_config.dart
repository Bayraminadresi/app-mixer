import 'dart:async';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Uses the real Roboto that comes with Flutter. The default test font is much
/// wider, so texts would overflow in tests but not on a phone.
Future<void> testExecutable(FutureOr<void> Function() testMain) async {
  TestWidgetsFlutterBinding.ensureInitialized();
  final fonts =
      Directory('${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts')
          .listSync()
          .whereType<File>();
  final roboto = FontLoader('Roboto');
  for (final weight in ['regular', 'medium', 'bold']) {
    // The file names are upper or lower case depending on the system.
    final file = fonts.firstWhere((f) => f.path.toLowerCase().endsWith('roboto-$weight.ttf'));
    roboto.addFont(Future.value(ByteData.sublistView(file.readAsBytesSync())));
  }
  await roboto.load();
  await testMain();
}
