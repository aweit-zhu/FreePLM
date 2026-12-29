# FreePLM

給中小型製造業使用的產品生命週期管理系統（PLM）。把零件、BOM、圖面文件和工程變更放在同一個地方，每次改版都有簽核、版次和完整的異動紀錄。

> **開發中。** 目前完成專案骨架，以及登入、人員、角色權限與稽核紀錄。零件、BOM 與簽核流程已完成規格與介面原型，依[工作清單](openspec/changes/add-plm-core/tasks.md)逐步實作。

![角色與權限設定](docs/images/roles.png)

## 功能

| 功能 | 說明 | 進度 |
| --- | --- | --- |
| 登入與權限 | 8 種內建角色加自訂角色，權限逐項勾選；停用帳號或變更權限，對方的下一個動作就生效 | 完成 |
| 稽核紀錄 | 記錄修改前後的內容；資料庫層級禁止修改與刪除 | 完成 |
| 產品與專案 | 生命週期階段、團隊成員與團隊角色 | 規劃完成 |
| 零件與 BOM | 共用／專用零件、出庫入庫、版次、多階展開與反查 | 規劃完成 |
| 文件與圖面 | 上傳、預覽、版次與多個儲存位置 | 規劃完成 |
| 變更單據 | Item Change、BOM Apply、Document Change、ECR、ECN | 規劃完成 |
| 簽核流程 | 拖曳設定關卡、會簽與或簽、條件略過、呼叫外部程式的關卡 | 規劃完成 |
| 其他 | 全域搜尋、供應商、通知、儀表板、Excel 匯入匯出 | 規劃完成 |

## 在本機執行

只需要 Docker（Docker Desktop 或 Docker Engine 加 Compose）。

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

## 開發

需要 JDK 17、Maven 3.8 以上、Node.js 24 與 Docker。先完成上面的 `.env`，再分別啟動：

```bash
# 資料庫
docker compose up -d --wait db

# 後端：http://localhost:8080（Bash，載入 .env 後啟動）
set -a; . ./.env; set +a
cd backend && mvn spring-boot:run

# 前端：http://localhost:5173，/api 會轉送到後端
cd frontend && npm ci && npm run dev
```

執行檢查：

```bash
cd backend && mvn verify                                    # 以 Testcontainers 啟動真實 PostgreSQL
cd frontend && npm run lint && npm test && npm run build
```

## 技術

| 項目 | 選擇 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Quasar、Pinia、Vite |
| 後端 | Java 17、Spring Boot 4.1、Spring Security、MyBatis |
| 資料庫 | PostgreSQL 17、Flyway |
| 測試 | JUnit、Testcontainers、Vitest |
| 執行 | Docker Compose、Nginx |

## 架構設計

綠色是已完成的部分，虛線框是規劃中的部分。

![系統架構圖：瀏覽器經 Nginx 連到 Spring Boot 後端，資料存放於 PostgreSQL](docs/images/architecture.png)

後端依功能分成模組。單據與簽核是共用的基礎，新增一種變更單據時以設定為主，不必重寫流程：

![模組圖：變更單據、共用流程、工程資料與共用基礎四層](docs/images/modules.png)

幾個設計重點：

- **單一後端、內部分模組**：一張變更單要同時發行零件、BOM 與文件，放在同一個資料庫交易裡，才能全部成功或全部取消。
- **JWT 加逐次檢查**：權杖放在網頁程式讀不到的 HttpOnly Cookie。每次請求都確認帳號仍啟用、權杖未作廢，並載入目前的權限。
- **資料庫帳號分離**：建立資料表和執行系統使用不同帳號。執行系統的帳號無法修改或刪除稽核紀錄。

完整的取捨與替代方案見[技術設計](openspec/changes/add-plm-core/design.md)。

## DB ER Model

以下是核心資料的關係，連線分岔的一端表示多筆。全部 70 張資料表的欄位與關聯，見[完整的 ER Model](docs/er-model.md)。

**產品、零件、BOM 與文件**

![工程資料 ER 圖](docs/images/er-engineering.png)

**單據與簽核**

![單據與簽核 ER 圖](docs/images/er-forms.png)

- **主檔與版次分開**：零件、BOM 與文件各自改版。`bom_line` 的子零件指向 `part` 而不是特定版次，展開時依日期決定當時有效的版次。
- **單據共用主檔**：編號、狀態與簽核共用 `form`，各種單據專屬的資料另外存放。`form_item` 記錄這張單據發行或改版的零件、BOM 或文件版次。

## 專案結構

```
backend/             Spring Boot
├── db/init/         建立資料庫與帳號
└── src/main/java/com/freeplm/
    ├── access/      登入、人員、角色與權限
    ├── audit/       稽核紀錄
    └── common/      錯誤格式、分頁、樂觀鎖、流水號
frontend/src/        Vue 3 + Quasar
├── api/             API 用戶端與型別
├── components/      共用元件
├── pages/           頁面
└── router/          路由與左側選單
docs/                架構設計、ER Model 與介面原型
├── diagrams/        產生架構圖與 ER 圖的程式
└── images/          圖片與畫面截圖
openspec/            需求規格、設計與工作清單
```

## 規劃文件

下載專案後，以瀏覽器直接開啟 HTML 檔即可查看。

- [`docs/er-model.md`](docs/er-model.md)：全部資料表的 ER Model
- [`docs/architecture.html`](docs/architecture.html)：功能區塊、資料表、簽核流程與畫面規劃
- [`docs/ui-demo.html`](docs/ui-demo.html)：可以操作的介面原型，資料皆為虛構
- [`openspec/changes/add-plm-core/`](openspec/changes/add-plm-core/)：19 項功能的需求規格

## 作者

朱偉誌（阿偉）｜資深 Java 全端工程師，專做製造業與零售業的企業系統：ERP 報表、PLM 整合、流程自動化。

- GitHub：[@aweit-zhu](https://github.com/aweit-zhu)
- 技術部落格：<https://aweit-zhu.github.io>
