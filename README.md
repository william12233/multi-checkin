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

步驟類型：`wait`（ms）、`clickText`（依序找文字完全符合、再找包含的按鈕點擊）、`clickSelector`（CSS selector）、`js`（任意 JS）。
判斷順序：先看 alreadyTexts → 再看 loginDroppedTexts → 跑 steps → 用 successTexts / alreadyTexts 確認結果。

## 已知風險
- **Google 登入**：Google 有時會擋 App 內建 WebView 的 OAuth（disallowed_useragent）。本 App 用 Chrome 式 UA 並支援彈出視窗（Google 登入常開 popup），多數情況可過；若被擋，備案是先在該分頁登入 Google 帳號本身再登入網站，或改用 Custom Tab 登入（但 Custom Tab 無法隔離多帳號）。需真機驗證。
- 簽到腳本依賴網站文字，網站改版可能要更新腳本文字。
- 通知需允許通知權限；精確鬧鐘權限被拒時自動退回非精確鬧鐘（可能晚幾分鐘）。

## 建置
GitHub Actions（`.github/workflows/build.yml`）自動建 debug APK 並發 Release。本地：`gradle assembleDebug`（需 JDK 17 + Android SDK 34）。
