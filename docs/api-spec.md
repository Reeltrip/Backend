# Wayvi API 명세 (BE 규칙 문서 기준)

- 수정일: 2026-11-12 (이메일 인증·비밀번호 찾기 보강, 담당 표시)
- 기준: `ReelTrip-BE-AGENTS.md`의 API 규칙과 화면별 API 초안. 주소·필드 이름·상태 값·에러 코드는 그 문서를 그대로 따랐습니다.
- 담당: 전체 목록의 "담당" 열. 나눈 기준과 일정은 [work-split.md](work-split.md)에 있습니다.
- Figma 디자인(Figma 디자인, 2026-11-10)을 보고 바꾼 곳은 맨 아래 "Figma 디자인을 보고 바꾼 것"에 모았습니다.
- 상태: 초안입니다. 형식은 금요일 전체 회의에서 FE와 확정합니다.
- ERD: [erd.md](erd.md)
- 2026-11-14: BE1 API 15개의 별도 가짜 서버와 호출 예시는 [api-mock.md](api-mock.md)에 있어요. FE 합의 전 항목을 구분했으며 운영 API 구현 완료를 뜻하지 않아요.

## 공통 규칙

| 항목 | 규칙 |
| --- | --- |
| 주소 | 명사 복수형, 소문자, 하이픈. 접두사(`/api` 등)는 문서에 없어 붙이지 않았습니다 |
| 인증 | `Authorization: Bearer {accessToken}`. `/auth/**`, 읽기 전용 공유 계획 조회, `/actuator/health`, Swagger 문서만 로그인 없이 열림 |
| Swagger | `/swagger-ui/index.html`(화면), `/v3/api-docs`(OpenAPI JSON). "Authorize"에 액세스 토큰을 넣으면 그대로 호출해 볼 수 있음. 로컬·배포 모두 켜져 있고 `SWAGGER_ENABLED=false`면 꺼짐 (2026-11-14) |
| 필드 | 카멜 케이스. PK는 `placeId`처럼 도메인명을 붙임. 목록은 `places`, `plans`처럼 `{도메인명}s` |
| Enum | `.name()` 값 그대로: `"category": "FOOD"`, `"status": "DRAFT"` |
| 페이지 | `page`(0부터), `size`, `sortType` |
| 날짜 | `"2026-11-14"`, 날짜·시간은 `"2026-11-14T10:24:00+09:00"` |
| 가격 | `"priceText": "¥960~980"`. 화면에 그대로 보여 주는 문구 하나(50자). BE 규칙 문서의 `{ amount, currency, isFrom }`과 달라 FE 합의가 필요합니다 |
| 성공 응답 | 데이터를 그대로 내려줌. 감싸는 껍데기 없음 |
| 실패 응답 | `{ "code": "DUPLICATE_EMAIL", "message": "이미 가입된 이메일이에요. 로그인해 주세요." }` |

| 상태 코드 | 쓰는 경우 |
| --- | --- |
| `200` | 조회·수정 성공 |
| `201` | 만들기 성공 |
| `202` | 링크 분석을 시작함 |
| `204` | 삭제 성공 |
| `400` | 요청 값이 잘못됨 |
| `401` | 로그인 안 함, 토큰 만료 |
| `403` | 읽기 전용으로 공유받은 계획을 고치려 함 |
| `404` | 대상이 없거나 다른 사람의 카드·계획 |
| `409` | 이미 가입된 이메일 |
| `429` | 인증번호를 너무 자주 요청함 |
| `500` | 서버 오류, 메일 발송 실패 |

| code | message | 화면 |
| --- | --- | --- |
| `DUPLICATE_EMAIL` | 이미 가입된 이메일이에요. 로그인해 주세요. | S0-1b |
| `INVALID_EMAIL_CODE` | 인증번호를 다시 확인해 주세요. | S0-1b |
| `EMAIL_CODE_EXPIRED` | 인증 시간이 지났어요. | S0-1b |
| `EMAIL_CODE_TOO_FREQUENT` | 잠시 후 다시 받아 주세요. (제안) | S0-1b |
| `EMAIL_CODE_ATTEMPTS_EXCEEDED` | 인증번호를 다시 받아 주세요. (제안) | S0-1b |
| `EMAIL_NOT_VERIFIED` | 이메일 인증을 먼저 해 주세요. (제안) | S0-1b |
| `INVALID_PASSWORD_FORMAT` | 영문·숫자 포함 8자 이상으로 입력해 주세요. (제안) | S0-1b, 비밀번호 재설정 |
| `MAIL_SEND_FAILED` | 메일을 보내지 못했어요. 잠시 후 다시 시도해 주세요. (제안) | S0-1b |
| `INVALID_RESET_TOKEN` | 링크가 올바르지 않거나 이미 사용됐어요. (제안) | 비밀번호 재설정 |
| `RESET_TOKEN_EXPIRED` | 링크 유효시간이 지났어요. 비밀번호 찾기를 다시 해 주세요. (제안) | 비밀번호 재설정 |
| `PASSWORD_RESET_TOO_FREQUENT` | 요청이 많아요. 잠시 후 다시 시도해 주세요. (제안, 429) | 비밀번호 찾기 (같은 IP 분당 5회 초과) |
| `INVALID_INPUT` | 입력한 내용을 다시 확인해 주세요. (제안) | 공통 |
| `INVALID_LOGIN` | 이메일 또는 비밀번호를 확인해주세요 | S0-1a |
| `SOURCE_FETCH_FAILED` | 링크가 비공개이거나 지원하지 않는 형식일 수 있어요. | S1-3 |
| `AI_NO_PLACE_FOUND` | 링크에서 장소 이름을 찾지 못했어요. 가게 이름이 나온 링크를 넣어 주세요. (제안, 링크별 실패 이유) | S1-3 |
| `SOURCE_NOT_FOUND` | 수집 내역을 찾을 수 없어요. (제안) | S1-2, S1-3 |
| `INVALID_PLAN_PERIOD` | 여행 기간을 다시 확인해주세요 | S4-1 |
| `ROUTE_NOT_FOUND` | 경로 정보를 불러오지 못했어요 | S4-7a |
| `PLAN_FORBIDDEN` | 이 계획을 볼 수 있는 권한이 없어요. | S4-8 |
| `PLACE_NOT_FOUND` | (문구 미정) | S3-2 |
| `SOURCE_UNLISTED` | 일부 공개 영상은 분석할 수 없어요 | S1-3 (링크별 실패 이유, 12-21 COL-03) |
| `UNSUPPORTED_SOURCE` | 아직 지원하지 않는 링크예요 | S1-2 (400, 12-21 COL-02) |
| `DUPLICATE_SOURCE` | 이미 저장된 링크예요 | S1-2·S1-3 (링크별 실패 이유, 모두 중복이면 409, 12-21 COL-06) |
| `DAILY_ANALYSIS_LIMIT_EXCEEDED` | 오늘 분석할 수 있는 링크를 다 썼어요. 내일 다시 시도해 주세요. (제안, 429) | S1-2 (12-21 COL-07) |
| `PLACE_DETAILS_FAILED` | 장소 정보를 불러오지 못했어요. (제안, 502) | S3-2 카드 보기 (12-24 STO-05) |
| `PLACE_DETAILS_TOO_FREQUENT` | 장소 정보를 너무 자주 불러왔어요. 잠시 후 다시 시도해 주세요. (제안, 429) | S3-2 카드 보기 (12-24 STO-05) |
| `SHARE_LINK_DISABLED` | 공유가 꺼진 링크예요. (제안, 404) | 공유 링크 열기 (12-21 SHR-02) |

## 전체 목록

| 영역 | 메서드 | 주소 | 내용 | 화면 | 담당 |
| --- | --- | --- | --- | --- | --- |
| 인증 | POST | `/auth/email-codes` | 6자리 인증번호 발송 | S0-1b | BE 1 |
| 인증 | POST | `/auth/email-codes/verify` | 인증번호 확인 | S0-1b | BE 1 |
| 인증 | POST | `/auth/signup` | 가입 후 바로 로그인 토큰 발급 | S0-1b | BE 1 |
| 인증 | POST | `/auth/login` | 로그인 | S0-1a | BE 1 |
| 인증 | POST | `/auth/refresh` | 토큰 재발급 | S0-1a | BE 1 |
| 인증 | POST | `/auth/logout` | 지금 로그인의 리프레시 토큰 폐기 (#79) | 마이페이지 | BE 1 |
| 인증 | POST | `/auth/password-reset` | 비밀번호 찾기: 재설정 링크 메일 발송 | S0-1a | BE 1 |
| 인증 | POST | `/auth/password-reset/verify` | 재설정 링크가 쓸 수 있는지 확인 (추가) | 디자인 없음 | BE 1 |
| 인증 | POST | `/auth/password-reset/confirm` | 새 비밀번호 저장 (추가) | 디자인 없음 | BE 1 |
| 회원 | GET | `/users/me` | 닉네임, 보관함 카드 수, 여행목록 수, 프로필 사진 | S0-2, 마이페이지 | BE 1 |
| 회원 | PATCH | `/users/me` | 닉네임·프로필 사진 수정 (#79) | 마이페이지 | BE 1 |
| 회원 | DELETE | `/users/me` | 회원 탈퇴 (12-21 STO-06) | 마이페이지 | BE 2 |
| 회원 | POST | `/inquiries` | 1:1 문의 접수 (#79) | 마이페이지 | BE 1 |
| 링크 | GET | `/sources` | 최근 수집 내역 (Figma 반영) | Figma 링크 홈 | BE 1 |
| 링크 | POST | `/sources` | 여러 링크를 한 번에 분석 시작 | S1-2 | BE 1 |
| 링크 | GET | `/sources/{sourceId}` | 링크별 상태와 카드 초안 | S1-2, S1-3 | BE 1 |
| 카드 | POST | `/places` | 카드 저장(여러 장). 직접 추가도 같은 주소 | S2-1, S3-3 | BE 2 |
| 카드 | GET | `/places` | 보관함 목록, 카테고리별 개수 포함 | S3-1 | BE 2 |
| 카드 | GET | `/places/{placeId}` | 카드 상세 | S3-2 | BE 2 |
| 카드 | PATCH | `/places/{placeId}` | 카드 수정 | S2-2, S3-2 | BE 2 |
| 카드 | DELETE | `/places/{placeId}` | 카드 삭제 → 휴지통으로 (2026-11-15 변경) | S3-2 | BE 2 |
| 카드 | GET | `/places/trash` | 휴지통 목록 (2026-11-15 추가) | Figma 3-3 | BE 2 |
| 카드 | POST | `/places/trash/restore` | 휴지통에서 복구 (2026-11-15 추가) | Figma 3-3 | BE 2 |
| 카드 | DELETE | `/places/trash?placeIds=` | 휴지통에서 완전 삭제 (2026-11-15 추가) | Figma 3-3 | BE 2 |
| 사진 | POST | `/images` | 사진 올리기 → Cloud Storage 주소 | S2-2, S3-3 | BE 1 |
| 장소 검색 | GET | `/place-search` | 이름 → 현지 주소·좌표·사진 | S3-3 | BE 1 |
| 장소 사진 | GET | `/place-photos` | 검색한 장소의 Google 사진 주소·출처 (저장 안 함) | S4-3 | BE 2 |
| 계획 | GET | `/plans` | 작성 중인 계획, 내 계획, 공유받은 계획 | S4-0, S5-1 | BE 2 |
| 계획 | POST | `/plans` | 여행명·기간·장소로 생성, 일자 자동 생성 | S4-1, S4-2 | BE 2 |
| 계획 | GET | `/plans/{planId}` | 일자별 노드·플랜B·숙소 | S4-7 | BE 2 |
| 계획 | PATCH | `/plans/{planId}` | 여행명·기간·장소 수정 (Figma 반영) | Figma 계획 편집 | BE 2 |
| 계획 | DELETE | `/plans/{planId}` | 계획 삭제 | S5-1 | BE 2 |
| 계획 | PUT | `/plans/{planId}/stays` | 고른 숙소 카드 목록 | S4-3 | BE 2 |
| 계획 | PUT | `/plans/{planId}/days/{dayNumber}/areas` | 그 날 둘러볼 구역 이름 목록 | S4-4 | BE 2 |
| 계획 | PUT | `/plans/{planId}/days/{dayNumber}` | 확정한 노드 순서, 플랜B, 완성 여부 | S4-5 | BE 2 |
| 계획 | PATCH | `/plans/{planId}/days/order` | 일자 순서 바꾸기 | S4-7 | BE 2 |
| 계획 | POST | `/plans/{planId}/copies` | 계획 복제 | S5-1 | BE 2 |
| 경로 | GET | `/routes` | 두 장소 사이 가장 빠른 경로 | S4-7a, S4-7b | BE 1 |
| 공유 | POST | `/plans/{planId}/share-links` | 읽기 전용 / 함께 편집 링크 발급 | S4-8 | BE 2 |
| 공유 | DELETE | `/plans/{planId}/share-links` | 공유 끄기 (12-21 SHR-02) | S4-8 | BE 2 |
| 계획 | POST | `/plans/{planId}/ai-drafts` | AI 초안: 숙소·일자별 노드 순서 채우기 (2026-11-13 추가) | S4-2 | BE 2 |

API는 BE 1이 15개, BE 2가 17개입니다(11/13에 S4-2 AI 초안 추가). 링크 분석의 AI 추출(`infra/ai`)은 API는 아니지만 BE 2 몫입니다.

요청·응답 예시의 값과 문서에 없는 세부 필드는 제가 채운 초안입니다. 문서가 정한 것은 주소, 필드 이름 규칙, 상태 값, 에러 코드입니다.

## 인증·회원

### 이메일 인증 흐름 (S0-1b)

| 단계 | 화면 동작 | API |
| --- | --- | --- |
| 1 | 이메일 입력 → "인증번호 받기" | `POST /auth/email-codes` |
| 2 | 메일로 받은 6자리 입력, 남은 시간(5:00) 표시 | `POST /auth/email-codes/verify` |
| 3 | 비밀번호·닉네임·약관 입력 → "가입하기" | `POST /auth/signup` |

| 규칙 | 값 | 이유 |
| --- | --- | --- |
| 인증번호 | 숫자 6자리, `SecureRandom`으로 생성 | 추측 방지 |
| 유효시간 | 발송 후 5분 | 와이어프레임 S0-1b |
| 다시 받기 | 같은 이메일은 60초 뒤부터. 새로 받으면 이전 번호는 무효 | 메일 폭탄 방지 |
| 틀린 입력 | 한 번호당 5번까지. 5번 틀리면 그 번호는 무효, 다시 받아야 함 | 6자리 대입 공격 방지. `email_code.attempt_count`로 셈 |
| 가입 가능 시간 | 인증번호 발송 후 30분 안에 가입 | 인증만 해 두고 한참 뒤 가입하는 것을 막음 |
| 저장 | 메모리가 아니라 `email_code` 테이블 | Cloud Run 인스턴스가 여러 개여도 같은 결과 (BE 규칙 문서) |
| 가입 후 | 그 이메일의 `email_code` 행을 지움 | |

### POST `/auth/email-codes`

```json
{ "email": "traveler@email.com" }
```

`200`:

```json
{ "expiresAt": "2026-11-14T10:29:00+09:00", "resendAvailableAt": "2026-11-14T10:25:00+09:00" }
```

| 실패 | code |
| --- | --- |
| 이메일 형식이 아님 | `400 INVALID_INPUT` |
| 이미 가입된 이메일 | `409 DUPLICATE_EMAIL` |
| 60초 안에 다시 요청 | `429 EMAIL_CODE_TOO_FREQUENT` |
| 메일 발송 실패 | `500 MAIL_SEND_FAILED` |

### POST `/auth/email-codes/verify`

```json
{ "email": "traveler@email.com", "code": "123456" }
```

`200`:

```json
{ "email": "traveler@email.com", "signupAvailableUntil": "2026-11-14T10:54:00+09:00" }
```

| 실패 | code |
| --- | --- |
| 번호가 틀림 (틀린 횟수 +1) | `400 INVALID_EMAIL_CODE` |
| 5분이 지남 | `400 EMAIL_CODE_EXPIRED` |
| 5번 틀려서 무효가 된 번호 | `400 EMAIL_CODE_ATTEMPTS_EXCEEDED` |
| 그 이메일로 받은 번호가 없음 | `400 INVALID_EMAIL_CODE` |

### POST `/auth/signup`

```json
{
  "email": "traveler@email.com",
  "password": "********",
  "nickname": "보영",
  "isTermsAgreed": true,
  "isPrivacyAgreed": true,
  "isMarketingAgreed": false
}
```

- 인증을 마친 이메일만 가입됩니다. 비밀번호는 영문·숫자 포함 8자 이상. 닉네임은 1~8자.
- 디자인의 회원가입에는 인증번호·약관 화면이 없지만 메일 인증은 유지합니다. 소셜 로그인은 만들지 않습니다.
- `201`:

```json
{ "userId": 1, "nickname": "보영", "accessToken": "...", "refreshToken": "..." }
```

| 실패 | code |
| --- | --- |
| 인증을 안 했거나 30분이 지남 | `400 EMAIL_NOT_VERIFIED` |
| 비밀번호 조건 미달 | `400 INVALID_PASSWORD_FORMAT` |
| 닉네임 길이, 필수 약관 미동의 | `400 INVALID_INPUT` |
| 그 사이 같은 이메일로 가입됨 | `409 DUPLICATE_EMAIL` |

### POST `/auth/login`

2026-11-14 실제 구현·토큰 회전·FE 호출 주의점은 [auth-login.md](auth-login.md)에 있어요. 메일 없이 기존 BCrypt 계정으로 로그인해요.

```json
{ "email": "traveler@email.com", "password": "********" }
```

`200` → 가입 응답과 같은 구조. 실패는 `401 INVALID_LOGIN`.

### POST `/auth/refresh`

`{ "refreshToken": "..." }` → `200 { "accessToken": "...", "refreshToken": "..." }`

성공할 때 이전 리프레시 토큰을 교체하며, FE는 새 두 토큰을 함께 저장해요. 로그인 시 정한 리프레시 만료 시각은 연장하지 않아요.

### POST `/auth/logout` (마이페이지, #79)

`{ "refreshToken": "..." }` → `204`, 본문 없음. 액세스 토큰은 필요 없어요.

- 보낸 리프레시 토큰 하나만 지워요. 그 토큰으로는 다시 재발급할 수 없고, 다른 기기의 로그인은 그대로예요.
- 이미 로그아웃했거나 없는 토큰이어도 같은 `204`라 여러 번 불러도 돼요. FE는 응답과 관계없이 저장한 토큰을 지우면 돼요.
- `refreshToken`이 없거나 빈 값이면 `400 INVALID_INPUT`.
- 이미 발급한 액세스 토큰은 만료될 때까지 남아요. FE가 지워 주세요.

### 비밀번호 찾기 흐름 (S0-1a)

비밀번호는 BCrypt로 한쪽 방향으로만 바꿔 저장하므로 원래 비밀번호를 꺼내 보여 줄 수 없습니다. "비밀번호 찾기"는 와이어프레임 S0-1a대로 가입한 이메일로 재설정 링크를 보내고, 링크에서 새 비밀번호를 정하는 방식입니다.

| 단계 | 화면 동작 | API |
| --- | --- | --- |
| 1 | 로그인 화면 "비밀번호 찾기" → 이메일 입력 → 보내기 | `POST /auth/password-reset` |
| 2 | 메일의 링크 `https://[FE 주소]/password-reset?token={token}`를 열면 링크가 쓸 수 있는지 확인 | `POST /auth/password-reset/verify` |
| 3 | 새 비밀번호·확인 입력 → 저장 → 로그인 화면(S0-1a)으로 | `POST /auth/password-reset/confirm` |

| 규칙 | 값 | 이유 |
| --- | --- | --- |
| 링크 토큰 | 무작위 32바이트를 URL용 문자열로. DB에는 SHA-256 해시(64자)만 저장 | DB가 새도 링크를 만들 수 없게 |
| 유효시간 | 발급 후 30분, 한 번만 사용 | |
| 다시 요청 | 새로 요청하면 이전 링크는 무효. 같은 계정은 60초 안에 다시 요청해도 메일을 보내지 않음(응답은 똑같이 `200`) | 메일 폭탄 방지. 응답을 바꾸면 가입 여부가 드러남 |
| 가입 안 된 이메일 | 메일을 보내지 않고 `200` | 가입 여부를 알려 주지 않음 (BE 규칙 문서) |
| 재설정 후 | 그 회원의 리프레시 토큰을 모두 지움. 자동 로그인은 하지 않음 | 다른 기기의 로그인도 끊음 |
| 화면 | 이메일 입력 화면과 새 비밀번호 화면은 디자인에 없음. FE와 정해야 함 | |

### POST `/auth/password-reset`

```json
{ "email": "traveler@email.com" }
```

`200` 빈 본문. 가입 여부·60초 내 재요청·SMTP 실패와 관계없이 같은 응답입니다. 이메일 형식이 아니면 `400 INVALID_INPUT`. 같은 IP에서 1분에 5번을 넘으면 `429 PASSWORD_RESET_TOO_FREQUENT`(가입 여부와 무관).

2026-11-28 DB 작업 큐: 200 전에 요청을 `password_reset_request`에 저장(커밋)하고 작업자가 보내요. 재시작해도 요청을 잃지 않아요.

2026-11-16: 별도 작업 큐에 먼저 접수해 계정 조회·메일 발송 시간 차이가 응답에 드러나지 않게 해요. 링크는 기존 `SHARE_BASE_URL`의 `/password-reset?token=`을 쓰고 prod에서는 공개 HTTPS FE 주소만 허용해요. 구현·오류·검증은 [password-reset.md](password-reset.md)에 있어요.

### POST `/auth/password-reset/verify`

링크를 열었을 때 FE가 부릅니다. 토큰은 주소가 아니라 본문으로 보내서 서버 로그에 남지 않게 합니다.

```json
{ "token": "q3Z...x8" }
```

`200`:

```json
{ "maskedEmail": "tr*****@email.com", "expiresAt": "2026-11-14T10:54:00+09:00" }
```

| 실패 | code |
| --- | --- |
| 없는 토큰, 이미 쓴 토큰, 새 링크로 무효가 된 토큰 | `400 INVALID_RESET_TOKEN` |
| 30분이 지남 | `400 RESET_TOKEN_EXPIRED` |

### POST `/auth/password-reset/confirm`

```json
{ "token": "q3Z...x8", "newPassword": "********" }
```

`204`. 실패는 `/verify`의 두 가지에 `400 INVALID_PASSWORD_FORMAT`이 더해집니다. 비밀번호 확인 칸이 같은지는 FE에서 검사합니다.

### GET `/users/me`

인증한 회원만 조회해요. 카드 수에는 교통·팁도 포함하고, 계획 수에는 OWNER·EDITOR·VIEWER로 참여한 계획을 모두 포함해요. DB에 회원이 없으면 `401 UNAUTHORIZED`, 응답은 캐시하지 않아요.

```json
{ "userId": 1, "email": "traveler@email.com", "nickname": "보영", "placeCount": 27, "planCount": 3, "avatarUrl": null }
```

`avatarUrl`은 프로필 사진 주소예요. 사진이 없으면 `null`이고 FE가 기본 사진을 보여줘요 (#79에서 추가).

### PATCH `/users/me` (마이페이지 프로필 수정, #79)

```json
{ "nickname": "보영", "avatarUrl": "https://storage.googleapis.com/버킷/users/1/....png" }
```

`200`, `GET /users/me`와 같은 응답. 응답은 캐시하지 않아요.

- 보낸 필드만 바꿔요. `nickname`을 빼면 닉네임 그대로, `avatarUrl`을 빼면 사진 그대로, `avatarUrl: null`이면 기본 사진으로 돌려요.
- `nickname`: 앞뒤 공백을 빼고 1~8자 (가입과 같은 규칙). 빈 값·`null`·9자 이상은 `400 INVALID_INPUT`.
- `avatarUrl`: `https` 주소, 2048자 이하. 사진은 먼저 `POST /images`로 올리고 받은 `imageUrl`을 넣어요. 다른 스킴·상대 주소·아이디가 든 주소는 `400 INVALID_INPUT`.
- 이메일·회원 ID는 본문에 넣어도 무시해요. 바꾸는 회원은 항상 토큰의 회원이에요.

### DELETE `/users/me` (회원 탈퇴, 12-21 STO-06)

본문 없음. `204`. FE는 확인 팝업("함께하는 계획에서도 빠져요")을 띄운 뒤 부르고, 성공하면 저장한 토큰을 지워요.

- 지우는 것: 보관함 카드(휴지통 포함), 내가 만든 계획(공유 링크도 같이 꺼짐), 분석 기록, 계정, 로그인·재설정 토큰, 문의, 인증번호.
- 내 카드를 쓴 다른 사람 계획의 노드·플랜B·숙소도 빠져요. 내가 멤버였던 계획에서는 내 멤버 자리만 빠져요.
- 올린 사진(Cloud Storage)은 지우지 않아요. 로그인하지 않으면 `401`.

### POST `/inquiries` (마이페이지 1:1 문의, #79)

```json
{ "type": "SERVICE_USAGE", "content": "문의 내용입니다.", "wantsReplyNotification": false }
```

`201 { "inquiryId": 1, "createdAt": "2026-11-17T15:00:00+09:00" }`

| `type` | 화면 문구 |
| --- | --- |
| `SERVICE_USAGE` | 서비스 이용 문의 |
| `ACCOUNT_LOGIN` | 계정 및 로그인 |
| `TRAVEL_CARD_ERROR` | 여행 카드오류 |
| `OTHER` | 기타 문의 |

- 작성자는 토큰의 회원이에요. 본문에 회원 ID를 넣어도 무시해요.
- `content`: 공백만 있으면 안 되고 300자 이하(FE 입력 제한과 같음). 앞뒤 공백은 빼고 저장해요.
- 세 필드 모두 필수예요. 빠졌거나 표에 없는 `type`이면 `400 INVALID_INPUT`.
- 답변 알림은 희망 여부만 저장하고 아직 보내지 않아요. 운영자 답변 화면·API도 아직 없어요.

## 링크 분석

2026-11-14: 접수·저장 상태 조회 구현과 #23 분석 연결 경계는 [source-api.md](source-api.md)에 있어요. 현재 POST는 PENDING 저장까지 하며, 실제 백그라운드 분석은 #23에서 연결해요.

### GET `/sources?page=0&size=10`

링크 홈의 "최근 수집 내역"입니다. 로그인 회원의 내역만 `createdAt` 내림차순, 동률은 `sourceId` 내림차순으로 조회해요.

```json
{
  "sources": [
    { "sourceId": 12, "title": "오사카 여행 플랜", "status": "DONE", "createdAt": "2026-10-29T10:24:00+09:00" }
  ]
}
```

`title`은 분석이 끝나면 채워집니다. 그 전에는 `null`.

`page`는 기본 0, `size`는 기본 10이며 1~100을 허용해요. 음수 page, 잘못된 숫자, 범위를 벗어난 size와 `page * size > 2147483647`은 400 INVALID_INPUT이에요. 내역이 없거나 마지막 페이지를 넘으면 200 `{ "sources": [] }`예요. 생성 시각은 `+09:00` ISO 8601(초 단위)이며 응답은 no-store예요. 목록 조회에서 분석이나 제목 생성을 실행하지 않아요. 자세한 호출·수동 인덱스 적용 절차는 [source-history-api.md](source-history-api.md)에 있어요.

### POST `/sources`

```json
{ "urls": ["https://www.instagram.com/reel/xxxx", "https://youtu.be/yyyy"] }
```

`202 { "sourceId": 12, "status": "PENDING" }`

접수 규칙 (12-21, 검사 순서대로):

- 형식이 틀리면 `400 INVALID_INPUT`. 유튜브·인스타·네이버 블로그가 아닌 링크가 하나라도 있으면 `400 UNSUPPORTED_SOURCE`, 아무것도 저장하지 않아요.
- 보관함 카드(휴지통 제외)나 분석 중인 링크와 같은 영상·게시물·글이면 그 링크만 분석하지 않고 `FAILED`(`DUPLICATE_SOURCE`)로 접수해요. 모두 중복이면 `409 DUPLICATE_SOURCE`. 같은 요청 안에서 반복된 링크는 첫 번째만 남겨요.
- 오늘(서울 0시부터) 분석한 링크와 합쳐 30개를 넘으면 `429 DAILY_ANALYSIS_LIMIT_EXCEEDED`, 아무것도 저장하지 않아요.

### GET `/sources/{sourceId}`

FE가 몇 초마다 부릅니다.

```json
{
  "sourceId": 12,
  "title": "오사카 여행 플랜",
  "status": "DONE",
  "sourceLinks": [
    {
      "sourceLinkId": 31,
      "url": "https://www.instagram.com/reel/xxxx",
      "status": "DONE",
      "places": [
        {
          "category": "FOOD",
          "name": "하카타 잇소",
          "address": "福岡市博多区博多駅東3-1-6",
          "latitude": 33.5889,
          "longitude": 130.4245,
          "imageUrl": "https://storage.googleapis.com/...",
          "sourceUrl": "https://www.instagram.com/reel/xxxx",
          "sourceTimestampSec": null,
          "keyPoints": ["돈코츠 라멘"],
          "priceText": "¥960~980",
          "reviewCount": 6500,
          "openingHours": "11:00-24:00",
          "accessText": "하카타역 동쪽 도보 약 6~7분",
          "memo": null
        }
      ]
    },
    {
      "sourceLinkId": 32,
      "url": "https://youtu.be/yyyy",
      "status": "FAILED",
      "code": "SOURCE_FETCH_FAILED",
      "message": "링크가 비공개이거나 지원하지 않는 형식일 수 있어요.",
      "places": []
    }
  ]
}
```

- 상태: `PENDING` → `ANALYZING` → `DONE` 또는 `FAILED`. 전체 상태는 링크가 모두 끝나면 끝납니다.
- 카드 초안은 아직 보관함에 없어서 `placeId`가 없습니다.
- AI가 못 채운 필수 항목은 `null`입니다. 한 링크에서 장소 카드와 교통·팁 카드가 같이 나올 수 있습니다.

## 링크 분석 설계

2026-11-10에 정한 내용입니다. 실제 링크로 시험하기 전이라 "시험 필요"로 적은 곳은 바뀔 수 있습니다.

### 흐름

| 단계 | 하는 일 | 실패하면 |
| --- | --- | --- |
| 1. 접수 | `POST /sources`가 `source`와 `source_link`를 `PENDING`으로 저장하고 바로 `202`를 돌려줌. 링크마다 백그라운드 작업을 하나씩 시작 | 링크가 0개이거나 10개를 넘으면 `400` |
| 2. 내용 가져오기 | 링크 종류를 가려 `platform`에 저장하고 영상이나 본문 텍스트를 가져옴. 상태는 `ANALYZING` | 그 링크만 `FAILED` + `SOURCE_FETCH_FAILED` |
| 3. AI 추출 | LLM이 아래 JSON 형식으로 카드 초안 목록을 냄 | 형식이 다르면 한 번만 다시 시도, 그래도 안 되면 `FAILED` + `AI_EXTRACTION_FAILED`. 정상 응답인데 카드가 0장이면 다시 시도하지 않고 `FAILED` + `AI_NO_PLACE_FOUND` (2026-12-23) |
| 4. 장소 보강 | 장소 카드는 "장소명 + 도시"로 Google Places를 검색해 주소·좌표·장소 ID·사진·리뷰 수·영업시간을 채움 | 못 찾은 항목은 `null`로 두고 카드는 만듦 |
| 5. 저장 | 초안을 `source_link.draft_json`에 넣고 `DONE`. 모든 링크가 끝나면 `source.title`을 채우고 전체 상태를 끝냄 | |

- 전체 상태(`source.status`)는 링크가 하나라도 `DONE`이면 `DONE`, 모두 `FAILED`면 `FAILED`입니다.
- `source.title`은 초안에서 가장 많이 나온 도시로 "{도시} 여행"을 만듭니다. 도시를 못 얻으면 접수 날짜를 씁니다.

### 링크 종류별 내용 가져오기

2026-11-14: #19의 네이버 PostView/mainFrame·일반 웹 정적 본문 수집과 공개 IP 검증은 [fetcher-web.md](fetcher-web.md)에 있어요. 새 의존성 없이 JDK 기본 HTML 파서·소켓을 사용하며, 기존 FetchedContent(text, thumbnailUrl) 계약을 유지해요. Cloud Run 확인과 접수 작업 실행 연결(#23)은 남아 있어요.

2026-11-14: #18의 플랫폼 판별·유튜브 입력·oEmbed 수집 경계와 호출 제한은 [fetcher-youtube.md](fetcher-youtube.md)에 있어요. 일반·쇼츠·youtu.be를 FetchedContent(text=null)로 기존 LlmClient에 넘길 수 있으며, source 작업 실행 연결은 #23에서 해요. 인스타·블로그 수집기는 #19·#20에서 추가해요.

| 종류 | 방법 | 상태 |
| --- | --- | --- |
| 유튜브(쇼츠 포함) | Gemini API에 영상 주소를 그대로 넘김. 자막을 따로 뽑지 않고, 장소가 나오는 시점(`sourceTimestampSec`)도 같이 받음 | 시험 필요: 영상 길이·하루 사용량 한도 |
| 인스타 릴스·게시물(`/p/`) | 페이지에서 캡션 텍스트를 가져오고, 대표 사진(og:image) 한 장을 메모리로만 받아 캡션과 같이 LLM에 넘김(2026-12-23). 사진은 저장하지 않고 못 받으면 캡션만 넘김. 영상은 보지 않음 | 서버에서 접근이 막히면 `SOURCE_FETCH_FAILED` |
| 블로그·기타 | HTML에서 본문 텍스트를 뽑아 LLM에 넘김 | 네이버 블로그는 본문이 안쪽 프레임에 있어 주소를 바꿔 가져와야 함 |

데모는 유튜브 쇼츠 링크로 준비합니다. 인스타는 되는 만큼만 지원합니다.

### LLM 출력 형식

```json
{
  "city": "후쿠오카",
  "cards": [
    {
      "category": "FOOD",
      "name": "하카타 잇소",
      "keyPoints": ["돈코츠 라멘"],
      "priceText": "¥960~980",
      "accessText": "하카타역 동쪽 도보 약 6~7분",
      "sourceTimestampSec": 42,
      "memo": null
    },
    {
      "category": "TRANSPORT",
      "name": "지하철 1일권",
      "subType": "교통패스",
      "applicableRegion": "후쿠오카",
      "cost": "640엔",
      "benefit": null,
      "method": null,
      "placeText": null,
      "caution": null
    }
  ]
}
```

- `category`는 `Category` enum 키 8개 중 하나만 허용합니다. 다른 값이 오면 그 카드는 버립니다.
- 주소·좌표·사진·리뷰 수·영업시간은 LLM에게 묻지 않습니다. 4단계에서 Google Places 값으로 채웁니다. LLM이 지어낸 주소가 카드에 들어가지 않게 하기 위해서입니다.
- 영상에 없는 값은 `null`로 내게 합니다.

### 정한 것

| 항목 | 결정 | 이유 |
| --- | --- | --- |
| LLM | Gemini API | 유튜브 주소를 영상 입력으로 직접 받음. GCP 안에서 키를 한 곳에서 관리 |
| 백그라운드 실행 | 서버 안의 `@Async` 작업 풀 (`global/config`) | BE 규칙 문서의 "CPU 항상 할당" 전제를 그대로 씀 |
| 멈춘 작업 | `GET /sources/{sourceId}` 때 `ANALYZING`이 3분을 넘은 링크는 `FAILED`로 바꿈 | 서버가 재시작되면 작업이 사라지기 때문 |
| 카드 사진 | Google Places 사진을 Cloud Storage로 복사해 그 주소를 저장. 못 찾으면 유튜브 썸네일 | Places 사진 주소에는 API 키가 들어가 FE에 줄 수 없음 |
| 링크 수 | 요청당 최대 10개 (2026-11-17, 시연 흐름 링크 7개) | 디자인의 입력 칸은 4개 |
| 시간 제한 | 링크 하나당 90초 | 넘으면 `FAILED` |
| Places 호출 | 카드 한 장당 검색 한 번, 하루 사용량 한도 설정 | 비용 |

### 내용 가져오기 시험 결과 (2026-11-10)

API 키 없이, 개발용 컴퓨터에서 공개 링크로 2단계만 시험했습니다. Cloud Run에서는 결과가 다를 수 있습니다.

| 종류 | 시험한 것 | 결과 |
| --- | --- | --- |
| 유튜브 쇼츠 | 공식 oEmbed 주소로 제목·채널·썸네일, 페이지에서 설명글 | 모두 가져옴. 다만 설명글에는 해시태그뿐이고 가게 이름이 없어서, 텍스트만으로는 카드를 만들 수 없음. 영상 자체를 읽는 Gemini 입력이 필요하다는 것이 확인됨 |
| 네이버 블로그 | `blog.naver.com/{blogId}/{logNo}` → `PostView.naver?blogId=&logNo=`로 바꿔 본문 | 본문 약 1만 1천 자, 사진 45장을 가져옴. 본문에 붙은 지도 정보에 가게 이름과 주소가 그대로 들어 있어 장소 보강에 쓸 수 있음 |
| 인스타 릴스 | 시험 못 함 | 시험할 릴스 주소가 없었음. 프로필 페이지는 열리지만 HTML에 게시물 정보가 없음(화면에서 따로 불러옴) |

- 유튜브 썸네일은 oEmbed의 `thumbnail_url`로 받을 수 있어, 장소 사진을 못 찾았을 때의 대체 사진으로 쓸 수 있습니다.
- 네이버 블로그는 바깥 페이지(약 3KB)에 본문이 없고 `mainFrame` 안쪽 주소에 있습니다.
- 남은 시험: Gemini에 유튜브 주소 넘기기(키 필요), 인스타 릴스 캡션(릴스 주소 필요), Cloud Run에서 같은 시험.

### 코드 위치

| 하는 일 | 위치 | 담당 |
| --- | --- | --- |
| 접수·조회 | `domain/source/service/SourceService` | BE 1 |
| 2~5단계 진행 | `domain/source/service/AnalysisService` | BE 1 |
| 링크 종류별 내용 가져오기 | `infra/fetcher` | BE 1 |
| LLM 호출과 프롬프트, 응답 → 카드 초안 변환 | `infra/ai/LlmClient` | BE 2 |
| Places 검색·사진 | `infra/map` | BE 1 |
| 사진 복사 | `infra/storage/StorageClient` | BE 1 |

## 요약카드

### POST `/places`

S2-1 "모두 저장"과 S3-3 직접 추가가 같은 주소를 씁니다.

```json
{
  "places": [
    {
      "sourceLinkId": 31,
      "category": "FOOD",
      "name": "하카타 잇소",
      "address": "福岡市博多区博多駅東3-1-6",
      "latitude": 33.5889,
      "longitude": 130.4245,
      "googlePlaceId": "ChIJ...",
      "imageUrl": "https://storage.googleapis.com/...",
      "sourceUrl": "https://www.instagram.com/reel/xxxx",
      "sourceTimestampSec": null,
      "keyPoints": ["돈코츠 라멘"],
      "priceText": "¥960~980",
      "reviewCount": 6500,
      "openingHours": "11:00-24:00",
      "accessText": "하카타역 동쪽 도보 약 6~7분",
      "memo": null
    }
  ]
}
```

- 장소 카드 필수: `category`, `name`, 그리고 `googlePlaceId` 또는 (`address`, `latitude`, `longitude`). `googlePlaceId`가 있으면 주소·좌표가 비어도 저장돼요(12-24 STO-05, 주소는 상세에서 Google로 불러오고 좌표는 갱신 작업이 채워요). `imageUrl`과 `sourceUrl`은 AI가 만든 카드에서만 필수(직접 추가·숙소 검색 카드는 사진 없이 저장되고 응답의 `imageUrl`이 null). AI 카드의 필수 항목이 비면 아래 `skipped` 규칙을 따릅니다.
- `keyPoints`는 최대 3개. 서버에서도 검사합니다.
- `priceText`, `memo`는 50자까지(디자인 직접 추가 화면). `reviewCount`, `openingHours`, `accessText`는 없으면 `null`.
- **Google 값 저장 규칙 (12-24 STO-05):** `googlePlaceId`가 있는 카드는 요청의 `address`·`openingHours`를 저장하지 않아요(장소 검색·분석 보강이 넣은 Google 값이라서). `reviewCount`는 항상 저장하지 않아요. 좌표는 받은 시각과 함께 저장하고 30일이 지나면 응답에서 `null`이 돼요. 분석이 끝난 지 30일 지난 초안으로 저장하면 좌표 없이 저장돼요. `PATCH`로 사용자가 고친 `address`·`openingHours`는 사용자 값이라 저장하고, `reviewCount`는 무시해요.
- 교통·팁 카드는 아래 항목을 씁니다. 값이 없으면 `null`.

```json
{
  "category": "TRANSPORT",
  "name": "오사카 주유패스",
  "subType": "교통패스",
  "applicableRegion": "오사카",
  "cost": "¥3,300 (1일권)",
  "benefit": "무료 입장 시설, 교통 무제한",
  "method": "구매 후 개찰구에서 사용",
  "placeText": "난바역 관광안내소",
  "caution": "JR 노선은 사용 불가",
  "sourceUrl": "https://..."
}
```

`201`

```json
{
  "places": [ { "placeId": 101, "name": "하카타 잇소", "category": "FOOD" } ],
  "skipped": [
    { "index": 1, "sourceLinkId": 31, "name": "이름만 나온 가게", "missingFields": ["imageUrl", "address", "latitude", "longitude"] }
  ]
}
```

- **빈 항목이 있는 AI 카드는 빼고 저장합니다 (2026-11-14, FE 공유 필요).** `sourceLinkId`가 있는 카드 중 필수 항목(장소: `googlePlaceId`가 없을 때 `address`·`latitude`·`longitude`, 교통·팁: `subType`·`applicableRegion`)이 빈 카드는 저장하지 않고 `skipped`에 넣습니다. 나머지 카드는 저장합니다. Places 보강을 못 한 카드 때문에 "모두 저장" 전체가 실패하지 않게 하기 위해서입니다.
  - `index`는 요청 `places` 안의 순서(0부터), `missingFields`는 빈 항목의 필드 이름입니다. FE는 이 카드들을 화면에 남겨 빈 항목을 채운 뒤 다시 저장하게 할 수 있습니다.
  - 모든 카드가 빠지면 `201`에 `places: []`와 `skipped`가 옵니다. 뺄 카드가 없으면 `skipped: []`입니다.
- 직접 추가한 카드(`sourceLinkId` 없음, S3-3)는 필수 항목이 비면 지금처럼 `400 INVALID_INPUT`입니다.
- 형식 오류(카테고리 없음, 이름·가격·메모 길이, `keyPoints` 4개 이상, 좌표 범위, 남의 `sourceLinkId` 등)는 AI 카드여도 요청 전체가 `400`이고 한 장도 저장하지 않습니다.

### GET `/places?category=FOOD&page=0&size=20&sortType=LATEST`

```json
{
  "places": [
    {
      "placeId": 101,
      "category": "FOOD",
      "name": "하카타 잇소",
      "address": "福岡市博多区博多駅東3-1-6",
      "latitude": 33.5889,
      "longitude": 130.4245,
      "imageUrl": "https://storage.googleapis.com/...",
      "priceText": "¥960~980",
      "reviewCount": 6500,
      "openingHours": "11:00-24:00",
      "accessText": "하카타역 동쪽 도보 약 6~7분",
      "subType": null,
      "applicableRegion": null,
      "cost": null
    }
  ],
  "categoryCounts": { "FOOD": 12, "CAFE": 5, "STAY": 2, "SIGHTSEEING": 4, "ACTIVITY": 1, "SHOPPING": 3, "TRANSPORT": 2, "TIP": 1 },
  "page": 0,
  "size": 20,
  "totalCount": 30
}
```

`openingHours`·`accessText`(장소 카드)와 `subType`·`applicableRegion`·`cost`(교통·팁 카드)는 목록 카드의 한 줄 요약에 쓰는 값이고 없으면 `null`입니다(2026-11-17 추가, FE가 카드마다 상세를 따로 부르지 않게). 12-24부터 새 카드의 `address`·`openingHours`·`reviewCount`는 사용자가 고치지 않았으면 `null`이고, 목록에서는 Google을 부르지 않아요(STO-05). `latitude`·`longitude`는 받은 지 30일이 지난 Google 좌표면 `null`이고 반경 필터 결과에서도 빠져요.

`category`를 생략하면 전체입니다. `sortType` 값과 페이지 응답 필드 이름은 문서에 없어 정해야 합니다.

구역 주변 카드만 볼 때는 `latitude`, `longitude`, `radiusM`을 붙입니다(Figma 여행지역 선택). 결과가 0개면 FE가 "오사카성 주변에는 저장한 장소가 없어요"를 띄웁니다. `radiusM` 기본값은 미정입니다.

```
GET /places?latitude=34.6873&longitude=135.5262&radiusM=1500
```

카드 응답의 출처와 사진 (12-21):

- `POST /places`의 `places[]`, `GET /places`의 `places[]`, `GET·PATCH /places/{placeId}`에 `platform`이 있어요. `YOUTUBE`·`INSTAGRAM`·`NAVER_BLOG`·`ETC`는 링크 분석 카드의 원본 출처, `MANUAL`은 직접 추가한 카드예요(SRC-01).
- 장소 카드의 `imageUrl`은 필수가 아니에요. 인스타·네이버 사진은 서버에 복사하지 않아서 링크 분석 카드도 `null`일 수 있어요(STO-02). FE는 `googlePlaceId` 사진 → `imageUrl` → 카테고리 기본 이미지 순으로 보여 줘요. `skipped[].missingFields`에 `imageUrl`은 더 이상 나오지 않아요.

### GET `/places/{placeId}`

저장 요청의 카드 한 장과 같은 구조에 `placeId`, `createdAt`, `updatedAt`이 붙습니다. 다른 사람의 카드는 `404`.

### GET `/places/{placeId}/google-details` (S3-2 카드 보기, 2026-12-24 STO-05, FE 공유 필요)

카드를 볼 때만 Google에서 주소·영업시간·리뷰 수·가격을 불러와요. 이 값들은 약관상 저장할 수 없어서 서버도 남기지 않고 응답에 `Cache-Control: no-store`가 붙어요. 목록·지도·계획 화면에서는 부르지 않아요.

```json
{
  "placeId": 12,
  "googlePlaceId": "ChIJ...",
  "address": "일본 〒812-0012 Fukuoka, Hakata Ward, ...",
  "openingHours": "월요일: 오전 11:00~오후 10:00; 화요일: …",
  "reviewCount": 6500,
  "priceText": "¥1,000~2,000",
  "googleMapsUri": "https://maps.google.com/?cid=..."
}
```

- 내 카드만 돼요. 남의 카드·없는 카드는 `404 PLACE_NOT_FOUND`.
- 교통·팁 카드, `googlePlaceId`가 없는 카드, 서버에서 꺼 둔 상태(`PLACES_DETAILS_ENABLED=false`)는 Google을 부르지 않고 값이 모두 `null`인 `200`이에요.
- `openingHours`는 요일별 문구를 `; `로 이은 100자 이내 한 줄이에요. `priceText`는 숙소면 항상 `null`이에요.
- FE는 카드에 저장된 사용자 값(`GET /places`의 `address`·`openingHours`·`priceText`)이 있으면 그 값을, 없을 때만 이 값을 보여 줘요. 이 값을 보일 때는 "Google Maps" 출처를 같이 보여 줘요.
- Google 호출 실패·시간 초과(4초)는 `502 PLACE_DETAILS_FAILED`. 회원당 분당 30회·하루 300회를 넘으면 `429 PLACE_DETAILS_TOO_FREQUENT`. FE는 둘 다 조용히 저장된 값만 보여 줘요.
- 같은 요청으로 좌표도 받아 카드 좌표와 받은 시각을 새로 써요(추가 요금 없음). 가게가 옮겼으면 새 ID로 한 번 더 불러 `googlePlaceId`가 바뀌어요. 낡은 ID면 값이 모두 `null`이고 다음 좌표 갱신 작업이 이름으로 다시 찾아요.
- 한 번이 Place Details Enterprise 1건이에요(월 무료 1,000건, 그 뒤 1,000건당 $20).

### PATCH `/places/{placeId}`

바꿀 필드만 보냅니다. `200` → 수정된 카드.

### DELETE `/places/{placeId}`

`204`. 카드를 바로 지우지 않고 휴지통으로 옮겨요(#58). 이 카드를 쓰던 계획의 노드·플랜B·숙소는 지금처럼 빼요. 휴지통 카드는 보관함 목록·상세·개수·계획 불러오기·AI 초안·계획에 넣기 어디에도 나오지 않아요(상세·수정·삭제는 `404 PLACE_NOT_FOUND`).

### 휴지통 (Figma 3-2 휴지통 보기 선택, 3-3 휴지통 보기·복원·삭제, 2026-11-15 추가)

`GET /places/trash` → `200`. 최근에 지운 카드부터, 자동으로 비우지 않아요.

```json
{
  "places": [
    { "placeId": 101, "category": "FOOD", "name": "Shin Shin", "address": "福岡市…", "imageUrl": "https://…",
      "keyPoints": ["돈코츠 라멘"], "deletedAt": "2026-11-15T10:24:00+09:00" }
  ],
  "totalCount": 7
}
```

`POST /places/trash/restore` `{ "placeIds": [101, 102] }` → `204`. 보관함으로만 돌아오고, 계획에서 빠졌던 자리는 돌아오지 않아요(다시 넣어야 해요).

`DELETE /places/trash?placeIds=101,102` → `204`. 완전히 지워서 되돌릴 수 없어요.

- 복구·삭제는 여러 장을 한 번에 받아요. 내 휴지통에 없는 카드(보관함 카드·남의 카드·없는 id)가 하나라도 섞이면 `404 PLACE_NOT_FOUND`이고 아무것도 바뀌지 않아요. 빈 목록은 `400 INVALID_INPUT`.

## 사진·장소 검색

### POST `/images`

`multipart/form-data`, 필드 `file`. `201 { "imageUrl": "https://storage.googleapis.com/..." }`

### GET `/place-search?query=후쿠오카 PARCO`

```json
{
  "places": [
    { "googlePlaceId": "ChIJ...", "name": "福岡PARCO", "address": "福岡市中央区天神2-11-1", "latitude": 33.5914, "longitude": 130.3989, "imageUrl": "https://..." }
  ]
}
```

Google Maps 키는 BE에만 있어서 FE는 이 API를 거쳐 검색합니다.

### GET `/place-photos?googlePlaceId=ChIJ...`

검색 결과에서 고른 장소의 지도 마커에 넣을 Google 사진 한 장입니다. 로그인이 필요하고 응답은 `no-store`입니다.

```json
{
  "photoUrl": "https://lh3.googleusercontent.com/...",
  "attributions": [ { "displayName": "홍길동", "uri": "https://maps.google.com/maps/contrib/...", "photoUri": "https://lh3.googleusercontent.com/a/..." } ],
  "googleMapsUri": "https://maps.google.com/maps/place//data=..."
}
```

- `photoUri`(작성자 아바타)와 `googleMapsUri`(이 사진을 Google 지도에서 보기)는 없으면 `null`이에요 (12-21 SRC-02).

- 사진이 없는 장소는 `200`에 `photoUrl: null`, `attributions: []`입니다.
- `googlePlaceId` 형식이 잘못되면 `400 INVALID_INPUT`, Google 호출이 실패하면 `502 PLACE_SEARCH_FAILED`입니다. FE는 실패해도 기본 마커를 보여 주고 장소 선택을 계속합니다.
- `photoUrl`은 Google이 잠깐만 열어 주는 주소입니다. FE·BE 모두 저장하지 않고, 카드의 `imageUrl`로 보내지 않습니다.
- `attributions`가 있으면 사진과 함께 화면에 표시합니다.

## 여행계획

### GET `/plans`

| 쿼리 | 값 | 화면 |
| --- | --- | --- |
| `status` | `DRAFT`, `COMPLETED` | S4-0은 `status=DRAFT` |
| `owner` | `me`, `shared` | S5-1 내 계획 / 공유받은 계획 |
| `period` | `UPCOMING`, `PAST` | Figma 여행목록의 "다가오는 여행" / "지난 여행". 종료일이 오늘 이후면 `UPCOMING` |
| `page`, `size`, `sortType` | 페이지 | S5-1 |

```json
{
  "plans": [
    {
      "planId": 7,
      "name": "오사카 3박 4일",
      "startDate": "2026-11-14",
      "endDate": "2026-11-17",
      "city": "오사카",
      "status": "DRAFT",
      "completedDayCount": 1,
      "totalDayCount": 4,
      "placeCount": 5,
      "coverImageUrl": "https://storage.googleapis.com/...",
      "createdAt": "2026-07-17T09:00:00+09:00",
      "ownerUserId": 1,
      "ownerNickname": "보영",
      "members": [
        { "userId": 1, "nickname": "보영", "role": "OWNER" },
        { "userId": 4, "nickname": "민지", "role": "EDITOR" }
      ]
    }
  ],
  "totalCount": 16
}
```

- 진행률은 `completedDayCount / totalDayCount`입니다.
- `coverImageUrl`은 그 계획 첫 노드의 카드 사진입니다. 노드가 없으면 `null`.
- `totalCount`는 "지난 여행 15" 같은 개수 표시에 씁니다.

### POST `/plans`

```json
{
  "name": "오사카 3박 4일",
  "startDate": "2026-11-14",
  "endDate": "2026-11-17",
  "city": "오사카",
  "cityPlaceId": "ChIJ...",
  "latitude": 34.6937,
  "longitude": 135.5023
}
```

- 기간에 맞춰 1일차~n일차를 서버가 만듭니다.
- 여행 장소에 해당하는 보관함 장소 카드를 불러옵니다. 0개여도 계획은 만듭니다.
- `201 { "planId": 7, "status": "DRAFT", "totalDayCount": 4, "loadedPlaceCount": 27 }`
- 기간 오류는 `400 INVALID_PLAN_PERIOD`.

### GET `/plans/{planId}`

```json
{
  "planId": 7,
  "name": "오사카 3박 4일",
  "startDate": "2026-11-14",
  "endDate": "2026-11-17",
  "city": "오사카",
  "status": "DRAFT",
  "role": "OWNER",
  "ownerUserId": 1,
  "ownerNickname": "보영",
  "stays": [
    { "planStayId": 3, "placeId": 55, "name": "오리엔탈 호텔", "latitude": 34.69, "longitude": 135.5 }
  ],
  "days": [
    {
      "planDayId": 21,
      "dayNumber": 1,
      "date": "2026-11-14",
      "isCompleted": true,
      "areas": [
        { "name": "난바", "latitude": 34.6659, "longitude": 135.5013 }
      ],
      "nodes": [
        {
          "planNodeId": 301,
          "orderIndex": 0,
          "placeId": 101,
          "category": "FOOD",
          "name": "이치란 라멘",
          "latitude": 34.668,
          "longitude": 135.501,
          "imageUrl": "https://storage.googleapis.com/...",
          "alternatives": [
            { "planAlternativeId": 9, "placeId": 120, "name": "카페 모닝", "category": "CAFE" }
          ]
        }
      ]
    }
  ]
}
```

- 응답에 `tips` 목록이 같이 붙습니다. 그 도시의 교통·팁 카드로, 계획 지도의 "팁" 탭에서 보기만 합니다: `"tips": [ { "placeId": 130, "category": "TIP", "name": "지하철 1일권은 640엔", "imageUrl": "..." } ]`
- 읽기 전용으로 공유된 계획은 로그인 없이 조회됩니다. 공유를 켜지 않은 계획은 `404` 또는 `403 PLAN_FORBIDDEN`.
- 함께 편집 링크로 들어온 로그인 사용자는 편집 멤버로 추가됩니다.

### PATCH `/plans/{planId}`

`name`, `startDate`, `endDate`, `city` 중 바꿀 것만. BE 문서에는 없지만 Figma에 "계획 편집" 화면이 있어 넣습니다. 기간을 줄여 없어지는 일자의 노드를 어떻게 할지는 정해야 합니다.

### DELETE `/plans/{planId}`

`204`.

### PUT `/plans/{planId}/stays`

```json
{ "placeIds": [55] }
```

숙소 없이 건너뛰면 빈 목록을 보냅니다. `200` → `stays`.

### PUT `/plans/{planId}/days/{dayNumber}/areas`

```json
{ "areas": [ { "name": "난바", "latitude": 34.6659, "longitude": 135.5013 } ] }
```

좌표는 FE가 `GET /place-search`로 구역을 검색해 얻은 값을 보냅니다.

### PUT `/plans/{planId}/days/{dayNumber}`

그 날의 순서를 통째로 받아 다시 매깁니다.

```json
{
  "nodes": [
    { "placeId": 101, "alternativePlaceIds": [120] },
    { "placeId": 102, "alternativePlaceIds": [] }
  ],
  "isCompleted": true
}
```

- 배열 순서가 `orderIndex`입니다.
- 같은 장소 카드는 한 계획 안에서 한 번만 확정할 수 있습니다.
- 플랜B는 맛집·카페·숙소·관광지·액티비티·쇼핑 중 하나면 노드와 다른 카테고리도 저장할 수 있습니다. 교통·팁 카드는 제외합니다.
- 저장 응답의 `nodes[].alternatives[].category`와 계획 상세 응답의 해당 필드는 플랜B 장소의 카테고리입니다.
- 노드가 빠지면 그 노드의 플랜B도 같이 지웁니다.
- 모든 일자가 완성되면 계획 상태가 `COMPLETED`가 됩니다.
- 읽기 전용 멤버가 부르면 `403 PLAN_FORBIDDEN`.

### PATCH `/plans/{planId}/days/order`

```json
{ "dayNumbers": [2, 1, 3, 4] }
```

지금 2일차를 1일차로 옮기는 예시입니다.

### POST `/plans/{planId}/copies`

`201 { "planId": 15 }`. 복제본은 부른 사람의 `DRAFT` 계획이 됩니다.

### POST `/plans/{planId}/ai-drafts` (S4-2 AI 초안, 2026-11-13 추가)

1단계(여행명·장소·기간)로 만든 계획에 AI가 숙소와 일자별 노드 순서를 채웁니다. Notion 기획 "혹은 1. 이후 (→ 계획 초안 생성 → 수정)"을 따른 것이고, 요청 본문은 없습니다.

- 후보: 계획 만든 사람의 보관함에서 계획 도시의 장소 카드(좌표 있는 것, 최근 60장까지). 교통·팁 카드는 넣지 않습니다.
- AI가 좌표를 보고 가까운 곳끼리 같은 날에 묶고, 하루 안은 이동이 짧은 순서로 놓습니다. 하루 최대 8곳, 후보가 많으면 다 넣지 않을 수 있습니다. 플랜B는 만들지 않습니다.
- 숙소 (2026-11-15 변경): 계획에 숙소가 이미 있으면(예약한 숙소를 `PUT /plans/{planId}/stays`로 먼저 넣어 둔 경우) **그대로 두고**, AI는 그 숙소 위치를 기준으로 동선만 짭니다. 이때 보관함의 다른 숙소 카드는 후보에서 뺍니다. 숙소가 비어 있을 때만 AI가 `STAY` 카드 중 1개를 골라 `stays`에 넣습니다.
- 기존 노드·플랜B는 덮어씁니다(FE가 확인 팝업). 모든 일자는 완성, 계획은 `COMPLETED`가 됩니다(2026-11-15 #60: 응답을 받으면 바로 S4-7 계획 완성 보기로 가요). 계획 수정에서 일자를 미완성으로 저장하면 지금 규칙대로 `DRAFT`로 돌아가요.
- `200` → `GET /plans/{planId}`와 같은 모양.

| 실패 | code |
| --- | --- |
| 보관함에 계획 도시의 장소 카드가 없음 | `400 AI_DRAFT_NO_PLACES` |
| AI 호출 실패(시간 초과, 형식이 두 번 깨짐) | `500 AI_DRAFT_FAILED` (기존 계획은 그대로) |
| 읽기 전용 멤버 | `403 PLAN_FORBIDDEN` |
| 남의 비공유 계획 | `404 PLAN_NOT_FOUND` |

## 경로

### GET `/routes?from=101&to=102&departAt=2026-11-14T10:00:00+09:00`

`from`, `to`는 `placeId`입니다. `departAt`이 없으면 현재 시각.

```json
{
  "totalMinutes": 18,
  "departAt": "2026-11-14T10:00:00+09:00",
  "arriveAt": "2026-11-14T10:18:00+09:00",
  "segments": [
    { "mode": "WALK", "minutes": 4, "lineName": null, "stopName": null },
    { "mode": "SUBWAY", "minutes": 12, "lineName": "미도스지선", "stopName": "난바역" },
    { "mode": "WALK", "minutes": 2, "lineName": null, "stopName": null }
  ],
  "polyline": "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
}
```

- 대중교통·도보·택시 중 가장 빠른 경로 하나만 내려줍니다. 실패는 `ROUTE_NOT_FOUND`.
- `polyline`은 그 경로의 길 모양입니다(Google encoded polyline, 정밀도 5). 지도에 동선을 실제 길을 따라 그릴 때 씁니다. 받지 못하면 null이고 FE는 두 장소를 직선으로 잇습니다(2026-11-19).
- `segments`는 화면 구간 막대용이에요. 이어진 도보·택시는 한 구간으로 합치고 대중교통은 노선마다 따로 둬요. 구간 `minutes`의 합은 `totalMinutes`와 같고, 각 구간은 1분 이상이에요(2026-11-17).
- 일본(오사카 등)은 Google 경로 API가 대중교통을 주지 않아 택시·도보만 나옵니다(2026-11-17 확인, [routes.md](routes.md)).
- 디자인의 "경로 간단히 보기"는 총 소요시간과 구간 막대만 보여 주고, 자세한 길 안내는 "지도 앱에서 길찾기"로 넘깁니다. 그래서 요금·환승 수·단계별 안내 문구는 뺐습니다. 지도 앱 주소는 FE가 두 장소의 좌표로 만듭니다.

## 공유

### POST `/plans/{planId}/share-links`

```json
{ "shareType": "READ_ONLY" }
```

`201 { "shareUrl": "https://[서비스 주소]/plan/7", "shareType": "READ_ONLY" }`. `shareType`은 `READ_ONLY` 또는 `EDIT`.

종류를 바꾸면 이미 들어온 멤버 역할도 바로 바뀌어요(`EDIT`→`EDITOR`, `READ_ONLY`→`VIEWER`, 12-21 SHR-01). 껐던 공유를 다시 켜면 같은 주소가 다시 열려요.

### DELETE `/plans/{planId}/share-links` (12-21 SHR-02)

OWNER만. `204`. 이미 꺼져 있어도 `204`. 편집 멤버는 `403 PLAN_FORBIDDEN`.

- 함께하던 멤버는 빠져요. 다시 켜고 링크로 들어오면 다시 멤버가 돼요.
- 꺼진 계획을 멤버가 아닌 사람(비로그인 포함)이 `GET /plans/{planId}`로 열면 `404 SHARE_LINK_DISABLED`. 한 번도 공유하지 않은 계획은 지금처럼 `404 PLAN_NOT_FOUND`.

## BE 문서에 없어 정해야 하는 것

| 항목 | 내용 |
| --- | --- |
| 로그아웃 | 리프레시 토큰을 서버에서 폐기할지 |
| 계획 수정 | 기간을 줄일 때 없어지는 일자의 노드 처리 |
| 가격 형식 | `priceText` 문구 하나로 가는 것에 대한 FE 합의 |
| 구역 반경 | `radiusM` 기본값 |
| 디자인에 없는 화면 | 인증번호 입력, 약관 동의, 비밀번호 찾기(이메일 입력·새 비밀번호), 마이 탭 |
| 재설정 링크 주소 | 메일에 넣을 FE 페이지 주소(`/password-reset?token=`)와 메일 발송 서비스 |
| 공유 끄기 | 공유 링크를 끄는 API |
| AI 초안 | S4-2. 우선순위 '하'라서 직접 만들기 이후 |
| 페이지 응답 | `sortType` 값과 `totalCount` 등 필드 이름 |

Notion "예외상황 처리"에는 있고 BE 문서에는 없는 동작도 있습니다. 서버가 막을지 FE가 확인 팝업만 띄울지 정해야 합니다.

| 예외 | Notion의 동작 |
| --- | --- |
| 중복 링크 붙여넣기 | "이전에 수집한 적 있는 링크에요, 다시 수집할까요?" |
| 보관함에 이미 있는 장소 | 새 카드로 대체할지 묻기 |
| 계획에 포함된 카드 삭제 | "계획에 포함된 카드에요 정말 삭제하시겠습니까?" |
| 같은 기간에 다른 계획 | "선택한 기간 내에 다른 계획이 존재해요. 계획을 생성하시겠어요?" |

## Figma 디자인을 보고 바꾼 것 (2026-11-10)

| 대상 | 변경 | 디자인 근거 |
| --- | --- | --- |
| `GET /sources` | 추가 | 링크 홈 "최근 수집 내역" |
| 가격 | `price` 객체 → `priceText` 문구 | 카드 "¥960~980", 직접 추가 "1,078엔부터" |
| 카드 | `reviewCount`, `openingHours`, `accessText` 추가 | 카드의 리뷰 수, 영업시간, 찾아가는 길 |
| `GET /places` | `latitude`, `longitude`, `radiusM` 쿼리 추가 | 구역 주변 카드만 표시 |
| 구역 | 이름 목록 → 이름 + 좌표 | 위와 같음 |
| `GET /plans` | `period`, `coverImageUrl`, `members`, `createdAt`, `totalCount` 추가 | 여행목록의 다가오는/지난 여행, 커버 사진, 멤버 아바타 |
| `GET /plans/{planId}` | `tips` 추가 | 계획 지도의 "팁" 탭 |
| `PATCH /plans/{planId}` | 확정 | "계획 편집" 화면 |
| `GET /routes` | 요금·환승 수·단계별 안내 삭제, `stopName` 추가 | "경로 간단히 보기", "지도 앱에서 길찾기" |
| 닉네임 | 1~8자 | 온보딩 안내 문구 |
