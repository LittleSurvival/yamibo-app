import SwiftUI
import BackgroundTasks
import ComposeApp
import UIKit
import UserNotifications

private final class MessageNotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        switch response.actionIdentifier {
        case IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_MUTE_ACTION_IDENTIFIER:
            IOSMessageNotificationBackgroundKt.muteMessageNotificationsToday { _ in
                completionHandler()
            }
        case IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_OPEN_ACTION_IDENTIFIER,
             UNNotificationDefaultActionIdentifier:
            IOSMessageNotificationBackgroundKt.openMessageCenterFromIOSNotification()
            completionHandler()
        default:
            completionHandler()
        }
    }
}

@main
struct iOSApp: App {
    @State private var pendingReport: CrashReportStore.Report?
    private let messageNotificationDelegate = MessageNotificationDelegate()

    init() {
        CrashReportStore.shared.install()
        _pendingReport = State(initialValue: CrashReportStore.shared.pendingReport())
        let center = UNUserNotificationCenter.current()
        center.delegate = messageNotificationDelegate
        let open = UNNotificationAction(
            identifier: IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_OPEN_ACTION_IDENTIFIER,
            title: "查看通知",
            options: [.foreground]
        )
        let mute = UNNotificationAction(
            identifier: IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_MUTE_ACTION_IDENTIFIER,
            title: "不再提醒（僅限今日）",
            options: []
        )
        center.setNotificationCategories([
            UNNotificationCategory(
                identifier: IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_CATEGORY_IDENTIFIER,
                actions: [open, mute],
                intentIdentifiers: [],
                options: []
            )
        ])
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: IOSMessageNotificationBackgroundKt.MESSAGE_NOTIFICATION_BACKGROUND_TASK_IDENTIFIER,
            using: nil
        ) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            var completed = false
            refreshTask.expirationHandler = {
                guard !completed else { return }
                completed = true
                IOSMessageNotificationBackgroundKt.cancelMessageNotificationBackground()
                refreshTask.setTaskCompleted(success: false)
            }
            IOSMessageNotificationBackgroundKt.runMessageNotificationBackground { success in
                guard !completed else { return }
                completed = true
                refreshTask.setTaskCompleted(success: success.boolValue)
            }
        }
    }

    var body: some Scene {
        WindowGroup {
            if let report = pendingReport {
                CrashReportView(report: report) {
                    try CrashReportStore.shared.markViewed(report)
                    pendingReport = nil
                }
            } else {
                ContentView()
            }
        }
    }
}
