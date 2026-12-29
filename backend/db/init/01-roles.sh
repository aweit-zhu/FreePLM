#!/bin/sh
# 首次建立資料庫時執行：
#   freeplm_owner 供 Flyway 建立資料表
#   freeplm_app   供應用程式使用，只有資料讀寫權限
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v owner_pw="$FREEPLM_DB_OWNER_PASSWORD" -v app_pw="$FREEPLM_DB_APP_PASSWORD" <<'SQL'
CREATE ROLE freeplm_owner LOGIN PASSWORD :'owner_pw';
CREATE ROLE freeplm_app LOGIN PASSWORD :'app_pw';
CREATE DATABASE freeplm OWNER freeplm_owner;
REVOKE ALL ON DATABASE freeplm FROM PUBLIC;
GRANT CONNECT ON DATABASE freeplm TO freeplm_app;
SQL
