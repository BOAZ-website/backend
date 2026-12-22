-- 출결-04(#282): 그룹 이름 중복 기준에 부문을 넣는다(backend-docs erd/attendance.md activity_group, 출결 담당 결정 2026-12-19).
-- 멘멘 그룹 하나가 조 하나라서, 부문이 다르면 같은 조 이름("1조")을 허용한다.
-- track_key = IFNULL(track, ''). UNIQUE는 NULL끼리 겹친다고 보지 않으므로, 부문이 없는 일반 스터디도 이름 중복을 막도록
--   NULL 대신 빈 문자열로 비교한다. 앱이 쓰지 않는 생성 컬럼이다.
-- 생성 컬럼 추가, 옛 UNIQUE 삭제, 새 UNIQUE 추가를 한 문장으로 한다. 앞부분만 적용된 채 멈추지 않고, 옛 UNIQUE가
--   fk_activity_group_season(activity_season_id)이 쓰는 인덱스여도 같은 문장의 새 UNIQUE가 그 역할을 이어받는다.
-- 제약 이름은 그대로 둔다. 직전 버전 앱으로 롤백돼도 이름 위반을 409 DUPLICATE_GROUP_NAME으로 바꾼다.
-- 새 UNIQUE는 옛 UNIQUE에 컬럼 하나를 더한 것이라 기존 행이 새로 위반할 수 없다.
ALTER TABLE `activity_group`
  ADD COLUMN `track_key` varchar(20) GENERATED ALWAYS AS (IFNULL(`track`, '')) STORED AFTER `live_name`,
  DROP INDEX `uk_activity_group_live_name`,
  ADD UNIQUE KEY `uk_activity_group_live_name` (`activity_season_id`, `group_type`, `period_key`, `track_key`, `live_name`);
