-- 메모리 작업 대기열을 MySQL 테이블 큐로 바꿔요(링크 분석·비밀번호 재설정 메일).
-- schema.sql로 이미 만든 DB에 한 번만 적용해요. 빈 DB는 schema.sql만 적용하면 돼요.
-- prod ddl-auto=validate라 이 칼럼·테이블이 없으면 새 버전 서버가 뜨지 않아요. 배포 전에 먼저 적용해요.
-- 칼럼 추가·새 테이블뿐이라 지금 돌고 있는 이전 버전 서버는 그대로 동작해요(이전 코드는 새 칼럼을 읽지 않아요).

ALTER TABLE `source_link`
  ADD COLUMN `attempts` INT NOT NULL DEFAULT 0 COMMENT '분석 시도 횟수 (작업 큐)' AFTER `updated_at`,
  ADD COLUMN `lease_until` DATETIME NULL COMMENT '분석 중 작업자의 임대 만료 일시 (지나면 다른 작업자가 다시 집음)' AFTER `attempts`,
  ADD COLUMN `next_attempt_at` DATETIME NULL COMMENT '대기 링크를 다시 집을 수 있는 일시 (NULL이면 바로)' AFTER `lease_until`;

CREATE INDEX `idx_source_link_queue` ON `source_link` (`status`, `next_attempt_at`);

-- 적용 시점에 분석 중인 링크는 이전 서버가 아직 처리 중일 수 있어요. 임대를 마지막 갱신 3분 뒤로 잡아
-- 새 서버가 바로 빼앗지 않게 하고, 그 뒤에도 남아 있으면(이전 서버가 죽은 경우) 다시 집게 해요. 시도 1회로 세요.
UPDATE `source_link`
   SET `attempts` = 1, `lease_until` = DATE_ADD(`updated_at`, INTERVAL 3 MINUTE)
 WHERE `status` = 'ANALYZING';
-- 접수 30분이 지난 대기·분석 중 링크는 새 작업자가 다시 분석하지 않고 SOURCE_ANALYSIS_TIMEOUT으로 끝내요(코드의 app.analysis.max-age).
-- 오래된 링크를 SQL로 지우거나 바꾸지 않아요.

CREATE TABLE `password_reset_request` (
  `password_reset_request_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '요청 ID',
  `email` VARCHAR(255) NULL COMMENT '요청한 이메일 원문 (처리 직후·접수 30분 뒤 NULL)',
  `status` VARCHAR(20) NOT NULL COMMENT 'PENDING, DONE, FAILED, EXPIRED',
  `attempts` INT NOT NULL DEFAULT 0 COMMENT '발송 시도 횟수',
  `lease_until` DATETIME NULL COMMENT '처리 중 작업자의 임대 만료 일시',
  `next_attempt_at` DATETIME NULL COMMENT '다시 집을 수 있는 일시 (NULL이면 바로)',
  `requested_at` DATETIME NOT NULL COMMENT '접수 일시',
  `processed_at` DATETIME NULL COMMENT '처리를 끝낸 일시',
  PRIMARY KEY (`password_reset_request_id`),
  INDEX `idx_password_reset_request_queue` (`status`, `requested_at`)
) COMMENT='비밀번호 재설정 메일 요청 (가입 여부와 관계없이 같은 모양으로 접수)';
