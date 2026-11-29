package ro.upb.traveler.auth

import kotlin.time.Clock

/** The current time in milliseconds since 1970. A fake in the tests makes the 30-day rule easy to check. */
fun interface EpochClock {
    fun nowMillis(): Long
}

object SystemEpochClock : EpochClock {
    override fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
