# 확정된 결정 (AGENTS.md 이후)

- 기준일: 2026-11-12. `AGENTS.md`는 11/4에 쓰여서 아래 내용과 다른 곳이 있습니다. **다르면 이 문서를 따릅니다.**
- 출처: 11/1·11/6 회의록, Figma 디자인(11/10), API 명세서·ERD·역할 분담(11/10~11/12).
- "FE 합의 필요"로 표시한 것은 지금 형태로 만들되, PR 본문 "정한 것"에 적습니다.

## 2026-12-24 STO-05 Google 장소 값은 장소 ID와 30일 좌표만 저장 (주인 승인 "추천안으로 진행", BE 1 파일 포함)

- 근거(2026-12-24 공식 문서 다시 확인): [Service Specific Terms](https://cloud.google.com/maps-platform/terms/maps-service-terms) 일반 조항 3(place_id 캐시 허용)·§15.3(Places 좌표는 30일까지, 그 뒤 삭제), [Maps Platform 약관](https://cloud.google.com/maps-platform/terms) 3.2.3(a)(b)(그 밖의 Google 값 저장 금지), [Places 정책](https://developers.google.com/maps/documentation/places/web-service/policies)("place ID를 저장하고 사용자가 장소를 볼 때 새로 불러와요"), [Place ID](https://developers.google.com/maps/documentation/places/web-service/place-id)(낡은 ID는 404).
- **저장:** `google_place_id`(계속), 좌표(받은 시각 `coordinates_fetched_at`과 함께 30일까지). 장소명·핵심 포인트·`accessText`·메모·AI 가격은 AI·사용자 값이라 저장해요. **저장 안 함:** Google 주소·영업시간·리뷰 수·가격·평점·사진 name. `POST /places`는 `googlePlaceId`가 있는 카드의 주소·영업시간과 모든 카드의 리뷰 수를 버려요. `PATCH`로 사용자가 고친 주소·영업시간은 사용자 값이라 저장해요.
- **분석 보강:** Text Search Enterprise(1,000건당 $35)를 IDs Only(무료) + Place Details Essentials 좌표($5, 월 무료 1만)로 바꿨어요. 좌표 조회가 429·오류로 실패해도 찾은 장소 ID는 초안에 남겨서 좌표 없이 저장되고, 갱신 작업이 나중에 채워요. Google이 그 ID를 모른다고(404) 하면 ID 없이 초안만 남겨요. 11-18 #83의 "Google 가격으로 채우기"는 없앴어요.
- **검사 규칙 변경:** 장소 카드는 `googlePlaceId`가 있으면 주소·좌표 없이도 저장돼요(만료 초안). 없으면 지금처럼 주소·좌표 필수예요. 위 "서버에서 검사할 규칙"의 장소 카드 필수를 이렇게 바꿔요.
- **30일 좌표:** `PlaceCoordinateRefresher`가 10분마다 30일 지난 좌표를 지우고(휴지통 카드·`source_link.draft_json` 초안 포함, `PLACES_COORDINATE_PURGE_ENABLED`), 27일 지난 좌표를 다시 받아요(`id,location,movedPlaceId`, Essentials). 대상은 최근 30일 안에 로그인한 회원의 카드와 끝난 지 30일이 안 된 계획의 카드예요. 쉬는 회원 카드는 비용 때문에 갱신하지 않고, 다시 로그인하면 다음 작업이 채워요. ID가 바뀌면 고치고, 옮긴 가게는 새 ID로, 낡은 ID(404)는 이름+도시로 다시 찾아요(IDs Only). 실패는 1시간, 못 찾음은 하루 뒤 다시 해요. Google이 429를 주면 하루 할당량이면 다음 태평양 시간 자정까지, 분당 한도면 그 회차만 갱신을 멈추고 30일 지난 좌표 정리는 계속 돌아요(분당인지 알 수 없으면 하루로 봐요). 인스턴스별 하루 호출 한도 `PLACES_COORDINATE_REFRESH_DAILY_LIMIT`(기본 2,000, 운영 VM은 장소 상세 하루 할당량 33건 때문에 10, [deployment-vm.md](deployment-vm.md)). 끄는 법 `PLACES_COORDINATE_REFRESH_ENABLED=false`.
- **읽을 때도 막음:** 작업이 돌기 전에도 30일 지난 좌표는 목록·상세·계획·경로·AI 초안·분석 초안 응답에서 `null`이고, 반경 필터 DB 조회는 `coordinates_fetched_at >= 지금−30일` 조건으로 빼요. 받은 시각이 없는 좌표는 장소 ID가 없을 때(사용자·관리자 입력)만 써요.
- **최근 로그인 판정:** BE 1 `refresh_token.expires_at`을 읽기만 해요. 만료는 로그인 시각 + `app.jwt.refresh-token-days`(14)이고 재발급해도 늘지 않아서(`AuthService`), 기준은 `expires_at >= 지금 − 30일 + 14일`(= 지금 − 16일)이에요. 로그아웃하면 토큰 행이 지워져 쉬는 회원으로 봐요.
- **DB:** [sql/009-place-coordinates-fetched-at.sql](sql/009-place-coordinates-fetched-at.sql)을 008 다음, 배포 전에 수동 적용해요(prod validate). 기존 Google 좌표는 27일 전에 받은 것으로 적어 배포 직후 다시 받아요.
- **카드 상세:** `GET /places/{placeId}/google-details`(내 카드만, `Cache-Control: no-store`)가 Place Details Enterprise 1건(`id,location,movedPlaceId,formattedAddress,regularOpeningHours.weekdayDescriptions,userRatingCount,priceRange,priceLevel,googleMapsUri`)으로 주소·영업시간·리뷰 수·가격·지도 링크를 불러와요. 평점·리뷰 본문·사진은 요청하지 않아요. 같은 응답의 좌표로 카드 좌표를 새로 써요. 회원당 분당 30회·하루 300회(인스턴스별 메모리), 끄는 법 `PLACES_DETAILS_ENABLED=false`. 새 에러 코드 `PLACE_DETAILS_FAILED`(502), `PLACE_DETAILS_TOO_FREQUENT`(429), 문구 제안, FE 공유 필요. FE는 카드 보기 화면에서 보이는 카드에 0.6초 머물 때만 불러요.
- **하지 않은 것:** 기존 카드에 이미 저장된 주소·영업시간·리뷰 수·가격과 초안 JSON의 같은 값은 지우지 않아요. 11-16 결정("기존 보관함 데이터는 삭제하지 않음")과 부딪히고 사용자가 고친 값과 구분이 안 돼 되돌릴 수 없어서 주인 결정 대기예요. 계획 도시 좌표(`plan.latitude/longitude`)와 구역 좌표(`plan_day_area`)도 Google 좌표지만 다음 작업이에요(약관 위험 남음). AI 초안이 Google 좌표를 Gemini에 넘기는 일은 약관 3.2.3(c) 해석 여지가 있어 위험으로만 적어 둬요.
- **고친 BE 1 파일:** `PlaceEnrichmentService`, `SourceService`(30일 지난 초안 좌표 빼기), `SourceLinkRepository`(초안 좌표 정리 쿼리), `SourceDraftCoordinateCleaner`(새 파일), `infra/map`(`PlacesClient.searchIds`, `GooglePlacesClient.searchIds`, 새 `PlaceDetailsClient`·`GooglePlaceDetailsClient`·`PlaceLocation`), `application.yml`. `refresh_token`은 읽기만 해요.

## 2026-12-24 12-21 기획서 바로 구현 항목 (주인 지시 "바로 만들 수 있는 것부터", BE 1 파일 포함)

- 권보영 님 12-21 기획서·기능명세서·정책정의서 중 충돌·보류 없는 항목만 만들었어요. 브랜치: `feature/1221-card-photo-source`, `feature/1221-youtube-unlisted-fallback`, `feature/1221-source-intake-rules`, `feature/1221-share-controls`, `feature/1221-account-deletion`(모두 `main`에서 따로 땀).
- **STO-02 사진:** 인스타·네이버 사진의 Cloud Storage 복사와 서버 시작 백필을 기본으로 꺼요(`IMAGES_ARCHIVE_EXTERNAL`, `IMAGES_BACKFILL_ON_STARTUP`, 기본 false). 11-19 #87을 바꿔요. 이미 옮긴 `places/archive/` 파일·기존 `image_url`은 그대로예요. 장소 사진을 못 찾았을 때 대신 넣는 원본 썸네일은 유튜브만 써요. 그래서 **AI 장소 카드도 사진 없이 저장**해요("서버에서 검사할 규칙"의 장소 카드 필수에서 `imageUrl`을 빼요, 필수는 주소·좌표). FE는 Google 장소 사진 → 카드 사진 → 카테고리 기본 이미지 순으로 보여요.
- **SRC-01·02:** 카드 저장·목록·상세 응답에 `platform`(`YOUTUBE`·`INSTAGRAM`·`NAVER_BLOG`·`ETC`·`MANUAL`). AI 카드는 저장된 `source_url` 호스트로 정하고, 직접 추가 카드는 `MANUAL`. `GET /place-photos`의 `attributions[]`에 `photoUri`(작성자 아바타), 응답에 사진의 `googleMapsUri`. 같은 Google 응답 값이라 호출·요금 그대로예요.
- **COL-03 유튜브:** `videos.list`에 `status`를 더해 일부 공개(`unlisted`)면 Gemini 전에 `SOURCE_UNLISTED`(400). 키가 없으면 판정 안 함. Gemini가 영상 입력을 400·403으로 거부하면 제목·설명란 글만으로 한 번 더 불러요(429·5xx는 작업 큐 재시도). 대체 결과는 영상 시점(`sourceTimestampSec`)이 없고 분석 캐시에 저장하지 않아요.
- **COL-02 지원 출처:** 유튜브·인스타·네이버 블로그(`blog.naver.com`, `m.blog.naver.com`, `naver.me`)만 받아요. 하나라도 그 밖이면 요청 전체 `400 UNSUPPORTED_SOURCE`, 아무것도 저장 안 함(FE가 칸마다 먼저 막음). 기존 `ETC` 링크·카드는 그대로.
- **COL-06 중복 (11-12 결정 #9 변경):** "중복 링크는 서버가 막지 않음"을 바꿔요. 키는 유튜브 영상 ID · 인스타 게시물 코드(`/p/`·`/reel/`·`/reels/`·`/tv/`) · 네이버 `blogId/logNo`. `naver.me` 짧은 주소는 키가 없어 검사 안 함. 비교 대상은 보관함 카드(휴지통 제외)의 `source_url`과 아직 분석 중(`PENDING`·`ANALYZING`)인 링크. 일부 중복이면 그 링크만 접수 즉시 `FAILED DUPLICATE_SOURCE`("이미 저장된 링크예요"), 모두 중복이면 내역을 만들지 않고 `409`. 같은 요청 안의 반복은 첫 번째만 남겨요. 중복 장소·같은 기간 계획은 지금처럼 막지 않아요. DB 변경 없음(요청 때 계산, 사용자가 많아지면 `source_link.dedup_key` 칼럼으로).
- **COL-07 하루 한도:** 회원당 서울 0시부터 30개(`ANALYSIS_DAILY_LINK_LIMIT`, 0이면 끔). 이번 요청과 합쳐 넘으면 요청 전체 `429 DAILY_ANALYSIS_LIMIT_EXCEEDED`. 중복으로 접수 즉시 실패한 링크는 세지 않고, 분석이 실패한 링크는 세요. `ADMIN_USER_IDS`·`DEMO_USER_IDS`·`ANALYSIS_LIMIT_EXEMPT_USER_IDS`는 빼요. 접수 때 회원 행을 잠가 같은 회원 요청을 줄 세워요.
- **SHR-01·02·05 공유:** 공유 종류를 바꾸면 이미 들어온 멤버 역할도 바로 바뀌어요(결정 #7의 "이미 멤버면 그대로"를 바꿈). `DELETE /plans/{planId}/share-links`(OWNER만, 204)로 끄면 함께하던 멤버도 빠지고, 멤버가 아닌 사람이 열면 `404 SHARE_LINK_DISABLED`(한 번도 공유 안 한 계획은 지금처럼 `PLAN_NOT_FOUND`). 다시 켜면 같은 `/plan/{planId}` 주소가 열려요("다시 공유 시 새 링크"는 고정 주소와 충돌해 하지 않음). 계획 보기 응답에 `ownerUserId`·`ownerNickname`.
- **STO-06 탈퇴:** `DELETE /users/me`(204). 비밀번호 재확인 없이 FE 확인 팝업만. 보관함 카드(휴지통 포함)·내 계획·분석 기록·계정·로그인 기록·문의·인증번호·재설정 요청을 지워요. 내 카드를 쓴 다른 회원 계획의 노드·플랜B·숙소도 빠지고(결정 #9와 같은 규칙), 그 노드에 달린 다른 회원 카드의 플랜B도 같이 지워요. 내가 멤버였던 계획에서는 내 멤버 행만 빠져요. **Cloud Storage에 올린 사진은 지우지 않아요**(출시 전 따로 정리).
- **DB:** [sql/008-plan-share-disabled.sql](sql/008-plan-share-disabled.sql)(`plan.share_disabled_at`)을 007 다음, 배포 전에 수동 적용해요(prod validate). 그 밖의 항목은 DB 변경 없음.
- **새 에러 코드:** `SOURCE_UNLISTED`(400), `UNSUPPORTED_SOURCE`(400), `DUPLICATE_SOURCE`(409), `DAILY_ANALYSIS_LIMIT_EXCEEDED`(429, 문구 제안), `SHARE_LINK_DISABLED`(404, 문구 제안). 모두 `ErrorCode`의 BE 2 블록에 넣었어요. FE 공유 필요.
- **고친 BE 1 파일:** `PlaceEnrichmentService`, `SourceUrlParser`, `SourceService`, `SourceLinkRepository`, `Platform`, `YoutubeDataClient`, `YoutubeContentFetcher`, `NaverBlogUrl`(public으로), `GooglePlacePhotoClient`, `MapsPhoto`, `MapsPlace`, `PlacePhotoController`, `domain/user/**`, `OpenApiConfig`, `application.yml`.
- 이번에 하지 않은 것: COL-04 인스타 스크린샷·캡션, MAP-02, ACC-01·04, COL-01·대기열, STO-05, SRC-04.

## 2026-12-23 인스타 분석: 카드 0장 원인 구분, 대표 사진 같이 보기 (주인 결정 A+B, BE 1 파일 포함)

- 문제: VM 이전 뒤 인스타 릴스가 로그 없이 `AI_EXTRACTION_FAILED`로 실패했어요. IP 차단이 아니라, 캡션("나만의 일본여행 필수코스 =>원두사냥 #해시태그")에 가게 이름이 없어 Gemini가 카드 0장을 냈고 서버가 그걸 조용히 실패로 기록한 것이었어요.
- A. 정상 응답인데 카드가 0장이면 새 링크별 실패 코드 `AI_NO_PLACE_FOUND`("링크에서 장소 이름을 찾지 못했어요. 가게 이름이 나온 링크를 넣어 주세요.", 제안)로 두고 다시 시도하지 않아요. Gemini 호출 실패·형식 오류·너무 많은 카드는 지금처럼 `AI_EXTRACTION_FAILED`, 수집 실패는 `SOURCE_FETCH_FAILED`예요. **FE 공유 필요**(새 코드, 문구는 그대로 띄우면 돼요).
- A. 로그: 카드 0장이면 `카드 0장` 경고(링크 ID·시도·출처·본문 길이·사진 유무·도시 유무). 분석 실패 로그에 원인 예외 종류와 수집기 실패 문구(`reason`)를 더했어요. 캡션·본문 원문과 Gemini 응답 본문은 남기지 않아요.
- A. 프롬프트: 해시태그·감상만 있고 장소 이름도 따라 할 정보도 없으면 `cards: []`, 교통·팁 카드는 따라 할 수 있는 정보가 있을 때만. 시스템 지시문이 바뀌어 유튜브 분석 캐시는 한 번씩 다시 채워져요.
- B. 인스타 대표 사진(og:image)을 메모리로만 받아 캡션과 같이 Gemini에 `inline_data`로 넘겨요. 저장하지 않고(Meta 약관), JPEG·PNG 512KB 이하·3초 제한, 못 받으면 캡션만이에요. 끄는 법 `APP_ANALYSIS_INSTAGRAM_IMAGE_ENABLED=false`. 자세한 규칙은 [instagram-fetcher.md](instagram-fetcher.md).
- 비용: 사진 1장이 입력 약 1,100토큰(Gemini 3 기본 해상도)이고, 이번 시험에서 생각(thinking) 토큰이 약 300~460 → 2,900~4,400으로 늘었어요. 인스타 링크에만 해당해요.
- 네이버 블로그는 바꾸지 않았어요(본문에 가게 이름이 있는 경우가 대부분).
- API 형식·DB 변경 없음(`FetchedContent`에 메모리 전용 `image` 항목 추가, 기존 생성자 유지). BE 1 소유 `infra/fetcher`(`FetchedContent`, `InstagramCaptionFetcher`)와 `domain/source/service`(`SourceAnalysisRunner`, `AnalysisStateService`)를 고쳤어요. BE 1 검토가 필요해요.

## 2026-12-20 유튜브 장소 추출 개선: 제목·설명란, 긴 영상 fps, 분석 캐시 (사용자 요청, BE 1 파일 포함)

- 주인 결정(추천 1). 계획·근거·비용은 [plan-youtube-extraction.md](plan-youtube-extraction.md)에 있어요. 인스타·블로그는 그대로예요.
- 제목·설명란: YouTube Data API `videos.list`(part=snippet,contentDetails, 1단위)로 제목·설명란·태그·길이를 받아 영상과 같이 Gemini에 넘겨요. 키는 새 환경 변수 `YOUTUBE_API_KEY`. 키가 없거나 실패·빈 응답이면 지금과 똑같이 영상만 넘겨요. 설명란은 URL·이메일·멘션만 지우고 2,000자에서 자르고, 광고·협찬 판단은 프롬프트에 맡겨요.
- fps: 3분 넘는 영상만 초당 0.5장, 3분 이하·길이를 모르면 지금처럼 1장(요청에 fps를 넣지 않음). 설정 `GEMINI_VIDEO_SHORT_FPS`·`GEMINI_VIDEO_LONG_FPS`·`GEMINI_VIDEO_LONG_MIN_SEC`.
- 캐시: 새 테이블 `youtube_extraction_cache`. 같은 영상 ID + 같은 Gemini 요청(모델·프롬프트·제목·설명란·fps)이면 Gemini를 다시 부르지 않아요. 30일 만료, 카드 0장은 저장 안 함, 회원·원본 주소·설명란 원문은 저장 안 함. 끄는 법 `YOUTUBE_EXTRACTION_CACHE_ENABLED=false`.
- DB: [sql/007-youtube-extraction-cache.sql](sql/007-youtube-extraction-cache.sql)을 작업 큐 SQL 006 다음, 배포 전에 수동 적용해요(prod validate). API 형식 변경 없음.
- BE 1 소유 `infra/fetcher`(`YoutubeContentFetcher`, `FetchedContent` 주석·필드 추가)를 고치고 `YoutubeVideoId`·`YoutubeDataClient`·`YoutubeMetadataText`를 더했어요. BE 1 검토가 필요해요.
- 확인 필요: 키 발급·Secret 연결(주인), YouTube 개발자 정책 III.E.4의 "API Data로 새 데이터를 만들지 않는다" 조항 해석, Data API 헤더 키 인증과 generateContent의 `videoMetadata.fps`는 로컬 실제 호출 1회로 확인.

## 2026-11-28 메모리 작업 대기열 → MySQL 테이블 큐 (주인 승인, BE 1 파일 포함)

- 문제: 링크 분석·재설정 메일이 메모리 스레드 풀에만 있어서 재배포·재시작 때 진행 중 분석이 실패로 끝나거나 멈추고, 재설정 요청은 사라졌어요(검토 문서 queue-review-2026-11-27).
- 링크 분석: `source_link`에 `attempts`·`lease_until`·`next_attempt_at`을 더해 그 행을 큐로 써요(새 테이블보다 단순해서: 행이 이미 상태를 갖고 있고 결과·집계도 그 행에 써요). `SKIP LOCKED`로 집고, 임대가 끝난 분석 중 링크도 다시 집고, 최대 3번이에요. 정상 종료로 끊긴 작업은 실패 대신 대기로 되돌려요. 기한 초과·Gemini 429/5xx·연결 실패·수집 중 소켓 오류/시간 초과/5xx는 30초·2분 뒤 다시 시도해요(수집기 3개가 원래 예외를 원인으로 담게 고침). 상세 조회의 "3분 지나면 실패"는 "접수 30분 또는 시도를 다 쓴 채 임대 만료"로 바꿨어요. 자세한 규칙은 [source-analysis.md](source-analysis.md).
- 재설정 메일: `password_reset_request` 테이블을 새로 만들어 200 전에 접수를 커밋해요. 가입 여부와 관계없이 같은 INSERT 한 번이고, 회원 확인·60초 제한·발송은 작업자가 해요. SMTP는 트랜잭션 밖이에요. 이메일 원문은 처리 직후와 접수 30분 뒤 지우고, 끝낸 행은 하루 뒤 지워요. `POST /auth/password-reset`에 IP별 분당 5회 제한(429 `PASSWORD_RESET_TOO_FREQUENT`, FE 공유 필요)을 넣었어요. 자세한 규칙은 [password-reset.md](password-reset.md).
- DB 변경: [sql/006-db-job-queue.sql](sql/006-db-job-queue.sql)을 배포 **전에** 수동 적용해요(prod `ddl-auto=validate`). 새 의존성 없음. 메모리 풀(`analysisExecutor`, `passwordResetExecutor`)과 SOURCE_ANALYSIS_BUSY 발생 경로는 없앴어요(코드는 남김).
- 새 설정은 `ANALYSIS_CONCURRENCY`(기본 2), `PASSWORD_RESET_TRUSTED_PROXY_HOPS`(기본 1), `PASSWORD_RESET_IP_LIMIT_PER_MINUTE`(기본 5)예요.
- BE 1 검토 대상은 `domain/source/**`, `domain/auth/**`, `global/config/AsyncConfig`, `ErrorCode`의 BE 1 블록과 `infra/fetcher/web`의 `SafeWebClient`·`PublicNetworkPolicy`·`NaverBlogContentFetcher`·`InstagramCaptionFetcher`·`WebContentFetcher`·`UpstreamServerErrorException`이에요.

## 2026-11-19 #97 계획 도시와 카드 도시를 행정 단위 끝말 없이 비교 (테스트 흐름에서 발견)

- 문제: 계획 도시는 FE 도시 검색 결과("오사카시"), 링크 분석 카드 도시는 AI가 뽑은 이름("오사카")이라 글자 그대로 비교하면 달라요. 운영에서 카드 26장을 저장한 뒤 "오사카시" 계획으로 AI 초안을 만들면 400 `AI_DRAFT_NO_PLACES`였어요.
- 결정 #5("계획 도시와 글자가 같은 카드")를 바꿔요: 띄어쓰기·대소문자와 끝의 행정 단위(특별자치시·특별자치도·특별시·광역시·city·시·부·도·현)를 떼고 같으면 같은 도시예요. 떼고 한 글자만 남으면 떼지 않아요(`CityNames`).
- 적용: AI 초안 후보, 계획 보기 `tips`, 계획 만들기 응답의 `loadedPlaceCount`. 카드 수가 해커톤 규모라 그 회원의 카드를 카테고리로 가져와 서버에서 걸러요.
- API·DB 변경 없음.

## 2026-11-19 #95 걸어서 15분 이내 구간은 도보 경로 (사용자 요청, BE 1 파일 포함)

- 문제: 오사카는 대중교통이 안 나와 모든 구간이 택시로 골라졌어요. 계획 10의 돈키호테 → 구로몬 시장은 직선 548m인데 택시 길은 1.5km라 지도 동선이 일방통행 길을 따라 빙 돌았어요.
- `GET /routes`는 도보가 15분 이내면 택시·대중교통이 더 빨라도 도보 경로(소요시간·구간·길 모양)를 내려요. 15분을 넘으면 지금처럼 가장 빠른 수단이에요. 도보 조회에 실패하면 가장 빠른 수단이에요.
- 도보는 이미 같은 요청에서 조회하던 값이라 Google 호출 횟수는 그대로예요. API 형식·DB 변경 없음.
- BE 1 소유 `infra/map/GoogleRoutesClient`와 그 테스트(`GoogleRouteDepartureTest`의 가짜 도보 시간 10분 → 20분)를 고쳤어요. BE 1 검토가 필요해요.

## 2026-11-19 #93 구간 경로에 길 모양 추가 (사용자 요청, BE 1 파일 포함)

- 문제: 계획 지도의 동선이 장소끼리 직선으로만 이어졌어요. 서버가 Google에서 소요시간과 수단만 받고 길 모양은 받지 않았어요.
- `GET /routes` 응답에 `polyline`(Google encoded polyline, 없으면 null)을 추가했어요. 가장 빠른 경로로 고른 그 경로의 길 모양이에요.
- Google 호출 횟수는 그대로예요. 같은 호출의 요청 항목에 `routes.polyline.encodedPolyline`만 더했어요. 이 항목 때문에 요금 구간이 달라지는지는 Google Cloud 결제 화면에서 확인이 필요해요.
- 길 모양은 저장하지 않아요. 기존 30초 메모리 캐시에만 같이 들어가요.
- 형식이 이상하거나 2만 자를 넘으면 null로 내려요. 소요시간과 구간은 그대로 내려요.
- BE 1 소유 `infra/map`(`GoogleRoutesClient`, `RouteEstimate`)을 고쳤어요. BE 1 검토가 필요해요. DB 변경 없음.

## 2026-11-19 #91 목록·계획 응답에 googlePlaceId 추가 (사용자 요청)

- 문제: #88로 숙소 검색 카드가 사진 없이 저장되는데, 저장한 뒤에는 마커가 흰 핀이었어요. FE는 `googlePlaceId`가 있으면 Google 사진으로 마커를 그리는데(FE #74) 목록·계획 응답에 그 값이 없었어요. 운영에서 확인했어요.
- 추가한 곳: `GET /places`의 `places[]`, `GET·PATCH /plans/{planId}`의 `stays[]`와 `days[].nodes[]`, `PUT /plans/{planId}/days/{dayNumber}`의 `nodes[]`. 값이 없으면 null이에요.
- 항목만 더한 것이라 기존 FE는 그대로 동작해요. 읽기 전용 공유 계획에서도 내려가요(Google 장소 ID는 공개 값이에요). DB 변경 없음.

## 2026-11-19 #87 카드 사진을 저장소로 옮기기 (사용자 요청)

- 문제: 링크 분석 카드의 `imageUrl`은 원본 썸네일 주소예요. 인스타그램 주소에는 만료 시각(`oe`)이 있어서 며칠 뒤 사진이 사라져요. 11/17에 만든 카드는 11/22 08:42(KST)에 만료돼요.
- `POST /places`로 카드를 저장할 때, 우리 저장소 주소와 유튜브 썸네일(`*.ytimg.com`, 만료 없음)이 아닌 사진은 Cloud Storage `places/archive/`로 옮기고 그 주소를 저장해요. 같은 요청 안의 같은 사진은 한 번만 옮겨요.
- 옮기지 못하면(내려받기 실패·1MiB 초과·PNG/JPEG 아님·저장 실패) 원래 주소로 저장해요. 카드 저장은 막지 않아요. 로그에 `stage=download|validate|store`와 호스트만 남겨요.
- 이미 저장된 카드는 서버가 뜰 때 한 번 옮겨요(`PlaceImageBackfill`, 한 번에 사진 300장까지). 옮긴 카드는 다음부터 대상이 아니에요. 휴지통 카드는 옮기지 않아요.
- 끄는 법: `app.images.archive-external=false`(옮기기 전체), `app.images.backfill-on-startup=false`(기존 카드 옮기기만).
- Google Places 사진은 대상이 아니에요. 11-15 결정("Places 사진을 Storage로 영구 복사하지 않아요") 그대로예요. 지금 카드에는 Google 사진 주소가 들어가지 않아요.
- 외부 사진은 링크 본문 수집과 같은 규칙으로 받아요(https·공개 주소만, 이동마다 재검사, 검사한 IP로만 접속). BE 1의 기존 파일은 고치지 않고 `infra/fetcher/web`에 `RemoteImageClient`만 추가했어요. BE 1 검토가 필요해요.
- API 형식·DB 구조 변경 없음. 기존 카드의 `image_url` 값이 저장소 주소로 바뀌어요.
- 확인 못 한 것: 실제 Cloud Storage 저장은 로컬에 버킷이 없어 확인하지 못했어요(로컬 로그는 `stage=store`에서 멈춤). 저장 코드는 `POST /images`와 같은 `StorageClient`예요.
## 2026-11-19 #88 직접 추가한 장소 카드는 사진 없이 저장 (사용자 요청)

- 문제: S4-3에서 숙소를 검색해 "이 숙소로 선택"을 누르면 `POST /places`가 400이었어요. 검색으로 만든 카드에는 사진이 없는데 서버가 장소 카드 사진을 필수로 검사했어요. 운영에서 재현했어요.
- 바꾼 것: 직접 추가한 장소 카드(`sourceLinkId` 없음)는 `imageUrl`이 없어도 저장·수정돼요. 주소·좌표는 그대로 필수예요.
- 그대로인 것: AI 카드(`sourceLinkId` 있음)는 사진·주소·좌표가 비면 지금처럼 `skipped`로 빠져요. 아래 "장소 카드 필수" 규칙에서 사진은 AI 카드에만 해당해요.
- FE는 사진 없는 카드의 지도 마커를 `googlePlaceId`로 받은 Google 사진으로 그려요(FE #74). 응답의 `imageUrl`은 null일 수 있어요. DB 컬럼은 이미 NULL 허용이라 변경 없어요.

## 2026-11-19 #85 검색한 장소의 Google 사진 조회 (사용자 요청, FE #74)

- `GET /place-photos?googlePlaceId=`를 추가했어요. S4-3 숙소 검색 등에서 고른 검색 결과의 마커에 사진을 넣는 용도예요. 형식은 [api-spec.md](api-spec.md)에 있어요.
- `GET /place-search`와 그 요청 항목은 바꾸지 않았어요("검색 응답에 사진을 넣지 않는다"는 기존 테스트 그대로). BE 1의 기존 파일은 고치지 않고 `infra/map`에 새 파일(`PlacePhotoClient`, `GooglePlacePhotoClient`, `MapsPhoto`)만 추가했어요. BE 1 검토가 필요해요.
- 사진 주소·사진 이름은 DB·Storage에 저장하지 않아요. 11-15 결정("Places 사진을 Storage로 영구 복사하지 않아요")과 같아요.
- 호출은 두 번이에요: 장소 ID로 사진 이름 조회(사진 항목만 요청) → 첫 사진 주소 조회. 사진이 없으면 두 번째 호출을 하지 않아요. 두 번째 호출에 Google 사진 요금이 들어요(사용자가 검색 결과를 고를 때 한 번). 정확한 단가는 Google Cloud 결제 화면에서 확인이 필요해요.
- 에러 코드는 새로 만들지 않고 `PLACE_SEARCH_FAILED`를 같이 써요. DB 변경 없음.

## 2026-11-18 #83 Google 가격으로 카드 가격 채우기 (사용자 요청, BE 1 파일 포함)

- 링크 분석 장소 카드의 `priceText`가 비어 있으면 Google 장소 정보의 가격으로 채워요. AI가 영상에서 뽑은 가격이 있으면 그 값을 그대로 두고, 숙소는 기존 규칙대로 항상 비워요.
- 가격 범위가 있으면 `¥1,000~2,000`(끝값이 없으면 `¥1,000~`), 범위가 없고 가격 수준만 있으면 `가격대 낮음·보통·높음·매우 높음`·`무료`로 적어요. 통화 기호는 JPY·USD·EUR·GBP만 쓰고 나머지는 통화 코드를 앞에 붙여요. 값이 숫자가 아니거나 시작·끝 통화가 다르면 비워요.
- 요청 항목 `places.priceRange`, `places.priceLevel`은 이미 받는 리뷰 수·영업시간과 같은 요금 구간(Text Search Enterprise)이라 요청 단가와 횟수가 그대로예요.
- API 형식·DB 변경 없음. `GET /place-search` 응답은 그대로예요. BE 1 소유 `infra/map`(`GooglePlacesClient`, `MapsPlace`)과 `PlaceEnrichmentService`를 고쳤어요. BE 1 검토가 필요해요.
- 가격도 주소·리뷰 수·영업시간처럼 Google 값을 저장하는 것이라 [places-enrichment.md](places-enrichment.md)의 저장 정책 검토 대상에 들어가요.

## 2026-11-17 시연 흐름 맞춤 (사용자 요청, BE 1 파일 포함)

- 시연 흐름(링크 7개: 인스타 릴스 2·게시물 4·유튜브 쇼츠 1 → 오사카 2박3일 → 동선·교통수단 → 공유)을 점검하고 사용자 요청으로 BE 1 파일 세 곳을 고쳤어요. BE 1 검토가 필요해요.
- `POST /sources` 링크 한도 5개 → 10개. 인스타 게시물(`/p/`) 지원, 계정명이 붙은 og:url과 `". `로 끝나는 실제 설명문 처리(이 둘 때문에 공개 릴스도 실패하고 있었어요, [instagram-fetcher.md](instagram-fetcher.md)). 출발 시각이 있는 차량 경로에 `TRAFFIC_AWARE`([routes.md](routes.md)).
- 일본은 Google 경로 API가 대중교통을 주지 않아 오사카 경로는 택시·도보만 나와요. 시연 대본에 반영해야 해요.

## 2026-11-16 #76 시연 관리자 (사용자 요청)

- Spring Boot가 관리자 정적 화면과 전용 API를 함께 제공해요. 기존 JWT와 도메인 검증을 재사용하며 새 의존성·DB 스키마는 추가하지 않아요.
- ADMIN_USER_IDS와 DEMO_USER_IDS를 따로 지정하고 기본은 빈 목록이에요. 초기화·샘플 생성은 지정된 데모 계정에만 허용해요. 초기화는 미리보기 ID 집합·확인 문구를 재검사하고, 진행 중 분석이나 다른 계정과 연결된 데이터가 있으면 차단해요.
- 계정·인증정보·Storage 파일·다른 계정 소유 데이터는 초기화하지 않아요. 관리자 카드 수정·휴지통·복원과 계획 삭제는 기존 도메인 서비스 규칙을 따라요. 상세 범위와 추가 API는 [admin.md](admin.md)에 있어요.
- 사용자 요청으로 테스트 실행·운영 실호출은 생략해요. feature/#76-demo-admin에서 main 대상 PR을 만들고 운영 설정 변경·실제 데이터 삭제·배포는 수행하지 않아요.

## 서비스·일정

- 서비스명은 **Wayvi**(구 ReelTrip). 패키지·레포 이름은 `AGENTS.md`의 `com.reeltrip`을 그대로 써도 됩니다(바꾸려면 사용자에게 먼저 묻기).
- 결과물 제출 11/20(금), 데모데이 11/22(일). 데모는 유튜브 쇼츠 링크로 준비합니다.
- 금요일(11/13) 전체 회의에서 FE와 API 형식을 확정합니다. 그 전까지 아래 형식으로 진행합니다.

## 담당 (AGENTS.md 15줄의 "BE 담당" 확정)

| | 이름 | 맡는 것 |
| --- | --- | --- |
| BE 1 | 반기태 (Notion "기태") | 회원·인증·메일, 링크 접수·가져오기·Places 보강·사진 복사, 사진 올리기, 장소 검색, 경로, 배포, `global/**` |
| BE 2 | 김승윤 | Gemini 추출(`infra/ai`), 요약카드, 여행계획, 공유·멤버 권한 |

- 링크 분석 경계: BE 1이 `FetchedContent`를 넘기고, BE 2가 `LlmClient.extractCards(FetchedContent)`를 구현해 `ExtractionResult(city, List<PlaceDraft>)`를 돌려줍니다(`docs/work-split.md`).
- `GET /users/me`의 카드·계획 개수는 BE 2가 `PlaceService`, `PlanService`에 개수 메서드로 제공합니다. 상대 영역의 레포지토리를 직접 부르지 않습니다.

## API (전체는 `docs/api-spec.md`)

`AGENTS.md`의 화면별 API 초안에서 바뀌거나 늘어난 것:

| 대상 | 결정 |
| --- | --- |
| 가격 | `{ amount, currency, isFrom }` 대신 **`priceText` 문구 하나(50자)**. 디자인의 "¥960~980", "1,078엔부터". FE 합의 필요 |
| 카드 필드 추가 | `reviewCount`, `openingHours`, `accessText` (Google Places 값, 없으면 `null`) |
| `GET /sources` | 추가. 링크 홈 "최근 수집 내역", 최신순. `source.title`은 분석 후 "{도시} 여행" |
| `GET /places` | 구역 주변 카드용 `latitude`, `longitude`, `radiusM` 쿼리 추가(반경 기본값 미정). 응답에 `categoryCounts` |
| 구역 | 이름 목록이 아니라 `{ name, latitude, longitude }` 목록 |
| `GET /plans` | `period`(UPCOMING·PAST), `coverImageUrl`(첫 노드 카드 사진), `members`, `createdAt`, `totalCount` 추가 |
| `GET /plans/{planId}` | `tips`(그 도시의 교통·팁 카드, 조회만) 추가 |
| `PATCH /plans/{planId}` | 추가(Figma "계획 편집"). 기간을 줄일 때 사라지는 일자의 노드 처리는 미정 → 사용자에게 묻기 |
| `GET /routes` | 요금·환승 수·단계별 안내 문구 빼고 `segments`(mode, minutes, lineName, stopName)만 |
| 비밀번호 찾기 | `POST /auth/password-reset` + `/verify` + `/confirm` (BE 1) |
| 이메일 인증 | 5분 유효, 60초 뒤 재발송, 5번 틀리면 무효, 발송 후 30분 안에 가입 (BE 1) |

새 에러 코드: `EMAIL_CODE_TOO_FREQUENT`(429), `EMAIL_CODE_ATTEMPTS_EXCEEDED`, `EMAIL_NOT_VERIFIED`, `INVALID_PASSWORD_FORMAT`, `MAIL_SEND_FAILED`(500), `INVALID_RESET_TOKEN`, `RESET_TOKEN_EXPIRED`, `INVALID_INPUT`, `PLACE_NOT_FOUND`(문구 미정). message 문구는 `docs/api-spec.md` 에러 코드 표 그대로.

## DB (전체는 `docs/erd.md`, `docs/schema.sql`)

- 테이블 15개, 이름은 스네이크 케이스 **단수형**, PK는 `{도메인}_id` (`place_id`, `plan_node_id`).
- BE 2 테이블: `place`, `place_key_point`, `plan`, `plan_day`, `plan_day_area`, `plan_stay`, `plan_node`, `plan_alternative`, `plan_member`.
- `place` 하나에 장소 6종과 교통·팁을 함께 담습니다. 교통·팁 전용 컬럼(`sub_type`, `applicable_region`, `cost`, `benefit`, `method`, `place_text`, `caution`)은 장소 카드에서 `NULL`.
- 카드 초안은 보관함에 넣지 않고 `source_link.draft_json`(BE 1)에 둡니다. "모두 저장" 때 `POST /places`로 `place`가 됩니다.
- 유니크: `plan_day (plan_id, day_number)`, `plan_stay (plan_id, place_id)`, `plan_node (plan_id, place_id)`(같은 장소는 한 계획에 한 번), `plan_member (plan_id, user_id)`.
- 플랜B(`plan_alternative`)는 대신할 노드가 지워지면 같이 지웁니다.
- 공유: `plan.share_type`(`READ_ONLY`·`EDIT`, `NULL`이면 꺼짐). 공유 주소는 `/plan/{planId}`. 공유를 켠 계획만 비회원이 읽기 가능.
- `user`는 H2 등 일부 DB에서 예약어입니다. 테스트 DB를 H2로 쓰면 엔티티에서 테이블 이름 처리가 필요합니다.
- 2026-11-14 사용자 결정: 기존 SQL 파일로 수동 적용하고 prod의 `ddl-auto=validate`를 유지해요. Flyway·새 의존성은 추가하지 않아요. 적용·검증 절차는 [auth-persistence.md](auth-persistence.md)에 있어요.

## 서버에서 검사할 규칙 (BE 2)

- 장소 카드(`Category.isPlace()`)는 `address`, `latitude`, `longitude`, `imageUrl` 필수. (12-21에 사진, 12-24 STO-05에 `googlePlaceId`가 있는 카드의 주소·좌표 필수를 뺐어요) 교통·팁은 `subType`, `applicableRegion` 필수.
- `sourceUrl`은 AI가 만든 카드(`sourceLinkId` 있음)만 필수.
- `keyPoints` 최대 3개, `priceText`·`memo` 50자, 닉네임 1~8자.
- 교통·팁 카드는 노드·숙소·플랜B에 못 넣음. `plan_stay`에는 `STAY`만.
- 다른 사람의 카드·계획은 `404`(있다는 것도 알려주지 않음). 읽기 전용으로 공유받은 계획을 고치면 `403 PLAN_FORBIDDEN`.
- 모든 일자가 완성되면 계획 상태 `COMPLETED`. 진행률은 완성 일자 수 / 전체 일자 수.

## 링크 분석·AI (BE 2 부분)

- LLM은 **Gemini API**. 유튜브는 영상 주소를 그대로 넘기고(자막 추출 안 함), 장소가 나오는 시점(`sourceTimestampSec`)도 받습니다. 인스타 릴스·블로그는 BE 1이 가져온 텍스트를 넘깁니다.
- 11/1 사전 검증에서 무료 등급 `gemini-3-flash-preview`로 시험했습니다. 모델 이름과 키는 환경 변수로 받습니다(`GEMINI_API_KEY`, `GEMINI_MODEL`).
- 출력 JSON 형식은 `docs/api-spec.md` "LLM 출력 형식". `category`는 enum 키 8개 외 값이면 그 카드를 버립니다. 형식이 깨지면 한 번만 다시 시도합니다.
- 주소·좌표·사진·리뷰 수·영업시간은 LLM에게 묻지 않습니다(BE 1이 Google Places로 채움). LLM이 지어낸 주소가 카드에 들어가지 않게 하기 위해서입니다.
- 테스트에서 실제 Gemini를 부르지 않습니다. 저장해 둔 응답 JSON으로 파싱·검증을 테스트합니다.

## 기술 스택 (Notion 기술 스택 페이지와 같음)

Java 21, Spring Boot 3.x, Gradle, Spring Data JPA, MySQL 8(Cloud SQL), Spring Security + JWT + BCrypt, JUnit 5 + Mockito, `@Async` 백그라운드 작업, GCP Cloud Run(서울). Swagger(springdoc-openapi)는 2026-11-14 사용자 결정으로 추가했습니다(아래 "Swagger 연결").

## 2026-11-14 Swagger 연결 (BE 2)

- 사용자(BE 2) 결정으로 `springdoc-openapi-starter-webmvc-ui` 2.8.17(Spring Boot 3.5용)을 추가했어요. 로컬·배포 모두 켜고, 끌 때는 환경 변수 `SWAGGER_ENABLED=false`예요.
- 주소: `/swagger-ui/index.html`(화면), `/v3/api-docs`(OpenAPI JSON). "Authorize"에 액세스 토큰을 넣으면 모든 요청에 `Bearer`로 붙어요.
- BE 1 영역을 두 군데 고쳤어요(BE 1 검토 필요): `SecurityConfig`에 Swagger 경로 로그인 없이 열기 한 줄, `global/config/OpenApiConfig` 추가(Bearer 인증 방식, `@LoginUser` 회원 id는 문서 파라미터에서 숨김).
- 2026-11-15 사용자 요청: Swagger 설명을 한국어로 바꿨어요. 묶음 이름(인증·요약카드·여행계획…)·API 요약·설명·쿼리 설명은 컨트롤러에 어노테이션을 붙이지 않고 `OpenApiConfig` 한곳에 모았어요(BE 1 컨트롤러를 건드리지 않으려고). 새 API를 만들면 `OPERATIONS`에 한 줄 추가해요. 묶음은 화면 흐름 순서로 보여 주려고 `tags-sorter: alpha`를 뺐어요. "Try it out"·"Execute" 같은 Swagger 버튼 글자는 라이브러리 화면이라 영어 그대로예요.

## 2026-11-12 BE 2 작업 시작 때 정한 것

문서끼리 어긋나거나 문서에 없던 것을 사용자(BE 2)가 아래로 정했습니다. PR 본문 "정한 것"에도 적습니다.

| # | 대상 | 결정 |
| --- | --- | --- |
| 1 | 숙소 단위 | `AGENTS.md`의 "일자마다 숙소" 대신 스키마대로 계획 단위(`plan_stay`). 일자별 출발·도착 숙소는 저장하지 않음 |
| 2 | 남의 비공유 계획 조회 | `404` (`403 PLAN_FORBIDDEN`은 공유받은 멤버가 권한 밖 동작을 할 때만) |
| 3 | 플랜B 카테고리 | 대신할 노드와 같은 카테고리만 허용 (2026-11-20 #101에서 변경) |
| 4 | `memo` 길이 | 서버 검사 50자, 컬럼 `VARCHAR(500)`은 그대로 |
| 5 | `place.city` | 카드 요청·응답에 `city`(선택) 추가. AI 카드는 `ExtractionResult.city`, 직접 추가는 FE가 보냄. 계획 도시와 글자가 같은 카드를 불러옴 |
| 6 | `PATCH /plans/{planId}` 기간 줄이기 | 없어지는 일자와 그 일자의 노드·플랜B·구역을 같이 삭제(FE가 확인 팝업). 시작일이 바뀌면 남은 일자 날짜를 다시 매김 |
| 7 | 공유 멤버 | 공유가 켜진 계획을 로그인 사용자가 `GET /plans/{planId}`로 열면 `READ_ONLY`→`VIEWER`, `EDIT`→`EDITOR`로 추가(이미 멤버면 그대로). 비로그인은 공유가 켜져 있으면 읽기만. 링크 발급·계획 삭제는 `OWNER`만 |
| 8 | 계획에 넣을 수 있는 카드 | 그 계획 `OWNER`·`EDITOR`의 카드 + 이미 그 계획에 있던 카드. 복제는 카드 참조를 그대로 두고 부른 사람의 `DRAFT` 계획 |
| 9 | 계획에 쓰인 카드 삭제 | 그 카드를 쓰는 노드·플랜B·숙소도 같이 삭제. Notion 예외(중복 링크·중복 장소·같은 기간 계획)는 서버가 막지 않음 |
| 10 | BE 2 에러 코드 | `PLACE_NOT_FOUND` 404 "카드를 찾을 수 없어요.", `PLAN_NOT_FOUND` 404 "계획을 찾을 수 없어요.", `PLAN_DAY_NOT_FOUND` 404 "일자를 찾을 수 없어요.", `DUPLICATE_PLAN_PLACE` 409 "이미 다른 일자에 넣은 장소예요.", `INVALID_PLAN_PLACE` 400 "계획에 넣을 수 없는 카드예요.", `AI_EXTRACTION_FAILED` 500 "링크에서 여행 정보를 찾지 못했어요.". 카드 입력 검사는 `INVALID_INPUT` |
| 11 | 작은 값 | `radiusM` 기본 1500, `sortType`은 `LATEST`만, `categoryCounts`는 `category` 필터와 관계없이 세고 반경 필터는 적용, 완성 일자가 다시 미완성이 되면 계획을 `DRAFT`로, 시간대 Asia/Seoul(`+09:00`), Gemini 호출당 40초 제한, 테스트 H2는 `NON_KEYWORDS=USER`로 `user` 테이블 이름 유지 |

## 2026-11-15 #58 요약카드 휴지통

- 사용자(BE 2) 결정 A안: `DELETE /places/{placeId}`는 카드를 휴지통으로 옮기고(`place.deleted_at`), 계획의 노드·플랜B·숙소는 지금처럼 빼요(결정 #9 유지). 복구하면 보관함으로만 돌아오고 계획 자리는 돌아오지 않아요. Notion 예외상황의 "계획 재접속 시 삭제된 장소 복구" 대신 Figma의 "계획에 포함된 카드예요, 정말 삭제?" 흐름을 따른 거예요.
- `Place`에 `@SQLRestriction("deleted_at IS NULL")`을 걸어 JPA 조회는 모두 휴지통 카드를 빼요. 휴지통 목록·복구·완전 삭제만 `PlaceTrashRepository`의 SQL로 다뤄요.
- 자동으로 비우는 기간은 두지 않아요(Figma에도 없음). 이미 만든 DB는 [sql/003-place-trash.sql](sql/003-place-trash.sql)을 적용해요.

## 2026-11-13 S4-2 AI 초안

- `POST /plans/{planId}/ai-drafts`를 추가했습니다(요청 본문 없음, `200` + 계획 보기 응답). 자세한 규칙은 `docs/api-spec.md`. FE 합의 필요.
- 기존 동선을 덮어쓰고, 숙소는 `STAY` 카드 중 AI가 1개를 고르고, 플랜B는 만들지 않습니다. (숙소 규칙은 아래 2026-11-15에서 바뀜)
- 2026-11-15 사용자(BE 2) 결정 #60: AI 초안 뒤 모든 일자를 완성으로, 계획은 `COMPLETED`(작성 완료)로 둬요. Notion 4-4 "AI초안 생성 완료 시 → 계획 완성 보기"와 Figma S4-2 "로딩 후 S4-7" 흐름에 맞춘 거예요. 일자를 미완성으로 고치면 결정 #11대로 `DRAFT`로 돌아가요.
- 2026-11-15 사용자(BE 2) 결정: 계획에 숙소가 이미 있으면(예약한 숙소) AI 초안이 바꾸지 않고 그 숙소를 기준으로 동선만 짭니다. 숙소가 비어 있을 때만 AI가 고릅니다. Notion 기능명세서 4-2는 처리 로직이 비어 있고, Figma S4-2는 AI 초안 전에 숙소를 고르는 화면이 없습니다. AI 초안 전에 숙소를 받을지는 기획·FE 합의 필요(지금은 `PUT /plans/{planId}/stays`로 먼저 넣으면 유지).
- 새 에러 코드: `AI_DRAFT_NO_PLACES`(400), `AI_DRAFT_FAILED`(500). 문구는 (제안).
- `GEMINI_API_KEY`가 없으면 링크 분석과 같이 prod는 실패, 그 밖은 가짜 초안(경도 순으로 나누기)을 씁니다.

## 2026-11-15 #56 공유 계획 동시 열기와 schema.sql 제약

- `docs/schema.sql`에 BE 2 테이블 유니크 4개(`plan_day`·`plan_stay`·`plan_node`·`plan_member`)와 인덱스 4개가 빠져 있었어요. prod `validate`는 이걸 검사하지 않아서 서버는 떴고, 공유 계획을 동시에 열면 멤버가 중복돼 그 사람은 계속 500이었어요.
- schema.sql에 채우고, 이미 만든 DB용으로 [sql/002-be2-unique-indexes.sql](sql/002-be2-unique-indexes.sql)을 추가했어요. `SchemaSqlConstraintTest`가 엔티티의 유니크·인덱스 이름이 schema.sql에 있는지 매번 대조해요(엔티티에 제약을 추가하면 schema.sql도 같이 고쳐야 테스트가 통과해요).
- 결정 #7 자동 멤버 추가는 `INSERT IGNORE`로 "없을 때만 추가"해요. 동시에 열어도 모두 200이고 멤버는 한 번만 생겨요.

## 2026-11-14 BE1 개발 방식과 #8 가짜 API

- 사용자 요청으로 #8부터 순서대로 개발하며, 각 이슈에 연결한 `feature/#이슈번호-작업내용` 브랜치를 사용해요. PR도 해당 feature 브랜치에서 main을 대상으로 만들고 다른 BE의 검토를 기다려요.
- #8의 FE 가짜 API는 `src/mock` / `com.reeltripmock`에 두고 `bootMockRun`으로 따로 실행해요. 기존 운영 패키지 `com.reeltrip`은 유지하고 운영 JAR에는 가짜 서버를 포함하지 않아요.
- 기존 `FakeLlmClient`로 장소·교통 카드 예시를 만들어요. 새 라이브러리·DB 테이블·운영 API 변경은 없어요.
- FE 합의 대기 항목과 실행·호출 방법은 [api-mock.md](api-mock.md)에 있어요. 가짜 동작을 실제 인증·메일·링크 분석의 구현 완료로 보지 않아요.

## 2026-11-14 메일 발송 의존성

- 사용자 선택으로 `spring-boot-starter-mail` 추가는 보류해요. #10 실제 메일 전송 방식은 이 결정이 바뀌거나 다른 방식이 정해진 뒤 연결해요.

## 2026-11-14 #19 본문 수집 의존성

- 사용자가 `org.jsoup:jsoup:1.24.1`, `org.apache.httpcomponents.client5:httpclient5` 추가를 보류했어요. #19는 새 의존성 없이 JDK의 정적 HTML 파서와 소켓/TLS를 사용해요. 지원 범위·호출 제한·실제 공개 링크 확인 결과는 [fetcher-web.md](fetcher-web.md)에 기록해요.

## 2026-11-14 #22 Places 저장 정책

- 사용자 선택으로 영구 보강은 비활성화한 상태로 코드·테스트만 준비해요. Google 저장 정책·계약 예외와 FE 출처 표시를 확인하기 전 MAPS_PERSIST_ENRICHMENT=false를 유지해요.
- 2026-11-15 BE 2 결정으로 위 기본값을 바꿨어요: MAPS_PERSIST_ENRICHMENT 기본 true. 보강이 꺼져 있으면 링크 분석 장소 카드에 주소·좌표가 없어 저장·AI 초안·경로에 못 쓰기 때문이에요. Google 정책 확인과 FE 출처 표시는 남은 일이고, 문제가 되면 false로 꺼요. Places 사진을 Storage로 영구 복사하지 않아요. [places-enrichment.md](places-enrichment.md)를 참고해요.
- 2026-11-16 사용자에게 위 충돌을 알렸고 결정을 위임받아 기본 false로 복원해요. 계약 예외·저장 기한·만료 삭제가 확인되지 않아 11/14의 비활성 원칙을 적용해요. 초안의 누락 필드는 사용자 확인 후 저장하고, 기존 보관함 데이터는 삭제하지 않아요. Cloud Run의 명시적 환경 변수는 별도로 확인해야 해요.
- 2026-11-16 BE 2(김승윤) 결정으로 다시 **기본 true**로 되돌려요. 위 11-16 false 복원은 BE 1 쪽에서 리뷰 없이 병합돼 11-15 결정과 합의되지 않았어요. 끄면 쇼츠 링크로 만든 장소 카드에 주소·좌표가 없어 "모두 저장"에서 빠지고, 데모 흐름(링크 → 카드 저장 → AI 초안 → 경로)이 끊겨요. 데모데이(11/22)까지 켜 두고, Google 저장 정책(저장 기한·만료 삭제·출처 표시)은 BE 1과 데모 뒤 다시 정해요. 문제가 확인되면 `MAPS_PERSIST_ENRICHMENT=false`로 바로 꺼요. 운영 Cloud Run도 `true`예요.

## 2026-11-14 #12 로그인·재발급 우선 구현

- 사용자 요청으로 메일은 계속 보류하고 #12를 먼저 구현해요. 새 의존성은 없어요.
- 기존 BCrypt·JWT·Clock과 인증 DB를 재사용해요. refresh 원문은 무작위 32바이트, DB 값은 SHA-256 해시예요. 기존 컬럼을 유지해요.
- 재발급은 행 잠금 안에서 이전 해시를 교체하고 로그인 때 정한 14일 만료는 연장하지 않아요. 같은 토큰의 동시 요청은 하나만 성공하고, 교체된 이전 토큰의 재사용은 거부해요.
- 개발용 로그인은 local + 명시적 opt-in에서만 유지하고 prod에서는 비활성화해요. 호출 방식과 FE 확인 사항은 [auth-login.md](auth-login.md)에 있어요.

## 2026-11-14 S2-1 빈 항목 AI 카드 저장 (BE 2)

- 사용자(BE 2) 결정: `POST /places`에서 AI 카드(`sourceLinkId` 있음) 중 필수 항목이 빈 카드는 빼고 나머지만 저장해요. 뺀 카드는 응답 `skipped`(`index`, `sourceLinkId`, `name`, `missingFields`)로 알려요. Places 보강을 못 한 카드 한 장 때문에 "모두 저장" 전체가 400이 되던 문제를 막아요.
- 저장된 장소 카드는 지금처럼 항상 사진·주소·좌표가 있어서 지도·계획·AI 초안 코드는 바꾸지 않아요. "장소 카드 필수" 규칙(위 "서버에서 검사할 규칙")은 그대로예요.
- 직접 추가 카드(S3-3)와 형식 오류는 지금처럼 요청 전체 `400 INVALID_INPUT`이에요. 모든 카드가 빠져도 `201`에 `places: []`예요.
- 응답 필드 추가라 FE 공유가 필요해요. 기존 `places` 필드는 그대로예요.

## 2026-11-15 가입·인증번호 메일 (BE 2가 #10·#11·#13 진행)

- 사용자 결정으로 메일 인증까지 포함한 가입을 만들어요. 위 "메일 발송 의존성 보류"를 바꿔 `spring-boot-starter-mail`을 추가하고 Gmail SMTP로 보내요.
- 계정·앱 비밀번호는 `MAIL_USERNAME`·`MAIL_PASSWORD`(배포는 Secret Manager), 보내는 주소는 `MAIL_FROM`(없으면 `MAIL_USERNAME`). 접속·읽기·쓰기 시간 제한 5초, 실패는 `MAIL_SEND_FAILED`.
- 메일 서버 상태가 `/actuator/health`를 DOWN으로 만들지 않게 mail health는 꺼요.
- 비밀번호 재설정 메일(#14)은 이번 범위가 아니에요.

## 2026-11-16 BE1 남은 인증·수집 목록 보완

- 사용자 공유와 main의 PR #64를 확인해 #10·#11·#13의 메일·가입 보류가 해제된 상태를 기준으로 #14를 진행해요. 기존 SMTP·Secret·수동 인증 스키마를 재사용해요.
- 재설정 요청은 계정 유무의 시간·응답 차이를 줄이도록 별도 유한 큐에 접수해 빈200을 반환해요. SMTP·대기열 실패도 같은 응답이고 주소·원문 토큰·비밀번호는 로그에 남기지 않아요.
- 기존 FE 경로 `/password-reset?token=`을 SHARE_BASE_URL에 붙여요. 새 환경 변수 없이 prod는 공개 HTTPS FE 주소를 요구해요. FE 화면 연동과 실메일 재설정은 병합 후 확인해야 해요.
- 회원→토큰 순서로 로그인·refresh·재설정을 잠가요. 비밀번호 변경·일회 소비·모든 본인 refresh 폐기를 원자적으로 처리해요. 기존 access JWT의 최대30분 만료 정책은 유지해요.
- #17 PR #36은 최신 main을 병합해 충돌을 해소하고 독립적으로 검증해요. 운영 health·가입 Swagger는 확인했지만 GET /sources는 아직 없어 다른 BE 리뷰·병합·자동 배포가 필요해요.

## 2026-11-20 #101 플랜B 카테고리

- 다른 카테고리의 장소 카드도 플랜B로 저장해요. 후보는 장소 6종이고 교통·팁 카드는 제외해요.
- 일자 저장과 계획 상세 응답의 플랜B 항목에 실제 장소의 `category`를 내려줘요.

