import 'package:flutter/services.dart';

/// Empêche la mise en veille de l'écran (FLAG_KEEP_SCREEN_ON sur la fenêtre Android).
class ScreenAwake {
  static const _ch = MethodChannel('youplay/screen');

  static Future<void> keepOn(bool on) async {
    try {
      await _ch.invokeMethod('keepOn', {'on': on});
    } catch (_) {}
  }
}
