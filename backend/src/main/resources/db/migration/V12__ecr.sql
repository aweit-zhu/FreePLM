-- ---- ECR 專屬資料 ----

-- 選單的選項可以在單據設定調整，因此類別與緊急程度保存選項文字
CREATE TABLE ecr (
    form_id         bigint PRIMARY KEY REFERENCES form,
    reason_type     text NOT NULL DEFAULT '',
    problem         text NOT NULL DEFAULT '',
    proposal        text NOT NULL DEFAULT '',
    urgency         text NOT NULL DEFAULT '',
    impact_cost     text NOT NULL DEFAULT '',
    impact_stock    text NOT NULL DEFAULT '',
    impact_schedule text NOT NULL DEFAULT '',
    impact_quality  text NOT NULL DEFAULT '',
    ecn_id          bigint REFERENCES release_form
);
CREATE INDEX ix_ecr_ecn ON ecr (ecn_id);

-- 受影響項目。只供評估，不占用項目，因此同一項目可以出現在多張 ECR
CREATE TABLE ecr_item (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ecr_id      bigint NOT NULL REFERENCES ecr,
    part_id     bigint REFERENCES part,
    bom_id      bigint REFERENCES bom,
    document_id bigint REFERENCES document,
    note        text   NOT NULL DEFAULT '',
    CONSTRAINT ck_ecr_item_one CHECK (num_nonnulls(part_id, bom_id, document_id) = 1),
    CONSTRAINT uq_ecr_item_part UNIQUE (ecr_id, part_id),
    CONSTRAINT uq_ecr_item_bom UNIQUE (ecr_id, bom_id),
    CONSTRAINT uq_ecr_item_document UNIQUE (ecr_id, document_id)
);
CREATE INDEX ix_ecr_item_part ON ecr_item (part_id);
CREATE INDEX ix_ecr_item_bom ON ecr_item (bom_id);
CREATE INDEX ix_ecr_item_document ON ecr_item (document_id);

-- 所有單據的受影響項目，用於查詢
CREATE VIEW form_subject AS
SELECT form_id, part_id, bom_id, document_id FROM form_item
UNION ALL
SELECT ecr_id, part_id, bom_id, document_id FROM ecr_item;

UPDATE form_type SET active = true WHERE code = 'ECR';
