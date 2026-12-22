#!/usr/bin/env bash
set -euo pipefail
umask 077

fail() { printf '%s\n' "$1" >&2; exit 1; }

keys=(DB_URL DB_USERNAME DB_PASSWORD JWT_SECRET GEMINI_API_KEY GOOGLE_MAPS_API_KEY MAIL_USERNAME MAIL_PASSWORD)
[[ $# -eq 9 ]] || fail '사용법: fetch-secrets.sh PROJECT_ID KEY=SECRET_ID:VERSION ... (8개)'
project=$1
shift
pattern='^([A-Z_]+)=([A-Za-z0-9_-]+):([1-9][0-9]*)$'
declare -A secret_ids versions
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
  printf '%s=%s\n' "$key" "$value" >> "$temporary/env"
done
chmod 0600 "$temporary/env"
mv -f -- "$temporary/env" "$config_dir/secrets.env"
