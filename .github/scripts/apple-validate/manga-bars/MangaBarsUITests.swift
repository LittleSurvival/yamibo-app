import XCTest
import UIKit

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
        func capture(_ name: String, screenshot: XCUIScreenshot = XCUIScreen.main.screenshot()) throws {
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
        print("Reader accessibility frame \(page.frame)")
        let deadline = Date().addingTimeInterval(15)
        var reader = XCUIScreen.main.screenshot()
        while !Self.showsFixture(reader), Date() < deadline {
            Thread.sleep(forTimeInterval: 0.35)
            reader = XCUIScreen.main.screenshot()
        }
        try capture("reader", screenshot: reader)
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

    private static func showsFixture(_ screenshot: XCUIScreenshot) -> Bool {
        guard let source = screenshot.image.cgImage else { return false }
        let width = 48, height = 80
        var rgba = [UInt8](repeating: 0, count: width * height * 4)
        let rendered = rgba.withUnsafeMutableBytes { (bytes: UnsafeMutableRawBufferPointer) -> Bool in
            guard let context = CGContext(data: bytes.baseAddress, width: width, height: height,
                bitsPerComponent: 8, bytesPerRow: width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue)
            else { return false }
            context.draw(source, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard rendered else { return false }
        var matches = 0
        for i in stride(from: 0, to: rgba.count, by: 4) {
            let red = Int(rgba[i])
            let green = Int(rgba[i + 1])
            let blue = Int(rgba[i + 2])
            if abs(red - 103) <= 6 && abs(green - 138) <= 6 && abs(blue - 188) <= 6 {
                matches += 1
                if matches > 72 { return true }
            }
        }
        return false
    }
}
