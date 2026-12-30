-- 全域搜尋索引，與業務資料在同一交易更新。狀態會隨日期改變，因此儲存日期，查詢時才判斷
CREATE TABLE search_index (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    object_type      varchar(20)  NOT NULL CHECK (object_type IN ('PRODUCT', 'PROJECT', 'PART', 'BOM', 'DOCUMENT', 'FORM', 'SUPPLIER')),
    object_id        bigint       NOT NULL,
    revision_id      bigint,
    rev_seq          int          NOT NULL,
    version_label    varchar(20),
    code             varchar(100) NOT NULL,
    title            varchar(200) NOT NULL,
    content          text         NOT NULL,
    state_code       varchar(20),
    effective_from   date,
    superseded_from  date,
    obsolete_from    date,
    is_latest        boolean      NOT NULL,
    updated_at       timestamptz  NOT NULL,
    code_normalized  text GENERATED ALWAYS AS (normalize_text(code)) STORED,
    title_normalized text GENERATED ALWAYS AS (normalize_text(title)) STORED,
    -- 以換行分隔，避免關鍵字跨欄位比對
    search_text      text GENERATED ALWAYS AS
        (normalize_text(code) || E'\n' || normalize_text(title) || E'\n' || normalize_text(content)) STORED,
    CONSTRAINT uq_search_index_object UNIQUE NULLS NOT DISTINCT (object_type, object_id, revision_id)
);
CREATE INDEX ix_search_index_text ON search_index USING gin (search_text gin_trgm_ops);

-- 索引的內容來源，更新與重建共用。新增資料種類時擴充這個 view
CREATE VIEW search_source AS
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
JOIN LATERAL (SELECT name, specification FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) v ON true;

-- 更新一筆資料的索引；資料已刪除時一併移除。零件的名稱與規格也用於它的 BOM，因此一起更新
CREATE FUNCTION refresh_search_index(kind text, target bigint) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    own_bom bigint;
BEGIN
    -- 同一筆資料依序更新，等待後的敘述才讀得到對方已提交的內容
    PERFORM pg_advisory_xact_lock(hashtextextended('search:' || kind || ':' || target, 0));
    DELETE FROM search_index WHERE object_type = kind AND object_id = target;
    INSERT INTO search_index (object_type, object_id, revision_id, rev_seq, version_label, code, title, content, state_code,
                              effective_from, superseded_from, obsolete_from, is_latest, updated_at)
    SELECT * FROM search_source WHERE object_type = kind AND object_id = target;
    IF kind = 'PART' THEN
        SELECT id INTO own_bom FROM bom WHERE part_id = target;
        IF own_bom IS NOT NULL THEN
            PERFORM refresh_search_index('BOM', own_bom);
        END IF;
    END IF;
END $$;

-- 重建全部索引，用於直接修改資料庫之後。執行期間仍可搜尋，其他異動會等待完成
CREATE FUNCTION rebuild_search_index() RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    total bigint;
BEGIN
    LOCK TABLE search_index IN SHARE ROW EXCLUSIVE MODE;
    DELETE FROM search_index;
    INSERT INTO search_index (object_type, object_id, revision_id, rev_seq, version_label, code, title, content, state_code,
                              effective_from, superseded_from, obsolete_from, is_latest, updated_at)
    SELECT * FROM search_source;
    GET DIAGNOSTICS total = ROW_COUNT;
    RETURN total;
END $$;
REVOKE EXECUTE ON FUNCTION rebuild_search_index() FROM PUBLIC;

SELECT rebuild_search_index();
