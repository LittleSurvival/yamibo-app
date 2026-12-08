"""Extra instruments for -06, applied on top of the unchanged navigation probe."""
from pathlib import Path


def path(name):
    result, = Path(".").rglob(name + ".kt")
    return result


def replace(source, old, new):
    assert source.count(old) == 1, old
    return source.replace(old, new)


probe = path("LatencyProbe")
s = probe.read_text()
s = replace(s, "    fun target", """    private val epoch = TimeSource.Monotonic.markNow()
    private val startup = MutableStateFlow(emptyMap<String, Double>())

    fun capture(name: String, value: Double = epoch.elapsedNow().inWholeNanoseconds / 1e6) {
        while (true) {
            val prev = startup.value
            if (name in prev || startup.compareAndSet(prev, prev + (name to value))) return
        }
    }

    fun startupTrace() = startup.value

    fun target""")
s = replace(s, "        current.value = Sample", '        capture("navigation")\n        current.value = Sample')
probe.write_text(s)

output = path("LatencyOutput")
s = output.read_text()
s = replace(s, "LatencyProbe.finished.await()", "LatencyProbe.finished.await() + LatencyProbe.startupTrace()")
output.write_text(s)

main = path("MainViewController")
s = main.read_text()
s = replace(s, "    /** Navigator Logic */", """    LatencyProbe.capture("firstCompose")
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos {
            LatencyProbe.capture("firstComposeFrame")
            LatencyProbe.capture("frameWallMs", platform.Foundation.NSDate().timeIntervalSince1970 * 1000.0)
        }
    }
    /** Navigator Logic */""")
s = replace(s, "                kotlinx.coroutines.delay(1200)", """                val early = fm.fileExistsAtPath(path + ".early")
                if (!early) {
                    kotlinx.coroutines.delay(1200)""")
s = replace(s, "                val screen =", """                } else {
                    androidx.compose.runtime.withFrameNanos { }
                }
                val screen =""")
main.write_text(s)

repo = path("DownloadRepositoryImpl")
s = repo.read_text()
pkg = "me.thenano.yamibo.yamibo_app.LatencyProbe"
for name in ("deviceKeyBegin", "deviceKeyEnd"):
    key = f'{pkg}.mark("{name}")'
    s = replace(s, key, f'{pkg}.capture("{name}Clock"); {key}')
key = 'val hash = "download-index-v1/$owner".encodeUtf8().hmacSha256(indexKey)'
s = replace(s, key, f"""val keyStart = kotlin.time.TimeSource.Monotonic.markNow()
        val measuredKey = indexKey
        {pkg}.capture("tagKeyAccessMs", keyStart.elapsedNow().inWholeNanoseconds / 1e6)
        {key.replace('hmacSha256(indexKey)', 'hmacSha256(measuredKey)')}""")
repo.write_text(s)
