#!/usr/bin/env bash
set -euo pipefail
umask 077

fail() { printf '%s\n' "$1" >&2; exit 1; }

# backend가 읽는 값(secrets.env)과 MySQL만 읽는 값(mysql.env)을 나눠 써요.
app_keys=(DB_PASSWORD JWT_SECRET YOUTUBE_API_KEY GEMINI_API_KEY GOOGLE_MAPS_API_KEY MAIL_USERNAME MAIL_PASSWORD)
keys=("${app_keys[@]}" MYSQL_ROOT_PASSWORD)
[[ $# -eq $((${#keys[@]} + 1)) ]] || fail "사용법: fetch-secrets.sh PROJECT_ID KEY=SECRET_ID:VERSION ... (${#keys[@]}개)"
project=$1
shift
pattern='^([A-Z_]+)=([A-Za-z0-9_-]+):([1-9][0-9]*)$'
declare -A secret_ids versions values
for ref in "$@"; do
  [[ $ref =~ $pattern ]] || fail '각 참조에 시크릿 이름과 숫자 버전이 필요해요.'
  key=${BASH_REMATCH[1]}
  [[ ! ${secret_ids[$key]+present} ]] || fail "중복된 환경 변수예요: $key"
  secret_ids[$key]=${BASH_REMATCH[2]}
  versions[$key]=${BASH_REMATCH[3]}
done
for key in "${keys[@]}"; do
  [[ ${secret_ids[$key]+present} ]] || fail "시크릿 참조가 필요해요: $key"
done

config_dir=/etc/wayvi
state_dir=/var/lib/wayvi
install -d -m 0700 -- "$config_dir"
mkdir -p -- "$state_dir"
exec 9>"$state_dir/deploy.lock"
flock -n 9 || fail '다른 배포 또는 시크릿 갱신이 진행 중이에요.'
[[ -f $config_dir/runtime.env ]] || fail "$config_dir/runtime.env가 없어요. bootstrap.sh를 먼저 실행해 주세요."
temporary=$(mktemp -d "$config_dir/.secrets.XXXXXX")
trap 'rm -rf -- "$temporary"' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

for key in "${keys[@]}"; do
  gcloud secrets versions access "${versions[$key]}" --project="$project" \
    --secret="${secret_ids[$key]}" --out-file="$temporary/value" --quiet
  # Compose env 파일에는 비어 있지 않은 한 줄 값만 써요.
  if IFS= read -r -d '' value < "$temporary/value" || [[ -z $value || $value == *[$'\r\n']* ]]; then
    fail "한 줄 환경 변수로 읽을 수 없는 시크릿이에요: $key"
  fi
  values[$key]=$value
done
# MySQL 옵션 파일에 따옴표로 넣기 때문에 DB 비밀번호는 영문·숫자만 받아요.
for key in DB_PASSWORD MYSQL_ROOT_PASSWORD; do
  [[ ${values[$key]} =~ ^[A-Za-z0-9]{24,}$ ]] || fail "$key는 영문·숫자 24자 이상이어야 해요."
done

for key in "${app_keys[@]}"; do
  printf '%s=%s\n' "$key" "${values[$key]}" >> "$temporary/env"
done
# MYSQL_PASSWORD는 compose의 MYSQL_USER(reeltrip)와 같이 첫 초기화 때만 계정을 만들어요.
printf 'MYSQL_ROOT_PASSWORD=%s\nMYSQL_PASSWORD=%s\n' \
  "${values[MYSQL_ROOT_PASSWORD]}" "${values[DB_PASSWORD]}" > "$temporary/mysql"
chmod 0600 "$temporary/env" "$temporary/mysql"

# VM은 Places 보강을 켠 채로 띄워요(2026-11-16 BE 2 결정). runtime.env에 다른 값이 있어도 true로 맞춰요.
grep -v '^MAPS_PERSIST_ENRICHMENT=' "$config_dir/runtime.env" > "$temporary/runtime" || true
printf 'MAPS_PERSIST_ENRICHMENT=true\n' >> "$temporary/runtime"
chmod 0600 "$temporary/runtime"

mv -f -- "$temporary/env" "$config_dir/secrets.env"
mv -f -- "$temporary/mysql" "$config_dir/mysql.env"
mv -f -- "$temporary/runtime" "$config_dir/runtime.env"
