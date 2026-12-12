-- 출결-01(#279): 반기 안의 방학(VACATION)·학기(SEMESTER) 기간. backend-docs erd/attendance.md "season_period 기간" 정의로 만든다.
-- 반기마다 방학·학기 하나씩이다(uk_season_period_season_type).
-- uk_season_period_id_season은 중복을 막으려는 것이 아니라, activity_group이 (season_period_id, activity_season_id)로
-- 거는 복합 FK의 대상이다. 그룹이 다른 반기의 기간에 붙지 않게 DB가 확인한다.
-- 시작일은 월요일·종료일은 일요일, 시작일 <= 종료일, 방학·학기 기간 겹침 금지는 서비스에서 검사한다(ERD 제약 참고).
CREATE TABLE `season_period` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `activity_season_id` bigint NOT NULL,
  `period_type` varchar(20) NOT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_season_period_season_type` (`activity_season_id`, `period_type`),
  UNIQUE KEY `uk_season_period_id_season` (`id`, `activity_season_id`),
  CONSTRAINT `fk_season_period_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `ck_season_period_type` CHECK (`period_type` IN ('VACATION', 'SEMESTER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
