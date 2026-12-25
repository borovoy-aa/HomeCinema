import 'dart:async';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('method channel carries opaque parent only inside user action zone', () async {
    final calls=<MethodCall>[];
    final messenger=TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      calls.add(call);
      return call.method=='diagnostics' ? 'ok' : true;
    });
    try {
      await runZoned(() async {
        await native.invokeMethod<bool>('save', {'key':'private-key','value':'private value'});
        await native.invokeMethod<String>('diagnostics');
        await native.invokeMethod<bool>('traceActionEnd', {'id':123,'outcome':1});
      },zoneValues:{#node01ActionTrace:123});
      await native.invokeMethod<bool>('state');
      expect((calls[0].arguments as Map)['_traceParent'],123);
      expect((calls[0].arguments as Map)['key'],'private-key');
      expect((calls[1].arguments as Map)['_traceParent'],123);
      expect((calls[2].arguments as Map).containsKey('_traceParent'),isFalse);
      expect(calls[3].arguments,isNull);
    } finally {
      messenger.setMockMethodCallHandler(native,null);
    }
  });
}
