-- ---- 發行與停用的依據 ----

ALTER TABLE part ADD COLUMN obsolete_form_id bigint REFERENCES form;
ALTER TABLE bom ADD COLUMN obsolete_form_id bigint REFERENCES form;
ALTER TABLE document ADD COLUMN obsolete_form_id bigint REFERENCES form;
ALTER TABLE part_revision ADD COLUMN released_form_id bigint REFERENCES form;
ALTER TABLE bom_revision ADD COLUMN released_form_id bigint REFERENCES form;
ALTER TABLE document_revision ADD COLUMN released_form_id bigint REFERENCES form;

-- ---- 發行類單據（Item Change、BOM Apply、Document Change、ECN） ----

CREATE TABLE release_form (
    form_id                bigint PRIMARY KEY REFERENCES form,
    description            text NOT NULL DEFAULT '',
    planned_effective_date date,
    effective_date         date,
    released_at            timestamptz,
    CONSTRAINT ck_release_form_released CHECK ((effective_date IS NULL) = (released_at IS NULL))
);

-- 改版的草稿刪除後版次欄位為空，差異保留在 diff_snapshot
CREATE TABLE form_item (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_id              bigint      NOT NULL REFERENCES release_form,
    part_id              bigint REFERENCES part,
    bom_id               bigint REFERENCES bom,
    document_id          bigint REFERENCES document,
    action               varchar(10) NOT NULL CHECK (action IN ('RELEASE', 'REVISE', 'OBSOLETE')),
    part_revision_id     bigint REFERENCES part_revision ON DELETE SET NULL,
    bom_revision_id      bigint REFERENCES bom_revision ON DELETE SET NULL,
    document_revision_id bigint REFERENCES document_revision ON DELETE SET NULL,
    stock_disposition    varchar(12) CHECK (stock_disposition IN ('USE_UP', 'REWORK', 'SCRAP', 'NO_IMPACT')),
    active               boolean     NOT NULL DEFAULT true,
    diff_snapshot        jsonb,
    CONSTRAINT ck_form_item_one CHECK (num_nonnulls(part_id, bom_id, document_id) = 1),
    CONSTRAINT ck_form_item_revision CHECK (num_nonnulls(part_revision_id, bom_revision_id, document_revision_id) = 0
        OR action <> 'OBSOLETE' AND num_nonnulls(part_revision_id, bom_revision_id, document_revision_id) = 1),
    CONSTRAINT ck_form_item_stock CHECK (stock_disposition IS NULL OR part_id IS NOT NULL),
    CONSTRAINT uq_form_item_part UNIQUE (form_id, part_id),
    CONSTRAINT uq_form_item_bom UNIQUE (form_id, bom_id),
    CONSTRAINT uq_form_item_document UNIQUE (form_id, document_id)
);
-- 同一項目同時只能被一張草稿或簽核中的單據占用
CREATE UNIQUE INDEX uq_form_item_active_part ON form_item (part_id) WHERE active;
CREATE UNIQUE INDEX uq_form_item_active_bom ON form_item (bom_id) WHERE active;
CREATE UNIQUE INDEX uq_form_item_active_document ON form_item (document_id) WHERE active;
CREATE INDEX ix_form_item_part ON form_item (part_id);
CREATE INDEX ix_form_item_bom ON form_item (bom_id);
CREATE INDEX ix_form_item_document ON form_item (document_id);
CREATE INDEX ix_form_item_part_revision ON form_item (part_revision_id);
CREATE INDEX ix_form_item_bom_revision ON form_item (bom_revision_id);
CREATE INDEX ix_form_item_document_revision ON form_item (document_revision_id);

-- BOM 採用確認。每個改版零件與使用它的 BOM 一筆；round_no 對應簽核輪次。改派時保留原本的資料，並新增一筆代替
CREATE TABLE adoption_confirm (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_id            bigint      NOT NULL REFERENCES release_form,
    round_no           int         NOT NULL,
    part_id            bigint      NOT NULL REFERENCES part,
    bom_id             bigint      NOT NULL REFERENCES bom,
    assignee_id        bigint      NOT NULL REFERENCES app_user,
    result             varchar(12) NOT NULL DEFAULT 'PENDING'
        CHECK (result IN ('PENDING', 'AGREED', 'DISAGREED', 'CANCELLED', 'REASSIGNED')),
    acted_by           bigint REFERENCES app_user,
    acted_at           timestamptz,
    comment            text        NOT NULL DEFAULT '',
    reassigned_from_id bigint REFERENCES adoption_confirm,
    created_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_adoption_confirm_comment CHECK (result <> 'DISAGREED' OR comment <> '')
);
CREATE UNIQUE INDEX uq_adoption_confirm_bom ON adoption_confirm (form_id, round_no, part_id, bom_id)
    WHERE result NOT IN ('REASSIGNED', 'CANCELLED');
CREATE INDEX ix_adoption_confirm_assignee ON adoption_confirm (assignee_id) WHERE result = 'PENDING';
CREATE INDEX ix_adoption_confirm_bom ON adoption_confirm (bom_id);

UPDATE form_type SET active = true WHERE code IN ('IC', 'BA', 'DC');
