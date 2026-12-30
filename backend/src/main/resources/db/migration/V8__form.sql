-- ---- 單據設定 ----

-- 尚未發布的修改存於 draft；發布時才寫入 form_type_version 與各設定資料表
CREATE TABLE form_type (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code              varchar(20) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9]*$'),
    is_builtin        boolean     NOT NULL DEFAULT false,
    active            boolean     NOT NULL DEFAULT true,
    -- 建立單據所需的系統權限；空值代表由團隊角色決定（階段審查）
    create_permission varchar(50),
    draft             jsonb,
    version           int         NOT NULL DEFAULT 1,
    created_at        timestamptz NOT NULL DEFAULT now(),
    created_by        bigint REFERENCES app_user,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    updated_by        bigint REFERENCES app_user
);

CREATE TABLE form_type_version (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_type_id   bigint       NOT NULL REFERENCES form_type,
    version_no     int          NOT NULL,
    name           varchar(100) NOT NULL,
    status         varchar(12)  NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    number_pattern varchar(30)  NOT NULL,
    number_reset   varchar(10)  NOT NULL CHECK (number_reset IN ('YEARLY', 'MONTHLY', 'NEVER')),
    published_at   timestamptz  NOT NULL DEFAULT now(),
    published_by   bigint REFERENCES app_user,
    CONSTRAINT uq_form_type_version_no UNIQUE (form_type_id, version_no)
);
CREATE UNIQUE INDEX uq_form_type_version_active ON form_type_version (form_type_id) WHERE status = 'ACTIVE';

CREATE TABLE form_field (
    type_version_id bigint       NOT NULL REFERENCES form_type_version,
    field_key       varchar(50)  NOT NULL,
    label           varchar(100) NOT NULL,
    -- CORE 為內建單據的專屬內容，存於各自的資料表
    data_type       varchar(20)  NOT NULL CHECK (data_type IN ('TEXT', 'LONG_TEXT', 'NUMBER', 'DATE', 'SELECT', 'PERSON',
        'PART', 'BOM', 'DOCUMENT', 'PRODUCT', 'PROJECT', 'FORM', 'ATTACHMENT', 'CORE')),
    required_at     varchar(10)  NOT NULL CHECK (required_at IN ('CREATE', 'SUBMIT', 'OPTIONAL')),
    options         jsonb        NOT NULL DEFAULT '{}',
    is_searchable   boolean      NOT NULL DEFAULT false,
    is_locked       boolean      NOT NULL DEFAULT false,
    sort_order      int          NOT NULL,
    PRIMARY KEY (type_version_id, field_key),
    CONSTRAINT uq_form_field_label UNIQUE (type_version_id, label)
);

CREATE TABLE form_state (
    type_version_id bigint      NOT NULL REFERENCES form_type_version,
    state_code      varchar(20) NOT NULL,
    label           varchar(50) NOT NULL,
    category        varchar(20) NOT NULL CHECK (category IN
        ('DRAFT', 'IN_REVIEW', 'APPROVED', 'IN_PROGRESS', 'COMPLETED', 'TERMINATED')),
    is_locked       boolean     NOT NULL DEFAULT false,
    sort_order      int         NOT NULL,
    PRIMARY KEY (type_version_id, state_code)
);
CREATE UNIQUE INDEX uq_form_state_single ON form_state (type_version_id, category) WHERE category IN ('DRAFT', 'IN_REVIEW');

CREATE TABLE form_transition (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type_version_id      bigint      NOT NULL,
    from_state           varchar(20) NOT NULL,
    to_state             varchar(20) NOT NULL,
    -- SYSTEM 由內建單據的程式觸發，例如 ECR 納入 ECN
    trigger_event        varchar(20) NOT NULL CHECK (trigger_event IN
        ('SUBMIT', 'APPROVE', 'RETURN', 'REJECT', 'WITHDRAW', 'CANCEL', 'MANUAL', 'SYSTEM')),
    allowed_team_role_id bigint REFERENCES team_role,
    is_locked            boolean     NOT NULL DEFAULT false,
    FOREIGN KEY (type_version_id, from_state) REFERENCES form_state,
    FOREIGN KEY (type_version_id, to_state) REFERENCES form_state,
    CONSTRAINT uq_form_transition UNIQUE (type_version_id, from_state, to_state, trigger_event),
    CONSTRAINT ck_form_transition_role CHECK ((trigger_event = 'MANUAL') = (allowed_team_role_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_form_transition_event ON form_transition (type_version_id, from_state, trigger_event)
    WHERE trigger_event NOT IN ('MANUAL', 'SYSTEM');

-- 外部呼叫（WEBHOOK）的欄位於建立外部程式資料表時加入
CREATE TABLE form_action (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type_version_id bigint      NOT NULL REFERENCES form_type_version,
    event           varchar(20) NOT NULL CHECK (event IN ('SUBMIT', 'APPROVE', 'RETURN', 'REJECT', 'CLOSE')),
    kind            varchar(10) NOT NULL CHECK (kind IN ('BUILTIN')),
    handler_code    varchar(50) NOT NULL,
    config          jsonb       NOT NULL DEFAULT '{}',
    is_locked       boolean     NOT NULL DEFAULT false,
    sort_order      int         NOT NULL
);
CREATE INDEX ix_form_action_version ON form_action (type_version_id);

-- 已發布的設定不可修改，既有單據才能沿用開立時的內容
REVOKE UPDATE, DELETE ON form_field, form_state, form_transition, form_action FROM freeplm_app;

-- ---- 單據 ----

CREATE TABLE form (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_number     varchar(40)  NOT NULL UNIQUE,
    type_version_id bigint       NOT NULL REFERENCES form_type_version,
    title           varchar(200) NOT NULL,
    state_code      varchar(20)  NOT NULL,
    owner_id        bigint       NOT NULL REFERENCES app_user,
    product_id      bigint REFERENCES product,
    project_id      bigint REFERENCES project,
    attributes      jsonb        NOT NULL DEFAULT '{}',
    closed_at       timestamptz,
    cancel_reason   text,
    version         int          NOT NULL DEFAULT 1,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      bigint REFERENCES app_user,
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      bigint REFERENCES app_user,
    FOREIGN KEY (type_version_id, state_code) REFERENCES form_state,
    CONSTRAINT ck_form_team CHECK (num_nonnulls(product_id, project_id) = 1)
);
CREATE INDEX ix_form_type_version ON form (type_version_id);
CREATE INDEX ix_form_owner ON form (owner_id);
CREATE INDEX ix_form_product ON form (product_id);
CREATE INDEX ix_form_project ON form (project_id);

-- field_key 為附件屬性所屬的欄位；空值代表一般附件
CREATE TABLE form_attachment (
    form_id        bigint NOT NULL REFERENCES form,
    stored_file_id bigint NOT NULL REFERENCES stored_file,
    field_key      varchar(50),
    PRIMARY KEY (form_id, stored_file_id)
);

CREATE TABLE doc_comment (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_id    bigint      NOT NULL REFERENCES form,
    author_id  bigint      NOT NULL REFERENCES app_user,
    body       text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_doc_comment_form ON doc_comment (form_id, id);
-- 留言不可修改或刪除
REVOKE UPDATE, DELETE ON doc_comment FROM freeplm_app;

-- 階段轉換所依據的階段審查單；初始階段沒有審查單
ALTER TABLE phase_history ADD COLUMN form_id bigint REFERENCES form;

INSERT INTO role_permission (role_id, permission_code)
SELECT id, 'form.create' FROM role WHERE is_builtin AND code <> 'VIEWER';

-- ---- 內建單據 ----

-- 專屬資料（受影響項目、影響評估、階段等）完成前不開放建立，由之後的 migration 啟用
INSERT INTO form_type (code, is_builtin, active, create_permission) VALUES
    ('IC', true, false, 'change.part.create'),
    ('BA', true, false, 'change.part.create'),
    ('DC', true, false, 'change.document.create'),
    ('ECR', true, false, 'ecr.create'),
    ('ECN', true, false, 'change.document.create'),
    ('PR', true, false, NULL);

INSERT INTO form_type_version (form_type_id, version_no, name, status, number_pattern, number_reset)
SELECT t.id, 1, v.name, 'ACTIVE', v.pattern, v.reset
FROM (VALUES
    ('IC', '零件變更單（Item Change）', 'IC-{YYYY}{MM}-{SEQ:4}', 'MONTHLY'),
    ('BA', 'BOM 申請單（BOM Apply）', 'BA-{YYYY}{MM}-{SEQ:4}', 'MONTHLY'),
    ('DC', '文件變更單（Document Change）', 'DC-{YYYY}{MM}-{SEQ:4}', 'MONTHLY'),
    ('ECR', '工程變更申請（ECR）', 'ECR-{YYYY}-{SEQ:4}', 'YEARLY'),
    ('ECN', '工程變更通知（ECN）', 'ECN-{YYYY}-{SEQ:4}', 'YEARLY'),
    ('PR', '階段審查單（Phase Review）', 'PR-{YYYY}-{SEQ:4}', 'YEARLY')
) AS v(code, name, pattern, reset) JOIN form_type t ON t.code = v.code;

INSERT INTO form_field (type_version_id, field_key, label, data_type, required_at, options, is_locked, sort_order)
SELECT v.id, f.key, f.label, f.type, f.required, f.options::jsonb, true, f.sort_order
FROM (VALUES
    ('IC', 'items', '變更零件', 'CORE', 'SUBMIT', '{}', 1),
    ('IC', 'description', '變更原因', 'LONG_TEXT', 'SUBMIT', '{}', 2),
    ('IC', 'planned_effective_date', '計畫生效日', 'DATE', 'SUBMIT', '{}', 3),
    ('BA', 'items', '申請 BOM', 'CORE', 'SUBMIT', '{}', 1),
    ('BA', 'description', '申請原因', 'LONG_TEXT', 'SUBMIT', '{}', 2),
    ('BA', 'planned_effective_date', '計畫生效日', 'DATE', 'SUBMIT', '{}', 3),
    ('DC', 'items', '變更文件', 'CORE', 'SUBMIT', '{}', 1),
    ('DC', 'description', '變更原因', 'LONG_TEXT', 'SUBMIT', '{}', 2),
    ('DC', 'planned_effective_date', '計畫生效日', 'DATE', 'SUBMIT', '{}', 3),
    ('ECR', 'items', '受影響項目', 'CORE', 'SUBMIT', '{}', 1),
    ('ECR', 'reason_type', '變更原因類別', 'SELECT', 'SUBMIT',
        '{"choices": ["設計問題", "品質改善", "降低成本", "客戶要求", "料件停產", "法規要求", "其他"]}', 2),
    ('ECR', 'problem', '問題描述', 'LONG_TEXT', 'SUBMIT', '{}', 3),
    ('ECR', 'proposal', '建議方案', 'LONG_TEXT', 'SUBMIT', '{}', 4),
    ('ECR', 'urgency', '緊急程度', 'SELECT', 'SUBMIT', '{"choices": ["一般", "緊急"]}', 5),
    ('ECR', 'impact_cost', '成本影響', 'LONG_TEXT', 'SUBMIT', '{}', 6),
    ('ECR', 'impact_stock', '庫存影響', 'LONG_TEXT', 'SUBMIT', '{}', 7),
    ('ECR', 'impact_schedule', '交期影響', 'LONG_TEXT', 'SUBMIT', '{}', 8),
    ('ECR', 'impact_quality', '品質影響', 'LONG_TEXT', 'SUBMIT', '{}', 9),
    ('ECN', 'source_ecrs', '來源 ECR', 'CORE', 'SUBMIT', '{}', 1),
    ('ECN', 'description', '變更說明', 'LONG_TEXT', 'CREATE', '{}', 2),
    ('ECN', 'planned_effective_date', '計畫生效日', 'DATE', 'CREATE', '{}', 3),
    ('ECN', 'items', '受影響項目', 'CORE', 'SUBMIT', '{}', 4),
    ('PR', 'target_phase', '目標階段', 'CORE', 'CREATE', '{}', 1),
    ('PR', 'checks', '檢查項目結果', 'CORE', 'SUBMIT', '{}', 2),
    ('PR', 'note', '未完成事項說明', 'LONG_TEXT', 'OPTIONAL', '{}', 3)
) AS f(code, key, label, type, required, options, sort_order)
JOIN form_type t ON t.code = f.code JOIN form_type_version v ON v.form_type_id = t.id;

INSERT INTO form_state (type_version_id, state_code, label, category, is_locked, sort_order)
SELECT v.id, s.state, s.label, s.category, true, s.sort_order
FROM (VALUES
    ('*', 'DRAFT', '草稿', 'DRAFT', 1),
    ('*', 'IN_REVIEW', '簽核中', 'IN_REVIEW', 2),
    ('IC', 'RELEASED', '已發行', 'COMPLETED', 3),
    ('BA', 'RELEASED', '已發行', 'COMPLETED', 3),
    ('DC', 'RELEASED', '已發行', 'COMPLETED', 3),
    ('ECR', 'APPROVED', '已核准', 'APPROVED', 3),
    ('ECR', 'IN_PROGRESS', '執行中', 'IN_PROGRESS', 4),
    ('ECR', 'CLOSED', '已結案', 'COMPLETED', 5),
    ('ECN', 'RELEASED', '已發行', 'IN_PROGRESS', 3),
    ('ECN', 'CLOSED', '已結案', 'COMPLETED', 4),
    ('PR', 'PASSED', '已通過', 'COMPLETED', 3),
    ('*', 'REJECTED', '已否決', 'TERMINATED', 8),
    ('*', 'CANCELLED', '已取消', 'TERMINATED', 9)
) AS s(code, state, label, category, sort_order)
JOIN form_type t ON s.code IN ('*', t.code) JOIN form_type_version v ON v.form_type_id = t.id;

INSERT INTO form_transition (type_version_id, from_state, to_state, trigger_event, is_locked)
SELECT v.id, x.from_state, x.to_state, x.event, true
FROM (VALUES
    ('*', 'DRAFT', 'IN_REVIEW', 'SUBMIT'),
    ('*', 'IN_REVIEW', 'DRAFT', 'RETURN'),
    ('*', 'IN_REVIEW', 'DRAFT', 'WITHDRAW'),
    ('*', 'IN_REVIEW', 'REJECTED', 'REJECT'),
    ('*', 'DRAFT', 'CANCELLED', 'CANCEL'),
    ('IC', 'IN_REVIEW', 'RELEASED', 'APPROVE'),
    ('BA', 'IN_REVIEW', 'RELEASED', 'APPROVE'),
    ('DC', 'IN_REVIEW', 'RELEASED', 'APPROVE'),
    ('PR', 'IN_REVIEW', 'PASSED', 'APPROVE'),
    ('ECN', 'IN_REVIEW', 'RELEASED', 'APPROVE'),
    ('ECN', 'RELEASED', 'CLOSED', 'SYSTEM'),
    ('ECR', 'IN_REVIEW', 'APPROVED', 'APPROVE'),
    ('ECR', 'APPROVED', 'CANCELLED', 'CANCEL'),
    ('ECR', 'APPROVED', 'IN_PROGRESS', 'SYSTEM'),
    ('ECR', 'IN_PROGRESS', 'APPROVED', 'SYSTEM'),
    ('ECR', 'IN_PROGRESS', 'CLOSED', 'SYSTEM')
) AS x(code, from_state, to_state, event)
JOIN form_type t ON x.code IN ('*', t.code) JOIN form_type_version v ON v.form_type_id = t.id;

INSERT INTO form_action (type_version_id, event, kind, handler_code, is_locked, sort_order)
SELECT v.id, 'APPROVE', 'BUILTIN', CASE t.code WHEN 'PR' THEN 'ADVANCE_PHASE' ELSE 'RELEASE' END, true, 1
FROM form_type t JOIN form_type_version v ON v.form_type_id = t.id WHERE t.code <> 'ECR';

-- ---- 搜尋：單據以編號、標題、單據名稱與附件檔名搜尋 ----

CREATE OR REPLACE VIEW search_source AS
SELECT 'PRODUCT' AS object_type, id AS object_id, NULL::bigint AS revision_id, 1 AS rev_seq, NULL AS version_label,
       code, name AS title, description AS content, NULL AS state_code, NULL::date AS effective_from,
       NULL::date AS superseded_from, NULL::date AS obsolete_from, true AS is_latest, updated_at
FROM product
UNION ALL
SELECT 'PROJECT', id, NULL, 1, NULL, code, name, '', NULL, NULL, NULL, NULL, true, updated_at
FROM project
UNION ALL
SELECT 'PART', p.id, r.id, r.rev_seq, CASE WHEN r.status = 'RELEASED' THEN r.rev ELSE r.rev || '.' || r.iteration_no END,
       p.part_number, r.name, r.specification, r.status, r.effective_from,
       (SELECT min(n.effective_from) FROM part_revision n WHERE n.part_id = p.id AND n.rev_seq > r.rev_seq),
       p.obsolete_from, NOT EXISTS (SELECT 1 FROM part_revision n WHERE n.part_id = p.id AND n.rev_seq > r.rev_seq),
       r.updated_at
FROM part p JOIN part_revision r ON r.part_id = p.id
UNION ALL
-- BOM 以上層零件的料號、名稱與規格搜尋
SELECT 'BOM', b.id, r.id, r.rev_seq, CASE WHEN r.status = 'RELEASED' THEN r.rev ELSE r.rev || '.' || r.iteration_no END,
       p.part_number, v.name, concat_ws(' ', NULLIF(r.description, ''), NULLIF(v.specification, '')), r.status, r.effective_from,
       (SELECT min(n.effective_from) FROM bom_revision n WHERE n.bom_id = b.id AND n.rev_seq > r.rev_seq),
       b.obsolete_from, NOT EXISTS (SELECT 1 FROM bom_revision n WHERE n.bom_id = b.id AND n.rev_seq > r.rev_seq),
       r.updated_at
FROM bom b JOIN bom_revision r ON r.bom_id = b.id JOIN part p ON p.id = b.part_id
JOIN LATERAL (SELECT name, specification FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) v ON true
UNION ALL
SELECT 'DOCUMENT', d.id, r.id, r.rev_seq, CASE WHEN r.status = 'RELEASED' THEN r.rev ELSE r.rev || '.' || r.iteration_no END,
       d.document_number, r.name,
       COALESCE((SELECT string_agg(s.original_name, '、' ORDER BY f.sort_order)
                 FROM document_file f JOIN stored_file s ON s.id = f.stored_file_id WHERE f.document_revision_id = r.id), ''),
       r.status, r.effective_from,
       (SELECT min(n.effective_from) FROM document_revision n WHERE n.document_id = d.id AND n.rev_seq > r.rev_seq),
       d.obsolete_from, NOT EXISTS (SELECT 1 FROM document_revision n WHERE n.document_id = d.id AND n.rev_seq > r.rev_seq),
       r.updated_at
FROM document d JOIN document_revision r ON r.document_id = d.id
UNION ALL
SELECT 'FORM', f.id, NULL, 1, NULL, f.form_number, f.title,
       concat_ws('、', v.name, (SELECT string_agg(s.original_name, '、' ORDER BY s.id)
                 FROM form_attachment a JOIN stored_file s ON s.id = a.stored_file_id WHERE a.form_id = f.id)),
       NULL, NULL, NULL, NULL, true, f.updated_at
FROM form f JOIN form_type_version v ON v.id = f.type_version_id;
