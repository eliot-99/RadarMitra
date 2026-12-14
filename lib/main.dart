import 'dart:async';
import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setSystemUIOverlayStyle(const SystemUiOverlayStyle(
    statusBarColor: Colors.transparent,
    statusBarIconBrightness: Brightness.light,
    systemNavigationBarColor: Color(0xFF05090D),
  ));
  runApp(const RadarMitraApp());
}

const kBg = Color(0xFF05090D);
const kPanel = Color(0xFF0B141C);
const kPanel2 = Color(0xFF0E1B26);
const kLine = Color(0xFF1C2E3D);
const kText = Color(0xFFE8F4F2);
const kMuted = Color(0xFF8FA6B3);
const kGreen = Color(0xFF2EE6A8);
const kCyan = Color(0xFF38D6F5);
const kAmber = Color(0xFFFFC24B);
const kRed = Color(0xFFFF5D6C);

class Device {
  final String id, kind, name, extra;
  final int rssi, freq, ageMs, samples;
  final double distance, confidence;
  final double? bearing;
  double dispDist, dispBearing;
  Device.fromMap(Map m)
      : id = m['id'] as String,
        kind = m['kind'] as String,
        name = m['name'] as String,
        extra = (m['extra'] ?? '') as String,
        rssi = (m['rssi'] as num).toInt(),
        freq = (m['freq'] as num).toInt(),
        ageMs = (m['ageMs'] as num).toInt(),
        samples = (m['samples'] as num).toInt(),
        distance = (m['distance'] as num).toDouble(),
        confidence = (m['confidence'] as num).toDouble(),
        bearing = (m['bearing'] as num?)?.toDouble(),
        dispDist = (m['distance'] as num).toDouble(),
        dispBearing = ((m['bearing'] as num?)?.toDouble()) ?? 0;
  bool get isWifi => kind == 'wifi';
  Color get color => isWifi ? kCyan : kGreen;
  String get distLabel =>
      distance < 10 ? '${distance.toStringAsFixed(1)} m' : '${distance.round()} m';
  String get dirLabel {
    if (bearing == null) return 'rotate phone to find direction';
    const dirs = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];
    return '${dirs[((bearing! + 22.5) % 360 ~/ 45)]} ${bearing!.round()}°';
  }
}

class RadarMitraApp extends StatelessWidget {
  const RadarMitraApp({super.key});
  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'RadarMitra',
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: true).copyWith(
        scaffoldBackgroundColor: kBg,
        colorScheme: const ColorScheme.dark(
            primary: kGreen, secondary: kCyan, surface: kPanel),
        textTheme: ThemeData.dark().textTheme.apply(
            bodyColor: kText, displayColor: kText, fontFamily: 'Roboto'),
      ),
      home: const RadarScreen(),
    );
  }
}

class RadarScreen extends StatefulWidget {
  const RadarScreen({super.key});
  @override
  State<RadarScreen> createState() => _RadarScreenState();
}

class _RadarScreenState extends State<RadarScreen>
    with SingleTickerProviderStateMixin {
  static const _ch = MethodChannel('radarmmitra/radar');
  late final AnimationController _sweep;
  Timer? _timer;
  List<Device> _devices = [];
  final Map<String, Device> _prev = {};
  double _heading = 0, _dispHeading = 0;
  bool _hasPerms = true, _wifiOn = true, _northUp = false;
  String _filter = 'all';
  String? _selectedId;

  @override
  void initState() {
    super.initState();
    _sweep = AnimationController(
        vsync: this, duration: const Duration(seconds: 4))
      ..repeat();
    _poll();
    _timer = Timer.periodic(const Duration(milliseconds: 700), (_) => _poll());
  }

  @override
  void dispose() {
    _timer?.cancel();
    _sweep.dispose();
    super.dispose();
  }

  Future<void> _poll() async {
    try {
      final res = await _ch.invokeMapMethod<String, dynamic>('snapshot');
      if (res == null || !mounted) return;
      final raw = (res['devices'] as List).cast<Map>();
      final devs = raw.map((m) {
        final d = Device.fromMap(m);
        final p = _prev[d.id];
        if (p != null) {
          d.dispDist = p.dispDist;
          d.dispBearing = p.dispBearing;
        }
        return d;
      }).toList();
      setState(() {
        _heading = (res['heading'] as num).toDouble();
        _hasPerms = res['hasPermissions'] as bool;
        _wifiOn = res['wifiOn'] as bool;
        _devices = devs;
        _prev
          ..clear()
          ..addEntries(devs.map((d) => MapEntry(d.id, d)));
      });
    } on PlatformException {
      // native side not ready yet; next tick retries
    } on MissingPluginException {
      // running outside Android
    }
  }

  List<Device> get _shown => _filter == 'all'
      ? _devices
      : _devices.where((d) => d.kind == _filter).toList();

  Device? get _selected {
    for (final d in _devices) {
      if (d.id == _selectedId) return d;
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    // smooth heading + blip interpolation each frame via sweep listener
    return AnimatedBuilder(
      animation: _sweep,
      builder: (context, _) {
        var diff = _heading - _dispHeading;
        while (diff > 180) diff -= 360;
        while (diff < -180) diff += 360;
        _dispHeading = (_dispHeading + diff * 0.08 + 360) % 360;
        for (final d in _devices) {
          d.dispDist += (d.distance - d.dispDist) * 0.08;
          if (d.bearing != null) {
            var bd = d.bearing! - d.dispBearing;
            while (bd > 180) bd -= 360;
            while (bd < -180) bd += 360;
            d.dispBearing = (d.dispBearing + bd * 0.08 + 360) % 360;
          }
        }
        return Scaffold(
          body: SafeArea(
            child: Column(children: [
              _header(),
              if (!_hasPerms) _permBanner(),
              if (!_wifiOn) _wifiBanner(),
              _radar(),
              _controls(),
              Expanded(child: _list()),
            ]),
          ),
        );
      },
    );
  }

  Widget _header() {
    final wifi = _devices.where((d) => d.isWifi).length;
    final ble = _devices.length - wifi;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 10, 16, 4),
      child: Row(children: [
        Container(
          width: 38, height: 38,
          decoration: BoxDecoration(
            color: kPanel2, borderRadius: BorderRadius.circular(11),
            border: Border.all(color: kLine),
          ),
          child: const Icon(Icons.radar, color: kGreen, size: 22),
        ),
        const SizedBox(width: 10),
        Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('RadarMitra',
              style: TextStyle(fontSize: 19, fontWeight: FontWeight.w800, letterSpacing: .2)),
          Text('Wi-Fi $wifi  •  Bluetooth $ble  •  live',
              style: const TextStyle(fontSize: 11.5, color: kMuted)),
        ])),
        _statChip(Icons.explore, '${_dispHeading.round()}°'),
        const SizedBox(width: 8),
        IconButton(
          tooltip: 'Reset direction samples',
          onPressed: () => _ch.invokeMethod('resetBearings'),
          icon: const Icon(Icons.restart_alt, color: kMuted, size: 21),
        ),
      ]),
    );
  }

  Widget _statChip(IconData icon, String label) => Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
        decoration: BoxDecoration(
          color: kPanel, borderRadius: BorderRadius.circular(20),
          border: Border.all(color: kLine),
        ),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          Icon(icon, size: 15, color: kCyan),
          const SizedBox(width: 5),
          Text(label, style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700)),
        ]),
      );

  Widget _permBanner() => Container(
        margin: const EdgeInsets.fromLTRB(16, 6, 16, 0),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: const Color(0xFF2A1D08), borderRadius: BorderRadius.circular(12),
          border: Border.all(color: kAmber.withOpacity(.5)),
        ),
        child: Row(children: [
          const Icon(Icons.location_off, color: kAmber, size: 20),
          const SizedBox(width: 10),
          const Expanded(
            child: Text(
                'Location + Bluetooth permission lagbe Wi-Fi/Bluetooth scan er jonno.',
                style: TextStyle(fontSize: 12.5)),
          ),
          TextButton(
            onPressed: () => _ch.invokeMethod('requestPermissions'),
            child: const Text('Allow', style: TextStyle(color: kAmber, fontWeight: FontWeight.w800)),
          ),
        ]),
      );

  Widget _wifiBanner() => Container(
        margin: const EdgeInsets.fromLTRB(16, 6, 16, 0),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: kPanel, borderRadius: BorderRadius.circular(12),
          border: Border.all(color: kLine),
        ),
        child: const Row(children: [
          Icon(Icons.wifi_off, color: kRed, size: 20),
          SizedBox(width: 10),
          Expanded(child: Text('Wi-Fi off ache — router dekhte Wi-Fi on koro.',
              style: TextStyle(fontSize: 12.5))),
        ]),
      );

  Widget _radar() {
    final size = math.min(MediaQuery.of(context).size.width - 32, 360.0);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: GestureDetector(
        onTapDown: (details) => _tapRadar(details.localPosition, size),
        child: CustomPaint(
          size: Size(size, size),
          painter: RadarPainter(
            devices: _shown,
            heading: _dispHeading,
            northUp: _northUp,
            sweep: _sweep.value * 360,
            selectedId: _selectedId,
          ),
        ),
      ),
    );
  }

  void _tapRadar(Offset pos, double size) {
    final c = Offset(size / 2, size / 2);
    Device? best;
    var bestD = 36.0;
    for (final d in _shown) {
      final p = blipPos(d, c, size / 2 - 14, _dispHeading, _northUp);
      if (p == null) continue;
      final dist = (p - pos).distance;
      if (dist < bestD) { bestD = dist; best = d; }
    }
    if (best != null) {
      setState(() => _selectedId = best!.id);
      _showDetail(best);
    }
  }

  Widget _controls() {
    Widget chip(String value, String label, IconData icon) {
      final active = _filter == value;
      return GestureDetector(
        onTap: () => setState(() => _filter = value),
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 200),
          padding: const EdgeInsets.symmetric(horizontal: 13, vertical: 8),
          decoration: BoxDecoration(
            color: active ? kGreen.withOpacity(.16) : kPanel,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: active ? kGreen : kLine),
          ),
          child: Row(mainAxisSize: MainAxisSize.min, children: [
            Icon(icon, size: 15, color: active ? kGreen : kMuted),
            const SizedBox(width: 6),
            Text(label,
                style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w700,
                    color: active ? kGreen : kMuted)),
          ]),
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 2, 16, 10),
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Row(children: [
        chip('all', 'All', Icons.radar),
        const SizedBox(width: 8),
        chip('wifi', 'Wi-Fi', Icons.wifi),
        const SizedBox(width: 8),
        chip('ble', 'Bluetooth', Icons.bluetooth),
        const SizedBox(width: 8),
        GestureDetector(
          onTap: () => setState(() => _northUp = !_northUp),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 8),
            decoration: BoxDecoration(
              color: kPanel, borderRadius: BorderRadius.circular(20),
              border: Border.all(color: kLine),
            ),
            child: Row(mainAxisSize: MainAxisSize.min, children: [
              Icon(_northUp ? Icons.north : Icons.navigation,
                  size: 14, color: kCyan),
              const SizedBox(width: 5),
              Text(_northUp ? 'North up' : 'Heading up',
                  style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: kMuted)),
            ]),
          ),
        ),
        ]),
      ),
    );
  }

  Widget _list() {
    final shown = _shown;
    if (shown.isEmpty) {
      return const Center(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Icon(Icons.radar, size: 44, color: kLine),
          SizedBox(height: 10),
          Text('Scanning… kachakachi device khujchi',
              style: TextStyle(color: kMuted, fontSize: 13)),
          SizedBox(height: 4),
          Text('Phone ta aste aste ghorale direction bujhbe',
              style: TextStyle(color: kMuted, fontSize: 11.5)),
        ]),
      );
    }
    return ListView.builder(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      itemCount: shown.length,
      itemBuilder: (context, i) => _deviceCard(shown[i]),
    );
  }

  Widget _deviceCard(Device d) {
    final selected = d.id == _selectedId;
    final strength = ((d.rssi + 95) / 65).clamp(0.0, 1.0);
    return GestureDetector(
      onTap: () {
        setState(() => _selectedId = d.id);
        _showDetail(d);
      },
      child: Container(
        margin: const EdgeInsets.only(bottom: 8),
        padding: const EdgeInsets.symmetric(horizontal: 13, vertical: 11),
        decoration: BoxDecoration(
          color: selected ? kPanel2 : kPanel,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: selected ? d.color : kLine),
        ),
        child: Row(children: [
          Container(
            width: 40, height: 40,
            decoration: BoxDecoration(
              color: d.color.withOpacity(.13),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Icon(d.isWifi ? Icons.wifi : Icons.bluetooth,
                color: d.color, size: 21),
          ),
          const SizedBox(width: 11),
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(d.name,
                  maxLines: 1, overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700)),
              const SizedBox(height: 2),
              Text(
                d.bearing == null
                    ? '${d.rssi} dBm • direction pete phone ghorao'
                    : '${d.rssi} dBm • ${d.dirLabel} • confidence ${(d.confidence * 100).round()}%',
                style: const TextStyle(fontSize: 11.5, color: kMuted),
              ),
              const SizedBox(height: 6),
              ClipRRect(
                borderRadius: BorderRadius.circular(3),
                child: LinearProgressIndicator(
                  value: strength, minHeight: 4,
                  backgroundColor: kLine,
                  valueColor: AlwaysStoppedAnimation(
                      strength > .55 ? kGreen : strength > .3 ? kAmber : kRed),
                ),
              ),
            ]),
          ),
          const SizedBox(width: 10),
          Column(crossAxisAlignment: CrossAxisAlignment.end, children: [
            Text(d.distLabel,
                style: TextStyle(
                    fontSize: 16, fontWeight: FontWeight.w800, color: d.color)),
            Text(d.isWifi ? '${(d.freq / 1000).toStringAsFixed(1)} GHz' : 'BLE',
                style: const TextStyle(fontSize: 10.5, color: kMuted)),
          ]),
        ]),
      ),
    );
  }

  void _showDetail(Device initial) {
    showModalBottomSheet(
      context: context,
      backgroundColor: kPanel,
      shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(22))),
      builder: (context) => StatefulBuilder(builder: (context, setSheet) {
        // refresh sheet content on each poll tick
        Timer(const Duration(milliseconds: 750), () {
          if (context.mounted) setSheet(() {});
        });
        final d = _selected ?? initial;
        final strength = ((d.rssi + 95) / 65).clamp(0.0, 1.0);
        return Padding(
          padding: const EdgeInsets.fromLTRB(20, 14, 20, 28),
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Container(width: 42, height: 4,
                decoration: BoxDecoration(
                    color: kLine, borderRadius: BorderRadius.circular(2))),
            const SizedBox(height: 16),
            Row(children: [
              Container(
                width: 48, height: 48,
                decoration: BoxDecoration(
                  color: d.color.withOpacity(.13),
                  borderRadius: BorderRadius.circular(14),
                ),
                child: Icon(d.isWifi ? Icons.wifi : Icons.bluetooth,
                    color: d.color, size: 26),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Text(d.name,
                      maxLines: 1, overflow: TextOverflow.ellipsis,
                      style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w800)),
                  Text(d.extra, style: const TextStyle(fontSize: 11.5, color: kMuted)),
                ]),
              ),
              Text(d.distLabel,
                  style: TextStyle(fontSize: 22, fontWeight: FontWeight.w800, color: d.color)),
            ]),
            const SizedBox(height: 18),
            Row(children: [
              _detailStat('Signal', '${d.rssi} dBm'),
              _detailStat('Direction', d.dirLabel),
              _detailStat('Confidence', '${(d.confidence * 100).round()}%'),
            ]),
            const SizedBox(height: 16),
            ClipRRect(
              borderRadius: BorderRadius.circular(4),
              child: LinearProgressIndicator(
                value: strength, minHeight: 8, backgroundColor: kLine,
                valueColor: AlwaysStoppedAnimation(
                    strength > .55 ? kGreen : strength > .3 ? kAmber : kRed),
              ),
            ),
            const SizedBox(height: 12),
            Text(
              d.bearing == null
                  ? 'Direction ber korte phone ta dhire dhire 360° ghorao — jekhane signal sobcheye strong, device sedikei.'
                  : 'Arrow er dike egole signal barle bujhbe thik pothe acho. Distance RSSI theke estimate, wall thakle beshi dekhate pare.',
              style: const TextStyle(fontSize: 12, color: kMuted, height: 1.45),
            ),
          ]),
        );
      }),
    );
  }

  Widget _detailStat(String label, String value) => Expanded(
        child: Container(
          margin: const EdgeInsets.symmetric(horizontal: 3),
          padding: const EdgeInsets.symmetric(vertical: 10),
          decoration: BoxDecoration(
            color: kPanel2, borderRadius: BorderRadius.circular(12),
            border: Border.all(color: kLine),
          ),
          child: Column(children: [
            Text(value,
                style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
            const SizedBox(height: 2),
            Text(label, style: const TextStyle(fontSize: 10.5, color: kMuted)),
          ]),
        ),
      );
}

Offset? blipPos(Device d, Offset center, double radius, double heading, bool northUp) {
  if (d.bearing == null) return null;
  final rel = northUp ? d.dispBearing : d.dispBearing - heading;
  final ang = (rel - 90) * math.pi / 180;
  // log scale: 0.3m at centre, 60m at edge
  final t = (math.log(d.dispDist.clamp(0.3, 60) / 0.3) / math.log(200)).clamp(0.0, 1.0);
  final r = 18 + t * (radius - 18);
  return center + Offset(math.cos(ang) * r, math.sin(ang) * r);
}

class RadarPainter extends CustomPainter {
  final List<Device> devices;
  final double heading, sweep;
  final bool northUp;
  final String? selectedId;
  RadarPainter({
    required this.devices, required this.heading, required this.sweep,
    required this.northUp, required this.selectedId,
  });

  @override
  void paint(Canvas canvas, Size size) {
    final c = Offset(size.width / 2, size.height / 2);
    final radius = size.width / 2 - 14;
    final ringPaint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1
      ..color = kLine;
    // background disc
    canvas.drawCircle(c, radius + 8,
        Paint()..color = const Color(0xFF07111A));
    canvas.drawCircle(c, radius + 8, ringPaint);
    for (var i = 1; i <= 4; i++) {
      canvas.drawCircle(c, radius * i / 4, ringPaint);
    }
    // range labels
    for (final (t, label) in [(0.25, '2m'), (0.5, '6m'), (0.75, '20m'), (1.0, '60m')]) {
      _text(canvas, label, c + Offset(4, -radius * t + 3), 9, kMuted);
    }
    // cross lines
    canvas.drawLine(c - Offset(radius, 0), c + Offset(radius, 0), ringPaint);
    canvas.drawLine(c - Offset(0, radius), c + Offset(0, radius), ringPaint);
    // compass ticks + cardinal labels
    final rot = northUp ? 0.0 : -heading;
    for (var deg = 0; deg < 360; deg += 15) {
      final a = (deg + rot - 90) * math.pi / 180;
      final long = deg % 90 == 0;
      final p1 = c + Offset(math.cos(a), math.sin(a)) * (radius + (long ? 2 : 5));
      final p2 = c + Offset(math.cos(a), math.sin(a)) * (radius + 8);
      canvas.drawLine(p1, p2,
          Paint()..color = long ? kCyan : kLine..strokeWidth = long ? 2 : 1);
    }
    const cards = ['N', 'E', 'S', 'W'];
    for (var i = 0; i < 4; i++) {
      final a = (i * 90 + rot - 90) * math.pi / 180;
      final p = c + Offset(math.cos(a), math.sin(a)) * (radius - 12);
      _text(canvas, cards[i], p - const Offset(4, 6), 12,
          i == 0 ? kRed : kMuted, bold: true);
    }
    // sweep trail
    final sweepAng = (sweep - 90) * math.pi / 180;
    for (var i = 0; i < 40; i++) {
      final a = sweepAng - i * 0.022;
      canvas.drawLine(
        c, c + Offset(math.cos(a), math.sin(a)) * radius,
        Paint()
          ..color = kGreen.withOpacity(0.20 * (1 - i / 40))
          ..strokeWidth = 2,
      );
    }
    canvas.drawLine(c, c + Offset(math.cos(sweepAng), math.sin(sweepAng)) * radius,
        Paint()..color = kGreen.withOpacity(.85)..strokeWidth = 1.6);
    // heading wedge (where phone faces)
    if (northUp) {
      final a = (heading - 90) * math.pi / 180;
      canvas.drawLine(c, c + Offset(math.cos(a), math.sin(a)) * 26,
          Paint()..color = kAmber..strokeWidth = 2.4);
    }
    // blips
    for (final d in devices) {
      final p = blipPos(d, c, radius, heading, northUp);
      if (p == null) continue;
      final fresh = d.ageMs < 12000;
      final col = d.color.withOpacity(fresh ? 1 : .35);
      canvas.drawCircle(p, d.id == selectedId ? 13 : 10,
          Paint()..color = col.withOpacity(.18));
      canvas.drawCircle(p, d.id == selectedId ? 6 : 4.5, Paint()..color = col);
      if (d.id == selectedId) {
        canvas.drawCircle(p, 13,
            Paint()..style = PaintingStyle.stroke..color = col..strokeWidth = 1.4);
        _text(canvas, d.name, p + const Offset(10, -14), 10.5, kText, bold: true);
      }
    }
    // centre
    canvas.drawCircle(c, 5, Paint()..color = kText);
    canvas.drawCircle(c, 9,
        Paint()..style = PaintingStyle.stroke..color = kText.withOpacity(.4));
    final unknown = devices.where((d) => d.bearing == null).length;
    if (unknown > 0) {
      _text(canvas, '$unknown device er direction ekhono jana nei — phone ghorao',
          Offset(c.dx - 108, size.height - 16), 10, kMuted);
    }
  }

  void _text(Canvas canvas, String s, Offset pos, double fontSize, Color color,
      {bool bold = false}) {
    final tp = TextPainter(
      text: TextSpan(
          text: s,
          style: TextStyle(
              fontSize: fontSize, color: color,
              fontWeight: bold ? FontWeight.w800 : FontWeight.w500)),
      textDirection: TextDirection.ltr,
    )..layout();
    tp.paint(canvas, pos);
  }

  @override
  bool shouldRepaint(covariant RadarPainter old) => true;
}
