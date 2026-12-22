#!/usr/bin/env bash
# 새 VM(Debian 13 trixie)에서 한 번 실행해요. 레포는 /opt/wayvi에 받아 둔 상태여야 해요.
# 여러 번 실행해도 이미 된 단계는 그대로 둬요. GCP 리소스(방화벽·버킷·Secret)는 만들지 않아요.
set -euo pipefail
umask 022

fail() { printf '%s\n' "$1" >&2; exit 1; }

[[ $# -eq 2 ]] || fail '사용법: bootstrap.sh 고정_IP ACME_알림_이메일'
static_ip=$1
acme_email=$2
[[ $static_ip =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] || fail '고정 IP는 IPv4 주소여야 해요.'
[[ $acme_email =~ ^[^@[:space:]]+@[^@[:space:]]+$ ]] || fail '이메일 형식이 아니에요.'
[[ $EUID -eq 0 ]] || fail 'root로 실행해 주세요.'
repo_root=$(cd -- "$(dirname -- "$0")/../.." && pwd)
[[ $repo_root == /opt/wayvi ]] || fail '레포를 /opt/wayvi에 두고 실행해 주세요(systemd 유닛·배포 워크플로가 이 경로를 써요).'
source /etc/os-release
[[ $ID == debian && $VERSION_ID == 13 ]] || fail 'Debian 13(trixie) 기준 스크립트예요.'

# 1. 스왑 1.5GB, swappiness 10: 메모리가 잠깐 넘칠 때 OOM 대신 스왑으로 버티되 평소에는 거의 쓰지 않게 해요.
if ! grep -qx /swapfile < <(swapon --show=NAME --noheadings); then
  [[ -f /swapfile ]] || { fallocate -l 1536M /swapfile; chmod 0600 /swapfile; mkswap /swapfile; }
  swapon /swapfile
fi
grep -q '^/swapfile ' /etc/fstab || printf '/swapfile none swap sw 0 0\n' >> /etc/fstab
printf 'vm.swappiness=10\n' > /etc/sysctl.d/90-wayvi.conf
sysctl --quiet --load /etc/sysctl.d/90-wayvi.conf

# 2. Docker (공식 apt 저장소, compose 플러그인 포함)
apt-get update
apt-get install -y ca-certificates curl gnupg jq debian-keyring debian-archive-keyring
install -d -m 0755 /etc/apt/keyrings
if [[ ! -f /etc/apt/keyrings/docker.asc ]]; then
  curl -fsSL https://download.docker.com/linux/debian/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
fi
printf 'deb [arch=%s signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/debian %s stable\n' \
  "$(dpkg --print-architecture)" "$VERSION_CODENAME" > /etc/apt/sources.list.d/docker.list

# 3. Caddy (공식 apt 저장소). IP 인증서 profile 설정은 2.10 이상이 필요해요.
if [[ ! -f /usr/share/keyrings/caddy-stable-archive-keyring.gpg ]]; then
  curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/gpg.key |
    gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
fi
curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt -o /etc/apt/sources.list.d/caddy-stable.list
apt-get update
apt-get install -y docker-ce docker-ce-cli containerd.io docker-compose-plugin caddy
systemctl enable --now docker
# deploy-vm.yml은 `sudo -n deploy.sh`로 부르고, sudo는 HOME을 /root로 바꿔요. 그래서 docker pull은 root의
# /root/.docker/config.json을 읽어요. sudo -E 등으로 HOME이 넘어와도 같은 곳에 쓰도록 HOME을 고정해요.
# 인증은 VM 서비스 계정이에요(Debian 13 이미지에 gcloud와 docker-credential-gcloud가 /usr/bin에 있어요).
HOME=/root gcloud auth configure-docker asia-northeast3-docker.pkg.dev --quiet

# 4. Ops Agent: 메모리 지표와 journald 로그(백업 실패·OOM)를 Cloud Monitoring/Logging으로 보내요.
if ! dpkg -s google-cloud-ops-agent >/dev/null 2>&1; then
  curl -fsSL https://dl.google.com/cloudagents/add-google-cloud-ops-agent-repo.sh -o /tmp/add-ops-agent-repo.sh
  bash /tmp/add-ops-agent-repo.sh --also-install
  rm -f /tmp/add-ops-agent-repo.sh
fi
install -m 0644 "$repo_root/deploy/vm/ops-agent.yaml" /etc/google-cloud-ops-agent/config.yaml
systemctl restart google-cloud-ops-agent

# 5. 디렉터리와 권한. MySQL 데이터는 컨테이너의 mysql 사용자(uid 999)만 읽어요.
install -d -m 0700 -o root -g root /etc/wayvi
install -d -m 0755 -o root -g root /var/lib/wayvi
install -d -m 0700 -o 999 -g 999 /var/lib/wayvi/mysql
install -d -m 0700 -o root -g root /var/lib/wayvi/backups
[[ -f /etc/wayvi/runtime.env ]] || install -m 0600 "$repo_root/deploy/vm/runtime.env.example" /etc/wayvi/runtime.env

# 6. Caddy 설정
sed -e "s/REPLACE_STATIC_IP/$static_ip/g" -e "s/REPLACE_ACME_EMAIL/$acme_email/g" \
  "$repo_root/deploy/vm/Caddyfile" > /etc/caddy/Caddyfile
caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
systemctl reload-or-restart caddy

# 7. 백업 타이머는 설치만 해요. backup.env와 init-mysql.sh가 끝난 뒤 켜요(docs/deployment-vm.md).
install -m 0644 "$repo_root/deploy/vm/systemd/wayvi-backup.service" "$repo_root/deploy/vm/systemd/wayvi-backup.timer" \
  /etc/systemd/system/
systemctl daemon-reload

printf '%s\n' '초기 설정 완료. 다음: runtime.env의 REPLACE_ 값 채우기 → fetch-secrets.sh → init-mysql.sh → deploy.sh'
