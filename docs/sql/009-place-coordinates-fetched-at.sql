-- 12-24 STO-05 Google 좌표 30일 규칙(Maps Service Specific Terms §15.3): 좌표를 받은 시각과 갱신 작업의 잡아 둔 시각 컬럼을 더해요.
-- 008(008-plan-share-disabled.sql) 다음에 적용해요. prod ddl-auto=validate라 이 컬럼이 없으면 새 버전 서버가 뜨지 않아요. 배포 전에 먼저 적용해요.
ALTER TABLE `place`
  ADD COLUMN `coordinates_fetched_at` DATETIME NULL COMMENT 'Google 좌표를 받은 일시 (30일 지나면 지움, NULL이면 좌표 없음 또는 사용자 입력)' AFTER `google_place_id`,
  ADD COLUMN `coordinates_refresh_lease_until` DATETIME NULL COMMENT '좌표 갱신 작업이 잡아 둔 일시·실패 뒤 다시 시도할 일시' AFTER `coordinates_fetched_at`,
  ADD INDEX `idx_place_coordinates_fetched` (`coordinates_fetched_at`);

-- 이미 있는 Google 좌표는 받은 시각을 알 수 없어요. 27일 전에 받은 것으로 적어 배포 직후 갱신 작업이 다시 받게 해요.
-- 3일 안에 다시 받지 못하면 30일 규칙대로 좌표가 지워져요(장소 ID는 남아서 다음에 다시 받아요).
-- 장소 ID 없이 좌표만 있는 카드는 사용자·관리자 입력이라 건드리지 않아요(12-24 운영 DB 0장).
UPDATE `place`
   SET `coordinates_fetched_at` = NOW() - INTERVAL 27 DAY
 WHERE `google_place_id` IS NOT NULL AND `latitude` IS NOT NULL AND `longitude` IS NOT NULL;

-- 되돌리기 (새 버전 서버를 내린 뒤에만):
-- ALTER TABLE `place` DROP INDEX `idx_place_coordinates_fetched`, DROP COLUMN `coordinates_refresh_lease_until`, DROP COLUMN `coordinates_fetched_at`;
