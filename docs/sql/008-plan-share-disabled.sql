-- 12-21 SHR-02 공유 끄기: schema.sql로 이미 만든 DB에 공유를 끈 시각 컬럼을 더해요. 빈 DB는 schema.sql만 적용하면 돼요.
-- 유튜브 분석 캐시 SQL 007(007-youtube-extraction-cache.sql) 다음에 적용해요. 기존 계획은 모두 NULL이라 데이터는 바뀌지 않아요.
-- prod ddl-auto=validate라 이 컬럼이 없으면 새 버전 서버가 뜨지 않아요. 배포 전에 먼저 적용해요.
ALTER TABLE `plan` ADD COLUMN `share_disabled_at` DATETIME NULL COMMENT '공유를 끈 일시 (꺼진 링크 안내용, 다시 켜면 NULL)' AFTER `share_type`;
