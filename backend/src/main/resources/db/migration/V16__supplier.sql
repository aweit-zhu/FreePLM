-- 廠商、製造商料號與報價
CREATE TABLE company (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code            varchar(20)  NOT NULL UNIQUE,
    name            varchar(200) NOT NULL,
    is_manufacturer boolean      NOT NULL,
    is_supplier     boolean      NOT NULL,
    contact         text         NOT NULL DEFAULT '',
    active          boolean      NOT NULL DEFAULT true,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      bigint REFERENCES app_user,
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      bigint REFERENCES app_user,
    version         int          NOT NULL DEFAULT 1,
    CONSTRAINT ck_company_kind CHECK (is_manufacturer OR is_supplier)
);

CREATE TABLE manufacturer_part (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_id         bigint       NOT NULL REFERENCES part ON DELETE CASCADE,
    manufacturer_id bigint       NOT NULL REFERENCES company,
    mpn             varchar(100) NOT NULL,
    mpn_normalized  text GENERATED ALWAYS AS (normalize_text(mpn)) STORED,
    status          varchar(12)  NOT NULL DEFAULT 'EVALUATING' CHECK (status IN ('EVALUATING', 'APPROVED', 'DISABLED')),
    priority        int          NOT NULL CHECK (priority > 0),
    status_reason   text         NOT NULL DEFAULT '',
    status_by       bigint REFERENCES app_user,
    status_at       timestamptz,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      bigint       NOT NULL REFERENCES app_user,
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      bigint       NOT NULL REFERENCES app_user,
    version         int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_manufacturer_part UNIQUE (part_id, manufacturer_id, mpn_normalized),
    CONSTRAINT ck_manufacturer_part_mpn CHECK (mpn_normalized <> ''),
    -- 核准與停用必須留下品保填寫的原因
    CONSTRAINT ck_manufacturer_part_status CHECK (status = 'EVALUATING'
        OR (status_reason <> '' AND status_by IS NOT NULL AND status_at IS NOT NULL))
);
CREATE INDEX ix_manufacturer_part_mpn ON manufacturer_part (manufacturer_id, mpn_normalized);

CREATE TABLE supplier_quote (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    manufacturer_part_id bigint        NOT NULL REFERENCES manufacturer_part ON DELETE CASCADE,
    supplier_id          bigint        NOT NULL REFERENCES company,
    unit_price           numeric(18,6) NOT NULL CHECK (unit_price >= 0),
    currency             char(3)       NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    min_order_qty        numeric(18,6) NOT NULL CHECK (min_order_qty > 0),
    lead_time_days       int           NOT NULL CHECK (lead_time_days >= 0),
    valid_from           date          NOT NULL,
    valid_to             date,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    created_by           bigint        NOT NULL REFERENCES app_user,
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    updated_by           bigint        NOT NULL REFERENCES app_user,
    version              int           NOT NULL DEFAULT 1,
    CONSTRAINT ck_supplier_quote_period CHECK (valid_to >= valid_from)
);
CREATE INDEX ix_supplier_quote_part ON supplier_quote (manufacturer_part_id);
CREATE INDEX ix_supplier_quote_supplier ON supplier_quote (supplier_id);

-- 零件可用製造商料號搜尋；停用的廠商以停用日標示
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
       p.part_number, r.name,
       concat_ws(' ', NULLIF(r.specification, ''), (SELECT string_agg(c.name || ' ' || m.mpn, '、' ORDER BY m.priority, m.id)
                 FROM manufacturer_part m JOIN company c ON c.id = m.manufacturer_id WHERE m.part_id = p.id)), r.status, r.effective_from,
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
FROM form f JOIN form_type_version v ON v.id = f.type_version_id
UNION ALL
SELECT 'SUPPLIER', c.id, NULL, 1, NULL, c.code::varchar(40), c.name, c.contact, NULL, NULL, NULL,
       CASE WHEN NOT c.active THEN (c.updated_at AT TIME ZONE 'Asia/Taipei')::date END, true, c.updated_at
FROM company c;
