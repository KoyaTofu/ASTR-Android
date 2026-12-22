package io.github.koyatofu.astr.core.time

import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

/** [now] より後に、次に来るこの時刻。今と同じか、もう過ぎていれば、明日になる。 */
fun LocalTime.nextAfter(now: Instant, zone: ZoneId): Instant {
    val today = now.toJavaInstant().atZone(zone).with(this)
    val next = if (today.toInstant() > now.toJavaInstant()) today else today.plusDays(1)
    return next.toInstant().toKotlinInstant()
}
