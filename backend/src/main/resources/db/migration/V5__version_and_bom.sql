-- ---- BOM ----

-- 每個零件最多一份 BOM。停用與發行依據的單據欄位於建立單據資料表時加入
CREATE TABLE bom (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_id       bigint      NOT NULL REFERENCES part,
    obsolete_from date,
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    bigint REFERENCES app_user,
    CONSTRAINT uq_bom_part UNIQUE (part_id)
);

CREATE TABLE bom_revision (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bom_id         bigint        NOT NULL REFERENCES bom,
    rev            varchar(3)    NOT NULL CHECK (rev ~ '^[A-Z]+$'),
    rev_seq        int           NOT NULL CHECK (rev_seq > 0),
    iteration_no   int           NOT NULL DEFAULT 1 CHECK (iteration_no > 0),
    description    varchar(500)  NOT NULL DEFAULT '',
    base_quantity  int           NOT NULL DEFAULT 1 CHECK (base_quantity > 0),
    attributes     jsonb         NOT NULL DEFAULT '{}',
    status         varchar(12)   NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'IN_REVIEW', 'RELEASED')),
    effective_from date,
    change_note    text          NOT NULL DEFAULT '',
    created_at     timestamptz   NOT NULL DEFAULT now(),
    created_by     bigint REFERENCES app_user,
    updated_at     timestamptz   NOT NULL DEFAULT now(),
    updated_by     bigint REFERENCES app_user,
    CONSTRAINT uq_bom_revision_rev UNIQUE (bom_id, rev),
    CONSTRAINT uq_bom_revision_seq UNIQUE (bom_id, rev_seq),
    CONSTRAINT uq_bom_revision_effective UNIQUE (bom_id, effective_from),
    CONSTRAINT ck_bom_revision_effective CHECK ((status = 'RELEASED') = (effective_from IS NOT NULL))
);
CREATE UNIQUE INDEX uq_bom_revision_working ON bom_revision (bom_id) WHERE status <> 'RELEASED';
CREATE TRIGGER tr_bom_revision_released BEFORE UPDATE OR DELETE ON bom_revision
    FOR EACH ROW WHEN (OLD.status = 'RELEASED') EXECUTE FUNCTION reject_released_revision_change();

CREATE TABLE bom_line (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bom_revision_id      bigint         NOT NULL REFERENCES bom_revision ON DELETE CASCADE,
    line_no              int            NOT NULL CHECK (line_no > 0),
    child_part_id        bigint         NOT NULL REFERENCES part,
    quantity             numeric(18, 6) NOT NULL CHECK (quantity > 0),
    reference_designator text           NOT NULL DEFAULT '',
    attributes           jsonb          NOT NULL DEFAULT '{}',
    remark               text           NOT NULL DEFAULT '',
    CONSTRAINT uq_bom_line_no UNIQUE (bom_revision_id, line_no),
    CONSTRAINT uq_bom_line_child UNIQUE (bom_revision_id, child_part_id)
);
CREATE INDEX ix_bom_line_child ON bom_line (child_part_id);

CREATE TABLE bom_substitute (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bom_line_id        bigint         NOT NULL REFERENCES bom_line ON DELETE CASCADE,
    substitute_part_id bigint         NOT NULL REFERENCES part,
    priority           int            NOT NULL CHECK (priority > 0),
    quantity           numeric(18, 6) NOT NULL CHECK (quantity > 0),
    CONSTRAINT uq_bom_substitute_priority UNIQUE (bom_line_id, priority),
    CONSTRAINT uq_bom_substitute_part UNIQUE (bom_line_id, substitute_part_id)
);
CREATE INDEX ix_bom_substitute_part ON bom_substitute (substitute_part_id);

-- 已發行 BOM 的明細與替代料同樣不可修改。刪除草稿時上層已不存在，因此不受影響
CREATE FUNCTION reject_released_bom_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    released boolean;
BEGIN
    IF TG_TABLE_NAME = 'bom_line' THEN
        SELECT bool_or(status = 'RELEASED') INTO released FROM bom_revision
        WHERE id IN (CASE WHEN TG_OP <> 'INSERT' THEN OLD.bom_revision_id END,
                     CASE WHEN TG_OP <> 'DELETE' THEN NEW.bom_revision_id END);
    ELSE
        SELECT bool_or(r.status = 'RELEASED') INTO released FROM bom_line l JOIN bom_revision r ON r.id = l.bom_revision_id
        WHERE l.id IN (CASE WHEN TG_OP <> 'INSERT' THEN OLD.bom_line_id END,
                       CASE WHEN TG_OP <> 'DELETE' THEN NEW.bom_line_id END);
    END IF;
    IF released THEN
        RAISE EXCEPTION '已發行的版次不能修改或刪除（%）', TG_TABLE_NAME;
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER tr_bom_line_released BEFORE INSERT OR UPDATE OR DELETE ON bom_line
    FOR EACH ROW EXECUTE FUNCTION reject_released_bom_change();
CREATE TRIGGER tr_bom_substitute_released BEFORE INSERT OR UPDATE OR DELETE ON bom_substitute
    FOR EACH ROW EXECUTE FUNCTION reject_released_bom_change();

-- BOM 使用的所有零件，包含替代料；用於循環、歸屬與反查
CREATE VIEW bom_component AS
SELECT bom_revision_id, child_part_id AS part_id, quantity, false AS is_substitute FROM bom_line
UNION ALL
SELECT l.bom_revision_id, s.substitute_part_id, s.quantity, true
FROM bom_substitute s JOIN bom_line l ON l.id = s.bom_line_id;

-- 仍有作用的 BOM 使用關係：草稿、審核中、現行與已排定生效的版次，不含已被取代的版次與已停用的 BOM
CREATE FUNCTION active_bom_link(today date)
RETURNS TABLE (parent_part_id bigint, part_id bigint, bom_revision_id bigint, quantity numeric, is_substitute boolean)
LANGUAGE sql STABLE AS $$
    SELECT b.part_id, c.part_id, r.id, c.quantity, c.is_substitute
    FROM bom_component c JOIN bom_revision r ON r.id = c.bom_revision_id JOIN bom b ON b.id = r.bom_id
    WHERE (b.obsolete_from IS NULL OR b.obsolete_from > today)
      AND NOT EXISTS (SELECT 1 FROM bom_revision n WHERE n.bom_id = r.bom_id AND n.status = 'RELEASED'
                      AND n.rev_seq > r.rev_seq AND n.effective_from <= today)
$$;

-- 每個零件採用的版次。working 為 false 時取指定日期的現行版次，為 true 時取最新版次（草稿、審核中優先）
CREATE FUNCTION part_revision_at(on_date date, working boolean)
RETURNS TABLE (part_id bigint, id bigint, rev varchar, iteration_no int, status varchar, name varchar)
LANGUAGE sql STABLE AS $$
    SELECT r.part_id, r.id, r.rev, r.iteration_no, r.status, r.name FROM part_revision r
    WHERE (working OR (r.status = 'RELEASED' AND r.effective_from <= on_date))
      AND NOT EXISTS (SELECT 1 FROM part_revision n WHERE n.part_id = r.part_id AND n.rev_seq > r.rev_seq
                      AND (working OR (n.status = 'RELEASED' AND n.effective_from <= on_date)))
$$;

CREATE FUNCTION bom_revision_at(on_date date, working boolean)
RETURNS TABLE (part_id bigint, bom_id bigint, id bigint, rev varchar, iteration_no int, status varchar, base_quantity int)
LANGUAGE sql STABLE AS $$
    SELECT b.part_id, b.id, r.id, r.rev, r.iteration_no, r.status, r.base_quantity
    FROM bom b JOIN bom_revision r ON r.bom_id = b.id
    WHERE (b.obsolete_from IS NULL OR b.obsolete_from > on_date)
      AND (working OR (r.status = 'RELEASED' AND r.effective_from <= on_date))
      AND NOT EXISTS (SELECT 1 FROM bom_revision n WHERE n.bom_id = r.bom_id AND n.rev_seq > r.rev_seq
                      AND (working OR (n.status = 'RELEASED' AND n.effective_from <= on_date)))
$$;

-- ---- 版本控管 ----

-- 每次入庫的完整內容。文件的欄位於建立文件資料表時加入
CREATE TABLE revision_iteration (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_revision_id bigint REFERENCES part_revision ON DELETE CASCADE,
    bom_revision_id  bigint REFERENCES bom_revision ON DELETE CASCADE,
    iteration_no     int         NOT NULL CHECK (iteration_no > 0),
    snapshot         jsonb       NOT NULL,
    note             text        NOT NULL DEFAULT '',
    is_released      boolean     NOT NULL DEFAULT false,
    created_at       timestamptz NOT NULL DEFAULT now(),
    created_by       bigint REFERENCES app_user,
    CONSTRAINT ck_revision_iteration_one CHECK (num_nonnulls(part_revision_id, bom_revision_id) = 1),
    CONSTRAINT uq_revision_iteration_part UNIQUE (part_revision_id, iteration_no),
    CONSTRAINT uq_revision_iteration_bom UNIQUE (bom_revision_id, iteration_no)
);

CREATE FUNCTION reject_iteration_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '小版本不能修改（id = %）', OLD.id;
END $$;
-- 發行時只標示 is_released，內容不變
CREATE TRIGGER tr_revision_iteration_immutable BEFORE UPDATE ON revision_iteration
    FOR EACH ROW WHEN ((OLD.part_revision_id, OLD.bom_revision_id, OLD.iteration_no, OLD.snapshot, OLD.note, OLD.created_at, OLD.created_by)
        IS DISTINCT FROM (NEW.part_revision_id, NEW.bom_revision_id, NEW.iteration_no, NEW.snapshot, NEW.note, NEW.created_at, NEW.created_by))
    EXECUTE FUNCTION reject_iteration_change();

-- 出庫中的資料。未入庫的修改只存在 working_copy，入庫或取消後刪除
CREATE TABLE checkout (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_revision_id  bigint REFERENCES part_revision ON DELETE CASCADE,
    bom_revision_id   bigint REFERENCES bom_revision ON DELETE CASCADE,
    checked_out_by    bigint      NOT NULL REFERENCES app_user,
    checked_out_at    timestamptz NOT NULL DEFAULT now(),
    base_iteration_no int         NOT NULL,
    working_copy      jsonb       NOT NULL,
    version           int         NOT NULL DEFAULT 1,
    CONSTRAINT ck_checkout_one CHECK (num_nonnulls(part_revision_id, bom_revision_id) = 1),
    CONSTRAINT uq_checkout_part UNIQUE (part_revision_id),
    CONSTRAINT uq_checkout_bom UNIQUE (bom_revision_id)
);
CREATE INDEX ix_checkout_user ON checkout (checked_out_by);

-- 為既有的零件版次補上小版本，欄位與程式的 PartData 相同
INSERT INTO revision_iteration (part_revision_id, iteration_no, snapshot, note, is_released, created_at, created_by)
SELECT r.id, r.iteration_no,
       jsonb_build_object('categoryId', p.category_id, 'uomId', p.uom_id, 'scope', p.scope,
           'productIds', COALESCE((SELECT jsonb_agg(x.product_id ORDER BY x.product_id) FROM part_product x WHERE x.part_id = p.id), '[]'),
           'name', r.name, 'specification', r.specification, 'source', r.source, 'attributes', r.attributes),
       '建立', r.status = 'RELEASED', r.updated_at, r.updated_by
FROM part_revision r JOIN part p ON p.id = r.part_id;
