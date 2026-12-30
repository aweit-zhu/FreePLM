#!/bin/sh
# 備份資料庫與所有儲存位置：docker compose run --rm backup
. /scripts/lib.sh

name=$(date +%Y%m%d-%H%M%S)
work=/backups/.$name
mkdir -p "$work"
trap 'rm -rf "$work"' EXIT

query "SELECT id, path FROM storage_location ORDER BY id" > "$work/locations.tsv"
require_folders "$work/locations.tsv"

# 先備份資料庫再備份檔案。檔案只新增、不覆寫，因此一定包含資料庫引用的內容
echo "備份資料庫…"
pg_dump -Fc -f "$work/database.dump"
while IFS='	' read -r id path; do
  echo "備份檔案 $path…"
  # 儲存位置可能在另一個位置的資料夾內，各自備份一次
  cut -f 2 "$work/locations.tsv" | while read -r other; do
    case "$other" in "$path"/*) echo "./${other#"$path"/}" ;; esac
  done > /tmp/exclude
  echo '*.tmp' >> /tmp/exclude
  tar -C "$path" -X /tmp/exclude -cf "$work/files-$id.tar" .
done < "$work/locations.tsv"

echo "核對檔案…"
verify_files || echo "注意：以上檔案在備份前就已遺失或損毀" >&2
counts > "$work/summary.txt"
(cd "$work" && sha256sum database.dump locations.tsv files-*.tar > SHA256SUMS)
mv "$work" "/backups/$name"
trap - EXIT
echo "完成：backups/$name，$(cat "/backups/$name/summary.txt")"
