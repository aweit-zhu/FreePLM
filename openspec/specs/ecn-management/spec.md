# ecn-management Specification

## Purpose

將已核准的工程變更申請轉為可執行的變更，在一張單據中同時處理零件、BOM 與文件，並追蹤後續執行事項直到結案；項目、檢查與發行規則沿用 change-release。

## Requirements

### Requirement: 建立 ECN
具備建立權限的使用者 SHALL 能建立 ECN，必填標題、負責的產品或專案、變更說明與計畫生效日，並可同時包含零件、BOM 與文件。

#### Scenario: 由 ECR 建立
- **WHEN** 使用者從已核准的 ECR 選擇建立 ECN
- **THEN** 系統建立草稿 ECN，並帶入 ECR 的受影響項目供使用者確認處理方式

### Requirement: ECN 的來源
ECN SHALL 至少納入一張已核准的 ECR 才能送簽。一張 ECN 可納入多張 ECR，但一張 ECR 同一時間 MUST 只屬於一張 ECN。

#### Scenario: 沒有來源 ECR
- **WHEN** 使用者將未納入 ECR 的 ECN 送簽
- **THEN** 系統拒絕送簽

#### Scenario: ECR 已被納入
- **WHEN** 使用者納入已屬於另一張 ECN 的 ECR
- **THEN** 系統拒絕並顯示該 ECN 編號

### Requirement: 受影響產品
ECN MUST 依受影響項目的使用處自動列出受影響產品。

#### Scenario: 變更共用零件
- **WHEN** ECN 改版一個被甲、乙兩個產品使用的共用零件
- **THEN** ECN 頁面列出甲、乙兩個產品供簽核人審查

### Requirement: ECN 狀態
ECN SHALL 依草稿、簽核中、已發行、已結案流轉，終止狀態為已否決與已取消。

#### Scenario: 否決或取消
- **WHEN** ECN 被否決或取消
- **THEN** 納入的 ECR 回到「已核准」，可納入其他 ECN

### Requirement: 執行項目
ECN 建立者 SHALL 能在草稿與已發行狀態新增執行項目，包含說明、負責人與期限。ECN 發行後，負責人 MUST 能將其標示為完成並填寫結果。

#### Scenario: 完成執行項目
- **WHEN** 負責人將已發行 ECN 的執行項目標示為完成
- **THEN** 系統記錄完成時間與結果

### Requirement: ECN 結案
ECN 建立者或文管 SHALL 能將已發行的 ECN 結案，前提是所有執行項目皆已完成。

#### Scenario: 尚有未完成項目
- **WHEN** 使用者將仍有未完成執行項目的 ECN 結案
- **THEN** 系統拒絕並列出未完成的項目

### Requirement: 搜尋 ECN
系統 SHALL 支援依編號、標題、狀態、建立者、生效日區間、專案、受影響產品與受影響項目搜尋 ECN。

#### Scenario: 依生效日查詢
- **WHEN** 使用者指定本月的生效日區間
- **THEN** 系統列出本月生效的 ECN
