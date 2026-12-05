"""Run after inject.py --stages in a disposable source archive, once per build."""
import hashlib
import subprocess
import sys
from pathlib import Path

pkg = "me.thenano.yamibo.yamibo_app"
probe = pkg + ".LatencyProbe"


def replace(path, old, new):
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        raise ValueError(f"{path}: expected one occurrence of {old!r}, got {text.count(old)}")
    path.write_text(text.replace(old, new), encoding="utf-8")


def app(name, source="commonMain"):
    path, = Path("composeApp/src", source).rglob(name + ".kt")
    return path


def shared(source, name, code):
    path = Path("shared/src", source, "kotlin", *pkg.split("."), name + ".kt")
    with path.open("x", encoding="utf-8") as f:
        f.write(f"package {pkg}\n" + code)


marker = hashlib.sha256(b"https://reader.invalid/marker-1.png").hexdigest()
shared("commonMain", "LatencyProbe", """
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import me.thenano.yamibo.yamibo_app.repository.download.ArchivedImage

object LatencyProbe {
    private class Sample(val start: TimeMark, val events: Map<String, Double>)
    private val current = MutableStateFlow<Sample?>(null)
    internal val finished = CompletableDeferred<Map<String, Double>>()

    fun target(uri: String) = ArchivedImage.parse(uri)?.sourceId == "MARKER"

    fun start() {
        current.value = Sample(TimeSource.Monotonic.markNow(), emptyMap())
    }

    fun mark(name: String) {
        val start = current.value?.start ?: return
        val ms = start.elapsedNow().inWholeNanoseconds / 1e6
        while (true) {
            val prev = current.value ?: return
            if (name in prev.events) return
            val events = prev.events + (name to ms)
            val next = if (name == "draw") null else Sample(start, events)
            if (current.compareAndSet(prev, next)) {
                if (next == null) finished.complete(events)
                return
            }
        }
    }
}
""".replace("MARKER", marker))
shared("iosMain", "LatencyOutput", """
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSHomeDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

suspend fun publishLatencySample() {
    val events = LatencyProbe.finished.await()
    val path = NSHomeDirectory() + "/Documents/stages.json"
    val temp = (path + ".tmp").toPath()
    FileSystem.SYSTEM.write(temp) { writeUtf8(Json.encodeToString(events)) }
    FileSystem.SYSTEM.atomicMove(temp, path.toPath())
}
""")
main = app("MainViewController", "iosMain")
replace(main, """platform.Foundation.NSNotificationCenter.defaultCenter.postNotificationName("LatencyStart", null)
                navigator.navigate(screen)""", f"""platform.Foundation.NSNotificationCenter.defaultCenter.postNotificationName("LatencyStart", null)
                {probe}.start()
                navigator.navigate(screen)
                {pkg}.publishLatencySample()""")

reader = app("ThreadReaderScreen")
line = 'DebugRecomposeProbe("ThreadReaderScreen", tid.value.toString())'
replace(reader, line, f'{probe}.mark("readerCompose")\n    {line}')
line = '): ReaderPostsProjection {\n    val posts ='
replace(reader, line, f'): ReaderPostsProjection {{\n    if (pages.values.any {{ it.isNotEmpty() }}) {probe}.mark("bodyBegin")\n    val posts =')
line = 'return ReaderPostsProjection(mode, posts,'
replace(reader, line, f'if (posts.isNotEmpty()) {probe}.mark("bodyReady")\n    {line}')

viewer = app("ImageViewer")
line = "import coil3.compose.rememberAsyncImagePainter"
replace(viewer, line, 'import androidx.compose.ui.draw.drawWithContent\n' + line)
line = 'val missing = remember(url)'
replace(viewer, line, f'val targetMarker = remember(url) {{ {probe}.target(url) }}\n    if (targetMarker) {probe}.mark("imageCompose")\n    {line}')
replace(viewer, 'rememberAsyncImagePainter(model = sizedImageRequest)',
        f'rememberAsyncImagePainter(model = sizedImageRequest, onSuccess = {{ if (targetMarker) {probe}.mark("painterReady") }})')
line = """painter = painter,
                            contentDescription = contentDescription ?: "Yamibo Image",
                            modifier = (if (fillContainer) Modifier.fillMaxSize() else Modifier.fillMaxWidth())"""
replace(viewer, line, line + f"""
                                .drawWithContent {{
                                    drawContent()
                                    if (targetMarker && size.width > 0f && size.height > 0f) {probe}.mark("draw")
                                }}""")

subprocess.run([sys.executable, str(Path(__file__).with_name("storage.py"))], check=True)
