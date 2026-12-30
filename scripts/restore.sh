#!/bin/sh
# 還原到全新的 volume：docker compose run --rm restore <備份名稱>
. /scripts/lib.sh

[ $# -eq 1 ] || fail "請指定備份名稱，可用的備份：$(ls /backups | tr '\n' ' ')"
source=/backups/$1
[ -f "$source/SHA256SUMS" ] || fail "找不到備份 $1，可用的備份：$(ls /backups | tr '\n' ' ')"
(cd "$source" && sha256sum -c SHA256SUMS > /dev/null) || fail "備份檔案不完整或已損毀"

# 不覆寫既有資料
[ "$(query "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'")" = 0 ] \
  || fail "資料庫已有資料。只能還原到全新的 volume，請先執行 docker compose down -v（會刪除目前所有資料）"
require_folders "$source/locations.tsv"

while IFS='	' read -r id path; do
  echo "還原檔案 $path…"
  tar -C "$path" -xpf "$source/files-$id.tar"
done < "$source/locations.tsv"
echo "還原資料庫…"
pg_restore -d "$PGDATABASE" --exit-on-error --single-transaction "$source/database.dump"

echo "核對檔案…"
verify_files || fail "以上檔案遺失或內容不符"
[ "$(counts)" = "$(cat "$source/summary.txt")" ] || fail "資料筆數不符：備份時 $(cat "$source/summary.txt")，還原後 $(counts)"
echo "完成：$(counts)，檔案檢查碼全部相符"
