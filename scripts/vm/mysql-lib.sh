# init-mysql.sh, backup-mysql.sh, restore-mysql.sh가 같이 쓰는 함수예요. 직접 실행하지 않아요.
# shellcheck disable=SC2034 # 아래 값은 이 파일을 불러온 스크립트가 써요.
repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
config_dir=/etc/wayvi
state_dir=/var/lib/wayvi
database=reeltrip

fail() { printf '%s\n' "$1" >&2; exit 1; }

# mysql 서비스만 다뤄요. backend 이미지 값은 compose 파일 검사를 통과시키려는 자리표시자예요.
compose_mysql() {
  WAYVI_IMAGE=${WAYVI_IMAGE:-unused.invalid/backend} docker compose --env-file /dev/null \
    --project-name wayvi --file "$repo_root/deploy/vm/compose.yml" "$@"
}

wait_for_mysql() {
  local attempt container status
  for ((attempt = 0; attempt < 60; attempt++)); do
    container=$(compose_mysql ps -q mysql)
    if [[ -n $container ]]; then
      status=$(docker inspect --format '{{.State.Health.Status}}' "$container")
      [[ $status == healthy ]] && return 0
    fi
    sleep 3
  done
  return 1
}

# root 비밀번호는 컨테이너 안의 0600 임시 파일로만 넘겨요. 명령줄·호스트 파일에 남기지 않아요.
mysql_root() {
  compose_mysql exec -T mysql sh -c '
    umask 077
    cnf=$(mktemp)
    trap "rm -f \"$cnf\"" EXIT
    printf "[client]\nuser=root\npassword=\"%s\"\n" "$MYSQL_ROOT_PASSWORD" > "$cnf"
    mysql --defaults-extra-file="$cnf" --default-character-set=utf8mb4 "$@"
  ' mysql "$@"
}
