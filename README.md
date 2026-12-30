# FreePLM

給中小型製造業使用的產品生命週期管理系統（PLM）。把零件、BOM、圖面文件和工程變更放在同一個地方，每次改版都有簽核、版次和完整的異動紀錄。

以料件為核心：一顆電容要改規格，系統會由 BOM 往上找出受影響的組件與產品，送給各部門評估，核准後讓新版零件、BOM 與圖面在同一天生效，並追蹤後續工作直到結案。

![ECN 的變更項目：列出與前一版的差異、上層零件與受影響的產品](docs/images/ecn.png)

## 快速試用

只需要 Docker。以下指令會啟動附有示範資料的獨立環境，不需要設定：

```bash
git clone https://github.com/aweit-zhu/FreePLM.git
cd FreePLM
docker compose --env-file demo.env up -d --build --wait
```

第一次需要下載與建置，會花幾分鐘。完成後開啟 <http://localhost:8089>，所有示範帳號的密碼都是 `demo-pass-1`：

| 帳號 | 角色 | 可以試試 |
| --- | --- | --- |
| `rd` | 研發工程師 | 建立零件、提出 ECR 與 ECN |
| `lead` | 研發主管 | 主管審核、建立產品 |
| `qa` | 品保 | 品質確認、核准製造商料號 |
| `mfg` | 製造 | 製造評估、完成執行項目 |
| `doc` | 文管 | 文件確認、放行重複料號 |
| `pur` | 採購 | 廠商、製造商料號與報價 |
| `pm` | 檢視者，擔任產品經理 | 管理團隊與階段審查 |
| `sysadmin` | 系統管理員 | 權限、單據與簽核流程設定 |

示範資料有一個量產中的檯燈、一個開發中的溫控器，兩者共用電源模組等零件，並包含各種狀態的單據。

**[依操作腳本走一次主流程（約 10 分鐘）](docs/demo.md)**：發行零件、提出 ECR、建立 ECN、簽核到結案。

試用後用 `docker compose --env-file demo.env down -v` 移除。示範密碼是公開的，不要用在正式環境。

## 功能

| 功能 | 說明 |
| --- | --- |
| 登入與權限 | 8 種內建角色加自訂角色，權限逐項勾選；停用帳號或變更權限，對方的下一個動作就生效 |
| 稽核紀錄 | 記錄修改前後的內容；資料庫層級禁止修改與刪除 |
| 產品與專案 | 生命週期階段、團隊成員與團隊角色；依團隊決定誰可以編輯。以階段審查單執行檢查項目，核准後推進或退回階段；專案可暫停、恢復與取消。階段、檢查項目與團隊角色可在畫面設定 |
| 零件 | 自動料號、共用／專用零件、一料多號檢查、自訂屬性、依生效日的現行版次。以 Item Change 發行、改版與停用 |
| BOM | 出庫入庫、小版本比對與回復、替代料、循環檢查、依日期或工作版多階展開、反查與受影響產品。以 BOM Apply 發行與改版 |
| 全域搜尋 | 每頁共用的搜尋框，以編號、名稱、規格與製造商料號搜尋產品、專案、零件、BOM、文件、廠商與單據；忽略大小寫、全形半形與連字號，可包含舊版次 |
| 進階搜尋 | 選擇資料種類後組合多個條件，可指定全部或任一符合；自訂屬性與單據中設為「可搜尋」的屬性會自動成為條件。常用的搜尋可以儲存並分享，條件中的「我」以開啟的人為準 |
| 文件與圖面 | 上傳、PDF 與圖片預覽、版次、關聯零件、下載舊版前提醒，可增加多個儲存位置。以 Document Change 發行與改版 |
| 供應商 | 製造商與供應商、外購零件的製造商料號與優先順序、供應商報價。採購維護，品保核准或停用；同一個製造商料號不能屬於兩個零件，除非文管放行 |
| 單據架構 | 編號規則、自訂屬性、狀態切換、附件、留言、取消與移交；可在畫面增加單據類型，設定編號、屬性、狀態與動作，不需要修改程式。單據狀態改變後可以呼叫外部程式，並查看紀錄與重送 |
| 單項變更單據 | Item Change、BOM Apply、Document Change：由資料頁出庫或自行開單，在單據內修改並檢視差異，核准後依生效日一次發行；零件改版須由使用它的 BOM 申請人確認採用 |
| 工程變更 | ECR 記錄變更原因與影響評估，並依 BOM 自動列出上層零件與受影響產品。核准後開立 ECN，同時處理零件、BOM 與文件，發行後追蹤執行項目，全部完成才能結案 |
| 簽核流程 | 拖曳設定關卡、會簽與或簽、條件略過、代理與改派、呼叫內建或外部程式的關卡 |
| 通知 | 待簽、採用確認、核准、退回、否決、發行、留言、階段改變、執行項目與強制取消出庫時通知相關人員；逾期項目每天提醒一次。畫面上方的鈴鐺每 30 秒更新未讀數。第一版只有站內通知，保留其他管道的擴充介面 |
| 儀表板 | 首頁列出待簽、採用確認、執行項目、出庫中與自己的單據，逾期的排在最前面；統計各類單據的狀態件數、近 12 個月趨勢與平均簽核天數，可依產品或專案篩選，點選件數開啟條件相同的清單 |
| Excel 匯入匯出 | 零件一次最多匯入 5,000 列，BOM 匯入前先比對差異；先檢查並列出所有錯誤，全部正確才寫入。零件清單、進階搜尋結果與多階 BOM 可以匯出 |

| 多階 BOM | 簽核歷程 |
| --- | --- |
| ![依日期展開的多階 BOM](docs/images/bom.png) | ![每一關的簽核人、時間與外部程式的結果](docs/images/approval.png) |
| **簽核流程設定** | **首頁** |
| ![拖曳設定關卡、程式與條件](docs/images/flow.png) | ![個人待辦與變更案件統計](docs/images/home.png) |

## 正式安裝

只需要 Docker（Docker Desktop 或 Docker Engine 加 Compose）。系統是空的，不含示範資料。以下步驟只能在本機使用；要給公司其他人使用，請依[開發與維運手冊](docs/operations.md#2-正式上線)設定 HTTPS 與自動啟動。

1. 取得程式並建立設定檔：

   ```bash
   git clone https://github.com/aweit-zhu/FreePLM.git
   cd FreePLM
   cp .env.example .env
   ```

2. 開啟 `.env`，把每個 `change-me` 開頭的值換成自己的密碼與金鑰。

3. 啟動。第一次需要下載與建置，會花幾分鐘：

   ```bash
   docker compose up -d --build --wait
   ```

4. 開啟 <http://localhost:8088>，以帳號 `admin` 和 `.env` 裡的 `FREEPLM_ADMIN_PASSWORD` 登入。系統會要求先更換密碼。

| 網址 | 內容 |
| --- | --- |
| <http://localhost:8088> | 系統畫面 |
| <http://localhost:8088/api/docs> | API 文件（OpenAPI） |

停止服務用 `docker compose down`，資料會保留。要連同**所有資料一起刪除**、從頭開始，才使用 `docker compose down -v`。

資料庫密碼與 `admin` 的初始密碼只在第一次建立資料庫時設定。啟動過後請不要再修改 `.env` 的資料庫密碼，否則後端會無法連線；`admin` 的密碼則在系統畫面變更。

### 增加存放檔案的硬碟

上傳的檔案預設存在 Docker volume `file-data`。空間不足時可以增加硬碟，舊檔案不必搬移：

1. 在 `docker-compose.yml` 的 `backend.volumes` 掛載新硬碟，例如 `- /mnt/disk2/freeplm:/data/files2`。資料夾需讓容器內的 `app` 帳號可以寫入。同一行也要加到 `backup` 服務，備份才會包含這個硬碟。
2. 在 `.env` 設定核准的路徑，保留原本的路徑：`FREEPLM_STORAGE_PATHS=/data/files,/data/files2`。
3. 執行 `docker compose up -d --wait`，再到「系統設定 > 儲存位置」新增位置並設為存放處。

### 備份與還原

備份資料庫與所有儲存位置，系統不需要停止：

```bash
docker compose run --rm backup
```

結果存在 `backups/日期-時間`，請定期複製到另一台電腦或雲端。`.env` 不在備份內，要另外保管；其中的 `FREEPLM_SECRET_KEY` 遺失時，需重新輸入外部程式的金鑰。

還原只能用在全新的環境，已有資料時會拒絕執行，不會覆寫：

```bash
docker compose run --rm restore 20261230-201227
docker compose up -d --build --wait
```

還原時會先確認備份沒有損毀，完成後核對資料筆數與每個檔案的檢查碼。備份時若有檔案遺失或內容不符，也會列出來。

### 使用內建程式

「系統設定 > 簽核流程」的程式關卡可以直接選用兩個內建程式，不需要其他設定：

| 程式 | 適用單據 | 退回 | 通過時提供的數值 |
| --- | --- | --- | --- |
| 重複料號檢查 | Item Change、ECN | 有完全相同但未放行，或相似但沒有填寫理由的零件 | 相似零件數 |
| BOM 完整性檢查 | BOM Apply、ECN | 子零件尚未發行或已停用 | 缺少 BOM 的自製零件數 |

1. 選擇單據類型，按「新增程式關卡」，再選擇「呼叫的程式」。
2. 用上移或拖曳調整順序，建議放在主管審核之後。送簽時系統已檢查過一次，放在後面才能查出簽核期間新出現的問題。
3. 需要時，在後面的人工關卡把「條件」設為「符合條件時才需要」，例如「相似零件數 大於 0」。
4. 按「發布」。之後送簽的單據會套用，結果與說明顯示在單據的「簽核」頁。

### 呼叫外部程式

FreePLM 可以呼叫公司內的其他系統，有兩種用途：簽核流程的程式關卡，由對方決定通過、加簽、退回或否決；單據動作，在送簽、核准、退回、否決或結案後通知對方。需要先在 `.env` 設定兩項，再執行 `docker compose up -d --wait`：

- `FREEPLM_PROGRAM_HOSTS`：可以連線的主機，例如 `erp.example.com,10.0.0.5:8080`。不在清單的主機一律不連線。
- `FREEPLM_SECRET_KEY`：用來加密簽章金鑰，至少 32 個字元。

接著到「系統設定 > 外部程式」登記網址與簽章金鑰，再於「簽核流程」或「單據類型 > 動作」選用。

**單據動作**：以 POST 送出 JSON，包含識別碼 `eventId`、事件、單據編號、狀態、所有屬性與受影響項目。對方回覆 2xx 代表已收到。呼叫失敗會自動重試，不影響單據；仍然失敗時通知管理員，可以在「外部程式 > 單據動作的呼叫紀錄」重送。重試與重送的 `eventId` 都相同，對方可以用它避免重複處理。

**外部程式關卡**：以 POST 送出 JSON，包含識別碼 `callId`、單據編號、屬性與受影響項目。對方回覆：

```json
{"result": "PASS", "message": "庫存足夠", "outputs": {"stock": 12}}
```

`result` 為 `PASS`（通過）、`ADD_APPROVAL`（需要加簽）、`RETURN`（退回）或 `REJECT`（否決）。`outputs` 可供後面的關卡判斷條件。

- **簽章**：標頭 `X-FreePLM-Signature` 是 `sha256=` 加上 HMAC-SHA256 的十六進位值，計算對象為 `X-FreePLM-Timestamp` 的值、一個句點與原始內容。對方應以相同方式驗證。
- **稍後回覆**：關卡設為等待回呼時，對方先回覆 2xx，完成後再 POST 到 `/api/program-callbacks/{callId}`。內容同上並加入 `callId`，也要附上述兩個標頭，時間差不能超過 5 分鐘。
- **失敗**：重試使用相同的 `callId`。仍然失敗時關卡停在異常，由管理員重新呼叫或人工判定，不會自動通過。

## 本機開發

修改程式時，資料庫用 Docker 執行，後端與前端直接在本機執行，改完可以馬上看到結果。

### 需要安裝

| 工具 | 版本 | 確認方式 |
| --- | --- | --- |
| JDK | 17 | `java -version` |
| Maven | 3.8 以上 | `mvn -v` |
| Node.js | 24 | `node -v`，可用 nvm 切換：`nvm install 24`、`nvm use 24` |
| Docker | Docker Desktop 或 Docker Engine | `docker version` |

先完成上面「正式安裝」的步驟 1、2，建立 `.env`。

### 啟動資料庫

先開啟 Docker Desktop，在專案根目錄執行：

```bash
docker compose up -d --wait db
```

### 啟動後端

後端會自動讀取專案根目錄的 `.env`，不需要另外設定環境變數。

**Eclipse**（2021-12 以後的版本才支援 Java 17）

1. **File → Import → Maven → Existing Maven Projects**，Root Directory 選擇 `backend` 資料夾，按 **Finish**，等待右下角的下載與建置完成。
2. 確認使用 JDK 17：專案按右鍵 → **Properties → Java Build Path → Libraries**。
3. 開啟 `src/main/java` 的 `com.freeplm.FreePlmApplication`，按右鍵 → **Run As → Java Application**。要設定中斷點時，改用 **Debug As**。

Working directory 需維持預設的專案資料夾（`backend`），才找得到 `.env`。

**指令**

```bash
cd backend
mvn spring-boot:run
```

Console 出現 `Started FreePlmApplication` 就是啟動完成。資料表會自動建立或更新。

### 啟動前端

**VS Code**：用 **File → Open Folder** 開啟 `frontend` 資料夾，安裝擴充套件 **Vue (Official)**，再用 **Terminal → New Terminal** 執行：

```bash
npm ci        # 第一次，或套件有更新時才需要
npm run dev
```

開啟 <http://localhost:5173>。前端會把 `/api` 轉送到後端的 8080，所以後端也要啟動。

| 位置 | 用途 |
| --- | --- |
| <http://localhost:5173> | 開發用畫面，修改前端後自動更新 |
| <http://localhost:8080/api/docs> | 後端 API 文件 |
| `127.0.0.1:15432` | 資料庫 `freeplm`，帳號 `freeplm_app`，密碼是 `.env` 的 `FREEPLM_DB_APP_PASSWORD` |

- **修改前端**：存檔後畫面會自動更新。
- **修改後端**：停止後重新執行。以 **Debug As** 啟動時，只改方法內容的話，存檔就會直接套用。
- **修改資料表**：在 `backend/src/main/resources/db/migration` 新增下一個版本的檔案，不要修改已經執行過的檔案。

### 執行檢查

```bash
# 後端，需要 Docker：會另外啟動測試用的 PostgreSQL，不影響開發資料
cd backend
mvn verify
```

```bash
# 前端
cd frontend
npm run lint
npm test
npm run build
```

瀏覽器測試會用 Docker 另外啟動一套系統（<http://localhost:18088>），不影響 8088 的資料。內容包含從零件發行、進入量產、ECR、ECN 到結案的主流程，以及退回重送、代理簽核、程式關卡異常與 Excel 匯入：

```bash
cd e2e
npm ci
npx playwright install chromium   # 第一次才需要；也可以設定 E2E_CHANNEL=msedge 使用電腦上的瀏覽器
npm run up
npm test
npm run down                      # 移除測試環境與它的資料
```

### 常見問題

| 狀況 | 處理方式 |
| --- | --- |
| 資料庫工具連線逾時 | Host 填 `127.0.0.1`，不要填 `localhost` |
| 資料庫工具顯示密碼錯誤 | 確認 Port 是 `15432`；`5432` 通常是電腦上另外安裝的 PostgreSQL |
| 後端顯示 `Could not resolve placeholder` | 找不到 `.env`：確認檔案在專案根目錄，且後端的 Working directory 是 `backend` |
| 後端顯示 8080 已被使用 | 先關閉使用中的程式，或設定環境變數 `PORT` 換一個；前端也要設定 `API_URL`，例如 `http://localhost:8081` |
| 前端顯示 Node.js 版本不符 | 切換到 Node.js 24，再重新執行 `npm ci` |
| <http://localhost:8088> 沒有顯示剛修改的內容 | 8088 是 Docker 版本，需執行 `docker compose up -d --build --wait` 重新建置 |
| 直接修改資料庫後搜尋不到 | 重建搜尋索引：`docker compose exec db psql -U postgres -d freeplm -c "SELECT rebuild_search_index()"` |

## 技術

| 項目 | 選擇 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Quasar、Pinia、Vite |
| 後端 | Java 17、Spring Boot 4.1、Spring Security、MyBatis |
| 資料庫 | PostgreSQL 17、Flyway |
| 測試 | JUnit、Testcontainers、Vitest、Playwright |
| 執行 | Docker Compose、Nginx |

## 架構設計

![系統架構圖：瀏覽器經 Nginx 連到 Spring Boot 後端，資料存放於 PostgreSQL](docs/images/architecture.png)

後端依功能分成模組。單據與簽核是共用的基礎，新增一種變更單據時以設定為主，不必重寫流程：

![模組圖：變更單據、共用流程、工程資料與共用基礎四層](docs/images/modules.png)

幾個設計重點：

- **單一後端、內部分模組**：一張變更單要同時發行零件、BOM 與文件，放在同一個資料庫交易裡，才能全部成功或全部取消。
- **JWT 加逐次檢查**：權杖放在網頁程式讀不到的 HttpOnly Cookie。每次請求都確認帳號仍啟用、權杖未作廢，並載入目前的權限。
- **資料庫帳號分離**：建立資料表和執行系統使用不同帳號。執行系統的帳號無法修改或刪除稽核紀錄。

完整的取捨與替代方案見[技術設計](openspec/changes/add-plm-core/design.md)。

## DB ER Model

以下是核心資料的關係，連線分岔的一端表示多筆。全部 71 張資料表的欄位與關聯，見[完整的 ER Model](docs/er-model.md)。

**產品、零件、BOM 與文件**

![工程資料 ER 圖](docs/images/er-engineering.png)

**單據與簽核**

![單據與簽核 ER 圖](docs/images/er-forms.png)

- **主檔與版次分開**：零件、BOM 與文件各自改版。`bom_line` 的子零件指向 `part` 而不是特定版次，展開時依日期決定當時有效的版次。
- **大型 BOM 的速度**：以 1 萬個零件、10 階的測試資料量測，展開出 18,658 列約 0.9 秒，多階反查 0.7 秒內，全域搜尋 0.1 秒內（個人電腦，資料庫在容器內）。測試 `StructurePerformanceTest` 會檢查展開與反查在 2 秒內、搜尋在 1 秒內完成。
- **單據共用主檔**：編號、狀態與簽核共用 `form`，各種單據專屬的資料另外存放。`form_item` 記錄這張單據發行或改版的零件、BOM 或文件版次。

## 專案結構

```
backend/             Spring Boot
├── db/init/         建立資料庫與帳號
└── src/main/java/com/freeplm/
    ├── access/      登入、人員、角色與權限
    ├── audit/       稽核紀錄
    ├── lifecycle/   生命週期、團隊與編輯範圍
    ├── product/     產品與專案
    ├── part/        零件、分類與單位、一料多號檢查
    ├── bom/         BOM 明細、循環檢查、多階展開與反查
    ├── document/    文件、版次與檔案
    ├── supplier/    廠商、製造商料號與報價
    ├── form/        單據設定、編號、狀態切換與共用單據
    ├── approval/    簽核流程、送簽、代理與改派
    ├── phase/       階段審查、檢查項目與階段設定
    ├── ecr/         ECR 的內容與受影響項目
    ├── ecn/         ECN 的來源 ECR、執行項目與結案
    ├── impact/      受影響的上層零件與產品
    ├── change/      單項變更單據與 ECN 共用的變更項目、發行檢查與 BOM 採用確認
    ├── integration/ 內建與外部程式、簽章
    ├── webhook/     單據動作的外部呼叫、紀錄與重送
    ├── storage/     檔案儲存、類型檢查與儲存位置
    ├── notification/ 站內通知與逾期提醒
    ├── excel/       Excel 讀寫與匯入批次
    ├── dashboard/   首頁的個人待辦與變更案件統計
    ├── search/      全域搜尋與索引、進階搜尋與儲存的搜尋
    ├── version/     出庫入庫、小版本、比對與回復
    ├── attribute/   零件、BOM 與文件的自訂屬性
    ├── demo/        示範資料與示範用外部程式，只在 demo profile 啟用
    └── common/      錯誤格式、分頁、樂觀鎖、流水號
frontend/src/        Vue 3 + Quasar
├── api/             API 用戶端與型別
├── components/      共用元件
├── pages/           頁面
└── router/          路由與左側選單
e2e/                 瀏覽器測試（Playwright）
scripts/             備份與還原
demo.env             示範環境的設定
docs/                使用者與維運手冊、架構設計、ER Model 與介面原型
├── diagrams/        產生架構圖與 ER 圖的程式
└── images/          圖片與畫面截圖
openspec/            需求規格、設計與工作清單
```

## 文件

- [使用者操作手冊](docs/user-guide.md)：各項功能的操作方式、簽核與系統設定
- [開發與維運手冊](docs/operations.md)：上線、更新、備份還原、故障排除與擴充方式
- [示範操作](docs/demo.md)：用示範環境走一次主流程

規劃文件，HTML 檔下載後以瀏覽器開啟：

- [`docs/er-model.md`](docs/er-model.md)：全部資料表的 ER Model
- [`docs/architecture.html`](docs/architecture.html)：功能區塊、資料表、簽核流程與畫面規劃
- [`docs/ui-demo.html`](docs/ui-demo.html)：可以操作的介面原型，資料皆為虛構
- [`openspec/changes/add-plm-core/`](openspec/changes/add-plm-core/)：19 項功能的需求規格

## 作者

朱偉誌（阿偉）｜資深 Java 全端工程師，專做製造業與零售業的企業系統：ERP 報表、PLM 整合、流程自動化。

- GitHub：[@aweit-zhu](https://github.com/aweit-zhu)
- 技術部落格：<https://aweit-zhu.github.io>
