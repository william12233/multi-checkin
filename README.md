# 多帳號簽到 (multi-checkin)

Android App：多個帳號分頁、登入狀態完全隔離、每日一鍵簽到全部帳號、固定時間通知。

## 功能
- 每個帳號一個分頁，使用 AndroidX WebKit multi-profile（WebViewCompat.setProfile），cookie / localStorage / 登入狀態互不干擾（需 WebView 支援 MULTI_PROFILE，S23 Ultra 的 WebView 支援）。
- 新增 / 改名 / 刪除帳號（刪除會清掉該分頁 profile）。
- 每個網站一支簽到腳本：`app/src/main/assets/scripts/<site>.json`。
- 一鍵簽到全部：**依序**執行（同時跳兩個 Google 驗證會互相失效），顯示每帳號結果：簽到成功 / 今日已簽到 / 登入掉了 / 未確認。
- 每日通知（預設 16:10，可在 App 內改時間、開關），點通知開啟 App 並自動開始一鍵簽到。

## 新增網站腳本
在 `assets/scripts/` 放一個 JSON，重新打包即可出現在新增帳號的網站選單：

```json
{
  "id": "example",
  "name": "Example 站",
  "startUrl": "https://example.com/checkin",
  "loginDroppedTexts": ["請先登入"],
  "alreadyTexts": ["今日已簽到"],
  "successTexts": ["簽到成功"],
  "steps": [
    {"type": "wait", "ms": 2000},
    {"type": "clickText", "texts": ["每日簽到", "簽到"]},
    {"type": "wait", "ms": 1500},
    {"type": "clickSelector", "selector": ".claim-btn"},
    {"type": "js", "code": "window.scrollTo(0, 500)"}
  ]
}
```

步驟類型：`wait`（ms）、`clickText`（輪詢找可見按鈕點擊；`texts` 可加 `"regex": true` 用正則比對，例如 `領取.*積分`；`timeoutMs` 輪詢上限，預設 8000）、`waitForText`（輪詢等文字出現）、`clickSelector`（CSS selector，輪詢）、`js`（任意 JS，可用內建 `__mcVis/__mcText/__mcClick`，回傳字串會進結果 log）。步驟可加 `"skipIfClicked": true`：已點到領取按鈕就略過（例如開彈窗的入口步驟）。
`claimPattern`（正則）：領取按鈕文字。引擎先輪詢等頁面渲染（領取按鈕/已簽到/未登入文字），跑完 steps 後確認：看到 successTexts、或點過領取且按鈕消失、或彈窗無領取按鈕但有已領/倒數 → 成功/已簽到。每步結果都寫進結果彈窗的 log，方便除錯。
注意：可見判斷不能用 `offsetParent`——fixed 彈窗內元素它會是 null，按鈕會被誤判不可見（build-4 全未確認的主因）。

## 已知風險
- **Google 登入**：Google 有時會擋 App 內建 WebView 的 OAuth（disallowed_useragent）。本 App 用 Chrome 式 UA 並支援彈出視窗（Google 登入常開 popup），多數情況可過；若被擋，備案是先在該分頁登入 Google 帳號本身再登入網站，或改用 Custom Tab 登入（但 Custom Tab 無法隔離多帳號）。需真機驗證。
- 簽到腳本依賴網站文字，網站改版可能要更新腳本文字。
- 通知需允許通知權限；精確鬧鐘權限被拒時自動退回非精確鬧鐘（可能晚幾分鐘）。

## 建置
GitHub Actions（`.github/workflows/build.yml`）自動建 debug APK 並發 Release。本地：`gradle assembleDebug`（需 JDK 17 + Android SDK 34）。

## 簽章（重要，勿換金鑰）
APK 用固定金鑰 `app/keystore.p12` 簽章（debug/release 皆然），versionCode = CI run number 遞增，
所以之後每版都能**覆蓋安裝**、保留帳號與登入狀態。
- build-2～5 用的是 CI 每台機器臨時產生的 debug 金鑰，彼此簽章不同、無法覆蓋，且金鑰未保存、無法救回；
  從固定金鑰版（build-6 起）安裝時需最後一次解除安裝舊版並重新登入，之後不再需要。
- 取捨：金鑰與密碼直接放在 repo（個人側載 App、自己手動安裝），方便 CI 簽章；
  代價是拿到 repo 的人也能簽出可覆蓋的 APK，所以只從本 repo Release 下載安裝。金鑰遺失/更換 = 全部帳號重登，勿刪勿換。
