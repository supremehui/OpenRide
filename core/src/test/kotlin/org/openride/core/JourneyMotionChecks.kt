// Custom fork GPS checks using synthetic coordinates and timestamps only.
package org.openride.core

fun main() {
    fun fix(t: Long, latitude: Double = 31.0, accuracy: Float = 5f, speed: Float? = 5f) =
        JourneyFix(latitude, 121.0, 1700000000000L + t, t, accuracy, speed)
    val motion = JourneyMotion()
    check(motion.accept(fix(1000))?.segment == true)
    check(motion.accept(fix(1000)) == null)
    check(motion.accept(fix(3000, 31.0001, 80f)) == null)
    val moving = checkNotNull(motion.accept(fix(4000, 31.0001)))
    check(moving.metres in 10.0..12.0 && moving.seconds == 3.0 && !moving.segment)
    check(motion.accept(fix(5000, 32.0)) == null)
    val resumed = checkNotNull(motion.accept(fix(6000, 31.0002)))
    check(resumed.metres in 10.0..12.0)
    val gap = checkNotNull(motion.accept(fix(60000, 31.01)))
    check(gap.segment && gap.metres == 0.0)
    val stationary = checkNotNull(motion.accept(fix(62000, 31.0101, speed = 0f)))
    check(stationary.metres == 0.0 && stationary.speedKmh == 0.0)
    check(motion.accept(fix(64000, Double.NaN)) == null)
    println("Journey GPS checks passed: poor accuracy, duplicate samples, spikes, gaps and stationary drift")
}
