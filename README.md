# Yamibo App

> 拜託打顆星星吧 :star: ~

百合會論壇的第三方App.

## App 展示與說明

Yamibo App 在基於爭取完整保留網頁版論壇的功能前提，增加完整的小說/漫畫閱讀器屬性：首頁找版塊與搜尋內容，論壇頁瀏覽帖子，閱讀器接續小說/漫畫進度，收藏頁分類整理追蹤項目，消息頁集中查看收藏更新、私訊與提醒，我的頁則提供簽到、設定、閱讀統計與備份入口。

產品說明站包含主要畫面截圖與功能介紹：

- [App 說明首頁](https://littlesurvival.github.io/yamibo-app/)
- [下載最新版本](https://github.com/LittleSurvival/yamibo-app/releases)

## 社群

- [Discord 社群](https://discord.gg/3nhKpxM7Hc)
- [QQ 群聊](https://qm.qq.com/q/13i8doGGV0)
- [GitHub 專案](https://github.com/LittleSurvival/yamibo-app)

## -- 協助開法指南 --

## 概述

Yamibo App 是一個百合會論壇第三方客戶端，支援首頁版塊、論壇列表、帖子閱讀、漫畫/小說閱讀、收藏、閱讀紀錄、消息、UserSpace、日志、私訊、簽到與 app 更新等功能。

目前希望能有一位熟悉 iOS / Compose Multiplatform iOS 端整合的合作者，一起協助 iOS 版本的驗證、平台功能補齊與發佈流程。若有興趣參與，請加入 [Discord 社群](https://discord.gg/3nhKpxM7Hc) 聯絡。

專案主要分成兩層：

- `composeApp`: UI 與 app 入口，包含畫面、導航、theme、reader、WebView、設定頁。
- `shared`: 跨平台資料層，包含 repository、settings、cache、database、auth/cookie store 與 platform implementation。

論壇 API / HTML 解析主要依賴 `yamibo-api`。

## 目錄結構

- `composeApp/src/commonMain/kotlin/.../home`: 首頁、版塊列表、swiper image。
- `forum`: ForumPage、ThreadCard、搜尋。
- `thread`: ThreadReader、CommentReader、小說/漫畫 reader、tag detail。
- `favorite`: 本地收藏、收藏同步、收藏更新偵測。
- `history`: 閱讀紀錄。
- `message`: 更新 tab、我的消息、提醒、私訊。
- `profile`: 我的頁、設定、關於、簽到、統計。
- `userspace`: UserSpace、BlogReader、好友、主題、回覆。
- `components`: 跨頁共用 UI 元件。
- `shared/src/commonMain`: repository interface、SQLDelight schema、settings/cache/util。
- `buildSrc`: 專案本地 Gradle task，例如 i18n、版本資訊、navigation registry、update manifest 驗證。
- `i18n`: glossary/base 翻譯資料。
- `update`: app update manifest、changelog、workflow 說明。

## 主要技術

版本集中在 `gradle/libs.versions.toml`。

- Kotlin `2.3.20`
- Android Gradle Plugin `8.11.2`
- Gradle Wrapper `8.14.3`
- Compose Multiplatform `1.10.3`
- Android compile/target SDK `36`, min SDK `24`
- [yamibo-api](https://github.com/LittleSurvival/yamibo-api) `1.1.27-app-favorites-local`（本分支暫用 Maven Local）
- Ktor `3.4.2`
- Coil 3 `3.4.0`
- SQLDelight `2.2.1`
- WorkManager `2.11.0`
- kotlinx.coroutines / kotlinx.serialization
- AndroidX Lifecycle / Security Crypto
- OpenCC4J、Ksoup、Okio

## 環境配置

1. 安裝 JDK 21。
2. 安裝 Android Studio 與 Android SDK 36。
3. 確認 `ANDROID_HOME` 指向 Android SDK。
4. 使用 repo 內的 Gradle wrapper：

```powershell
.\gradlew --version
```

Windows / PowerShell 讀取中文內容時建議先設定 UTF-8：

```powershell
$OutputEncoding=[System.Text.Encoding]::UTF8
```

iOS 需要 macOS + Xcode，從 `iosApp` 開啟。

iOS 首頁等待聯網時沿用載入骨架，若已有快取則繼續顯示內容。連線恢復後會自動補抓；持續離線時可從錯誤卡手動重試。

### 跨裝置書架測試分支

在 `yamibo-api` 的 `1.1.27-restful-api` 分支執行以下命令，完成後再建置 App。只有這個 SDK 版本及其平台套件從 Maven Local 讀取。iOS 需在 macOS 上另行發佈到該機的 Maven Local。

```shell
./gradlew :library:publishToMavenLocal -PskipSigning -PyamiboApiVersion=1.1.27-app-favorites-local
```

書櫃是 App 唯一的跨裝置資料同步功能。閱讀進度、書籤、筆記、偏好設定與更新紀錄留在本機，可透過「本地資料備份」移轉。升級會移除舊同步佇列和排程，保留本機內容。App 不再讀寫舊同步日誌，也不會刪除網站上的既有日誌。

登入後，收藏頁先顯示該帳號的本機書櫃。回到前景時和前景使用期間每 5 分鐘自動取得變更。編輯會先寫入本機，短時間內連續操作會合併送出。連線失敗會保留變更並重試。

舊版升級後，App 會在首次核對登入帳號並讀完整個雲端書櫃後，自動把這台裝置尚未歸屬帳號的收藏併入該帳號。只新增缺少的收藏、分類和位置。已存在的書保留雲端資料，原有網站收藏也會保留。已綁定的收藏和待送批次不會轉給其他帳號。

資料量大時會分批上傳，每批最多 100 個操作，整份表單最多 128 KiB。若部分帖子已失效，支援回報失效帖號的站台可先同步其他收藏。未完成的收藏留在本機，可稍後重試。

新增帖子會一併加入 Discuz 網站收藏。同一帖可放在多個位置，也可收藏不同作者版本。移除最後一個版本後才會取消網站收藏。直接在網站新增的帖子會放入「預設」，在網站取消收藏會移除書櫃內該帖的所有版本。標籤與 RSS 只在 App 書櫃同步。

在「收藏 → ⋮ → 刷新」可手動執行三個動作。

- **刷新書櫃**會立即同步網站和其他裝置的變更。
- **刷新全部收藏**會分批更新收藏帖的標題、公開封面與可辨識的連載狀態。保留自訂封面和原有位置，無法讀取的帖子會保留原資料。
- **初始化收藏**會先顯示目前帳號及影響範圍。確認後依網站當下收藏重建所有裝置的書櫃，標籤與 RSS 一併移至「預設」。自訂類別、集合、作者版本、書櫃自訂封面與未連結網站的舊帖子會移除。每個帳號 24 小時內限一次，無法復原。

Maven Local 只決定 SDK 來源，App 仍連到原站。站點須啟用 `yami_app_favorites` 1.2.0（schema 3）。若站點不支援新協定，App 會保留本機收藏並在收藏頁顯示提示。

## 常用命令

```powershell
# Android debug compile
.\gradlew :composeApp:compileDebugKotlinAndroid --console=plain

# Full build
.\gradlew build --console=plain

# Debug APK
.\gradlew :composeApp:assembleDebug --console=plain

# Release APK
.\gradlew :composeApp:assembleRelease --console=plain

# 同步並驗證 source update manifest
.\gradlew syncStableManifest validateUpdateManifest --console=plain
```

## i18n

新增 UI 文字時直接使用：

```kotlin
i18n("繁體中文 source text")
```

需要穩定翻譯時補到 `i18n/glossary.csv`。Build 會自動生成 Compose resources 與 runtime。

## 更新與發版

`update/manifest.json` 是唯一手動維護的 source manifest。`update/stable.json` 由 `syncStableManifest` 生成。

source repo 內必須保持：

```json
{
  "isReady": false,
  "assets": []
}
```

不要手動加入 `releaseUrl` 或 APK asset。正式可更新的 manifest 由 GitHub Actions 在 APK build/sign/upload 完成後生成，並推送到 GitHub `update-release` branch 與 Gitee / Gitea mirror。

Gitee / Gitea mirror 的 ready manifest 必須指向各自 mirror release 的 APK asset，不可回指 GitHub release APK。

更多細節見：

- `update/README.md`
- `dev-docs/app-updater-release.md`
- `dev-docs/testflight.md`

## Support This Project

如果這個 app 對你有幫助，可以考慮支持開發與維護，或以以下管道支持。

<a href="https://ko-fi.com/thenano">
    <img height="36" style="border:0px;height:36px;" src="https://storage.ko-fi.com/cdn/kofi2.png?v=3" border="0" alt="Buy Me a Coffee at ko-fi.com" />
</a>
<a href="https://afdian.com/a/littlesurvival0001">
    <img height="36" style="border-radius:12px;height:36px;" src="https://pic1.afdiancdn.com/static/img/welcome/button-sponsorme.jpg" alt="在愛發電支持我" />
</a>

## 開發注意事項

- 優先沿用現有頁面模式：`Screen` + content/components + repository/cache。
- UI 文字走 `i18n(...)`。
- 頁面載入失敗時保留可見的重試操作；技術錯誤預設顯示簡短提示，診斷詳情可展開、捲動及複製，顯示與複製前遮蔽憑證、Cookie 和網址查詢參數。
- API 相關改動先確認本地 `kotlin-libs/yamibo-api`。
- 不提交 `build/` 內 generated source。
- 不手動把 source manifest 改成 `isReady=true`。

## License

見 `LICENSE`。

## Star History

<a href="https://www.star-history.com/?repos=LittleSurvival%2Fyamibo-app&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=LittleSurvival/yamibo-app&type=date&theme=dark&legend=top-left&sealed_token=yMVKSYcJeVKDjcpFomqoaWC1Yk3hqLTR8HTht7y-Rjled52mrB6RX7MS9eWxPp_WAeVCR1PIF1LXTwjuyVVPDUasD0InNXK9nUH5FE3Q31T95F-JKbbVsw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=LittleSurvival/yamibo-app&type=date&legend=top-left&sealed_token=yMVKSYcJeVKDjcpFomqoaWC1Yk3hqLTR8HTht7y-Rjled52mrB6RX7MS9eWxPp_WAeVCR1PIF1LXTwjuyVVPDUasD0InNXK9nUH5FE3Q31T95F-JKbbVsw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=LittleSurvival/yamibo-app&type=date&legend=top-left&sealed_token=yMVKSYcJeVKDjcpFomqoaWC1Yk3hqLTR8HTht7y-Rjled52mrB6RX7MS9eWxPp_WAeVCR1PIF1LXTwjuyVVPDUasD0InNXK9nUH5FE3Q31T95F-JKbbVsw" />
 </picture>
</a>
