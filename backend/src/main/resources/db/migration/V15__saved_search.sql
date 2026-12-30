-- 儲存的搜尋。conditions 為條件組合，columns 為顯示欄位與排序；「我」在執行時才代入目前的使用者
CREATE TABLE saved_search (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id    bigint       NOT NULL REFERENCES app_user (id),
    name        varchar(100) NOT NULL,
    object_type varchar(20)  NOT NULL CHECK (object_type IN ('PRODUCT', 'PROJECT', 'PART', 'BOM', 'DOCUMENT', 'FORM', 'SUPPLIER')),
    conditions  jsonb        NOT NULL,
    columns     jsonb        NOT NULL,
    is_shared   boolean      NOT NULL DEFAULT false,
    version     int          NOT NULL DEFAULT 1,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_saved_search_name UNIQUE (owner_id, name)
);
CREATE INDEX ix_saved_search_shared ON saved_search (is_shared) WHERE is_shared;
