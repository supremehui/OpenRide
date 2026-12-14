package org.openride.core

import kotlin.math.*

data class JourneyFix(val latitude: Double, val longitude: Double, val time: Long,
    val elapsed: Long, val accuracy: Float, val speed: Float?)
data class JourneySample(val fix: JourneyFix, val metres: Double, val seconds: Double,
    val speedKmh: Double, val segment: Boolean)

/** Filter poor fixes and never join across a missing-location interval. */
class JourneyMotion {
    private var anchor: JourneyFix? = null
    private var seenElapsed = -1L
    fun accept(fix: JourneyFix): JourneySample? {
        if (!fix.latitude.isFinite() || !fix.longitude.isFinite() ||
            fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0 ||
            !fix.accuracy.isFinite() || fix.accuracy !in 0f..30f ||
            fix.elapsed <= seenElapsed) return null
        seenElapsed = fix.elapsed
        val previous = anchor
        if (previous == null) {
            anchor = fix
            return JourneySample(fix, 0.0, 0.0, 0.0, true)
        }
        val seconds = (fix.elapsed - previous.elapsed) / 1000.0
        if (seconds > 30) {
            anchor = fix
            return JourneySample(fix, 0.0, 0.0, 0.0, true)
        }
        val metres = distance(previous, fix)
        if (metres / seconds > 35) return null
        val reported = fix.speed?.takeIf { it.isFinite() && it >= 0f }
        val noise = max(5.0, min(18.0, (previous.accuracy + fix.accuracy) * 0.35))
        val still = reported != null && reported < 0.8f
        if (still) {
            anchor = fix
            return JourneySample(fix, 0.0, 0.0, 0.0, true)
        }
        if (metres < noise) return null
        anchor = fix
        return JourneySample(fix, metres, seconds, (metres / seconds * 3.6).coerceAtMost(126.0), false)
    }
    private fun distance(a: JourneyFix, b: JourneyFix): Double {
        val lat = Math.toRadians(b.latitude - a.latitude)
        val lon = Math.toRadians(b.longitude - a.longitude)
        val v = sin(lat / 2).pow(2) + cos(Math.toRadians(a.latitude)) *
            cos(Math.toRadians(b.latitude)) * sin(lon / 2).pow(2)
        return 6371000 * 2 * asin(sqrt(v.coerceIn(0.0, 1.0)))
    }
}
