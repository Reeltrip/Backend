# 장소 보강 준비 (#22)

> **2026-12-24 STO-05로 바뀌었어요.** 분석 보강은 Text Search IDs Only(`places.id`, 무료)로 장소 ID를 찾고 Place Details Essentials(`id,location,movedPlaceId`)로 좌표만 받아요. 주소·영업시간·리뷰 수·가격은 받지도 저장하지도 않아요. 좌표는 받은 시각(`place.coordinates_fetched_at`)과 함께 두고, `PlaceCoordinateRefresher`가 10분마다 27일 지난 좌표를 다시 받고 30일 지난 좌표를 지워요. 근거와 규칙은 [decisions.md](decisions.md) 12-24 항목이에요. 아래는 그 전 기록이에요.

2026-11-16 BE 2 결정으로 기본값을 다시 **true**로 두었어요(데모데이 11/22까지). 꺼 두면 링크 분석 장소 카드에 주소·좌표가 없어 저장·AI 초안·경로로 이어지지 않기 때문이에요. 다만 현재 구현에는 저장 기한·만료 삭제·표시 정책 검증이 없어요. [공식 정책](https://developers.google.com/maps/documentation/places/web-service/policies)은 place ID의 저장과 일부 좌표의 제한된 임시 캐시를 구분하며, 이 예외가 주소·리뷰 수·영업시간의 무기한 저장을 모두 허용한다고 가정하지 않아요. 그래서 데모 뒤 BE 1과 정책을 다시 정하고, 문제가 확인되면 MAPS_PERSIST_ENRICHMENT=false로 꺼요. (11/14 false → 11/15 BE 2 true → 11/16 BE 1 false → 11/16 BE 2 true, [decisions.md](decisions.md))

링크 수집·LLM 초안 생성은 계속되고, 주소·좌표 등 비어 있는 필드를 사용자가 확인해 채워 저장해요. 필수가 빠진 AI 카드는 기존 POST /places의 skipped로 남아요. 기존 보관함 데이터를 삭제하지 않아요. 영업시간 100자·주소 255자 제한과 허용된 보강 코드는 유지해요. Places 사진의 Cloud Storage 영구 복사는 구현하지 않았어요.

배포 환경 변수 MAPS_PERSIST_ENRICHMENT가 코드 기본값보다 우선해요. 운영 Cloud Run은 true예요. 끌 때는 운영 환경 변수를 false로 바꿔요. 계속 켜 두려면 계약 예외·보관 기한·만료 삭제·FE 출처 표시를 확인해요. [사진 정책](https://developers.google.com/maps/documentation/places/web-service/place-photos)도 함께 확인해요.

GOOGLE_MAPS_API_KEY를 쓰는 공식 Places Text Search REST 클라이언트와 장소 6종 보강 코드를 준비했어요. 키는 헤더로만 보내며 HTTP 전체 5초·응답 1MiB·최대 20결과, 사진 API는 호출하지 않아요. 교통/팁은 검색하지 않고 장소 카드당 한 번·링크당 최대 10번이에요. 검색 없음·실패면 원래 초안을 유지해요. sourceLinkId/원본 URL/타임스탬프/도시·카드 내용과 null을 보존해요.

기본 상태에서도 출처를 실제 링크에 묶고 가능한 원본 썸네일을 대체로 사용해요. LLM이 비운 필드를 만들어내지 않아요. Google 사진 주소·API 키가 FE로 전달되지 않아요. 실제 Google 호출·사진 복사·계약 예외 확인·FE의 Google 출처 표시 검증은 남아 있어요. 새 의존성·DB 변경은 없어요.

2026-11-18 #83: 가격(`priceText`)도 보강 대상에 넣었어요. AI가 뽑은 가격이 없을 때만 Google 가격 범위·가격 수준을 50자 이내 문구로 채워요. 주소·리뷰 수·영업시간과 같은 저장 정책 검토 대상이에요. 문구 규칙은 [decisions.md](decisions.md)에 있어요.
