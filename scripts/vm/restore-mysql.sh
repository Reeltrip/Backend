#!/usr/bin/env bash
# 백업 하나로 reeltrip DB를 통째로 되돌려요. 지금 DB 내용은 지워져요. 절차는 docs/deployment-vm.md "복구"에 있어요.
set -euo pipefail
umask 077
source "$(dirname -- "$0")/mysql-lib.sh"

[[ $# -eq 2 && $2 == --yes ]] || fail '사용법: restore-mysql.sh gs://버킷/mysql/reeltrip-….sql.gz|로컬파일 --yes'
source_ref=$1

mkdir -p -- "$state_dir"
exec 9>"$state_dir/deploy.lock"
flock -n 9 || fail '다른 배포가 진행 중이에요.'

temporary=$(mktemp -d "$state_dir/.restore.XXXXXX")
trap 'rm -rf -- "$temporary"' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

# 1. 내려받기
dump="$temporary/dump.sql.gz"
if [[ $source_ref == gs://* ]]; then
  gcloud storage cp --quiet -- "$source_ref" "$dump"
else
  [[ -f $source_ref ]] || fail "백업 파일이 없어요: $source_ref"
  cp -- "$source_ref" "$dump"
fi

# 2. 검사: 압축이 온전하고 덤프가 끝까지 쓰였는지
gzip -t -- "$dump" || fail '압축 파일이 깨졌어요.'
[[ $(gzip -dc -- "$dump" | tail -n 1) == '-- Dump completed'* ]] || fail '덤프가 끝까지 쓰이지 않은 파일이에요.'

wait_for_mysql || fail 'MySQL이 healthy가 아니에요.'
backend=$(compose_mysql ps -a -q backend)
[[ -n $backend ]] || fail 'backend 컨테이너가 없어요. deploy.sh로 먼저 배포해 주세요.'

# 3. 가져오기: 쓰기가 섞이지 않게 앱을 멈추고, DB를 비운 뒤 덤프를 넣어요.
docker stop --time 60 "$backend" >/dev/null
mysql_root -e "DROP DATABASE IF EXISTS \`$database\`"
gzip -dc -- "$dump" | mysql_root

# 4. backend 재기동 (같은 이미지 그대로)
docker start "$backend" >/dev/null
healthy=false
for ((attempt = 0; attempt < 48; attempt++)); do
  if body=$(curl --noproxy '*' --fail --silent --max-time 2 http://127.0.0.1:8080/actuator/health) &&
    jq -e '.status == "UP"' >/dev/null 2>&1 <<< "$body"; then
    healthy=true
    break
  fi
  sleep 3
done
[[ $healthy == true ]] || fail '복구 뒤 backend 상태가 UP이 아니에요.'
printf '%s\n' '/actuator/health: UP'

# 5. 테이블 행 수 확인 (정확한 COUNT)
counts=$(mysql_root --batch --skip-column-names -e "
  SET SESSION group_concat_max_len = 65536;
  SELECT GROUP_CONCAT(CONCAT('SELECT ''', table_name, ''' AS table_name, COUNT(*) AS row_count FROM \`', table_name, '\`')
    SEPARATOR ' UNION ALL ')
    FROM information_schema.tables WHERE table_schema = '$database' AND table_type = 'BASE TABLE'")
[[ -n $counts && $counts != NULL ]] || fail '복구한 DB에 테이블이 없어요.'
mysql_root --table "$database" -e "$counts"
printf '복구 완료: %s\n' "$source_ref"
