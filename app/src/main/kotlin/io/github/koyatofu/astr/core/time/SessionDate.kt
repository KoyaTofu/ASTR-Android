package io.github.koyatofu.astr.core.time

import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** 会話日付。[boundaryHour] 時（午前 4 時など）を、日の区切りとして数える。 */
fun Instant.toSessionDate(zone: ZoneId, boundaryHour: Int): LocalDate =
    toJavaInstant().atZone(zone).minusHours(boundaryHour.toLong()).toLocalDate()
