import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/app_localizations.dart';

enum OutputKind { phone, bluetooth, wired, usb }

/// Sortie audio du téléphone : écouteurs Bluetooth (avec leur nom), casque filaire ou USB, sinon le téléphone.
class AudioOutput {
  const AudioOutput(this.kind, [this.name]);
  final OutputKind kind;
  final String? name; // nom de l'appareil Bluetooth, s'il est connu

  bool get external => kind != OutputKind.phone;

  String label(AppLocalizations l) => switch (kind) {
        OutputKind.phone => l.thisDevice,
        OutputKind.bluetooth => name ?? l.outputBluetooth,
        OutputKind.wired => l.outputWired,
        OutputKind.usb => l.outputUsb,
      };

  static AudioOutput fromMap(Map<dynamic, dynamic>? m) {
    final kind = OutputKind.values.asNameMap()[m?['kind']] ?? OutputKind.phone;
    final name = (m?['name'] as String?)?.trim();
    return AudioOutput(kind, name == null || name.isEmpty ? null : name);
  }
}

/// Suit les branchements/débranchements signalés par Android (canal `youplay/output`).
class AudioOutputNotifier extends Notifier<AudioOutput> {
  static const _ch = MethodChannel('youplay/output');

  @override
  AudioOutput build() {
    if (kIsWeb || !Platform.isAndroid) return const AudioOutput(OutputKind.phone);
    _ch.setMethodCallHandler((call) async {
      if (call.method == 'changed') state = AudioOutput.fromMap(call.arguments as Map?);
    });
    _ch.invokeMapMethod<String, dynamic>('current').then((m) {
      if (ref.mounted) state = AudioOutput.fromMap(m);
    }).catchError((_) {});
    ref.onDispose(() => _ch.setMethodCallHandler(null));
    return const AudioOutput(OutputKind.phone);
  }
}

final audioOutputProvider = NotifierProvider<AudioOutputNotifier, AudioOutput>(AudioOutputNotifier.new);
