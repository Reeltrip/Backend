#!/usr/bin/env bash
# MySQL을 처음 띄우고 빈 DB에 테이블과 백업 계정을 만들어요. 테이블이 이미 있으면 아무것도 바꾸지 않고 멈춰요.
set -euo pipefail
umask 077
source "$(dirname -- "$0")/mysql-lib.sh"

[[ $# -eq 0 ]] || fail '사용법: init-mysql.sh'
[[ -f $config_dir/mysql.env ]] || fail "$config_dir/mysql.env가 없어요. fetch-secrets.sh를 먼저 실행해 주세요."

mkdir -p -- "$state_dir"
exec 9>"$state_dir/deploy.lock"
flock -n 9 || fail '다른 배포가 진행 중이에요.'

compose_mysql up -d --no-deps mysql
wait_for_mysql || fail 'MySQL이 healthy가 되지 않았어요. journalctl -t wayvi-mysql로 확인해 주세요.'

table_count() {
  mysql_root --batch --skip-column-names -e \
    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '$database'"
}
[[ $(table_count) == 0 ]] || fail "$database에 이미 테이블이 있어요. 빈 DB에만 실행해요."

# schema.sql만 한 번 적용해요. 001~005는 schema.sql에 이미 들어 있어서 다시 돌리면 오류가 나요.
mysql_root "$database" < "$repo_root/docs/schema.sql"

# 006·007은 그 변경이 머지된 뒤 schema.sql에도 들어가요. schema.sql에 없는 경우에만 적용해요.
apply_if_missing() {
  local file=$1 table=$2 found
  [[ -f $repo_root/docs/sql/$file ]] || return 0
  found=$(mysql_root --batch --skip-column-names -e \
    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '$database' AND table_name = '$table'")
  if [[ $found == 0 ]]; then
    mysql_root "$database" < "$repo_root/docs/sql/$file"
    printf '적용: %s\n' "$file"
  else
    printf '건너뜀(schema.sql에 이미 있음): %s\n' "$file"
  fi
}
apply_if_missing 006-db-job-queue.sql password_reset_request
apply_if_missing 007-youtube-extraction-cache.sql youtube_extraction_cache

# 백업 전용 계정: 읽기 권한만 줘요. 비밀번호는 VM에서 만들고 이 VM의 0600 파일에만 둬요.
backup_cnf=$config_dir/mysql-backup.cnf
backup_password=$(od -An -tx1 -N32 /dev/urandom | tr -d ' \n')
mysql_root <<SQL
CREATE USER IF NOT EXISTS 'wayvi_backup'@'localhost' IDENTIFIED BY '$backup_password';
ALTER USER 'wayvi_backup'@'localhost' IDENTIFIED BY '$backup_password';
GRANT SELECT, SHOW VIEW, TRIGGER, LOCK TABLES ON \`$database\`.* TO 'wayvi_backup'@'localhost';
GRANT SHOW_ROUTINE ON *.* TO 'wayvi_backup'@'localhost';
SQL
temporary=$(mktemp "$config_dir/.mysql-backup.XXXXXX")
printf '[client]\nuser=wayvi_backup\npassword="%s"\n' "$backup_password" > "$temporary"
mv -f -- "$temporary" "$backup_cnf"

printf '초기화 완료: 테이블 %s개\n' "$(table_count)"
