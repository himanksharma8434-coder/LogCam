import 'package:flutter/material.dart';

class StrengthSliderPanel extends StatelessWidget {
  const StrengthSliderPanel({
    super.key,
    required this.strength,
    required this.logEnabled,
    required this.locked,
    required this.onChanged,
    required this.onReset,
  });

  final double strength;
  final bool logEnabled;
  final bool locked;
  final ValueChanged<double> onChanged;
  final VoidCallback onReset;

  @override
  Widget build(BuildContext context) {
    final pct = (strength * 100).round();

    return Container(
      constraints: const BoxConstraints(maxWidth: 440),
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
      decoration: BoxDecoration(
        color: const Color(0xCC0E1014),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: const Color(0x28FFFFFF)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            children: [
              const Text(
                'LOG STRENGTH',
                style: TextStyle(
                  color: Color(0xFFD1D5DB),
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                  letterSpacing: 0.6,
                ),
              ),
              const SizedBox(width: 8),
              if (!logEnabled)
                const Text(
                  '(slider turns curve on)',
                  style: TextStyle(
                    color: Color(0xFF9CA3AF),
                    fontSize: 10,
                  ),
                ),
              const Spacer(),
              Text(
                '${strength.toStringAsFixed(2)} ($pct%)',
                style: const TextStyle(
                  color: Color(0xFFFBBF24),
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  fontFeatures: [FontFeature.tabularFigures()],
                ),
              ),
              const SizedBox(width: 10),
              TextButton(
                onPressed: locked ? null : onReset,
                style: TextButton.styleFrom(
                  minimumSize: const Size(44, 26),
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                  foregroundColor: const Color(0xFFD1D5DB),
                  backgroundColor: const Color(0x1AFFFFFF),
                ),
                child: const Text(
                  '0.50',
                  style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
          SliderTheme(
            data: SliderTheme.of(context).copyWith(
              activeTrackColor: const Color(0xFFF59E0B),
              inactiveTrackColor: const Color(0x33FFFFFF),
              thumbColor: const Color(0xFFFBBF24),
              overlayColor: const Color(0x33F59E0B),
              trackHeight: 3,
              thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 7),
            ),
            child: Slider(
              value: strength.clamp(0.0, 1.0),
              min: 0.0,
              max: 1.0,
              divisions: 100,
              onChanged: locked ? null : onChanged,
            ),
          ),
        ],
      ),
    );
  }
}
