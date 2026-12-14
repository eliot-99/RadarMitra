import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:radarmmitra/main.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const ch = MethodChannel('radarmmitra/radar');
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(ch, (call) async {
      if (call.method == 'snapshot') {
        return {
          'heading': 42.0, 'headingAccuracy': 3, 'hasPermissions': true,
          'wifiOn': true,
          'devices': [
            {'id':'wifi:aa','kind':'wifi','name':'HomeRouter_5G','rssi':-48,'freq':5180,'distance':2.4,'bearing':35.0,'confidence':0.82,'extra':'aa:bb - ch 36','ageMs':500,'samples':40},
            {'id':'ble:bb','kind':'ble','name':'Mi Band 8','rssi':-63,'freq':2400,'distance':3.1,'bearing':140.0,'confidence':0.64,'extra':'bb:cc','ageMs':800,'samples':30},
            {'id':'wifi:cc','kind':'wifi','name':'NeighbourWiFi','rssi':-79,'freq':2437,'distance':18.0,'bearing':null,'confidence':0.0,'extra':'cc:dd - ch 6','ageMs':900,'samples':4},
          ],
        };
      }
      return true;
    });
  });
  testWidgets('radar screen renders devices', (tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const RadarMitraApp());
    await tester.pump(const Duration(milliseconds: 900));
    expect(find.text('RadarMitra'), findsOneWidget);
    expect(find.text('HomeRouter_5G'), findsOneWidget);
    expect(find.text('Mi Band 8'), findsOneWidget);
    await expectLater(find.byType(RadarScreen),
        matchesGoldenFile('goldens/radar.png'));
  });
}
