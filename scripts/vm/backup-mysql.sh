#!/usr/bin/env bash
# 매일 04:00 KST에 wayvi-backup.timer가 실행해요. 실패하면 로그 기반 알림이 "wayvi-backup FAILED"를 찾아요.
set -euo pipefail
umask 077
source "$(dirname -- "$0")/mysql-lib.sh"

on_exit() {
  local status=$?
  rm -f -- "${partial:-}"
  if [[ $status -ne 0 ]]; then
    # systemd가 표준 에러를 journald(SyslogIdentifier=wayvi-backup)로 보내요.
    printf 'wayvi-backup FAILED (exit %s)\n' "$status" >&2
  fi
  exit "$status"
}
trap on_exit EXIT

upload=true
if [[ $# -eq 1 && $1 == --no-upload ]]; then
  upload=false
elif [[ $# -ne 0 ]]; then
  fail '사용법: backup-mysql.sh [--no-upload]'
fi
if [[ $upload == true ]]; then
  [[ ${BACKUP_BUCKET:-} =~ ^[a-z0-9][a-z0-9._-]{1,61}[a-z0-9]$ ]] || fail 'BACKUP_BUCKET에 버킷 이름이 필요해요.'
fi
backup_dir=${BACKUP_DIR:-$state_dir/backups}
keep_local=3

[[ -f $config_dir/mysql-backup.cnf ]] || fail "$config_dir/mysql-backup.cnf가 없어요. init-mysql.sh를 먼저 실행해 주세요."
mkdir -p -- "$backup_dir"
name="$database-$(date -u +%Y%m%dT%H%M%SZ).sql.gz"
partial="$backup_dir/.$name.partial"

# 백업 계정 정보는 표준 입력으로 넘겨 컨테이너 안의 0600 임시 파일에만 둬요.
compose_mysql exec -T mysql sh -c '
  umask 077
  cnf=$(mktemp)
  trap "rm -f \"$cnf\"" EXIT
  cat > "$cnf"
  mysqldump --defaults-extra-file="$cnf" --single-transaction --quick --hex-blob --routines --triggers \
    --set-gtid-purged=OFF --no-tablespaces --default-character-set=utf8mb4 --databases "$1"
' mysql "$database" < "$config_dir/mysql-backup.cnf" | gzip > "$partial"

gzip -t -- "$partial"
# mysqldump는 끝까지 쓴 경우에만 마지막 줄에 이 문구를 남겨요.
[[ $(gzip -dc -- "$partial" | tail -n 1) == '-- Dump completed'* ]] || fail '덤프가 끝까지 쓰이지 않았어요.'
mv -f -- "$partial" "$backup_dir/$name"
size=$(wc -c < "$backup_dir/$name")

if [[ $upload == true ]]; then
  gcloud storage cp --quiet -- "$backup_dir/$name" "gs://$BACKUP_BUCKET/mysql/$name"
fi

# VM 디스크에는 최근 몇 개만 남겨요. 오래된 백업은 버킷에 있어요.
find "$backup_dir" -maxdepth 1 -name "$database-*.sql.gz" -type f | sort | head -n "-$keep_local" |
  while IFS= read -r old; do rm -f -- "$old"; done

printf 'wayvi-backup OK %s %s bytes upload=%s\n' "$name" "$size" "$upload"
