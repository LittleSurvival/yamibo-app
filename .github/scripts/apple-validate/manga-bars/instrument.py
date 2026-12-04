"""Select a fixture-backed production destination and record native window geometry."""
from pathlib import Path
import plistlib
import sys
from PIL import Image, ImageDraw

origin = Path(sys.argv[1])
origin.mkdir(exist_ok=True)
page = Image.new("RGB", (320, 420), "#678abc")
draw = ImageDraw.Draw(page)
draw.rectangle((32, 32, 288, 160), fill="#fff3d6")
draw.line([(32, 340), (128, 210), (192, 310), (260, 230), (288, 340)], fill="#233859", width=12)
page.save(origin / "qa-comic.png")
info = Path("iosApp/iosApp/Info.plist")
plist = plistlib.loads(info.read_bytes())
plist["NSAppTransportSecurity"] = {
    "NSAllowsLocalNetworking": True,
    "NSExceptionDomains": {"127.0.0.1": {"NSExceptionAllowsInsecureHTTPLoads": True}},
}
info.write_bytes(plistlib.dumps(plist))


def replace(path, original, replacement):
    path = Path(path)
    source = path.read_text(encoding="utf-8")
    if source.count(original) != 1:
        raise ValueError(f"Unknown source in {path}: {original}")
    path.write_text(source.replace(original, replacement), encoding="utf-8")


base = Path("composeApp/src/iosMain/kotlin/me/thenano/yamibo/yamibo_app")
replace(base / "MainViewController.kt", "            App()", """            Box(Modifier.fillMaxSize()) {
                App()
                if (navigator.currentScreen is IMainScreen) {
                    MangaBarsFixture(Modifier.align(Alignment.Center))
                }
            }""")
# Supply one deterministic local page to the production board-to-reader route.
# Board mode resolution, chapter matching, reader gestures and both panels are unchanged.
route = Path("composeApp/src/commonMain/kotlin/me/thenano/yamibo/yamibo_app/forum/ForumReadingModes.kt")
replace(route, "internal class ForumThreadOpener(", """internal var mangaBarsFixturePage: String? = null
internal var mangaBarsObservePage: ((String) -> Unit)? = null

internal class ForumThreadOpener(""")
anchor = "                    authorId = seed.author?.uid, smartSeed = seed,"
replace(route, anchor, anchor + "\n                    imageList = listOfNotNull(mangaBarsFixturePage.takeIf { tid.value == 900001 }),")
(base / "MangaBarsFixture.kt").write_text("""package me.thenano.yamibo.yamibo_app

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.forum.mangaBarsFixturePage
import me.thenano.yamibo.yamibo_app.forum.mangaBarsObservePage
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import platform.Foundation.NSUserDefaults

@Composable
internal fun MangaBarsFixture(modifier: Modifier) {
    val opener = rememberForumThreadOpener()
    val settings = LocalAppSettingsRepository.current
    Button(modifier = modifier, onClick = {
        val board = ForumId(30)
        val author = User(UserId(100), "QA")
        val chapters = (1..3).map { number ->
            ThreadSummary(ThreadId(900000 + number), "QA Comic 第${number}話", board, hasPoll = false, url = "", author = author)
        }
        val seed = chapters.first()
        val defaults = NSUserDefaults.standardUserDefaults
        val theme = defaults.stringForKey("appsettings.themescheme") ?: "DEFAULT"
        mangaBarsFixturePage = "http://127.0.0.1:18928/qa-comic.png?theme=$theme"
        mangaBarsObservePage = { observation ->
            defaults.setObject(observation, forKey = "mangaBarsPainter")
            defaults.synchronize()
        }
        settings.forumReadingMode(board).setValue(ForumReadingMode.SmartComic)
        opener.open(seed.tid, seed.title, fid = board, summary = seed, neighbors = chapters,
            listedIn = board, forumReader = IThreadReaderScreen(seed.tid, seed.title, offlineOnly = true))
    }) { Text("Open fixture chapter") }
}
""", encoding="utf-8")

viewer = Path("composeApp/src/commonMain/kotlin/me/thenano/yamibo/yamibo_app/thread/image/ImageViewer.kt")
anchor = "                                .onSizeChanged { size ->"
replace(viewer, anchor, anchor + """
                                    if (fullUrl.contains("127.0.0.1:18928/qa-comic")) {
                                        val image = state.result.image
                                        me.thenano.yamibo.yamibo_app.forum.mangaBarsObservePage?.invoke(
                                            "Coil " + state.result.dataSource + " decoded " + image.width + "x" + image.height +
                                                ", rendered node " + size.width + "x" + size.height)
                                    }""")

hook = "        updateReaderTrackInsets()\n        updateScrollToTopOwnership()"
replace("iosApp/iosApp/ContentView.swift", hook, hook + """
        if let window = view.window, window.safeAreaInsets.bottom > 0 {
            let info: [String: CGFloat] = [
                "width": window.bounds.width, "height": window.bounds.height,
                "top": window.safeAreaInsets.top, "bottom": window.safeAreaInsets.bottom
            ]
            let data = try! JSONSerialization.data(withJSONObject: info)
            try! data.write(to: FileManager.default.temporaryDirectory.appendingPathComponent("manga-window.json"),
                            options: .atomic)
        }""")
