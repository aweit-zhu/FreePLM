-- Excel 匯入批次：預檢的檔案與結果，確認匯入時重新檢查
CREATE TABLE import_batch (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type               varchar(10) NOT NULL CHECK (type IN ('PART', 'BOM')),
    target_revision_id bigint REFERENCES bom_revision ON DELETE CASCADE,
    stored_file_id     bigint      NOT NULL REFERENCES stored_file,
    status             varchar(12) NOT NULL CHECK (status IN ('VALID', 'INVALID', 'IMPORTED')),
    errors             jsonb       NOT NULL DEFAULT '[]',
    created_at         timestamptz NOT NULL DEFAULT now(),
    created_by         bigint      NOT NULL REFERENCES app_user,
    imported_at        timestamptz,
    CONSTRAINT ck_import_batch_target CHECK ((type = 'BOM') = (target_revision_id IS NOT NULL)),
    CONSTRAINT ck_import_batch_imported CHECK ((status = 'IMPORTED') = (imported_at IS NOT NULL))
);
CREATE INDEX ix_import_batch_target ON import_batch (target_revision_id) WHERE target_revision_id IS NOT NULL;

-- 整批比對相似零件時使用
CREATE INDEX ix_part_revision_name_text ON part_revision USING gin (name_normalized gin_trgm_ops);
CREATE INDEX ix_part_revision_specification_text ON part_revision USING gin (specification_normalized gin_trgm_ops);
