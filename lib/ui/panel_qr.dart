import 'package:material_ui/material_ui.dart';
import 'package:qr/qr.dart';

/// Accept only the exact LAN endpoint published by PanelManager/PanelHttp.
/// No credentials, query parameters, fragments or arbitrary outside addresses.
String? lanPanelAddress(Object? value) {
  if (value is! String || value.length > 48) return null;
  final match = RegExp(r'^https://([0-9.]+):18762/panel/$').firstMatch(value);
  if (match == null) return null;
  final parts = match.group(1)!.split('.');
  if (parts.length != 4) return null;
  final octets = <int>[];
  for (final part in parts) {
    final n = int.tryParse(part);
    if (n == null || n < 0 || n > 255 || '$n' != part) return null;
    octets.add(n);
  }
  if (octets[0] != 10 &&
      !(octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) &&
      !(octets[0] == 192 && octets[1] == 168)) {
    return null;
  }
  // Exact match, including no trailing line break.
  if (value != 'https://${octets.join('.')}:18762/panel/') return null;
  return value;
}

/// Expand in place (not a separate modal that might keep an expired address).
/// Generate once on request, and again only when the endpoint changes.
class PanelQr extends StatefulWidget {
  const PanelQr({super.key, required this.url});

  final String url;

  @override
  State<PanelQr> createState() => _PanelQrState();
}

class _PanelQrState extends State<PanelQr> {
  QrImage? _image;

  QrImage? _encode() {
    final url = lanPanelAddress(widget.url);
    if (url == null) return null;
    final code = QrCode(
      payload: QrPayload.fromString(url),
      errorCorrectLevel: QrErrorCorrectLevel.medium,
    );
    return QrImage(code);
  }

  @override
  void didUpdateWidget(covariant PanelQr oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.url != widget.url && _image != null) {
      _image = _encode();
    }
  }

  @override
  Widget build(BuildContext context) {
    final image = _image;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TextButton.icon(
          onPressed: () =>
              setState(() => _image = image == null ? _encode() : null),
          icon: const Icon(Icons.qr_code_2),
          label: Text(image == null ? 'Показать QR-код' : 'Скрыть QR-код'),
        ),
        if (image != null) ...[
          Center(
            child: Semantics(
              label: 'QR-код адреса локальной веб-панели',
              image: true,
              child: RepaintBoundary(
                key: const ValueKey('panel-address-qr'),
                child: SizedBox.square(
                  dimension: 176,
                  child: CustomPaint(
                    painter: _PanelQrPainter(image),
                    isComplex: true,
                  ),
                ),
              ),
            ),
          ),
          const Padding(
            padding: EdgeInsets.only(top: 8),
            child: Text(
              'Откройте Камеру на другом устройстве в этой же сети и наведите на QR-код. Для первого входа настройте доверие сертификату и подключите браузер ниже.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: 13),
            ),
          ),
        ],
      ],
    );
  }
}

class _PanelQrPainter extends CustomPainter {
  const _PanelQrPainter(this.image);

  final QrImage image;

  @override
  void paint(Canvas canvas, Size size) {
    final white = Paint()..color = const Color(0xffffffff);
    canvas.drawRect(Offset.zero & size, white);
    // At least four white modules on all sides, with integer module widths.
    // Uniform black-and-white modules avoid interference from the app theme.
    final width = size.shortestSide;
    final step = (width / (image.moduleCount + 8)).floorToDouble();
    if (step < 1) return;
    final side = image.moduleCount * step;
    final x = ((size.width - side) / 2).floorToDouble();
    final y = ((size.height - side) / 2).floorToDouble();
    final black = Paint()
      ..color = const Color(0xff000000)
      ..isAntiAlias = false;
    for (var row = 0; row < image.moduleCount; row++) {
      for (var column = 0; column < image.moduleCount; column++) {
        if (image.isDark(row, column)) {
          canvas.drawRect(
            Rect.fromLTWH(x + column * step, y + row * step, step, step),
            black,
          );
        }
      }
    }
  }

  @override
  bool shouldRepaint(covariant _PanelQrPainter oldDelegate) =>
      !identical(image, oldDelegate.image);
}
