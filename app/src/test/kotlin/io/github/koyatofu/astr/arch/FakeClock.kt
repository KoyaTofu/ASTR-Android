package io.github.koyatofu.astr.arch

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** 手で進める時計。 */
class FakeClock(var now: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
    override fun now(): Instant = now

    fun advance(by: Duration) {
        now += by
    }
}
