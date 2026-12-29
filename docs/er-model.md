# DB ER Model

<!-- 此檔案由 docs/diagrams/build.mjs 產生，請勿直接修改 -->

共 70 張資料表，依功能分為 11 組，目前已建立 15 張。欄位用途見 [`architecture.html`](architecture.html) 的「DB 設計」。

- 綠色是已建立的資料表，藍色是規劃中的資料表。點選圖片可以放大。
- 連線由上層資料表連到下層的外鍵欄位；右端分岔表示多筆，直線表示最多一筆。
- 欄位右側的「→」是外鍵參照的資料表。參照其他圖的資料表時只標示名稱，不畫線。
- 可編輯的資料表另有建立與修改的時間、人員，以及防止互相覆蓋的 `version`，圖中省略。

## 目錄

- [產品與專案](#產品與專案)（5 張）
- [零件與 BOM](#零件與-bom)（12 張）
- [生命週期與團隊](#生命週期與團隊)（7 張）
- [版本與出入庫](#版本與出入庫)（2 張）
- [文件與檔案](#文件與檔案)（6 張）
- [供應商](#供應商)（3 張）
- [變更單據專屬資料](#變更單據專屬資料)（6 張）
- [單據設定與共用單據](#單據設定與共用單據)（10 張）
- [簽核](#簽核)（8 張）
- [搜尋](#搜尋)（2 張）
- [帳號與共用](#帳號與共用)（9 張）

## 產品與專案

[![產品與專案 ER 圖](images/er-1.png)](images/er-1.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `product` | 產品 | 已建立 |
| `product_item` | 產品的成品料號 | 規劃中 |
| `project` | 專案 | 已建立 |
| `project_product` | 專案對應產品 | 已建立 |
| `part_product` | 專用零件的適用產品 | 規劃中 |

## 零件與 BOM

### 零件與 BOM：零件

[![零件 ER 圖](images/er-2a.png)](images/er-2a.png)

### 零件與 BOM：BOM

[![BOM ER 圖](images/er-2b.png)](images/er-2b.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `part_category` | 零件分類 | 規劃中 |
| `part` | 零件主檔 | 規劃中 |
| `part_revision` | 零件版次 | 規劃中 |
| `bom` | BOM 主檔，一個零件一份 | 規劃中 |
| `custom_attribute` | 零件、BOM 與文件的自訂屬性 | 規劃中 |
| `custom_attribute_category` | 零件屬性的適用分類 | 規劃中 |
| `bom_revision` | BOM 版次 | 規劃中 |
| `bom_line` | BOM 明細 | 規劃中 |
| `bom_substitute` | 替代料 | 規劃中 |
| `duplicate_waiver` | 重複料號的理由與放行 | 規劃中 |
| `adoption_confirm` | BOM 採用確認 | 規劃中 |
| `uom` | 計量單位 | 規劃中 |

## 生命週期與團隊

[![生命週期與團隊 ER 圖](images/er-3.png)](images/er-3.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `lifecycle_template` | 生命週期設定 | 已建立 |
| `lifecycle_phase` | 階段 | 已建立 |
| `phase_gate_item` | 進入階段的檢查項目 | 規劃中 |
| `phase_review` | 階段審查單專屬資料 | 規劃中 |
| `phase_history` | 階段歷程 | 已建立 |
| `team_role` | 團隊角色 | 已建立 |
| `team_member` | 團隊成員 | 已建立 |

## 版本與出入庫

[![版本與出入庫 ER 圖](images/er-4.png)](images/er-4.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `checkout` | 目前出庫中的資料 | 規劃中 |
| `revision_iteration` | 小版本歷程 | 規劃中 |

## 文件與檔案

[![文件與檔案 ER 圖](images/er-5.png)](images/er-5.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `document` | 文件主檔 | 規劃中 |
| `document_revision` | 文件版次 | 規劃中 |
| `document_file` | 文件版次的檔案 | 規劃中 |
| `storage_location` | 檔案儲存位置 | 規劃中 |
| `stored_file` | 實體檔案 | 規劃中 |
| `part_document` | 零件與文件關聯 | 規劃中 |

## 供應商

[![供應商 ER 圖](images/er-6.png)](images/er-6.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `company` | 廠商 | 規劃中 |
| `manufacturer_part` | 製造商料號 | 規劃中 |
| `supplier_quote` | 供應商報價 | 規劃中 |

## 變更單據專屬資料

[![變更單據專屬資料 ER 圖](images/er-7.png)](images/er-7.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `ecr` | ECR 專屬資料；共用欄位改存 form | 規劃中 |
| `ecr_item` | ECR 受影響項目 | 規劃中 |
| `release_form` | 發行類單據共用資料（Item Change、BOM Apply、Document Change、ECN） | 規劃中 |
| `form_item` | 發行類單據的受影響項目 | 規劃中 |
| `ecn_task` | ECN 執行項目 | 規劃中 |
| `doc_comment` | 單據留言 | 規劃中 |

## 單據設定與共用單據

### 單據設定與共用單據：單據設定

[![單據設定 ER 圖](images/er-8a.png)](images/er-8a.png)

### 單據設定與共用單據：共用單據與外部呼叫

[![共用單據與外部呼叫 ER 圖](images/er-8b.png)](images/er-8b.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `form_type` | 單據類型 | 規劃中 |
| `form_type_version` | 單據類型的發布版本 | 規劃中 |
| `form_field` | 自訂屬性 | 規劃中 |
| `form_state` | 狀態 | 規劃中 |
| `form_transition` | 狀態切換 | 規劃中 |
| `form_action` | 流程動作 | 規劃中 |
| `form` | 所有單據的共用主檔 | 規劃中 |
| `form_attachment` | 單據附件 | 規劃中 |
| `webhook_endpoint` | 已登記的外部程式 | 規劃中 |
| `webhook_delivery` | 外部呼叫紀錄 | 規劃中 |

## 簽核

### 簽核：流程設定

[![流程設定 ER 圖](images/er-9a.png)](images/er-9a.png)

### 簽核：送簽後的紀錄

[![送簽後的紀錄 ER 圖](images/er-9b.png)](images/er-9b.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `approval_template` | 簽核流程 | 規劃中 |
| `approval_template_step` | 流程關卡 | 規劃中 |
| `approval_step_assignee` | 關卡簽核人設定 | 規劃中 |
| `approval_instance` | 每次送簽 | 規劃中 |
| `approval_step` | 送簽時的關卡快照 | 規劃中 |
| `program_call` | 程式關卡的呼叫紀錄 | 規劃中 |
| `approval_task` | 個人待簽 | 規劃中 |
| `approval_delegation` | 代理設定 | 規劃中 |

## 搜尋

[![搜尋 ER 圖](images/er-10.png)](images/er-10.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `search_index` | 搜尋索引，與資料異動一起更新 | 規劃中 |
| `saved_search` | 儲存的搜尋 | 規劃中 |

## 帳號與共用

[![帳號與共用 ER 圖](images/er-11.png)](images/er-11.png)

| 資料表 | 說明 | 狀態 |
| --- | --- | --- |
| `app_user` | 使用者 | 已建立 |
| `revoked_token` | 已登出的登入憑證 | 已建立 |
| `user_role` | 使用者角色 | 已建立 |
| `role` | 系統角色 | 已建立 |
| `role_permission` | 角色權限 | 已建立 |
| `notification` | 通知 | 規劃中 |
| `audit_log` | 稽核紀錄，只能新增 | 已建立 |
| `number_sequence` | 流水號 | 已建立 |
| `import_batch` | 匯入批次 | 規劃中 |
