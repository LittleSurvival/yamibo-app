import XCTest

final class MangaBarsUITests: XCTestCase {
    func testDefaultBars() throws { try verify(theme: "DEFAULT") }
    func testClassicBlackBars() throws { try verify(theme: "CLASSIC_BLACK") }

    private func verify(theme: String) throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(zh-Hant)", "-AppleLocale", "zh_TW",
                               "-appsettings.themescheme", theme,
                               "-appsettings.messagenotificationenabled", "false",
                               "-appsettings.signinlaunchreminderenabled", "false",
                               "-appsettings.appupdatelaunchcheckthreshold", "MANUAL"]
        app.launch()
        func control(_ label: String) -> XCUIElement {
            app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
        }
        func capture(_ name: String) throws {
            let screenshot = XCUIScreen.main.screenshot()
            let item = XCTAttachment(screenshot: screenshot)
            item.name = "\(theme)-\(name)"
            item.lifetime = .keepAlways
            add(item)
            try screenshot.pngRepresentation.write(to: FileManager.default.temporaryDirectory
                .appendingPathComponent("\(theme)-\(name).png"))
        }
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        if springboard.alerts.firstMatch.waitForExistence(timeout: 2) {
            springboard.alerts.firstMatch.buttons.firstMatch.tap()
        }
        let fixture = control("Open fixture chapter")
        XCTAssertTrue(fixture.waitForExistence(timeout: 45), app.debugDescription)
        fixture.tap()
        let page = control("第1頁")
        XCTAssertTrue(page.waitForExistence(timeout: 45), app.debugDescription)
        try capture("reader")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        let catalog = control("☰")
        XCTAssertTrue(catalog.waitForExistence(timeout: 8), app.debugDescription)
        XCTAssertTrue(control("設定").exists)
        Thread.sleep(forTimeInterval: 0.5)
        try capture("toolbar")
        catalog.tap()
        XCTAssertTrue(control("章節列表").waitForExistence(timeout: 8), app.debugDescription)
        XCTAssertTrue(control("升冪").exists)
        XCTAssertTrue(control("QA Comic 第3話").exists, app.debugDescription)
        Thread.sleep(forTimeInterval: 0.5)
        try capture("catalog")
    }
}
