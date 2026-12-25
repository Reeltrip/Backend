// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.global.exception;

import org.springframework.http.HttpStatus;

/**
 * 실패 응답의 code와 message. code(이름)는 FE가 분기에 쓰므로 바꾸지 않아요.
 * 문구는 docs/api-spec.md 에러 코드 표 그대로예요. "(제안)" 문구는 FE와 확정 전이에요.
 */
public enum ErrorCode {

    // 공통 (BE 1 소유)
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력한 내용을 다시 확인해 주세요."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요해요."), // (제안) 명세에 문구 없음
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없어요."), // (제안)
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청이에요."), // (제안)
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "잠시 후 다시 시도해 주세요."), // (제안)

    ADMIN_FORBIDDEN(HttpStatus.FORBIDDEN, "관리자만 사용할 수 있어요."),
    ADMIN_DEMO_ONLY(HttpStatus.FORBIDDEN, "지정된 데모 계정에서만 사용할 수 있어요."),
    ADMIN_OPERATION_BLOCKED(HttpStatus.CONFLICT, "진행 중인 분석이나 다른 계정과 연결된 데이터가 있어요. 미리보기를 다시 확인해 주세요."),
    ADMIN_PREVIEW_CHANGED(HttpStatus.CONFLICT, "초기화 대상이 바뀌었어요. 미리보기를 다시 확인해 주세요."),
    ADMIN_DEMO_NOT_EMPTY(HttpStatus.CONFLICT, "샘플은 데이터가 없는 데모 계정에만 만들 수 있어요."),

    // BE 1: 인증·링크
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "이미 가입된 이메일이에요. 로그인해 주세요."),
    INVALID_EMAIL_CODE(HttpStatus.BAD_REQUEST, "인증번호를 다시 확인해 주세요."),
    EMAIL_CODE_EXPIRED(HttpStatus.BAD_REQUEST, "인증 시간이 지났어요."),
    EMAIL_CODE_TOO_FREQUENT(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 받아 주세요."),
    EMAIL_CODE_ATTEMPTS_EXCEEDED(HttpStatus.BAD_REQUEST, "인증번호를 다시 받아 주세요."),
    EMAIL_NOT_VERIFIED(HttpStatus.BAD_REQUEST, "이메일 인증을 먼저 해 주세요."),
    INVALID_PASSWORD_FORMAT(HttpStatus.BAD_REQUEST, "영문·숫자 포함 8자 이상으로 입력해 주세요."),
    MAIL_SEND_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "메일을 보내지 못했어요. 잠시 후 다시 시도해 주세요."),
    INVALID_RESET_TOKEN(HttpStatus.BAD_REQUEST, "링크가 올바르지 않거나 이미 사용됐어요."),
    RESET_TOKEN_EXPIRED(HttpStatus.BAD_REQUEST, "링크 유효시간이 지났어요. 비밀번호 찾기를 다시 해 주세요."),
    // 같은 IP에서 1분에 5번 넘게 재설정 메일을 요청할 때
    PASSWORD_RESET_TOO_FREQUENT(HttpStatus.TOO_MANY_REQUESTS, "요청이 많아요. 잠시 후 다시 시도해 주세요."), // (제안)
    INVALID_LOGIN(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해주세요"),
    // 링크별 실패 이유로 GET /sources/{sourceId}에 담겨 내려가요.
    SOURCE_FETCH_FAILED(HttpStatus.BAD_REQUEST, "링크가 비공개이거나 지원하지 않는 형식일 수 있어요."),
    SOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "수집 내역을 찾을 수 없어요."), // (제안) 명세에 문구 없음
    IMAGE_UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "이미지를 올리지 못했어요. 잠시 후 다시 시도해 주세요."), // 제안
    PLACE_SEARCH_FAILED(HttpStatus.BAD_GATEWAY, "장소를 검색하지 못했어요. 잠시 후 다시 시도해 주세요."), // 제안
    SOURCE_ANALYSIS_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "분석을 완료하지 못했어요. 다시 시도해 주세요."), // 제안
    SOURCE_ANALYSIS_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "분석 시간이 지났어요. 다시 시도해 주세요."), // 제안
    SOURCE_ANALYSIS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "분석 요청이 많아요. 잠시 후 다시 시도해 주세요."), // 제안
    ROUTE_NOT_FOUND(HttpStatus.NOT_FOUND, "경로 정보를 불러오지 못했어요"),

    // BE 2: 카드·계획
    PLACE_NOT_FOUND(HttpStatus.NOT_FOUND, "카드를 찾을 수 없어요."), // (제안) 명세는 문구 미정
    PLAN_NOT_FOUND(HttpStatus.NOT_FOUND, "계획을 찾을 수 없어요."), // (제안)
    PLAN_DAY_NOT_FOUND(HttpStatus.NOT_FOUND, "일자를 찾을 수 없어요."), // (제안)
    PLAN_FORBIDDEN(HttpStatus.FORBIDDEN, "이 계획을 볼 수 있는 권한이 없어요."),
    // 12-21 SHR-02. 공유했다가 끈 계획을 멤버가 아닌 사람이 열 때. 볼 수 없으니 404로 둬요(decisions #2)
    SHARE_LINK_DISABLED(HttpStatus.NOT_FOUND, "공유가 꺼진 링크예요."), // (제안)
    INVALID_PLAN_PERIOD(HttpStatus.BAD_REQUEST, "여행 기간을 다시 확인해주세요"),
    DUPLICATE_PLAN_PLACE(HttpStatus.CONFLICT, "이미 다른 일자에 넣은 장소예요."), // (제안)
    // 교통·팁 카드를 노드·플랜B에 넣거나 STAY가 아닌 카드를 숙소에 넣을 때
    INVALID_PLAN_PLACE(HttpStatus.BAD_REQUEST, "계획에 넣을 수 없는 카드예요."), // (제안)
    // 12-21 COL-02·06·07 링크 접수 규칙 (POST /sources)
    // 유튜브·인스타·네이버 블로그가 아닌 링크. 하나라도 있으면 요청 전체를 받지 않아요.
    UNSUPPORTED_SOURCE(HttpStatus.BAD_REQUEST, "아직 지원하지 않는 링크예요"),
    // 보관함에 있거나 분석 중인 링크와 같은 영상·게시물·글. 일부면 그 링크만 실패, 전부면 409
    DUPLICATE_SOURCE(HttpStatus.CONFLICT, "이미 저장된 링크예요"),
    DAILY_ANALYSIS_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "오늘 분석할 수 있는 링크를 다 썼어요. 내일 다시 시도해 주세요."), // (제안)
    // 12-24 STO-05 카드 상세의 Google 값(GET /places/{placeId}/google-details)
    PLACE_DETAILS_FAILED(HttpStatus.BAD_GATEWAY, "장소 정보를 불러오지 못했어요."), // (제안)
    PLACE_DETAILS_TOO_FREQUENT(HttpStatus.TOO_MANY_REQUESTS, "장소 정보를 너무 자주 불러왔어요. 잠시 후 다시 시도해 주세요."), // (제안)
    // LlmClient가 던져요. 링크별 실패 이유로 GET /sources/{sourceId}에 담겨 내려가요.
    AI_EXTRACTION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "링크에서 여행 정보를 찾지 못했어요."), // (제안)
    // 12-21 COL-03. 일부 공개 유튜브 영상은 Gemini가 읽지 못해 분석 전에 막아요. 링크별 실패 이유로 내려가요.
    SOURCE_UNLISTED(HttpStatus.BAD_REQUEST, "일부 공개 영상은 분석할 수 없어요"),
    // S4-2 AI 초안. LLM 호출·응답이 실패했을 때
    AI_DRAFT_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "AI 초안을 만들지 못했어요. 직접 계획을 짜 주세요."), // (제안)
    // S4-2 AI 초안. 보관함에 계획 도시의 장소 카드가 없을 때
    AI_DRAFT_NO_PLACES(HttpStatus.BAD_REQUEST, "보관함에 이 도시의 장소가 없어 초안을 만들 수 없어요."), // (제안)
    // S1-3 링크별 실패 이유. Gemini가 정상으로 답했지만 카드가 0장일 때(캡션·사진에 장소 이름이 없음). 다시 해도 같아서 재시도하지 않아요.
    AI_NO_PLACE_FOUND(HttpStatus.BAD_REQUEST, "링크에서 장소 이름을 찾지 못했어요. 가게 이름이 나온 링크를 넣어 주세요."), // (제안)
    ;

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
