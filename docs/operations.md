# FreePLM 開發與維運手冊

給安裝、維護與修改系統的人看。畫面操作請看[使用者操作手冊](user-guide.md)。

指令都在專案根目錄執行。Windows 請使用 Git Bash，或在 PowerShell 逐行執行。

| 我想… | 看這裡 |
| --- | --- |
| 了解系統組成 | [1. 系統概觀](#1-系統概觀) |
| 安裝到公司主機 | [2. 正式上線](#2-正式上線) |
| 啟動、更新、檢查狀態 | [3. 日常維運](#3-日常維運) |
| 備份、還原 | [4. 備份與還原](#4-備份與還原) |
| 更換密碼與金鑰 | [5. 帳號、密碼與金鑰](#5-帳號密碼與金鑰) |
| 增加硬碟、連接 ERP | [6. 擴充設定](#6-擴充設定) |
| 系統出問題 | [7. 故障排除](#7-故障排除) |
| 修改程式 | [8. 開發](#8-開發) |
| 增加功能 | [9. 常見的擴充](#9-常見的擴充) |
| 發布新版本 | [10. 發布流程](#10-發布流程) |

## 1. 系統概觀

![系統架構：瀏覽器、Nginx、Spring Boot 後端、PostgreSQL 與檔案儲存位置](images/architecture.png)

| 容器 | 內容 | 連接埠 | 保存的資料 |
| --- | --- | --- | --- |
| `frontend` | Nginx：網頁，並把 `/api` 轉送到後端 | `127.0.0.1:8088` | 無 |
| `backend` | Spring Boot 4、Java 17 | 只在 Docker 網路內 | volume `file-data`：上傳的檔案 |
| `db` | PostgreSQL 17 | `127.0.0.1:15432` | volume `db-data`：資料庫 |

**資料庫有三個帳號**：

| 帳號 | 用途 |
| --- | --- |
| `postgres` | 最高權限，只用於備份、還原與緊急處理 |
| `freeplm_owner` | 啟動時由 Flyway 建立與更新資料表 |
| `freeplm_app` | 系統平時使用，只能讀寫資料。已發行的內容與稽核紀錄由資料庫限制修改 |

**背景工作**都在後端程式內執行，不需要另外設定排程：

| 時間 | 工作 |
| --- | --- |
| 每 2 秒 | 執行程式關卡與外部呼叫 |
| 每小時 | 檢查儲存空間，達到提醒比例時通知管理員 |
| 每小時 | 清除過期的登出紀錄 |
| 8:00～23:00 每小時 | 提醒逾期工作，同一項每天最多提醒一次 |

目前只以單一後端容器測試過，不建議同時啟動多個。

## 2. 正式上線

### 準備主機

需要 Docker Engine 加 Compose，或 Docker Desktop。後端最多使用容器可用記憶體的 70% 作為 Java 記憶體。磁碟空間主要取決於上傳的圖面大小。

### 設定 `.env`

```bash
git clone https://github.com/aweit-zhu/FreePLM.git
cd FreePLM
cp .env.example .env
```

| 設定 | 說明 |
| --- | --- |
| `POSTGRES_PASSWORD` | `postgres` 的密碼 |
| `FREEPLM_DB_OWNER_PASSWORD` | `freeplm_owner` 的密碼 |
| `FREEPLM_DB_APP_PASSWORD` | `freeplm_app` 的密碼 |
| `FREEPLM_JWT_SECRET` | 登入憑證的簽章金鑰，至少 32 個位元組 |
| `FREEPLM_ADMIN_PASSWORD` | `admin` 的初始密碼，至少 8 個字元，登入後必須更換 |
| `FREEPLM_COOKIE_SECURE` | 預設 `true`，只在 HTTPS 或 localhost 傳送登入 Cookie |
| `WEB_PORT`、`DB_PORT` | 本機的連接埠，預設 8088 與 15432 |
| `FREEPLM_STORAGE_PATHS` | 核准存放檔案的資料夾，見[增加硬碟](#增加存放檔案的硬碟) |
| `FREEPLM_ADOPTION_DUE_DAYS` | BOM 採用確認的處理天數，預設 3 |
| `FREEPLM_PROGRAM_HOSTS` | 可以連線的外部系統，見[連接外部系統](#連接外部系統) |
| `FREEPLM_SECRET_KEY` | 加密外部系統金鑰的主金鑰，至少 32 個字元 |
| `FREEPLM_PROFILE` | 正式環境**不要設定**。`demo` 會在全新的資料庫建立公開密碼的示範帳號 |

產生隨機金鑰：`openssl rand -base64 48`。`.env` 不會進入版本控制，請另外存放在安全的地方。

### 上線前必做

預設設定是給自己的電腦試用。正式使用前，在專案根目錄建立 `docker-compose.override.yml`，Compose 會自動合併：

```yaml
x-production: &production
  # 主機重新開機後自動啟動
  restart: unless-stopped
  # 限制日誌大小，避免占滿磁碟
  logging:
    driver: json-file
    options:
      max-size: "20m"
      max-file: "5"

services:
  db:
    <<: *production
  backend:
    <<: *production
    environment:
      # 正式環境不公開 API 文件
      FREEPLM_API_DOCS_ENABLED: "false"
  frontend:
    <<: *production
```

這個檔案屬於各主機自己的設定，不要提交到版本控制。

### 讓其他人連線

網頁預設只開放 `127.0.0.1`，**其他電腦無法連線**。在主機上另外架設處理 HTTPS 的反向代理，例如 Nginx：

```nginx
server {
    listen 443 ssl;
    server_name plm.example.com;
    ssl_certificate     /etc/ssl/plm.crt;
    ssl_certificate_key /etc/ssl/plm.key;

    client_max_body_size 55m;   # 單一檔案上限 50 MB

    location / {
        proxy_pass http://127.0.0.1:8088;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 120s;   # 大量匯入與匯出
    }
}
```

沒有設定 HTTPS 時，密碼會以明文在網路上傳送。資料庫的連接埠不要對外開放。

### 啟動

```bash
docker compose up -d --build --wait
```

第一次需要下載與建置，會花幾分鐘。完成後以 `admin` 登入並更換密碼，接著：

1. 建立**第二位**系統管理員。
2. 建立人員並指派角色。
3. 確認分類、單位與簽核流程。
4. 設定[定期備份](#定期備份)，並實際還原一次。

## 3. 日常維運

| 工作 | 指令 |
| --- | --- |
| 查看狀態 | `docker compose ps` |
| 查看後端日誌 | `docker compose logs -f --tail 200 backend` |
| 只看警告與錯誤 | `docker compose logs --since 24h backend \| grep -E "WARN\|ERROR"` |
| 重新啟動後端 | `docker compose restart backend` |
| 停止，保留資料 | `docker compose down` |
| 查看磁碟使用量 | `docker system df -v` |

> **`docker compose down -v` 會刪除所有資料**，包含資料庫與上傳的檔案，無法復原。正式環境不要使用 `-v`。

### 監控

三個容器都有健康檢查，`docker compose ps` 應全部顯示 `healthy`。

```bash
docker compose exec backend wget -qO- http://127.0.0.1:8080/actuator/health
```

正常時回傳 `"status":"UP"`。這個網址只能在容器內使用；從網頁的連接埠開啟 `/actuator/health` 只會得到前端頁面，一律回應 200，**不能用來監控**。

建議監控：

- 三個容器的健康狀態
- 主機的磁碟空間
- 最近一次備份的時間
- 後端日誌的 `ERROR`

### 更新版本

更新期間系統會短暫停止服務。

```bash
docker compose run --rm backup          # 1. 先備份
git log --oneline -1                    # 2. 記下目前的版本
git pull                                # 3. 取得新版本
docker compose up -d --build --wait     # 4. 建置並啟動
docker compose ps                       # 5. 確認狀態
```

資料表會在啟動時自動更新。請使用者按 `Ctrl` + `F5` 重新整理。

### 退回舊版本

資料表只能往前更新，**不能只換回舊程式**。退回時，要連同更新前的備份一起還原，更新後新增的資料會遺失：

1. 再備份一次目前的資料，以備查詢。
2. `git checkout <更新前的版本>`
3. 依[還原](#還原)的步驟，還原更新前的備份。

如果新版本沒有增加 `backend/src/main/resources/db/migration` 的檔案，可以直接切換程式並重新建置，不需要還原。

## 4. 備份與還原

### 備份

系統不需要停止：

```bash
docker compose run --rm backup
```

結果在 `backups/日期-時間/`：

| 檔案 | 內容 |
| --- | --- |
| `database.dump` | 資料庫 |
| `files-<編號>.tar` | 每個儲存位置的檔案 |
| `locations.tsv` | 儲存位置的對照 |
| `summary.txt` | 資料筆數，還原後用來核對 |
| `SHA256SUMS` | 檢查碼 |

備份時會核對每個檔案的內容，有遺失或損毀時會列出來。

**備份不包含 `.env`**，請另外保管。遺失 `FREEPLM_SECRET_KEY` 時，外部系統的簽章金鑰要重新輸入。

### 定期備份

Linux 使用 cron，每天凌晨 2 點執行：

```cron
0 2 * * * cd /opt/FreePLM && docker compose run --rm -T backup >> backups/backup.log 2>&1
```

Windows 使用「工作排程器」執行相同的 `docker compose` 指令，並把「開始位置」設為專案資料夾。

備份不會自動刪除，也不會自動複製到其他地方。請另外安排：

- 複製到另一台主機或雲端。只存在同一顆硬碟，硬碟損壞時會一起遺失。
- 清除過舊的備份。
- **每季至少在測試主機還原一次**，確認備份可以使用。

### 還原

還原只能在空的資料庫執行。已有資料時會拒絕，不會覆寫。

**在新主機還原**：取得相同版本的程式，放好 `.env` 與 `backups/`，再執行：

```bash
docker compose run --rm restore 20261230-201227
docker compose up -d --build --wait
```

**在原主機還原**：必須先刪除目前的資料。執行前確認備份可以使用，並已複製到其他地方：

```bash
docker compose run --rm backup      # 保留目前的狀態
docker compose down -v              # 刪除目前所有資料，無法復原
docker compose run --rm restore 20261230-201227
docker compose up -d --build --wait
```

還原前會確認備份沒有損毀，完成後會核對資料筆數與每個檔案的檢查碼。

## 5. 帳號、密碼與金鑰

### 更換資料庫密碼

只修改 `.env` 不會改變資料庫內的密碼，後端會無法連線。要兩邊一起改：

1. 開啟資料庫：`docker compose exec db psql -U postgres`
2. 輸入 `\password freeplm_app`，依提示輸入新密碼兩次。`freeplm_owner` 與 `postgres` 的做法相同。輸入 `\q` 離開。
3. 把 `.env` 對應的設定改成相同的密碼。
4. `docker compose up -d --wait`

### 更換金鑰

| 設定 | 更換後的影響 |
| --- | --- |
| `FREEPLM_JWT_SECRET` | 所有人都要重新登入。懷疑登入憑證外洩時應立即更換 |
| `FREEPLM_SECRET_KEY` | 已儲存的外部系統金鑰無法解密，要到 **系統設定 → 外部程式** 逐一重新輸入 |

修改後執行 `docker compose up -d --wait`。

### 管理員忘記密碼

有其他管理員時，請對方在 **人員** 頁重設。沒有其他人可以登入時，在主機上設定臨時密碼：

```bash
docker compose exec -T db psql -U postgres -d freeplm -v ON_ERROR_STOP=1 -1 <<'SQL'
CREATE EXTENSION IF NOT EXISTS pgcrypto;
UPDATE app_user
   SET password_hash = crypt('換成臨時密碼', gen_salt('bf', 10)),
       must_change_password = true, active = true,
       failed_count = 0, locked_until = NULL,
       token_version = token_version + 1, updated_at = now(), version = version + 1
 WHERE username = 'admin';
DROP EXTENSION pgcrypto;
SQL
```

登入後系統會要求更換密碼。這個方式不會留下稽核紀錄，請另外記錄原因與執行的人。

## 6. 擴充設定

### 增加存放檔案的硬碟

舊檔案不需要搬移：

1. 在 `docker-compose.override.yml` 掛載新硬碟。`backup` 與 `restore` 也要掛載，否則無法備份：

   ```yaml
   services:
     backend:
       volumes:
         - /mnt/disk2/freeplm:/data/files2
     backup:
       volumes:
         - /mnt/disk2/freeplm:/data/files2
     restore:
       volumes:
         - /mnt/disk2/freeplm:/data/files2
   ```

2. 讓容器內的 `app` 帳號可以寫入：`sudo chown 100:101 /mnt/disk2/freeplm`
3. 在 `.env` 加入路徑，並保留原本的路徑：`FREEPLM_STORAGE_PATHS=/data/files,/data/files2`
4. `docker compose up -d --wait`
5. 在 **系統設定 → 儲存位置** 按 **新增位置**，再按 **設為存放處**。

### 連接外部系統

FreePLM 可以在簽核流程或單據狀態改變時，呼叫公司的其他系統，例如 ERP。

1. 在 `.env` 設定後重新啟動：
   - `FREEPLM_PROGRAM_HOSTS`：允許連線的主機，例如 `erp.example.com,10.0.0.5:8080`。不在清單的主機一律不連線。
   - `FREEPLM_SECRET_KEY`：主金鑰。
2. 在 **系統設定 → 外部程式** 登記網址與簽章金鑰。
3. 在 **簽核流程** 的程式關卡，或 **單據類型 → 動作** 選用。

傳送的內容、簽章驗證與回呼格式見 [README 的「呼叫外部程式」](../README.md#呼叫外部程式)。失敗時會自動重試，等待時間由 10 秒起每次加倍，次數在登記時設定。

容器內的 `localhost` 是容器自己。對方系統在同一台主機時，要使用主機的名稱或 IP。

## 7. 故障排除

先執行 `docker compose ps`，再看後端日誌。

| 狀況 | 可能原因與處理方式 |
| --- | --- |
| 後端一直重新啟動或 `unhealthy` | 看日誌最後的錯誤。常見原因是 `.env` 缺少設定，或資料庫密碼不符 |
| `password authentication failed` | `.env` 與資料庫內的密碼不同，見[更換資料庫密碼](#更換資料庫密碼) |
| `Migration checksum mismatch` | 已執行過的 migration 檔被修改。還原該檔案，不要修改資料庫的紀錄 |
| 後端更新後無法啟動，顯示資料庫版本較新 | 程式比資料庫舊，見[退回舊版本](#退回舊版本) |
| 網頁顯示 502 | 後端尚未啟動完成或已停止 |
| 其他電腦無法連線 | 網頁預設只開放本機，見[讓其他人連線](#讓其他人連線) |
| 登入成功後又回到登入頁 | 以 `http://` 加 IP 位址使用，但 `FREEPLM_COOKIE_SECURE` 是 `true`。建議改用 HTTPS |
| 主機重新開機後系統沒有啟動 | 沒有設定 `restart`，見[上線前必做](#上線前必做) |
| 無法上傳檔案 | 日誌有「無法使用檔案儲存位置」：資料夾沒有寫入權限。空間不足時會拒絕上傳 |
| 上傳大檔案顯示 413 | 外層反向代理的 `client_max_body_size` 太小 |
| 程式關卡停在異常 | 對方系統無法連線、逾時或格式不正確。在 **外部程式** 與單據的 **簽核** 分頁查看原因 |
| 搜尋不到直接寫入資料庫的資料 | 重建索引：`docker compose exec db psql -U postgres -d freeplm -c "SELECT rebuild_search_index()"` |
| 磁碟空間不足 | 查看 `docker system df`。`docker image prune` 可以清除沒有使用的映像檔。不要執行 `docker volume prune` |

請盡量不要直接修改資料庫。畫面操作會檢查規則並留下稽核紀錄，直接修改不會。

### 查詢資料庫

使用任何資料庫工具連線到 `127.0.0.1:15432`，資料庫 `freeplm`、帳號 `freeplm_app`。資料表說明見 [ER Model](er-model.md)。

找出最近的登入失敗：

```sql
SELECT * FROM audit_log WHERE action = 'LOGIN_FAILED' ORDER BY id DESC LIMIT 50;
```

## 8. 開發

安裝工具、啟動前後端與常見問題，見 [README 的「本機開發」](../README.md#本機開發)。

### 專案結構

| 位置 | 內容 |
| --- | --- |
| `backend/src/main/java/com/freeplm/` | 後端，依功能分成套件 |
| `backend/src/main/resources/db/migration/` | 資料表的變更，依版本執行 |
| `frontend/src/` | 前端：`pages/` 頁面、`components/` 共用元件、`api/` 型別與呼叫、`router/` 路由與選單 |
| `e2e/` | Playwright 瀏覽器測試 |
| `openspec/` | 需求規格 |
| `docs/architecture.html` | 設計說明與資料表欄位 |

![功能模組與相依方向](images/modules.png)

### 後端的一個功能

每個套件通常包含：

| 檔案 | 負責 |
| --- | --- |
| `XxxController` | API 的輸入格式與權限 |
| `XxxService` | 規則、交易與稽核 |
| `XxxMapper` | SQL，以 MyBatis 註解撰寫 |

其他套件只使用 `public` 的類別與介面。需要由其他模組提供資料時，定義介面讓對方實作，避免互相依賴。

### 必須遵守的規則

| 規則 | 原因 |
| --- | --- |
| 修改資料時，在同一交易內呼叫 `AuditService` | 每次異動都要能追溯 |
| 更新時以 `version` 為條件，並呼叫 `OptimisticLock.check` | 避免覆蓋他人的修改 |
| 流水號使用 `NumberSequence`，不要用 `max + 1` | 同時建立時不會重複 |
| 跨資料列的檢查先取得 `TransactionLock` | 例如 BOM 循環、一料多號 |
| 今天的日期使用 `BusinessDate.today()` | 統一以台北時間計算 |
| 權限在後端檢查，前端只負責隱藏按鈕 | 直接呼叫 API 也必須被拒絕 |
| 錯誤使用 `ApiException`，並說明原因與下一步 | 使用者看得懂，前端也能標示欄位 |
| 不修改已執行過的 migration | 檢查碼不同時系統無法啟動 |
| 畫面沒有選項時，說明原因與處理方式 | 避免使用者不知道如何繼續 |

使用 Eclipse 2023-06 時還要注意：

- record 的欄位不要寫 `Set<@NotNull X>`，改用 `@NoNullElements`，否則 Eclipse 編譯的類別會讓 Maven 測試失敗。
- `maven-jar-plugin` 維持 3.4.2。

### 測試

| 範圍 | 指令 | 說明 |
| --- | --- | --- |
| 後端 | `cd backend && mvn verify` | 需要 Docker，會自動啟動測試用的 PostgreSQL |
| 單一類別 | `mvn test -Dtest=PartImportTest` | 開發時使用 |
| 前端 | `cd frontend && npm run lint && npm test && npm run build` | |
| 瀏覽器 | `cd e2e && npm run up && npm test && npm run down` | 使用獨立的 18088，不影響其他環境 |

後端測試繼承 `IntegrationTest`，用 `ApiClient` 以不同角色呼叫 API。新功能至少要測試正常流程、沒有權限與違反規則三種情況。

## 9. 常見的擴充

很多需求不需要修改程式：新的單據、屬性、狀態、簽核流程與階段，都能在 **系統設定** 完成。需要修改程式時：

### 增加資料表或欄位

1. 在 `db/migration` 新增下一個版本，例如 `V18__part_weight.sql`。
2. 新資料表會自動授權給 `freeplm_app`。
3. 同步更新 `docs/architecture.html` 的欄位說明，並在 `docs/diagrams` 執行 `npm run build`，重新產生 ER Model。

### 增加內建程式關卡

實作 `integration/WorkflowProgram` 並標示 `@Component`，就會出現在簽核流程的選項：

```java
@Component
class StockCheck implements WorkflowProgram {

    @Override
    public String code() {
        return "STOCK_CHECK";
    }

    @Override
    public String label() {
        return "庫存檢查";
    }

    @Override
    public String description() {
        return "適用 ECN。庫存不足時退回。";
    }

    @Override
    public ProgramResponse run(ProgramRequest request) {
        return new ProgramResponse(ProgramResult.PASS, "庫存足夠", Map.of());
    }
}
```

執行失敗時會重試，所以同一個請求執行多次的結果必須相同。`code()` 使用後不要更改，已發布的流程會引用它。

### 其他擴充點

| 需求 | 實作的介面 |
| --- | --- |
| 增加 Email 等通知管道 | `notification/NotificationChannel` |
| 單據動作增加內建的處理 | `form/FormActionHandler` |
| 首頁增加待辦種類 | `dashboard/WorkSource` |
| 增加逾期提醒 | `notification/ReminderSource` |
| 檔案改存物件儲存 | `storage/FileStorage` |

### 增加系統權限

1. 在 `access/Permission` 加入項目，角色設定頁會自動顯示。
2. 以 migration 指派給需要的內建角色。
3. 在後端檢查權限。前端頁面在 `router/index.ts` 設定 `permission`，選單在 `router/nav.ts`。

## 10. 發布流程

1. 後端、前端與瀏覽器測試全部通過。
2. 有新的 migration 時，先以正式環境的備份在測試主機還原，再啟動新版本，確認可以更新。
3. 確認提交內容沒有 `.env`、密碼或正式資料。
4. 更新手冊。修改設定時，同步更新 `.env.example`。
5. 推送到 `main`。
6. 通知使用者更新時間，依[更新版本](#更新版本)執行。
7. 登入確認首頁、搜尋、開啟單據與下載檔案，並查看後端日誌。
