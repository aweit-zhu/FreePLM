# ecr-management Specification

## Purpose

提供正式管道讓各部門提出工程變更需求並評估其影響，經核准後才能進入工程變更執行，避免未經評估的變更直接影響產品結構與生產。

## Requirements

### Requirement: 建立 ECR
檢視者以外的使用者 SHALL 能填寫標題與負責的產品或專案後建立 ECR 草稿，系統 MUST 依單據編號規則產生編號，預設格式為 ECR-年份-流水號。

#### Scenario: 建立草稿
- **WHEN** 品保人員填寫標題、選擇產品並儲存草稿
- **THEN** 系統產生 ECR 編號，狀態為「草稿」

### Requirement: ECR 送簽檢查
送簽時系統 SHALL 檢查 ECR 已填寫變更原因類別、問題描述、建議方案、緊急程度、影響評估，並至少有一個受影響的零件、BOM 或文件。

#### Scenario: 送簽時資料不完整
- **WHEN** 申請人未指定受影響項目即送簽
- **THEN** 系統拒絕送簽並列出缺少的項目

### Requirement: 影響評估
ECR SHALL 記錄對成本、庫存、交期與品質的影響說明，並 MUST 能從受影響零件自動列出使用它的上層零件與受影響產品供評估參考。

#### Scenario: 帶出影響範圍
- **WHEN** 使用者在 ECR 加入一個被三個模組使用的零件
- **THEN** 系統列出這三個模組、其上層成品與所屬產品

### Requirement: ECR 狀態
ECR SHALL 依下列狀態流轉：草稿、簽核中、已核准、執行中、已結案，以及終止狀態已否決與已取消。

#### Scenario: 核准
- **WHEN** ECR 通過最後一個關卡
- **THEN** 狀態變為「已核准」，可用於建立 ECN

#### Scenario: 納入 ECN
- **WHEN** 已核准的 ECR 被納入一張 ECN
- **THEN** 狀態變為「執行中」

#### Scenario: ECN 結案
- **WHEN** 該 ECN 結案
- **THEN** ECR 狀態變為「已結案」

#### Scenario: ECN 未完成
- **WHEN** 該 ECN 被取消或否決，或 ECR 從草稿 ECN 移除
- **THEN** ECR 回到「已核准」，可納入其他 ECN

### Requirement: 編輯限制
ECR SHALL 只能在草稿狀態由申請人編輯。

#### Scenario: 編輯簽核中的 ECR
- **WHEN** 申請人嘗試修改簽核中的 ECR
- **THEN** 系統拒絕，並提示可先撤回

### Requirement: 取消 ECR
申請人 SHALL 能取消草稿或已核准但尚未納入 ECN 的 ECR，並 MUST 填寫原因。

#### Scenario: 取消執行中的 ECR
- **WHEN** 申請人嘗試取消已納入 ECN 的 ECR
- **THEN** 系統拒絕並顯示對應的 ECN 編號

### Requirement: ECR 附件
申請人 SHALL 能在草稿 ECR 附加佐證檔案，類型與大小限制與文件檔案相同。

#### Scenario: 附加照片
- **WHEN** 申請人上傳不良品照片
- **THEN** 簽核人可在 ECR 頁面預覽該照片

### Requirement: 搜尋 ECR
系統 SHALL 支援依編號、標題、狀態、申請人、緊急程度、專案、受影響產品與受影響項目搜尋 ECR。

#### Scenario: 依零件查詢
- **WHEN** 使用者以料號搜尋 ECR
- **THEN** 系統列出所有以該零件為受影響項目的 ECR
