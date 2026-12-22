import 'package:material_ui/material_ui.dart';
import 'package:flutter_floating/floating/assist/floating_edge_type.dart';
import 'package:flutter_floating/floating/assist/fposition.dart';
import 'package:flutter_floating/floating/floating_overlay.dart';

class FloatingWindow extends StatefulWidget with FloatingBase {
  const FloatingWindow({super.key});

  @override
  State<FloatingWindow> createState() => _FloatingWindowState();
}

class _FloatingWindowState extends State<FloatingWindow> {
  FloatingOverlay? floating;
  bool isFullScreen = false;

  @override
  void initState() {
    super.initState();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;

    return StatefulBuilder(
      builder: (context, setState) {
        return Material(
          color: Colors.transparent,
          child: Container(
            decoration: BoxDecoration(
              color: scheme.surface,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(
                color: scheme.outlineVariant.withValues(alpha: 0.5),
              ),
              boxShadow: [
                BoxShadow(
                  color: Colors.black.withAlpha((0.2 * 255).toInt()),
                  blurRadius: 20.0,
                  offset: const Offset(0, 4),
                ),
              ],
            ),
            width: isFullScreen
                ? MediaQuery.of(context).size.width
                : MediaQuery.of(context).size.width * 0.8,
            height: isFullScreen
                ? MediaQuery.of(context).size.height
                : MediaQuery.of(context).size.height * 0.6,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Container(
                  height: 35.0,
                  padding: const EdgeInsets.symmetric(horizontal: 16.0),
                  decoration: BoxDecoration(
                    color: scheme.primary,
                    borderRadius: const BorderRadius.only(
                      topLeft: Radius.circular(8),
                      topRight: Radius.circular(8),
                    ),
                  ),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [
                      const Row(children: []),
                      Row(
                        children: [
                          IconButton(
                            icon: const Icon(Icons.crop_square,
                                color: Colors.white),
                            onPressed: () {
                              setState(() {
                                isFullScreen = !isFullScreen;
                              });
                            },
                          ),
                          IconButton(
                            icon: const Icon(Icons.close, color: Colors.white),
                            onPressed: () {
                              floating?.close();
                            },
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 16),
                const Expanded(
                  child: Center(child: Text('')),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

mixin FloatingBase {
  void initializeFloating(BuildContext context, Widget content) {
    final floating = FloatingOverlay(
      content,
      slideType: FloatingEdgeType.onPoint,
      position: FPosition<double>(
        MediaQuery.of(context).size.width / 2 -
            (MediaQuery.of(context).size.width * 0.4),
        MediaQuery.of(context).size.height / 2 -
            (MediaQuery.of(context).size.height * 0.3),
      ),
    );

    floating.open(context);
  }
}
