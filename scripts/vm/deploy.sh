#!/usr/bin/env bash
set -euo pipefail
umask 077

fail() { printf '%s\n' "$1" >&2; exit 1; }

digest_pattern='^sha256:[a-f0-9]{64}$'
[[ $# -eq 1 && $1 =~ $digest_pattern ]] || fail '사용법: deploy.sh sha256:<digest>'
digest=$1
repo_root=$(cd -- "$(dirname -- "$0")/../.." && pwd)
config_dir=/etc/wayvi
state_dir=/var/lib/wayvi
state_file="$state_dir/digests"
read -r repository < "$config_dir/image-repository"
[[ $repository =~ ^asia-northeast3-docker\.pkg\.dev/[a-z0-9-]+/[a-z0-9._-]+/backend$ ]] ||
  fail 'image-repository에 서울 Artifact Registry의 backend 이미지 경로가 필요해요.'

mkdir -p -- "$state_dir"
exec 9>"$state_dir/deploy.lock"
flock -n 9 || fail '다른 배포가 진행 중이에요.'

current=''
previous=''
if [[ -f $state_file ]]; then
  { read -r current; read -r previous; } < "$state_file" || fail '배포 상태 파일을 읽을 수 없어요.'
  [[ $current =~ $digest_pattern && ( -z $previous || $previous =~ $digest_pattern ) ]] ||
    fail '배포 상태 파일에 올바른 다이제스트가 필요해요.'
fi

compose() {
  local ref=$1
  shift
  WAYVI_IMAGE="$repository@$ref" docker compose --env-file /dev/null --project-name wayvi \
    --file "$repo_root/deploy/vm/compose.yml" "$@"
}

wait_for_health() {
  local attempt body
  for ((attempt = 0; attempt < 48; attempt++)); do
    if body=$(curl --noproxy '*' --fail --silent --max-time 2 http://127.0.0.1:8080/actuator/health) &&
      jq -e '.status == "UP"' >/dev/null 2>&1 <<< "$body"; then
      return 0
    fi
    sleep 3
  done
  return 1
}

# 새 이미지와 복구에 쓸 이미지가 준비된 뒤 컨테이너를 교체해요.
compose "$digest" config --quiet
# 앱만 바꾸고 MySQL은 건드리지 않아요. MySQL은 init-mysql.sh로 먼저 띄워 둬요.
mysql_container=$(compose "$digest" ps -q mysql)
[[ -n $mysql_container && $(docker inspect --format '{{.State.Health.Status}}' "$mysql_container") == healthy ]] ||
  fail 'MySQL이 healthy가 아니에요. init-mysql.sh로 먼저 띄워 주세요.'
# bootstrap.sh가 root에 Artifact Registry 인증을 걸어 둬야 받을 수 있어요.
jq -e '.credHelpers["asia-northeast3-docker.pkg.dev"] == "gcloud"' /root/.docker/config.json >/dev/null 2>&1 ||
  fail '/root/.docker/config.json에 Artifact Registry 인증이 없어요. bootstrap.sh를 sudo로 다시 실행해 주세요.'
docker pull "$repository@$digest"
if [[ -n $current ]] && ! docker image inspect "$repository@$current" >/dev/null 2>&1; then
  docker pull "$repository@$current"
fi

pending=$(mktemp "$state_dir/digests.XXXXXX")
restore=false
finish() {
  local status=$?
  trap - EXIT
  trap '' INT TERM HUP
  if [[ $restore == true && -f $pending ]]; then
    if [[ -n $current ]]; then
      if compose "$current" up -d --no-deps --no-build --pull never backend && wait_for_health; then
        printf '%s\n' '배포 실패 후 직전 정상 이미지를 복구했어요.' >&2
      else
        printf '%s\n' '배포와 복구 모두 실패했어요. VM에서 컨테이너 상태를 확인해 주세요.' >&2
      fi
    elif ! compose "$digest" rm --stop --force backend; then
      printf '%s\n' '첫 배포 컨테이너 정리에 실패했어요. VM에서 확인해 주세요.' >&2
    fi
  fi
  rm -f -- "$pending"
  exit "$status"
}
trap finish EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ $digest != "$current" ]]; then
  previous=$current
fi
printf '%s\n%s\n' "$digest" "$previous" > "$pending"
restore=true
compose "$digest" up -d --no-deps --no-build --pull never backend
wait_for_health || fail '새 컨테이너의 상태가 UP이 아니에요.'
mv -f -- "$pending" "$state_file"
restore=false
printf '배포 완료: %s\n' "$digest"
