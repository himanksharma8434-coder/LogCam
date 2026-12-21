package com.example.logcam.presentation.viewmodel

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object ManualStopUtils {

    private val STANDARD_SHUTTER_DENOMINATORS = listOf(
        8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000,
        800, 640, 500, 400, 320, 250, 200, 160, 125, 120, 100, 80,
        60, 50, 48, 40, 30, 25, 24, 20, 15, 12, 10, 8, 6, 5, 4, 3, 2,
    )

    private val LONG_EXPOSURE_NS = listOf(
        1_000_000_000L, // 1s
        2_000_000_000L, // 2s
        4_000_000_000L, // 4s
    )

    /** Builds 1/3-stop ISO steps strictly bounded within runtime [isoRange]. */
    fun buildIsoStops(isoRange: IntRange): List<Int> {
        val min = isoRange.first.coerceAtLeast(1)
        val max = isoRange.last.coerceAtLeast(min)
        if (min == max) return listOf(min)

        val stops = sortedSetOf(min, max)
        var step = 0
        while (step < 48) {
            val raw = min * 2.0.pow(step / 3.0)
            val rounded = roundIsoStop(raw)
            if (rounded in min..max) {
                stops.add(rounded)
            }
            if (raw > max * 1.2) break
            step++
        }
        return stops.toList()
    }

    /** Builds shutter stops in nanoseconds strictly bounded within runtime [exposureRangeNs]. */
    fun buildShutterStops(exposureRangeNs: LongRange): List<Long> {
        val min = exposureRangeNs.first.coerceAtLeast(1L)
        val max = exposureRangeNs.last.coerceAtLeast(min)
        if (min == max) return listOf(min)

        val candidates = sortedSetOf<Long>()
        for (denom in STANDARD_SHUTTER_DENOMINATORS) {
            val ns = (1_000_000_000.0 / denom.toDouble()).roundToLong()
            if (ns in min..max) {
                candidates.add(ns)
            }
        }
        for (longNs in LONG_EXPOSURE_NS) {
            if (longNs in min..max) {
                candidates.add(longNs)
            }
        }

        if (candidates.size >= 4) {
            return candidates.toList()
        }

        // Fallback for unusual sensor ranges: log-spaced stops inside hardware bounds.
        val count = 16
        val fallback = sortedSetOf(min, max)
        val ratio = max.toDouble() / min.toDouble()
        for (i in 1 until count - 1) {
            val valNs = (min * ratio.pow(i.toDouble() / (count - 1))).roundToLong().coerceIn(min, max)
            fallback.add(valNs)
        }
        return fallback.toList()
    }

    fun nearestIndexLong(stops: List<Long>, target: Long): Int {
        if (stops.isEmpty()) return 0
        var bestIdx = 0
        var bestDiff = Long.MAX_VALUE
        for (i in stops.indices) {
            val diff = abs(stops[i] - target)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun nearestIndexInt(stops: List<Int>, target: Int): Int {
        if (stops.isEmpty()) return 0
        var bestIdx = 0
        var bestDiff = Int.MAX_VALUE
        for (i in stops.indices) {
            val diff = abs(stops[i] - target)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun formatShutterNs(ns: Long?): String {
        if (ns == null || ns <= 0L) return "--"
        if (ns >= 900_000_000L) {
            val sec = ns / 1_000_000_000.0
            return if (abs(sec - sec.roundToInt()) < 0.05) {
                "${sec.roundToInt()}s"
            } else {
                String.format(Locale.US, "%.1fs", sec)
            }
        }
        val denom = (1_000_000_000.0 / ns.toDouble()).roundToInt().coerceAtLeast(1)
        return "1/$denom"
    }

    fun formatFocusDistance(diopters: Float?): String {
        if (diopters == null) return "--"
        if (diopters < 0.05f) return "∞"
        val meters = 1f / diopters
        return if (meters >= 1f) {
            String.format(Locale.US, "%.1fm", meters)
        } else {
            "${(meters * 100f).roundToInt()}cm"
        }
    }

    private fun roundIsoStop(raw: Double): Int {
        return when {
            raw < 100 -> ((raw / 5.0).roundToInt() * 5).coerceAtLeast(1)
            raw < 1000 -> (raw / 10.0).roundToInt() * 10
            raw < 10000 -> (raw / 50.0).roundToInt() * 50
            else -> (raw / 100.0).roundToInt() * 100
        }
    }
}
