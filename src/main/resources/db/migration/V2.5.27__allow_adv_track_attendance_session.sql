-- 출결-05-4(#407): 팀 없이 부문으로 ADV 출석부를 만들 수 있게 한다. backend-docs erd/attendance.md "attendance_session 출석부"로
-- 맞춘다. ADV는 group_id(팀 출석부)와 track(부문 출석부) 가운데 정확히 하나만 채운다.
-- session_key는 팀 출석부면 ADV:{week_id}:{group_id}, 부문 출석부면 ADV:{week_id}:{track}이다. 팀 출석부의 키는 그대로다.
-- CHECK와 생성 컬럼을 한 문장으로 바꿔 둘 중 하나만 적용된 상태가 남지 않게 한다.
ALTER TABLE `attendance_session`
  DROP CHECK `ck_attendance_session_columns_by_type`,
  MODIFY COLUMN `session_key` varchar(100) GENERATED ALWAYS AS (
    CASE `activity_type`
      WHEN 'BASE' THEN CONCAT('BASE:', `week_id`, ':', `track`)
      WHEN 'ADV' THEN CONCAT('ADV:', `week_id`, ':', IFNULL(`group_id`, `track`))
      WHEN 'STUDY' THEN CONCAT('STUDY:', `study_round_id`, ':', `study_row`)
      WHEN 'EVENT' THEN CONCAT('EVENT:', `event_id`, ':', `event_column_id`)
    END) STORED NOT NULL,
  ADD CONSTRAINT `ck_attendance_session_columns_by_type` CHECK (
    (`activity_type` = 'BASE'
      AND `week_id` IS NOT NULL AND `track` IS NOT NULL AND `held_on` IS NOT NULL
      AND `group_id` IS NULL AND `event_id` IS NULL AND `event_column_id` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL)
    OR (`activity_type` = 'ADV'
      AND `week_id` IS NOT NULL AND ((`group_id` IS NULL) <> (`track` IS NULL))
      AND `held_on` IS NULL AND `event_id` IS NULL AND `event_column_id` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL)
    OR (`activity_type` = 'STUDY'
      AND `study_round_id` IS NOT NULL AND `study_row` IS NOT NULL
      AND `week_id` IS NULL AND `group_id` IS NULL AND `track` IS NULL AND `held_on` IS NULL
      AND `event_id` IS NULL AND `event_column_id` IS NULL)
    OR (`activity_type` = 'EVENT'
      AND `event_id` IS NOT NULL AND `event_column_id` IS NOT NULL
      AND `week_id` IS NULL AND `group_id` IS NULL AND `track` IS NULL AND `held_on` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL));
