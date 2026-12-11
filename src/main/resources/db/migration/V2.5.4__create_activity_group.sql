-- 출결-01(#279): 그룹(ADV 팀·멘멘·일반 스터디). backend-docs erd/attendance.md "activity_group 그룹" 정의로 만든다.
-- 스터디는 방학·학기 중 한 기간에 속하고(season_period_id 필수), ADV 팀은 반기 단위라 기간이 없다(NULL).
-- fk_activity_group_period는 (season_period_id, activity_season_id) 복합 FK다. 그룹이 다른 반기의 기간에 붙지 않게 DB가 확인한다.
--   season_period_id가 NULL(ADV 팀)이면 MySQL은 이 FK를 검사하지 않는다. 반기는 fk_activity_group_season이 따로 확인한다.
-- 생성 컬럼(앱이 쓰지 않고 엔티티에 매핑하지 않는다):
--   period_key = IFNULL(season_period_id, 0). ADV 팀의 NULL 기간을 0으로 바꿔 이름 UNIQUE에서 비교되게 한다.
--   live_name  = 삭제 안 된 그룹이면 name, 삭제됐으면 NULL. 삭제한 그룹 이름을 다시 쓸 수 있게 한다.
-- uk_activity_group_id_season은 admin_group_leader가 (group_id, activity_season_id)로 거는 복합 FK의 대상이다.
-- CHECK는 종류별 필수 칸이다(ERD 제약). 멘멘은 방학 기간에만, 계획 회차 하한(방학 7·학기 10), ADV_TEAM·MENMEN의
-- 반기 내 중복 소속 금지는 서비스에서 검사한다.
-- CHECK는 결과가 NULL(알 수 없음)이면 통과시킨다. study_kind가 NULL일 때 `study_kind = 'GENERAL'`이 NULL이 되어
-- 위반이 새지 않도록, 비교 전에 group_type과 study_kind IS NOT NULL을 먼저 확인한다.
-- FK에 CASCADE·SET NULL을 쓰지 않는다. 생성 컬럼·CHECK가 season_period_id를 참조해서 MySQL이 허용하지 않는다.
CREATE TABLE `activity_group` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `activity_season_id` bigint NOT NULL,
  `season_period_id` bigint DEFAULT NULL,
  `period_key` bigint GENERATED ALWAYS AS (IFNULL(`season_period_id`, 0)) STORED,
  `group_type` varchar(20) NOT NULL,
  `study_kind` varchar(20) DEFAULT NULL,
  `name` varchar(100) NOT NULL,
  `track` varchar(20) DEFAULT NULL,
  `planned_sessions` int DEFAULT 7,
  `version` bigint NOT NULL DEFAULT 0,
  `deleted_at` datetime(6) DEFAULT NULL,
  `live_name` varchar(100) GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, `name`, NULL)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_activity_group_live_name` (`activity_season_id`, `group_type`, `period_key`, `live_name`),
  UNIQUE KEY `uk_activity_group_id_season` (`id`, `activity_season_id`),
  KEY `ix_activity_group_period` (`season_period_id`, `activity_season_id`),
  CONSTRAINT `fk_activity_group_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `fk_activity_group_period` FOREIGN KEY (`season_period_id`, `activity_season_id`)
    REFERENCES `season_period` (`id`, `activity_season_id`),
  CONSTRAINT `ck_activity_group_type` CHECK (`group_type` IN ('ADV_TEAM', 'STUDY')),
  CONSTRAINT `ck_activity_group_study_kind` CHECK (`study_kind` IS NULL OR `study_kind` IN ('MENMEN', 'GENERAL')),
  CONSTRAINT `ck_activity_group_track` CHECK (`track` IS NULL OR `track` IN ('ANALYSIS', 'VISUALIZATION', 'ENGINEERING')),
  CONSTRAINT `ck_activity_group_period_by_type` CHECK (
    (`group_type` = 'ADV_TEAM' AND `season_period_id` IS NULL)
    OR (`group_type` = 'STUDY' AND `season_period_id` IS NOT NULL)),
  CONSTRAINT `ck_activity_group_study_required` CHECK (
    `group_type` <> 'STUDY' OR (`study_kind` IS NOT NULL AND `planned_sessions` IS NOT NULL)),
  CONSTRAINT `ck_activity_group_track_by_kind` CHECK (
    (`group_type` = 'ADV_TEAM' AND `track` IS NOT NULL)
    OR (`group_type` = 'STUDY' AND `study_kind` IS NOT NULL
        AND ((`study_kind` = 'MENMEN' AND `track` IS NOT NULL)
          OR (`study_kind` = 'GENERAL' AND `track` IS NULL))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
