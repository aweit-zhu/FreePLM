# 備份與還原共用。在 docker-compose.yml 的 backup、restore 服務中執行
set -eu
export PGHOST=db PGUSER=postgres PGDATABASE=freeplm PGPASSWORD="$POSTGRES_PASSWORD"

fail() {
  echo "失敗：$*" >&2
  exit 1
}

query() {
  psql -v ON_ERROR_STOP=1 -qtA -F '	' -c "$1"
}

counts() {
  query "SELECT (SELECT count(*) FROM part) || ' 個零件、' || (SELECT count(*) FROM bom) || ' 個 BOM、'
    || (SELECT count(*) FROM document) || ' 份文件、' || (SELECT count(*) FROM form) || ' 張單據、'
    || (SELECT count(*) FROM stored_file) || ' 個檔案'"
}

# 資料夾不存在通常是漏掛硬碟
require_folders() {
  while IFS='	' read -r id path; do
    [ -d "$path" ] || fail "找不到儲存位置 $path。請在 docker-compose.yml 的 backup 與 restore 服務掛載與 backend 相同的資料夾"
  done < "$1"
}

# 依資料庫的紀錄核對每個檔案的內容
verify_files() {
  query "SELECT f.sha256 || '  ' || l.path || '/' || left(f.storage_key::text, 2) || '/' || f.storage_key
    FROM stored_file f JOIN storage_location l ON l.id = f.location_id ORDER BY f.id" > /tmp/checksums
  if [ -s /tmp/checksums ] && ! sha256sum -c /tmp/checksums > /tmp/checked 2>&1; then
    grep -v ': OK$' /tmp/checked >&2
    return 1
  fi
}
