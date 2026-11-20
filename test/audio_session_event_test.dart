import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_callkit_incoming/entities/call_event.dart';
import 'package:flutter_callkit_incoming/flutter_callkit_incoming.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('Audio session wire contract', () {
    const channel = 'flutter_callkit_incoming_events';
    const codec = StandardMethodCodec();
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    late Completer<void> listening;
    late StreamSubscription<CallEvent?> subscription;
    late List<CallEvent?> events;
    late List<Object> errors;

    setUp(() {
      listening = Completer<void>();
      events = [];
      errors = [];
      messenger.setMockMethodCallHandler(const MethodChannel(channel), (call) async {
        if (call.method == 'listen') listening.complete();
        return null;
      });
      subscription = FlutterCallkitIncoming.onEvent.listen(
        events.add,
        onError: (Object error) => errors.add(error),
      );
    });

    tearDown(() async {
      await subscription.cancel();
      messenger.setMockMethodCallHandler(const MethodChannel(channel), null);
    });

    Future<void> send(Object? body) async {
      await listening.future;
      final delivered = Completer<void>();
      ServicesBinding.instance.channelBuffers.push(
        channel,
        codec.encodeSuccessEnvelope({
          'event': CallEventConstants.actionCallToggleAudioSession,
          'body': body,
        }),
        (_) => delivered.complete(),
      );
      await delivered.future;
    }

    for (final key in ['isActive', 'isActivate']) {
      for (final value in [true, false]) {
        test('$key=$value reaches the typed event', () async {
          await send({key: value});
          expect(events, hasLength(1));
          expect(events.single, isA<CallEventActionCallToggleAudioSession>());
          expect((events.single as CallEventActionCallToggleAudioSession).isActive,
              value);
          expect(errors, isEmpty);
        });
      }
    }

    for (final value in [true, false]) {
      test('isActive=$value takes precedence over conflicting legacy key', () async {
        await send({'isActive': value, 'isActivate': !value});
        expect((events.single as CallEventActionCallToggleAudioSession).isActive,
            value);
      });
    }

    test('malformed events are isolated and subsequent valid events continue', () async {
      for (final body in <Object?>[
        null,
        'invalid body',
        <String, Object?>{},
        {'isActive': null, 'isActivate': true},
        {'isActive': 'true', 'isActivate': true},
        {'isActive': 1},
        {'isActivate': 'false'},
      ]) {
        await send(body);
        await send({'isActive': true});
        await send({'isActive': false});
      }
      expect(errors, isEmpty);
      expect(events, hasLength(21));
      for (var index = 0; index < events.length; index += 3) {
        expect(events[index], isNull);
        expect((events[index + 1] as CallEventActionCallToggleAudioSession).isActive,
            isTrue);
        expect((events[index + 2] as CallEventActionCallToggleAudioSession).isActive,
            isFalse);
      }
    });
  });
}
