# Yamibo Benchmark

在同一個 `yamibo-app` 倉庫維護的 Android 效能測試工具。**從這個目錄執行 `python run.py`。** 測試完成會印出 `report.html` 和 `raw.csv` 的位置。使用 Python 3.11+ 標準庫，無須啟動資料庫或網站。

## 第一次使用

如果已有 `yamibo-app-benchmark`，直接進入該目錄。新環境從 App 倉庫根目錄建立獨立 worktree，先確保本機 Git exclude 包含 `/openspec/`。

~~~powershell
git fetch origin benchmark/main:refs/remotes/origin/benchmark/main
git worktree add --track -b benchmark/main ../yamibo-app-benchmark origin/benchmark/main
cd ../yamibo-app-benchmark
python run.py --help
~~~

兩個目錄共用 Git 物件。日常 App 開發分支不用切換。工具變更只提交到 `benchmark/main`，不可合回 App 的 `main`。不要在此分支執行產品版發布程序。

## 選擇執行方式

### 1. 本機一鍵跑長帖

~~~powershell
python run.py
python run.py --background --runs 3 --swipes 4
python run.py --candidate origin/main --plan
~~~

需要 Git、JDK 17、Android SDK（`ANDROID_HOME`）、platform-tools、emulator、App 所需的 Android 平台與 build tools，以及啟用硬體加速的 x86_64 主機。預設 API 35，可選 google_apis、google_apis_playstore 或 default 系統映像。安裝缺少的 SDK 元件可使用 Android Studio SDK Manager，或在已有 sdkmanager 的機器上執行：

~~~powershell
sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0" "emulator" "system-images;android-35;google_apis;x86_64"
~~~

未指定修訂時會建置主要產品工作目錄已提交的 HEAD。未提交修改不會進入測試。若直接 clone 了工具分支，請明確指定 `--candidate origin/main`。已經有相容的 Yamibo SDK 2.x **debug APK** 時，可用 `--app PATH.apk` 略過建置。僅在受信任的產品修訂上執行 Gradle。

Runner 在隔離目錄建置 APK、啟動無視窗 AVD，斷開該 AVD 的網路後再安裝 APK。透過 debug 套件的 run-as 預載離線首頁、版面與 20 篇合成帖子。每輪從已知進度重開 App，經真實 UI 點選帖子，發送滑動並檢查正文位置改變。模擬器測的是**離線快取、debug 建置、版面已載入的情境**。不能把數字直接推算為正式站網路延遲或實機發行版效能。背景執行仍會使用 CPU、記憶體和磁碟。

### 2. 用自己的 ADB 手機

先開啟 Yamibo 並讓它保持在前景，確認 `adb devices -l` 顯示 `device`。將 SERIAL 替換為對應序號。

~~~powershell
python run.py devices
python run.py --device SERIAL
python run.py --device SERIAL --mode record --duration-s 60
~~~

只指定裝置時預設手動錄製 30 秒。看到 Recording 後自行滑動或重現問題。Ctrl+C 可提早匯出。只記錄效能資料，不注入手勢、不存螢幕或輸入內容。完全靜止時 gfxinfo 可能沒有新幀，報告會顯示缺項。

要讓工具自動操作手機，先進入版面，讓目標帖子列可見，指定完整標題與首屏可見的正文片段。請使用非敏感內容，命令可能出現在本機 shell 歷史中。

~~~powershell
python run.py --device SERIAL --thread "畫面上的完整標題" --body "首屏可識別的正文片段" --warmup 0 --runs 1 --swipes 3
~~~

可加 `--board "首頁版面名稱"` 從首頁進入。同時安裝多個版本時加 `--package me.thenano.yamibo.yamibo_app.debug` 指定套件。僅使用現有狀態，無安裝、清資料、帳號切換、資料庫注入或自動上傳。自動模式會真的點擊、滑動與返回，可能更新 App 自己的歷史紀錄。閱讀進度會影響下次開啟，建議先用單輪。連續閱讀模式以外的畫面請用手動錄製。裝置斷線或丟失前景時會停止，不會改選其他裝置。

### 3. GitHub Actions

~~~powershell
python run.py --target actions --candidate main --detach
python run.py status RUN_ID
python run.py results RUN_ID
~~~

需要能推送此倉庫的 Git 身分與已登入的 GitHub CLI。使用已發布且未修改的工具，指定 GitHub 上可取得的 App 分支、tag 或 SHA。預設產品版本是遠端 main。只傳送工具版本、產品版本與允許的參數，不能遠端存取本機 USB 裝置。

指令會在本倉庫建立唯一的 `benchmark/runs/<run-id>` 暫時請求分支，觸發 Actions。它不會修改你的 index 或當前分支。省略 `--detach` 會等待並取回產物。使用 `--detach` 時可關閉本機終端，之後在同一工作目錄執行 `results RUN_ID`，完成下載並清理仍指向原請求提交的分支。可直接從 Actions 摘要下載保存 14 天的 Artifact。未取回結果前請保留 `.tmp/qa/remote/`。若工作流程未啟動，檢查分支權限、Actions 設定與 CLI 提示的請求 ID。這條路徑不需要產品分支增加工作流程。

## 自訂參數與比較

~~~powershell
python run.py list --tag reader
python run.py --config profiles/quick.json --runs 3 --swipe-ms 500 --plan
python run.py --base origin/main --candidate stable/v0.1.2/restful-api --runs 2
python run.py --benchmark-ref benchmark/main --candidate origin/main --plan
python run.py report RUN_ID
~~~

CLI 覆蓋 JSON 設定檔，設定檔覆蓋 [預設值](profiles/default.json)。JSON 欄位使用底線，如 `swipe_ms`。本機私有設定可用 `*.local.json`。先用 `--plan` 檢視，不建置、不啟動裝置、不派送。

| 參數 | 預設 | 意義 |
| --- | ---: | --- |
| `--warmup` | 1 | 每版預熱輪數，保留原始數據但預設不納入指標 |
| `--runs` | 5 | 每版正式輪數 |
| `--swipes` | 5 | 每輪滑動次數 |
| `--swipe-ms` | 400 | 每次滑動的要求時長，實際輸入仍受裝置影響 |
| `--sample-ms` | 500 | gfxinfo 輪詢間距，PSS 約每兩秒採集 |
| `--timeout-s` | 25 | 等待畫面目標的時間上限 |
| `--api` | 35 | 隔離模擬器的 Android API 等級 |
| `--duration-s` | 30 | 手動錄製秒數 |

A 為基準版，B 為待測版。雙版本用同一個專用 AVD，按 AB、BA、BA、AB 交替。切換版本時重新安裝並還原快取，包含編譯與程序狀態差異。未做實機校準與統計顯著性判定。工具版本和 App 版本獨立，日後可指定已發布的 `benchmark/vX.Y.Z` 工具 tag。不需要為每個 App 版本建立測試分支。

## 如何讀取結果

開啟 `.tmp/qa/benchmark/<run-id>/report.html`，可離線切換預熱／正式、開帖／滑動／全部、六維／八維以及逐輪時間軸。單版多輪以第一個有效輪為參考，雙版本以 A 為參考。指標比值僅供觀察，零值與缺測不計分。只有一輪時顯示實際值。報告的 passed 表示操作與資料採集成功，不保證速度達標。

直方圖可選幀耗時或每輪正文觀測時間。點選長條即可看到最慢的五筆樣本，按下樣本可移至該輪時間軸。以版本、樣本階段、輪次和 # 序號查找 CSV 中的 `seq`。幀百分位取排序後第 ⌈p × n⌉ 筆，正文觀測取各輪中位數，偶數輪取中間兩筆的平均。

- `raw.csv` 每個觀測一列。按 variant、phase、iteration、attempt、window、seq 查找資料。失敗樣本保留且不納入成功輪分布。
- `frame_duration` 取 Android gfxinfo 的 FrameCompleted 減 IntendedVsync。超時率只計具有有效 FrameDeadline 的幀。多次輪詢按時間戳去重，系統緩衝有限，不能保證每幀都被採到。若完成時間超過取樣結束時的裝置 uptime，該幀等待下次輪詢確認。最終仍無法確認的幀另記 `invalid_frame_timestamp`，不納入百分位與峰值。
- `body_observed` 是發出點擊至首次在 UI 樹讀到正文的主機觀測時間，包含 ADB 與 UIAutomator 等待成本。它是上界估計，**不等於精確首幀耗時**。
- `clock=android_monotonic` 的 t_ns 是裝置時間。`host_elapsed` 是當輪主機經過時間，兩者不可直接相減。boundary 的 value 提供可取得的裝置 uptime。無法切分區間時查看全部觀測幀。
- `details/manifest.json` 保存參數、版本、裝置代號、狀態及環境。保留它和 CSV 即可用 `report` 重建 HTML。背景輸出在 `.tmp/qa/benchmark/<run-id>.log`。失敗時先查看 manifest、build.log 與 emulator.log。
- `python -m unittest discover -s tests` 執行工具契約測試。變更操作前先找 [既有場景](scenarios/reader/long_thread.yaml) 和 [控制器](benchmark/controller.py)。日常錄製和報告不依賴產品 App 的 UI 實作。

## 維護報告

修改模板後可選用瀏覽器驗收。使用有 Playwright 的 Python 開發環境和本機 Chrome，或用 `--browser msedge`、`--browser chromium` 指定其他已安裝的瀏覽器。正常跑 benchmark 與開啟報告都不需要安裝 Playwright。

~~~powershell
python run.py report RUN_ID
python tests/verify_dashboard.py RUN_ID --screenshot
~~~

驗收程式會離線開啟報告，從原始 CSV 獨立核對直方圖計數、百分位、A/B 正文中位數與樣本跳轉，切換預熱和正式輪、六維和八維、手機和桌面寬度。可一次傳入多個 run ID。`--screenshot` 額外儲存 `details/preview.png`。
