-- 進入階段的檢查項目。與階段設定一起發布，發布後不再修改
CREATE TABLE phase_gate_item (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    phase_id     bigint       NOT NULL REFERENCES lifecycle_phase,
    kind         varchar(10)  NOT NULL CHECK (kind IN ('AUTO', 'MANUAL')),
    check_code   varchar(50),
    description  varchar(200) NOT NULL,
    team_role_id bigint REFERENCES team_role,
    is_required  boolean      NOT NULL DEFAULT true,
    sort_order   int          NOT NULL,
    CONSTRAINT uq_phase_gate_item_order UNIQUE (phase_id, sort_order),
    CONSTRAINT ck_phase_gate_item_kind CHECK ((kind = 'AUTO') = (check_code IS NOT NULL)
        AND (kind = 'MANUAL') = (team_role_id IS NOT NULL))
);
CREATE INDEX ix_phase_gate_item_role ON phase_gate_item (team_role_id);

CREATE TABLE phase_review (
    form_id       bigint PRIMARY KEY REFERENCES form,
    product_id    bigint REFERENCES product,
    project_id    bigint REFERENCES project,
    from_phase_id bigint  NOT NULL REFERENCES lifecycle_phase,
    to_phase_id   bigint  NOT NULL REFERENCES lifecycle_phase,
    note          text    NOT NULL DEFAULT '',
    active        boolean NOT NULL DEFAULT true,
    gate_results  jsonb,
    CONSTRAINT ck_phase_review_subject CHECK (num_nonnulls(product_id, project_id) = 1),
    CONSTRAINT ck_phase_review_phase CHECK (from_phase_id <> to_phase_id)
);
-- 同一產品或專案最多一張草稿或簽核中的審查單
CREATE UNIQUE INDEX uq_phase_review_active_product ON phase_review (product_id) WHERE active;
CREATE UNIQUE INDEX uq_phase_review_active_project ON phase_review (project_id) WHERE active;
CREATE INDEX ix_phase_review_product ON phase_review (product_id);
CREATE INDEX ix_phase_review_project ON phase_review (project_id);

-- 人工檢查項目的確認；取消確認時刪除，過程記錄於稽核
CREATE TABLE phase_review_check (
    form_id      bigint      NOT NULL REFERENCES phase_review,
    gate_item_id bigint      NOT NULL REFERENCES phase_gate_item,
    confirmed_by bigint      NOT NULL REFERENCES app_user,
    confirmed_at timestamptz NOT NULL DEFAULT now(),
    note         text        NOT NULL DEFAULT '',
    PRIMARY KEY (form_id, gate_item_id)
);

INSERT INTO phase_gate_item (phase_id, kind, check_code, description, team_role_id, is_required, sort_order)
SELECT p.id, CASE WHEN g.role IS NULL THEN 'AUTO' ELSE 'MANUAL' END, g.check_code, g.description, r.id, g.required, g.sort_order
FROM (VALUES
    ('PRODUCT', 'DEVELOPMENT', NULL, '產品需求與規格已確認', 'RD_LEAD', true, 1),
    ('PRODUCT', 'PILOT', 'FINISHED_BOM_RELEASED', '成品 BOM 已發行', NULL, false, 1),
    ('PRODUCT', 'PILOT', NULL, '設計驗證測試已完成', 'QA_REP', true, 2),
    ('PRODUCT', 'PRODUCTION', 'FINISHED_BOM_RELEASED', '成品 BOM 已發行', NULL, true, 1),
    ('PRODUCT', 'PRODUCTION', 'DEDICATED_PARTS_RELEASED', '專用零件已發行', NULL, false, 2),
    ('PRODUCT', 'PRODUCTION', 'DOCUMENTS_RELEASED', '相關圖面與文件已發行', NULL, false, 3),
    ('PRODUCT', 'PRODUCTION', NULL, '試產檢驗已通過', 'QA_REP', true, 4),
    ('PRODUCT', 'PRODUCTION', NULL, '作業指導書與治具已就緒', 'MANUFACTURING_REP', false, 5),
    ('PRODUCT', 'DISCONTINUED', NULL, '客戶停產通知與最後備料已安排', 'PRODUCT_MANAGER', false, 1),
    ('PROJECT', 'PLANNING', NULL, '專案提案已核可', 'RD_LEAD', true, 1),
    ('PROJECT', 'EVT', NULL, '時程與資源已確認', 'PROJECT_MANAGER', true, 1),
    ('PROJECT', 'DVT', NULL, '工程驗證（EVT）已完成', 'QA_REP', true, 1),
    ('PROJECT', 'PVT', NULL, '設計驗證（DVT）已完成', 'QA_REP', true, 1),
    ('PROJECT', 'CLOSED', 'PRODUCT_TEAMS_READY', '對應產品已有產品經理與研發成員', NULL, true, 1),
    ('PROJECT', 'CLOSED', 'NO_OPEN_FORMS', '專案沒有其他進行中的單據', NULL, true, 2),
    ('PROJECT', 'CLOSED', NULL, '生產驗證（PVT）已完成', 'QA_REP', true, 3)
) AS g(subject, phase, check_code, description, role, required, sort_order)
JOIN lifecycle_template t ON t.subject = g.subject
JOIN lifecycle_phase p ON p.template_id = t.id AND p.code = g.phase
LEFT JOIN team_role r ON r.code = g.role;

-- 退回前一階段的原因與未完成事項填在同一欄
UPDATE form_field f SET label = '未完成事項或退回原因'
FROM form_type_version v JOIN form_type t ON t.id = v.form_type_id AND t.code = 'PR'
WHERE f.type_version_id = v.id AND f.field_key = 'note';

UPDATE form_type SET active = true WHERE code = 'PR';
