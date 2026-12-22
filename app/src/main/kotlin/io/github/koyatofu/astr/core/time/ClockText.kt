package io.github.koyatofu.astr.core.time

import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val TIME = DateTimeFormatter.ofPattern("H:mm")
private val DATE_TIME = DateTimeFormatter.ofPattern("M/d H:mm")

/** 時刻を、画面、通知、AI への言葉に使う短い形にする。今日でなければ、日も付ける。 */
fun Instant.toClockText(now: Instant, zone: ZoneId): String {
    val at = toJavaInstant().atZone(zone)
    val today = now.toJavaInstant().atZone(zone).toLocalDate()
    // 出したまま日をまたいでも誤りにならないように、「明日」とは書かない
    return if (at.toLocalDate() == today) TIME.format(at) else DATE_TIME.format(at)
}
