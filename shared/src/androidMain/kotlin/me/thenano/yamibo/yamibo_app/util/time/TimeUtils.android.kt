package me.thenano.yamibo.yamibo_app.util.time

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

internal actual fun deviceLocalDay(): String {
    val now = currentTimeMillis()
    return (now + java.util.TimeZone.getDefault().getOffset(now)).floorDiv(86_400_000L).toString()
}
