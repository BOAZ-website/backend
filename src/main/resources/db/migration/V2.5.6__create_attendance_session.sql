-- 출결-02(#280): 출석부. backend-docs erd/attendance.md "attendance_session 출석부" 정의로 만든다.
-- BASE·ADV는 주차(week_id), 스터디는 회차(study_round_id), 행사는 출결 열(event_column_id) 기준으로 출석부가 하나씩 있다.
-- week_id·study_round_id·event_id·event_column_id의 FK는 아직 대상 테이블이 없어 걸지 않는다.
--   season_week는 출결-03(#281), study_round는 출결-06(#284), event·event_column은 행사 이슈에서 만들고 그때 FK를 추가한다.
--   event_column_id는 ERD대로 (event_column_id, event_id) → event_column(id, event_id) 복합 FK로 건다.
-- group_id는 (group_id, activity_season_id) 복합 FK다. ADV 팀이 출석부와 같은 반기인지 DB가 확인한다.
-- session_key는 STORED 생성 컬럼이고 엔티티에서는 읽기만 한다. 동시에 같은 출석부를 만들면 이 UNIQUE에 걸리고,
--   앱은 INSERT ... ON DUPLICATE KEY UPDATE로 기존 행을 그대로 두고 다시 읽는다.
-- CHECK는 활동별 필수 칸이다. 그 활동에 쓰지 않는 칸은 NULL이어야 한다. held_on은 BASE만 저장한다
--   (ADV는 주차 단위라 날짜가 없고, 스터디·행사는 study_round.held_on·event.event_date를 쓴다).
-- activity_type·track·study_row는 Java enum이지만 다른 출결 테이블과 같이 varchar + CHECK로 둔다.
CREATE TABLE `attendance_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `activity_season_id` bigint NOT NULL,
  `activity_type` varchar(10) NOT NULL,
  `week_id` bigint DEFAULT NULL,
  `group_id` bigint DEFAULT NULL,
  `event_id` bigint DEFAULT NULL,
  `event_column_id` bigint DEFAULT NULL,
  `study_round_id` bigint DEFAULT NULL,
  `track` varchar(20) DEFAULT NULL,
  `study_row` varchar(10) DEFAULT NULL,
  `held_on` date DEFAULT NULL,
  `session_key` varchar(100) GENERATED ALWAYS AS (
    CASE `activity_type`
      WHEN 'BASE' THEN CONCAT('BASE:', `week_id`, ':', `track`)
      WHEN 'ADV' THEN CONCAT('ADV:', `week_id`, ':', `group_id`)
      WHEN 'STUDY' THEN CONCAT('STUDY:', `study_round_id`, ':', `study_row`)
      WHEN 'EVENT' THEN CONCAT('EVENT:', `event_id`, ':', `event_column_id`)
    END) STORED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attendance_session_key` (`session_key`),
  UNIQUE KEY `uk_attendance_session_event_column` (`event_column_id`),
  KEY `ix_attendance_session_season_type` (`activity_season_id`, `activity_type`),
  KEY `ix_attendance_session_group` (`group_id`, `activity_season_id`),
  CONSTRAINT `fk_attendance_session_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `fk_attendance_session_group` FOREIGN KEY (`group_id`, `activity_season_id`)
    REFERENCES `activity_group` (`id`, `activity_season_id`),
  CONSTRAINT `ck_attendance_session_type` CHECK (`activity_type` IN ('BASE', 'ADV', 'STUDY', 'EVENT')),
  CONSTRAINT `ck_attendance_session_track` CHECK (`track` IS NULL OR `track` IN ('ANALYSIS', 'VISUALIZATION', 'ENGINEERING')),
  CONSTRAINT `ck_attendance_session_study_row` CHECK (`study_row` IS NULL OR `study_row` IN ('MENMEN', 'CHINBA', 'GENERAL')),
  CONSTRAINT `ck_attendance_session_columns_by_type` CHECK (
    (`activity_type` = 'BASE'
      AND `week_id` IS NOT NULL AND `track` IS NOT NULL AND `held_on` IS NOT NULL
      AND `group_id` IS NULL AND `event_id` IS NULL AND `event_column_id` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL)
    OR (`activity_type` = 'ADV'
      AND `week_id` IS NOT NULL AND `group_id` IS NOT NULL
      AND `track` IS NULL AND `held_on` IS NULL AND `event_id` IS NULL AND `event_column_id` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL)
    OR (`activity_type` = 'STUDY'
      AND `study_round_id` IS NOT NULL AND `study_row` IS NOT NULL
      AND `week_id` IS NULL AND `group_id` IS NULL AND `track` IS NULL AND `held_on` IS NULL
      AND `event_id` IS NULL AND `event_column_id` IS NULL)
    OR (`activity_type` = 'EVENT'
      AND `event_id` IS NOT NULL AND `event_column_id` IS NOT NULL
      AND `week_id` IS NULL AND `group_id` IS NULL AND `track` IS NULL AND `held_on` IS NULL
      AND `study_round_id` IS NULL AND `study_row` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
