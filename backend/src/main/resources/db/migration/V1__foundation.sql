-- 應用程式帳號的預設權限：之後由 freeplm_owner 建立的資料表皆適用
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO freeplm_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE ON SEQUENCES TO freeplm_app;
GRANT USAGE ON SCHEMA public TO freeplm_app;

CREATE TABLE number_sequence (
    sequence_key varchar(40) PRIMARY KEY,
    next_value   bigint NOT NULL CHECK (next_value > 0)
);
