package me.thenano.yamibo.yamibo_app.util.time

import platform.Foundation.*

actual fun currentTimeMillis(): Long =
    (NSDate().timeIntervalSince1970 * 1000).toLong()

internal actual fun deviceLocalDay(): String {
    val now = NSDate()
    val offset = NSTimeZone.localTimeZone.secondsFromGMTForDate(now)
    return (now.timeIntervalSince1970.toLong() + offset).floorDiv(86_400L).toString()
}
