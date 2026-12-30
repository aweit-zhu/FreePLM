-- ---- 檔案儲存 ----

CREATE TABLE storage_location (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name         varchar(100) NOT NULL,
    path         varchar(500) NOT NULL,
    is_current   boolean      NOT NULL DEFAULT false,
    status       varchar(12)  NOT NULL DEFAULT 'WRITABLE' CHECK (status IN ('WRITABLE', 'READ_ONLY', 'DISABLED')),
    warn_percent int          NOT NULL DEFAULT 80 CHECK (warn_percent BETWEEN 1 AND 100),
    warned_at    timestamptz,
    version      int          NOT NULL DEFAULT 1,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   bigint REFERENCES app_user,
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    updated_by   bigint REFERENCES app_user,
    CONSTRAINT uq_storage_location_name UNIQUE (name),
    CONSTRAINT uq_storage_location_path UNIQUE (path),
    CONSTRAINT ck_storage_location_current CHECK (NOT is_current OR status = 'WRITABLE')
);
CREATE UNIQUE INDEX uq_storage_location_current ON storage_location (is_current) WHERE is_current;

CREATE TABLE stored_file (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    location_id   bigint       NOT NULL REFERENCES storage_location,
    storage_key   uuid         NOT NULL UNIQUE,
    original_name varchar(255) NOT NULL,
    content_type  varchar(100) NOT NULL,
    size_bytes    bigint       NOT NULL CHECK (size_bytes > 0),
    sha256        char(64)     NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    created_by    bigint REFERENCES app_user
);
CREATE INDEX ix_stored_file_location ON stored_file (location_id);
-- 檔案只新增、不覆寫
REVOKE UPDATE ON stored_file FROM freeplm_app;

-- ---- 站內通知 ----

CREATE TABLE notification (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    recipient_id bigint      NOT NULL REFERENCES app_user,
    type         varchar(30) NOT NULL,
    subject_type varchar(40),
    subject_id   bigint,
    message      text        NOT NULL,
    dedup_key    varchar(100) UNIQUE,
    read_at      timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_notification_recipient ON notification (recipient_id, id DESC);

-- ---- 文件 ----

CREATE TABLE document (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_number varchar(40) NOT NULL UNIQUE,
    type            varchar(20) NOT NULL CHECK (type IN ('DRAWING', 'SPECIFICATION', 'TEST_REPORT', 'OTHER')),
    obsolete_from   date,
    created_at      timestamptz NOT NULL DEFAULT now(),
    created_by      bigint REFERENCES app_user
);

CREATE TABLE document_revision (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id    bigint       NOT NULL REFERENCES document,
    rev            varchar(3)   NOT NULL CHECK (rev ~ '^[A-Z]+$'),
    rev_seq        int          NOT NULL CHECK (rev_seq > 0),
    iteration_no   int          NOT NULL DEFAULT 1 CHECK (iteration_no > 0),
    name           varchar(200) NOT NULL,
    attributes     jsonb        NOT NULL DEFAULT '{}',
    status         varchar(12)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'IN_REVIEW', 'RELEASED')),
    effective_from date,
    change_note    text         NOT NULL DEFAULT '',
    created_at     timestamptz  NOT NULL DEFAULT now(),
    created_by     bigint REFERENCES app_user,
    updated_at     timestamptz  NOT NULL DEFAULT now(),
    updated_by     bigint REFERENCES app_user,
    CONSTRAINT uq_document_revision_rev UNIQUE (document_id, rev),
    CONSTRAINT uq_document_revision_seq UNIQUE (document_id, rev_seq),
    CONSTRAINT uq_document_revision_effective UNIQUE (document_id, effective_from),
    CONSTRAINT ck_document_revision_effective CHECK ((status = 'RELEASED') = (effective_from IS NOT NULL))
);
CREATE UNIQUE INDEX uq_document_revision_working ON document_revision (document_id) WHERE status <> 'RELEASED';
CREATE TRIGGER tr_document_revision_released BEFORE UPDATE OR DELETE ON document_revision
    FOR EACH ROW WHEN (OLD.status = 'RELEASED') EXECUTE FUNCTION reject_released_revision_change();

CREATE TABLE document_file (
    document_revision_id bigint NOT NULL REFERENCES document_revision ON DELETE CASCADE,
    stored_file_id       bigint NOT NULL REFERENCES stored_file,
    sort_order           int    NOT NULL,
    PRIMARY KEY (document_revision_id, stored_file_id)
);
CREATE INDEX ix_document_file_stored ON document_file (stored_file_id);

-- 已發行版次的檔案不可新增、替換或刪除
CREATE FUNCTION reject_released_document_file() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM document_revision WHERE status = 'RELEASED' AND id IN (
            CASE WHEN TG_OP <> 'INSERT' THEN OLD.document_revision_id END,
            CASE WHEN TG_OP <> 'DELETE' THEN NEW.document_revision_id END)) THEN
        RAISE EXCEPTION '已發行版次的檔案不能修改';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER tr_document_file_released BEFORE INSERT OR UPDATE OR DELETE ON document_file
    FOR EACH ROW EXECUTE FUNCTION reject_released_document_file();

CREATE TABLE part_document (
    part_id     bigint      NOT NULL REFERENCES part,
    document_id bigint      NOT NULL REFERENCES document,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  bigint REFERENCES app_user,
    PRIMARY KEY (part_id, document_id)
);
CREATE INDEX ix_part_document_document ON part_document (document_id);

-- 與 bom_revision_at 規則相同：指定日期的有效版次，或 working 時最新的已入庫版次
CREATE FUNCTION document_revision_at(on_date date, working boolean)
RETURNS TABLE (document_id bigint, id bigint, rev varchar, iteration_no int, status varchar, name varchar)
LANGUAGE sql STABLE AS $$
    SELECT d.id, r.id, r.rev, r.iteration_no, r.status, r.name
    FROM document d JOIN document_revision r ON r.document_id = d.id
    WHERE (d.obsolete_from IS NULL OR d.obsolete_from > on_date)
      AND (working OR (r.status = 'RELEASED' AND r.effective_from <= on_date))
      AND NOT EXISTS (SELECT 1 FROM document_revision n WHERE n.document_id = r.document_id AND n.rev_seq > r.rev_seq
                      AND (working OR (n.status = 'RELEASED' AND n.effective_from <= on_date)))
$$;

-- ---- 版本控管 ----

ALTER TABLE revision_iteration
    ADD COLUMN document_revision_id bigint REFERENCES document_revision ON DELETE CASCADE,
    DROP CONSTRAINT ck_revision_iteration_one,
    ADD CONSTRAINT ck_revision_iteration_one CHECK (num_nonnulls(part_revision_id, bom_revision_id, document_revision_id) = 1),
    ADD CONSTRAINT uq_revision_iteration_document UNIQUE (document_revision_id, iteration_no);
DROP TRIGGER tr_revision_iteration_immutable ON revision_iteration;
CREATE TRIGGER tr_revision_iteration_immutable BEFORE UPDATE ON revision_iteration
    FOR EACH ROW WHEN ((OLD.part_revision_id, OLD.bom_revision_id, OLD.document_revision_id, OLD.iteration_no, OLD.snapshot, OLD.note, OLD.created_at, OLD.created_by)
        IS DISTINCT FROM (NEW.part_revision_id, NEW.bom_revision_id, NEW.document_revision_id, NEW.iteration_no, NEW.snapshot, NEW.note, NEW.created_at, NEW.created_by))
    EXECUTE FUNCTION reject_iteration_change();

ALTER TABLE checkout
    ADD COLUMN document_revision_id bigint REFERENCES document_revision ON DELETE CASCADE,
    DROP CONSTRAINT ck_checkout_one,
    ADD CONSTRAINT ck_checkout_one CHECK (num_nonnulls(part_revision_id, bom_revision_id, document_revision_id) = 1),
    ADD CONSTRAINT uq_checkout_document UNIQUE (document_revision_id);

-- ---- 搜尋：文件以編號、名稱與檔名搜尋 ----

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
FROM document d JOIN document_revision r ON r.document_id = d.id;
