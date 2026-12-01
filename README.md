# 農地排程導航（Android App）

專為台灣小型代耕團隊（2～5 台農機：割稻機、耕耘機、載稻車）打造的 Android 原生應用程式（Kotlin + Jetpack Compose + Room + Google Maps Compose SDK）。

## 核心功能（階段一：本機驗證版）

1. **衛星地圖總覽與導航**
   - 內建 Google Maps 衛星混合圖層，依今日作業狀態（待做／作業中／完工）與載穀呼叫警示著色田區外框。
   - 顯示團隊所有開啟位置共享的農機即時位置。
   - 一鍵跳轉手機內建 **Google Maps App** 導航至農地出入口座標。
2. **農地記錄、手繪外框與拍照**
   - 現場一鍵抓取當下 GPS 作為「農機出入口」，選配於衛星圖上點選角落繪製多邊形外框並自動換算台灣**分／甲**（1 甲 = 10 分 ≈ 9,699.17 平方公尺）。
   - 記錄農友姓名、電話（一鍵撥號）、路況警語與現場出入口／田況照片。
3. **日期排程與歷史紀錄**
   - 依日期與作業項目（割稻／耕田／其他）排程，支援手動調整順序與「由近到遠」距離排序。
   - 同一塊田可跨不同期作（一期稻／二期稻）重複排入，並自動留存歷史完工紀錄。
4. **割稻機 × 載稻車即時配合**
   - 割稻手一鍵點擊「需要載穀」，全體成員畫面頂端立即顯示高對比紅色緊急橫幅。
   - 載稻車司機點「我前往＋導航」立即回報狀態並呼叫 Google Maps 帶路至田邊出入口，卸穀後按「已載畢」復位。
5. **階段一多農機模擬控制台**
   - 內建台灣雲林範例農地與虛擬團隊（割稻機、載稻車、耕耘機），可單機模擬車輛移動與呼叫載穀互動；所有資料層皆透過 `FarmNavRepository` 抽象，階段二可直接接入 Firebase Firestore + Storage + FCM。

## 啟用 Google Maps 衛星地圖

1. 前往 Google Cloud Console 啟用 **Maps SDK for Android** 並建立 API Key。
2. 編輯專案根目錄的 `local.properties`（參考 `local.properties.example`）：
   ```properties
   sdk.dir=/Users/你的帳號/Library/Android/sdk
   MAPS_API_KEY=填入你的API_KEY
   ```
3. 重新建置並安裝至手機或模擬器即可顯示高清衛星混合圖層。

## 🌐 電腦版網頁管理後台（與 Android App 雙向即時同步）

專案內附零外部依賴的 Node.js（內建 SQLite）網頁管理後台（位於 `web-server/`），可用電腦大螢幕在台灣高清航照圖上畫農地外框、編輯農友資料、安排排程、調度載穀車並匯出 CSV：

1. 啟動網頁後台與同步伺服器：
   ```bash
   cd web-server
   npm start
   ```
2. 電腦瀏覽器開啟 `http://localhost:3000` 即可開始編輯。
3. 讓 Android App 聯通同步：
   - 打開 App 的「**團隊模擬**」頁籤 → 開啟「**網頁管理後台雙向同步**」。
   - **Android 模擬器**填入 `http://10.0.2.2:3000`；**同 Wi-Fi 實體手機**填入網頁右上角「📱 手機連線設定」顯示的區網網址（例如 `http://192.168.x.x:3000`）。

## 指令列建置與測試

```bash
# 網頁後端 API 測試
cd web-server && npm test

# Android 單元測試與 Debug APK 編譯
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew testDebugUnitTest assembleDebug
```
