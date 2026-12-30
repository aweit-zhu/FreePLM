CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 比對用的內容：忽略大小寫、全形半形、空白與連字號
CREATE FUNCTION normalize_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    RETURN lower(regexp_replace(normalize(value, NFKC), '[\s\u2010-\u2015\u2212-]', '', 'g'));

CREATE TABLE part_category (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parent_id  bigint REFERENCES part_category,
    code       varchar(10)  NOT NULL CHECK (code = upper(code)),
    name       varchar(100) NOT NULL,
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by bigint REFERENCES app_user,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by bigint REFERENCES app_user,
    version    int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_part_category_code UNIQUE (code),
    CONSTRAINT ck_part_category_parent CHECK (parent_id <> id)
);
CREATE INDEX ix_part_category_parent ON part_category (parent_id);

CREATE TABLE uom (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code           varchar(10) NOT NULL,
    name           varchar(50) NOT NULL,
    decimal_places int         NOT NULL CHECK (decimal_places BETWEEN 0 AND 6),
    active         boolean     NOT NULL DEFAULT true,
    created_at     timestamptz NOT NULL DEFAULT now(),
    created_by     bigint REFERENCES app_user,
    updated_at     timestamptz NOT NULL DEFAULT now(),
    updated_by     bigint REFERENCES app_user,
    version        int         NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX uq_uom_code ON uom (lower(code));

-- 停用依據的單據（obsolete_form_id）於建立單據資料表時加入
CREATE TABLE part (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_number   varchar(40) NOT NULL CHECK (part_number = upper(part_number)),
    category_id   bigint      NOT NULL REFERENCES part_category,
    uom_id        bigint      NOT NULL REFERENCES uom,
    scope         varchar(10) NOT NULL CHECK (scope IN ('COMMON', 'DEDICATED')),
    obsolete_from date,
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    bigint REFERENCES app_user,
    updated_at    timestamptz NOT NULL DEFAULT now(),
    updated_by    bigint REFERENCES app_user,
    version       int         NOT NULL DEFAULT 1,
    CONSTRAINT uq_part_number UNIQUE (part_number)
);
CREATE INDEX ix_part_category ON part (category_id);
CREATE INDEX ix_part_uom ON part (uom_id);

-- 發行單據（released_form_id）於建立單據資料表時加入
CREATE TABLE part_revision (
    id                       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_id                  bigint       NOT NULL REFERENCES part,
    rev                      varchar(3)   NOT NULL CHECK (rev ~ '^[A-Z]+$'),
    rev_seq                  int          NOT NULL CHECK (rev_seq > 0),
    iteration_no             int          NOT NULL DEFAULT 1 CHECK (iteration_no > 0),
    name                     varchar(200) NOT NULL,
    specification            text         NOT NULL DEFAULT '',
    source                   varchar(10)  NOT NULL CHECK (source IN ('MAKE', 'BUY')),
    attributes               jsonb        NOT NULL DEFAULT '{}',
    status                   varchar(12)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'IN_REVIEW', 'RELEASED')),
    effective_from           date,
    change_note              text         NOT NULL DEFAULT '',
    created_at               timestamptz  NOT NULL DEFAULT now(),
    created_by               bigint REFERENCES app_user,
    updated_at               timestamptz  NOT NULL DEFAULT now(),
    updated_by               bigint REFERENCES app_user,
    name_normalized          text GENERATED ALWAYS AS (normalize_text(name)) STORED,
    specification_normalized text GENERATED ALWAYS AS (normalize_text(specification)) STORED,
    CONSTRAINT uq_part_revision_rev UNIQUE (part_id, rev),
    CONSTRAINT uq_part_revision_seq UNIQUE (part_id, rev_seq),
    CONSTRAINT uq_part_revision_effective UNIQUE (part_id, effective_from),
    CONSTRAINT ck_part_revision_effective CHECK ((status = 'RELEASED') = (effective_from IS NOT NULL))
);
-- 每個零件最多一個草稿或審核中的版次
CREATE UNIQUE INDEX uq_part_revision_working ON part_revision (part_id) WHERE status <> 'RELEASED';

CREATE FUNCTION reject_released_revision_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '已發行的版次不能修改或刪除（%.id = %）', TG_TABLE_NAME, OLD.id;
END $$;
CREATE TRIGGER tr_part_revision_released BEFORE UPDATE OR DELETE ON part_revision
    FOR EACH ROW WHEN (OLD.status = 'RELEASED') EXECUTE FUNCTION reject_released_revision_change();

-- 專用零件的適用產品，共用零件沒有資料
CREATE TABLE part_product (
    part_id    bigint NOT NULL REFERENCES part,
    product_id bigint NOT NULL REFERENCES product,
    PRIMARY KEY (part_id, product_id)
);
CREATE INDEX ix_part_product_product ON part_product (product_id);

-- 產品的成品料號，一個料號只能是一個產品的成品
CREATE TABLE product_item (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id bigint NOT NULL REFERENCES product,
    part_id    bigint NOT NULL REFERENCES part,
    CONSTRAINT uq_product_item_part UNIQUE (part_id)
);
CREATE INDEX ix_product_item_product ON product_item (product_id);

-- SIMILAR：相似零件的理由。
-- EXACT：完全相同時的放行。先指定可以建立的人，該使用者儲存零件時才填入 part_id，之後只適用於這一組零件
CREATE TABLE duplicate_waiver (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_id         bigint REFERENCES part ON DELETE CASCADE,
    similar_part_id bigint       NOT NULL REFERENCES part ON DELETE CASCADE,
    match_kind      varchar(12)  NOT NULL CHECK (match_kind IN ('EXACT', 'SIMILAR')),
    reason          varchar(500) NOT NULL,
    granted_to      bigint REFERENCES app_user,
    approved_by     bigint REFERENCES app_user,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      bigint       NOT NULL REFERENCES app_user,
    CONSTRAINT uq_duplicate_waiver_pair UNIQUE (part_id, similar_part_id, match_kind),
    CONSTRAINT ck_duplicate_waiver_pair CHECK (part_id <> similar_part_id),
    CONSTRAINT ck_duplicate_waiver_kind CHECK (CASE match_kind
        WHEN 'EXACT' THEN granted_to IS NOT NULL AND approved_by IS NOT NULL AND granted_to <> approved_by
        ELSE part_id IS NOT NULL AND granted_to IS NULL AND approved_by IS NULL END)
);
CREATE UNIQUE INDEX uq_duplicate_waiver_pending ON duplicate_waiver (similar_part_id, granted_to) WHERE part_id IS NULL;
CREATE INDEX ix_duplicate_waiver_similar ON duplicate_waiver (similar_part_id);

CREATE TABLE custom_attribute (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    target      varchar(10)  NOT NULL CHECK (target IN ('PART', 'BOM', 'BOM_LINE', 'DOCUMENT')),
    label       varchar(100) NOT NULL,
    data_type   varchar(20)  NOT NULL CHECK (data_type IN ('TEXT', 'NUMBER', 'DATE', 'SELECT')),
    options     jsonb        NOT NULL DEFAULT '[]',
    is_required boolean      NOT NULL DEFAULT false,
    is_active   boolean      NOT NULL DEFAULT true,
    sort_order  int          NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  bigint REFERENCES app_user,
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    updated_by  bigint REFERENCES app_user,
    version     int          NOT NULL DEFAULT 1,
    CONSTRAINT ck_custom_attribute_options CHECK ((data_type = 'SELECT') = (options <> '[]'))
);
CREATE UNIQUE INDEX uq_custom_attribute_label ON custom_attribute (target, normalize_text(label));

-- 零件屬性的適用分類，沒有資料代表適用全部零件
CREATE TABLE custom_attribute_category (
    attribute_id bigint NOT NULL REFERENCES custom_attribute ON DELETE CASCADE,
    category_id  bigint NOT NULL REFERENCES part_category,
    PRIMARY KEY (attribute_id, category_id)
);
CREATE INDEX ix_custom_attribute_category ON custom_attribute_category (category_id);
