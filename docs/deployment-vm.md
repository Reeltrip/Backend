# VM 한 대 배포 (앱 + MySQL)

GCP 리소스를 만드는 명령은 [gcp-setup-b.md](gcp-setup-b.md)에 있어요.

e2-small(2GB) GCE VM 하나에 앱 컨테이너와 MySQL 8.4 컨테이너를 같이 띄워요. Cloud SQL은 쓰지 않아요. 앞단은 호스트의 Caddy가 고정 IP로 HTTPS를 받아 `127.0.0.1:8080`으로 넘겨요.

이 문서의 스크립트는 VM 안에서만 실행해요. 고정 IP, 방화벽(80·443), 백업 버킷, Secret, 서비스 계정 권한 같은 GCP 리소스는 만들지 않아요. 미리 준비돼 있어야 해요.

## 구성

| 항목 | 값 | 파일 |
| --- | --- | --- |
| 앱 | `mem_limit`·`memswap_limit` 768m, `-Xmx448m -XX:MaxMetaspaceSize=192m -XX:+ExitOnOutOfMemoryError`, Tomcat 스레드 40 | [deploy/vm/compose.yml](../deploy/vm/compose.yml) |
| MySQL | `mysql:8.4`, `mem_limit` 384m, 버퍼 풀 128M, 연결 20개, `performance_schema` 끔, utf8mb4/utf8mb4_unicode_ci. 호스트에 포트를 열지 않아요 | 같은 파일 |
| DB 데이터 | `/var/lib/wayvi/mysql` (uid 999, 0700) | |
| DB 연결 | `DB_URL=jdbc:mysql://mysql:3306/reeltrip?serverTimezone=Asia/Seoul&characterEncoding=UTF-8`, `DB_USERNAME=reeltrip`. compose 네트워크라 호스트 이름은 서비스 이름 `mysql`이에요 | compose의 backend `environment` |
| HTTPS | Let's Encrypt IP 인증서(`shortlived`, 160시간) | [deploy/vm/Caddyfile](../deploy/vm/Caddyfile) |
| 설정 파일 | `/etc/wayvi/runtime.env`, `secrets.env`, `mysql.env`, `mysql-backup.cnf`, `backup.env` (모두 0600, 폴더 0700) | |
| 백업 | 매일 04:00 KST, Cloud Storage 버킷 | [scripts/vm/backup-mysql.sh](../scripts/vm/backup-mysql.sh), [deploy/vm/systemd](../deploy/vm/systemd) |

Cloud SQL 커넥터 의존성(`build.gradle`)은 그대로 뒀어요. 나중에 Cloud SQL로 옮기면 compose의 `DB_URL`만 Cloud SQL 주소로 바꾸면 돼요.

## Secret

`fetch-secrets.sh`는 8개를 받아 두 파일로 나눠 써요. backend는 `mysql.env`를 읽지 않아서 root 비밀번호가 앱 환경에 들어가지 않아요.

| 종류 | 이름 | 들어가는 파일 |
| --- | --- | --- |
| 자동 생성 | `DB_PASSWORD` (앱 DB 계정 `reeltrip`) | `secrets.env`의 `DB_PASSWORD`, `mysql.env`의 `MYSQL_PASSWORD` |
| 자동 생성 | `MYSQL_ROOT_PASSWORD` | `mysql.env`만 |
| 자동 생성 | `JWT_SECRET` | `secrets.env` |
| 자동 생성 | `YOUTUBE_API_KEY` | `secrets.env` |
| 주인이 값을 넣음 | `GEMINI_API_KEY`, `GOOGLE_MAPS_API_KEY`, `MAIL_USERNAME`, `MAIL_PASSWORD` | `secrets.env` |

- "자동 생성"은 사람이 값을 고르지 않고 만든다는 뜻이에요. 비밀번호·JWT 키는 무작위 값(예: `openssl rand -hex 32`)을 Secret에 바로 넣어요. `YOUTUBE_API_KEY`는 GCP API 키를 만들어 넣는 값이라 무작위 문자열이 아니에요. PR #106은 이 키를 "주인"이 발급한다고 적고 있어요.
- `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`는 영문·숫자 24자 이상만 받아요. MySQL 옵션 파일에 그대로 넣기 때문이에요.
- `YOUTUBE_API_KEY`는 지금 main 코드에서 읽지 않아요. PR #106이 머지되면 쓰여요. 이름은 그 PR 코드와 같아요.
- `DB_URL`, `DB_USERNAME`은 더 이상 Secret이 아니에요. compose에 고정했어요.
- 사용법:

```sh
sudo /opt/wayvi/scripts/vm/fetch-secrets.sh PROJECT_ID \
  DB_PASSWORD=시크릿이름:버전 MYSQL_ROOT_PASSWORD=시크릿이름:버전 JWT_SECRET=시크릿이름:버전 \
  YOUTUBE_API_KEY=시크릿이름:버전 GEMINI_API_KEY=시크릿이름:버전 GOOGLE_MAPS_API_KEY=시크릿이름:버전 \
  MAIL_USERNAME=시크릿이름:버전 MAIL_PASSWORD=시크릿이름:버전
```

### `MAPS_PERSIST_ENRICHMENT`

- 앱 기본값(`application.yml`)은 `true`, 2026-11-16 BE 2 결정도 `true`예요.
- [deploy/runtime.env.example](../deploy/runtime.env.example)(Cloud Run 예시)은 아직 `false`예요. 이 문서에서는 고치지 않았어요.
- VM에서는 `fetch-secrets.sh`가 실행될 때마다 `/etc/wayvi/runtime.env`에 `MAPS_PERSIST_ENRICHMENT=true`를 넣어요(다른 값이 있으면 바꿔요). VM용 예시는 [deploy/vm/runtime.env.example](../deploy/vm/runtime.env.example)이에요.

### `PLACES_COORDINATE_REFRESH_DAILY_LIMIT` (12-24 STO-05)

- 좌표 갱신 작업의 하루 Google 장소 상세 호출 한도예요. 앱 기본값은 2,000이지만 운영 Maps 프로젝트의 장소 상세 하루 할당량이 33건이라 VM은 `10`으로 둬요.
- 전달 경로: `/etc/wayvi/runtime.env` → [deploy/vm/compose.yml](../deploy/vm/compose.yml)의 backend `env_file` → 컨테이너 환경 변수 → `app.places.coordinate-refresh.daily-limit`.
- `bootstrap.sh`는 runtime.env가 없을 때만 예시를 복사해요. **이미 있는 VM은 `/etc/wayvi/runtime.env`에 `PLACES_COORDINATE_REFRESH_DAILY_LIMIT=10` 한 줄을 직접 더해야 해요.** 그다음 `deploy.sh`가 컨테이너를 다시 만들 때 읽어요. 확인: `sudo docker exec wayvi-backend-1 printenv PLACES_COORDINATE_REFRESH_DAILY_LIMIT`.
- 429(할당량 초과)를 받으면 작업이 스스로 다음 태평양 시간 자정까지 갱신을 멈춰요. 30일 지난 좌표 정리는 계속 돌아요.

## 처음 설정

1. VM에 레포를 `/opt/wayvi`로 받아요. systemd 유닛과 배포 워크플로가 이 경로를 써요.
2. `sudo /opt/wayvi/scripts/vm/bootstrap.sh 고정IP ACME알림이메일` (Debian 13 trixie)
   - 스왑 1.5GB(`/swapfile`), `vm.swappiness=10`
   - Docker(공식 apt 저장소, compose 플러그인), Caddy(공식 apt 저장소), Ops Agent(journald 로그 수집 설정 포함)
   - `/etc/wayvi`(0700), `/var/lib/wayvi/mysql`(uid 999, 0700), `/var/lib/wayvi/backups`(0700)
   - `/etc/caddy/Caddyfile`에 IP·이메일을 넣고 `caddy validate` 후 다시 읽어요
   - 백업 systemd 유닛 설치(켜지는 않아요)
   - root의 Docker가 Artifact Registry(`asia-northeast3-docker.pkg.dev`)에서 받을 수 있게 `gcloud auth configure-docker` 실행
3. `/etc/wayvi/runtime.env`의 `REPLACE_` 값(FE 주소, 사진 버킷)을 채우고, `deploy.sh`가 읽는 이미지 경로를 적어요.

```sh
printf 'asia-northeast3-docker.pkg.dev/%s/wayvi/backend\n' PROJECT_ID | sudo tee /etc/wayvi/image-repository >/dev/null
```
4. `fetch-secrets.sh` (위 사용법)
5. `sudo /opt/wayvi/scripts/vm/init-mysql.sh` — 아래 "빈 DB 초기화"
6. 백업 켜기:

```sh
printf 'BACKUP_BUCKET=%s\n' 백업버킷이름 | sudo tee /etc/wayvi/backup.env >/dev/null
sudo chmod 0600 /etc/wayvi/backup.env
sudo systemctl enable --now wayvi-backup.timer
sudo systemctl start wayvi-backup.service   # 한 번 바로 돌려 확인
journalctl -t wayvi-backup -n 5
```

7. GitHub Actions `Deploy production to VM`이 `deploy.sh sha256:…`로 앱을 띄워요.

## 빈 DB 초기화

`init-mysql.sh`가 아래를 차례로 해요. `reeltrip`에 테이블이 하나라도 있으면 아무것도 바꾸지 않고 멈춰요.

1. MySQL 컨테이너만 띄우고 healthy를 기다려요(처음 뜰 때 `reeltrip` DB와 앱 계정 `reeltrip`이 만들어져요).
2. [schema.sql](schema.sql)을 **딱 1번** 적용해요.
3. **001~005는 다시 돌리지 않아요.** schema.sql에 이미 들어 있어서 오류가 나요.
4. 006·007:
   - PR #104가 머지돼 있으면 `docs/sql/006-db-job-queue.sql`, PR #106이 머지돼 있으면 `007-youtube-extraction-cache.sql`이 있어요.
   - 두 PR은 schema.sql에도 같은 테이블을 넣어요. 그래서 스크립트는 그 테이블(`password_reset_request`, `youtube_extraction_cache`)이 **없을 때만** 파일을 적용하고, 있으면 건너뛰었다고 출력해요. schema.sql과 006을 둘 다 적용하면 칼럼 중복 오류가 나요.
5. 백업 전용 계정 `wayvi_backup@localhost`를 만들어요. 권한은 `reeltrip.*`의 `SELECT, SHOW VIEW, TRIGGER, LOCK TABLES`와 `SHOW_ROUTINE`뿐이에요. 비밀번호는 VM에서 무작위로 만들고 `/etc/wayvi/mysql-backup.cnf`(0600)에만 둬요.

## 앱 배포와 롤백

- `deploy.sh`는 `docker compose up -d --no-deps --no-build --pull never backend`로 **앱만** 바꿔요. MySQL 컨테이너는 다시 만들거나 재시작하지 않아요.
- MySQL이 healthy가 아니면 배포를 시작하지 않아요(`init-mysql.sh`를 먼저 실행).
- 새 이미지가 UP이 안 되면 직전 정상 이미지로 자동으로 되돌려요(기존 동작 그대로, 되돌릴 때도 `backend`만).
- MySQL 이미지·설정을 바꿀 때만 `init-mysql.sh`가 아니라 직접 `docker compose … up -d mysql`을 실행해요. 이때는 앱도 잠깐 DB 연결이 끊겨요.

## 백업

- `wayvi-backup.timer`가 매일 04:00(Asia/Seoul)에 `backup-mysql.sh`를 실행해요. VM이 꺼져 있었으면 켜진 뒤 한 번 돌아요(`Persistent=true`).
- 덤프: `mysqldump --single-transaction --quick --hex-blob --routines --triggers --set-gtid-purged=OFF --default-character-set=utf8mb4 --databases reeltrip | gzip`
  - `--no-tablespaces`를 더했어요. 테이블스페이스 정보를 덤프하려면 `PROCESS` 권한이 필요한데, 백업 계정에 그 권한을 주지 않으려고요. 우리 DB는 테이블스페이스를 따로 쓰지 않아요.
- 계정 정보는 표준 입력으로 컨테이너에 넘겨 컨테이너 안의 0600 임시 파일(`--defaults-extra-file`)에만 둬요. 명령줄·환경 변수에 비밀번호가 나오지 않아요.
- `gzip -t`와 마지막 줄 `-- Dump completed`를 확인한 뒤에만 파일을 남기고, `gcloud storage cp`로 `gs://$BACKUP_BUCKET/mysql/reeltrip-YYYYMMDDTHHMMSSZ.sql.gz`에 올려요. VM에는 최근 3개만 남겨요.
- 실패하면 0이 아닌 코드로 끝나고 journald에 `wayvi-backup FAILED (exit N)`를 남겨요(`SyslogIdentifier=wayvi-backup`).
- 버킷 보존 기간(수명 주기 규칙)은 버킷에서 정해요. 이 스크립트는 버킷의 옛 백업을 지우지 않아요.
- VM 서비스 계정에 백업 버킷의 `wayviBackupWriter`(`storage.objects.create`·`get`·`list`)가 있어야 해요. `roles/storage.objectCreator`만으로는 `gcloud storage cp`가 실패해요(올리기 전에 대상 확인 `get`과 버킷 조회 `list`를 해요).

## 복구

```sh
sudo /opt/wayvi/scripts/vm/restore-mysql.sh gs://백업버킷/mysql/reeltrip-YYYYMMDDTHHMMSSZ.sql.gz --yes
```

VM 서비스 계정은 백업 버킷에 사용자 지정 역할 `wayviBackupWriter`(`storage.objects.create`·`get`·`list`)를 가져서 VM에서 바로 내려받을 수 있어요. 삭제·덮어쓰기 권한은 없어요([gcp-setup-b.md](gcp-setup-b.md) 9단계).

순서는 이래요. **지금 DB 내용은 지워져요.**

1. 내려받기 (`gcloud storage cp`, 로컬 파일 경로도 받아요)
2. `gzip -t`와 `-- Dump completed`로 검사. 실패하면 DB를 건드리지 않고 멈춰요.
3. backend를 멈추고 `DROP DATABASE reeltrip` 후 덤프를 가져와요(root 계정).
4. 같은 backend 컨테이너를 다시 시작해요.
5. `/actuator/health`가 UP인지, 테이블마다 행 수(`COUNT(*)`)를 출력해요.

가져오기 중에 실패하면 backend는 멈춘 채로 둬요. 반쯤 들어간 DB로 앱이 돌지 않게 하려는 거예요. 원인을 고친 뒤 같은 명령을 다시 실행해요.

## DB 비밀번호를 바꿀 때

`MYSQL_PASSWORD`·`MYSQL_ROOT_PASSWORD`는 데이터 폴더가 비어 있을 때 한 번만 쓰여요. Secret만 바꾸면 MySQL 계정 비밀번호는 그대로예요. 먼저 MySQL에서 `ALTER USER`로 바꾼 뒤 새 Secret 버전으로 `fetch-secrets.sh`를 실행하고 앱을 다시 배포해요.

## 감시 기준 (Cloud Monitoring에서 따로 만들어야 해요)

| 대상 | 기준 | 하는 일 |
| --- | --- | --- |
| 메모리 | `MemAvailable` 256MB 미만이 10분 이어지거나, OOM이 1번이라도 나면 | e2-medium(4GB)으로 올려요 |
| 인증서 | 만료까지 2.5일 미만 | Caddy 갱신 실패를 확인해요 |
| 백업 | `wayvi-backup FAILED` 로그 1건 이상 | 로그를 보고 수동으로 다시 돌려요 |

- 메모리: Ops Agent `agent.googleapis.com/memory/bytes_used`의 `state=used`가 (전체 메모리 − 256MiB)를 넘는 것으로 근사해요. Ops Agent에는 `MemAvailable`과 똑같은 지표가 없어요.
- OOM 로그(journald): 커널 `Out of memory`·`oom-kill`, 컨테이너 한도 초과 `Memory cgroup out of memory`, JVM `Terminating due to java.lang.OutOfMemoryError`(ExitOnOutOfMemoryError)
- 인증서: `https://고정IP/actuator/health` HTTPS 업타임 체크의 `monitoring.googleapis.com/uptime_check/time_until_ssl_cert_expires` < 2.5일. Caddy는 `renewal_window_ratio 0.5`라 남은 기간 80시간(약 3.3일)에 갱신을 시작해요. 기본값(1/3)이면 약 53시간(2.2일)에 갱신해서 정상일 때도 2.5일 알림이 울려요.
- 백업 로그 필터 예: `jsonPayload.SYSLOG_IDENTIFIER="wayvi-backup" AND jsonPayload.MESSAGE:"wayvi-backup FAILED"`. 필드 이름은 Ops Agent journald 수집 결과로 확인이 필요해요.
- IP 인증서 발급에는 VM의 80·443 포트가 인터넷에 열려 있어야 해요(Let's Encrypt 검증).

## 로컬 측정 값 (2026-12-22)

Docker-in-Docker 컨테이너를 2GiB(`--memory 2g --memory-swap 2g`)로 묶고 그 안에서 이 compose를 띄워 쟀어요. 실제 e2-small에는 OS·Caddy·Ops Agent 메모리가 더 들어요.

| 시점 | backend | mysql |
| --- | --- | --- |
| 앱 기동 직후 | 380 MiB / 768 | 154 MiB / 384 |
| 평시(기동 70초 뒤, 요청 40번 후) | 408 MiB | 159 MiB |
| 최대(memory.peak) | 402 MiB (다시 띄운 컨테이너) | 226 MiB (복구 가져오기 중) |
