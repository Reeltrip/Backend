# #14 비밀번호 재설정 (S0-1a)

2026-11-16 최신 main의 #64 SMTP·가입과 기존 인증 테이블을 재사용해요. 새 의존성·운영 Secret은 없어요. 2026-11-28에 요청 접수 테이블 `password_reset_request`를 더했어요(아래 "DB 작업 큐").

## API와 메일

- `POST /auth/password-reset`에 email을 보내면 빈 200이에요. 형식 오류는 400 INVALID_INPUT, 같은 IP 분당 5회 초과는 429 PASSWORD_RESET_TOO_FREQUENT예요. 가입 여부·60초 내 재요청·SMTP 실패는 같은 200으로 처리해요. 요청은 회원 조회 없이 INSERT 한 번으로 접수해 계정 조회·SMTP 시간이 응답에 드러나지 않게 해요.
- 메일 작업자는 인스턴스당 스레드 1개로 한 통씩 보내요. 상태·재발송 제한은 DB에 둬요. 재시작해도 접수한 요청은 다음 서버가 보내요.
- 토큰은 무작위 32바이트의 URL-safe 문자열(43자)이고 DB에는 SHA-256 64자만 있어요. 발급 후 30분, 60초 뒤 재발급하면 메일을 보낸 뒤 이전 링크를 무효로 해요. SMTP 실패 시 새 토큰만 지워 이전 링크를 살려요.
- 링크는 기존 명세의 `${SHARE_BASE_URL}/password-reset?token=...`예요. 기존 MAIL_USERNAME / MAIL_PASSWORD / MAIL_FROM과 5초 SMTP 접속·읽기·쓰기 제한을 재사용해요. **prod의 SHARE_BASE_URL은 실제 공개 HTTPS FE 주소여야 해요.** 미설정 localhost·HTTP·userinfo·query·fragment가 있는 설정이면 재설정 메일을 보내지 않아요. Cloud Run 설정을 이 PR에서 바꾸지 않아요.
- FE는 링크의 token을 꺼내 **본문**으로 `POST /auth/password-reset/verify`에 보내요. maskedEmail / expiresAt을 받고 확인만으로 소비하지 않아요. 잘못된·교체된·사용한 토큰은 INVALID_RESET_TOKEN, 30분 경계부터 RESET_TOKEN_EXPIRED예요.
- `POST /auth/password-reset/confirm`에 token / newPassword를 보내면 성공 204예요. 가입과 같은 영문·숫자 포함 8자 이상, UTF-8 최대 72바이트 규칙을 써요. 비밀번호 확인은 FE에서 비교해요. 자동 로그인하지 않아요.

요청·성공 응답은 no-store예요. 원문 토큰·비밀번호·받는 주소를 로그에 넣지 않아요. SMTP 예외 메시지와 DTO toString에도 숨겨요. FE 재설정 화면에는 외부 분석 도구를 넣지 말고 Referrer-Policy: no-referrer를 적용하고 토큰을 읽은 뒤 주소 기록을 지우는 방식을 검토해요. 화면 주소와 성공·만료 안내의 FE 연동은 아직 확인이 필요해요.

## 동시 요청과 세션

회원→토큰 순서로 잠가 비밀번호 BCrypt 변경·토큰 1회 소비·그 회원의 모든 refresh 삭제를 원자적으로 처리해요. 로그인도 회원 잠금 안에서 검사·발급하고, refresh도 회원→refresh 순서로 잠가요. 이전 비밀번호로 검사한 로그인이 reset 뒤 refresh를 발급하거나, 회전된 refresh가 삭제에서 빠지는 일을 막아요.

MySQL REPEATABLE READ에서 이전 조회 스냅샷이 있어도 새로 발급된 refresh를 지우도록 bulk DELETE를 사용해요. 다른 회원 refresh는 유지해요. 이미 발급된 access JWT는 기존 최대 30분 만료까지 유효할 수 있어요. 이번 계약은 refresh 폐기이며 access 즉시 차단을 위한 DB·JWT 버전 변경은 없어요.

## 검증과 배포 뒤 확인

- PasswordResetApiTest: 비동기 접수200, verify 반복·미소비, confirm204·재사용 거부, 만료·60초 경계, 교체·SMTP rollback, 이전 비밀번호·본인 refresh 폐기·다른 회원 유지, 비밀번호 규칙·로그 숨김.
- PasswordResetSmtpTest / PasswordResetDispatcherTest / PasswordResetQueueTest: 실제 SMTP 대신 고정 메일 송신기로 링크·발신 이름·예외 숨김·신뢰한 FE 주소, 접수 뒤 깨우기, 미가입 주소의 같은 저장, 처리 직후·30분 뒤 이메일 지우기, SMTP 재시도를 검증해요.
- PasswordResetMySqlTest: 실제 HTTP 흐름, 동시 소비 1회, 동시 발송 1회, 이전 스냅샷 뒤 로그인에서 발급된 refresh까지 폐기되는지 확인해요. 루프백의 일회용 reeltrip_issue14 DB에서만 실행해요.
- PR CI에 일회용 MySQL 8 서비스를 추가해 모든 기존 선택 MySQL 테스트와 수동 schema.sql을 확인해요. 기본 H2와 Docker 검증도 유지해요. Windows 재현은 scripts/test-mysql.ps1을 사용할 수 있어요.

다른 BE 리뷰·병합 후 기존 자동 배포가 끝나면 실제 FE 주소·본인 테스트 이메일로 요청200→메일 수신→verify200→confirm204→이전 refresh401→새 비밀번호 로그인200을 확인해요. 이번 작업에서는 실제 수신자에게 메일을 보내거나 운영 비밀번호·데이터를 바꾸지 않았어요.

공식 보안 근거: [OWASP Forgot Password](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html), 2026-11-16 확인. 기존 요청·응답은 [api-spec.md](api-spec.md), 재현은 [password-reset.http](password-reset.http)에 있어요.

## DB 작업 큐와 IP 제한 (2026-11-28)

- 접수: 200 전에 `password_reset_request`에 (email, PENDING, 접수 시각)을 커밋해요. 가입 안 된 주소도 똑같이 저장하고 요청 단계에서 회원을 조회하지 않아요. DDL은 [sql/006-db-job-queue.sql](sql/006-db-job-queue.sql).
- 작업자(`PasswordResetWorker`): 짧은 트랜잭션에서 `FOR UPDATE SKIP LOCKED`로 한 건을 집고 임대 2분·시도+1을 커밋해요. 그 뒤 회원 확인·60초 제한·토큰 발급을 짧은 트랜잭션으로 커밋하고, SMTP는 트랜잭션 밖에서 보내요. 보내고 나면 이전 링크를 지우고 요청을 DONE으로 바꾸며 이메일 원문을 비워요. 가입 안 된 주소도 DONE(원문 비움)이고 메일은 보내지 않아요.
- SMTP 실패는 30초 → 2분 뒤 다시 보내고, 세 번째도 실패하면 FAILED(원문 비움)예요. 접수 30분이 지나도록 못 보낸 요청은 보내지 않고 EXPIRED(원문 비움)로 바꿔요. 처리 중(임대 중)인 행은 건드리지 않아요. 끝낸 행(DONE·FAILED·EXPIRED)은 접수 하루 뒤 지워요.
- SMTP가 받은 직후 서버가 죽으면 임대가 끝난 뒤 다시 보내 메일이 두 번 갈 수 있어요. 두 번째 메일이 오면 첫 링크는 무효예요.
- IP 제한(`PasswordResetRateLimiter`): 분당 5회(`PASSWORD_RESET_IP_LIMIT_PER_MINUTE`), 서버 메모리 카운터예요. 판정 IP가 모두 같게 나오면 이 값을 크게 올려 바로 꺼요. 인스턴스마다 따로 세서 인스턴스 N개면 최대 N배이고, 재시작하면 처음부터 세요.
  - 배포 직후 `LOGGING_LEVEL_PASSWORDRESET_CLIENTIP=DEBUG`로 두 네트워크에서 재설정 요청을 보내 `Password reset client IP` 로그를 비교해요. 확인이 끝나면 DEBUG 설정을 제거해요.
  - 클라이언트 IP는 X-Forwarded-For의 **오른쪽 끝에서** `PASSWORD_RESET_TRUSTED_PROXY_HOPS`(기본 1)번째 값이에요. 맨 앞 값은 클라이언트가 마음대로 넣을 수 있어서 쓰지 않아요. 헤더가 없으면 접속 주소예요.
  - Cloud Run은 본 주소를 오른쪽 끝에 붙여요(공식 문서가 아니라 커뮤니티 실험으로 확인, 운영에서 확인 필요). Caddy `reverse_proxy`는 기본(`trusted_proxies` 없음)에서 받은 헤더를 버리고 접속 주소 하나만 넣어요. 둘 다 1이에요.
  - Cloud Run 앞에 외부 HTTPS 부하 분산기를 두면 `<클라이언트>, <부하 분산기>`로 두 개가 붙어 2로 바꿔야 해요. VM에서는 앱 포트를 Caddy만 접속하게(127.0.0.1) 막아야 해요. 앱에 바로 접속할 수 있으면 헤더를 꾸며 제한을 피할 수 있어요.
