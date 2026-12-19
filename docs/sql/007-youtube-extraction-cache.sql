-- 유튜브 영상 분석 결과 캐시(S1-2). schema.sql로 이미 만든 DB에 테이블 하나를 더해요. 빈 DB는 schema.sql만 적용하면 돼요.
-- 작업 큐 SQL 006(006-db-job-queue.sql, PR #104) 다음에 적용해요. 기존 데이터는 바뀌지 않아요.
-- prod ddl-auto=validate라 이 테이블이 없으면 새 버전 서버가 뜨지 않아요. 배포 전에 먼저 적용해요.
-- video_id는 대소문자가 다르면 다른 영상이라 utf8mb4_bin으로 비교해요.
CREATE TABLE `youtube_extraction_cache` (
  `youtube_extraction_cache_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '캐시 ID',
  `video_id` VARCHAR(11) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '유튜브 영상 ID (대소문자 구분)',
  `input_hash` CHAR(64) NOT NULL COMMENT '모델·프롬프트·제목·설명란·fps를 담은 Gemini 요청의 SHA-256 (원문은 저장 안 함)',
  `result_json` TEXT NOT NULL COMMENT 'city + 카드 초안 목록 (원본 주소·회원 정보 없음)',
  `created_at` DATETIME NOT NULL COMMENT '저장 일시',
  `expires_at` DATETIME NOT NULL COMMENT '만료 일시 (저장 후 30일)',
  PRIMARY KEY (`youtube_extraction_cache_id`),
  CONSTRAINT `UK_youtube_extraction_cache_video_input` UNIQUE (`video_id`, `input_hash`),
  INDEX `IDX_youtube_extraction_cache_expires_at` (`expires_at`)
) COMMENT='유튜브 영상 분석 결과 캐시 (사용자 정보 없음)';
