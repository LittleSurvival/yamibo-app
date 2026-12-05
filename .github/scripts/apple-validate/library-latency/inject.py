import sys
from pathlib import Path

file = next(Path("composeApp/src/iosMain").rglob("MainViewController.kt"))
text = file.read_text().replace("remember { IOSUserStore() }", """remember {
        IOSUserStore().also { it.save(UserStore.Preview.copy(uid = io.github.littlesurvival.dto.value.UserId(7))) }
    }""")
text = text.replace("if (messageNotificationEnabled) requestIOSNotificationAuthorizationIfNeeded()", "Unit")
text = text.replace("import androidx.compose.runtime.CompositionLocalProvider", "import platform.Foundation.*\nimport androidx.compose.runtime.CompositionLocalProvider")
text = text.replace("        YamiboWafRecoveryRoot", """
        androidx.compose.runtime.LaunchedEffect(downloadRepository) {
            val path = platform.Foundation.NSHomeDirectory() + "/Documents/seeded"
            val fm = platform.Foundation.NSFileManager.defaultManager
            if (!fm.fileExistsAtPath(path)) {
                var count = 0
                val errors = downloadRepository.migrateImages { _, total -> count = total }
                check(count == 1 && errors.isEmpty()) { "$count $errors" }
                fm.createFileAtPath(path, null, null)
            } else {
                kotlinx.coroutines.delay(1200)
                fm.createFileAtPath(path + ".ready", null, null)
                while (!fm.fileExistsAtPath(path + ".go")) kotlinx.coroutines.delay(50)
                val screen = me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen(
                    io.github.littlesurvival.dto.value.ThreadId(140), "QA Three Readers",
                    authorId = io.github.littlesurvival.dto.value.UserId(7), offlineOnly = true,
                    offlinePage = me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey(140, 1, 7))
                platform.Foundation.NSNotificationCenter.defaultCenter.postNotificationName("LatencyStart", null)
                navigator.navigate(screen)
            }
        }
        YamiboWafRecoveryRoot""")
file.write_text(text)
file = next(Path("composeApp/src/commonMain").rglob("App.kt"))
file.write_text(file.read_text().replace("LaunchedEffect(signLaunchReminderEnabled, appLanguage, signReminder.suppressed) {", "LaunchedEffect(signLaunchReminderEnabled, appLanguage, signReminder.suppressed) {\n        return@LaunchedEffect"))
file.write_text(file.read_text().replace("val threshold = appSettingsRepository.appUpdateLaunch", "return@LaunchedEffect\n        val threshold = appSettingsRepository.appUpdateLaunch"))
file = Path("iosApp/iosApp/ContentView.swift")
s = file.read_text()
s = '\n'.join('    private let compose = MainViewControllerKt.MainViewController()' if 'private let compose =' in line else line for line in s.splitlines())
if "--stages" in sys.argv:
    file.write_text(s + "\n")
    sys.exit(0)
file.write_text(s.replace("compose.didMove(toParent: self)", "compose.didMove(toParent: self)\n        LatencyClock.attach(view)") + """
private final class LatencyClock: UIView {
    var start: Double?
    var elapsed = 4095
    static func attach(_ host: UIView) {
        let c = LatencyClock(frame: CGRect(x:0,y:90,width:host.bounds.width,height:12))
        c.autoresizingMask = [.flexibleWidth]
        c.isUserInteractionEnabled = false
        host.addSubview(c)
        NotificationCenter.default.addObserver(c, selector: #selector(begin(_:)), name: Notification.Name("LatencyStart"), object:nil)
        CADisplayLink(target:c, selector:#selector(tick(_:))).add(to:.main, forMode:.common)
    }
    @objc func begin(_ note: Notification) { start = CACurrentMediaTime() }
    @objc func tick(_ d: CADisplayLink) {
        if let start = start { elapsed = min(4094,max(0,Int(((d.targetTimestamp-start)*1000).rounded()))) }
        setNeedsDisplay()
    }
    override func draw(_ rect:CGRect) {
        let w = bounds.width/14
        for i in 0..<14 {
            let color: UIColor = i == 0 || i == 13 ? .magenta : ((elapsed >> (i-1)) & 1 == 1 ? .white : .black)
            color.setFill()
            UIRectFill(CGRect(x:CGFloat(i)*w,y:0,width:w+1,height:bounds.height))
        }
    }
}
""")
