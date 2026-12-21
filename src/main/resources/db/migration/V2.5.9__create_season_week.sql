-- 출결-03(#281): 반기 공통 주차. backend-docs erd/attendance.md "season_week 공통 주차" 정의로 만든다.
-- 서버가 방학·학기 기간을 월~일로 나눠 만든다. 기간 사이 빈 주에는 행을 만들지 않고, week_no는 반기 전체에 이어서 매긴다.
-- fk_season_week_period는 (period_id, activity_season_id) 복합 FK다. 주차가 다른 반기의 기간에 붙지 않게 DB가 확인한다.
-- 기간 안 번호(period_week_no)·활동별 주차 번호(activity_week_no)·마감 여부는 저장하지 않고 조회할 때 계산한다.
-- 반기 수정(ATT-04)은 주차 번호를 다시 매길 때 UNIQUE 충돌을 피하려고 임시로 큰 번호를 거친다. 그래서 week_no는 1 이상만 막는다.
-- 시작일은 월요일, 종료일은 그 주 일요일이다(ck_season_week_seven_days). 요일은 기간 검증에서 서비스가 확인한다.
CREATE TABLE `season_week` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `activity_season_id` bigint NOT NULL,
  `period_id` bigint NOT NULL,
  `week_no` int NOT NULL,
  `start_date` date NOT NULL,
  `end_date` date NOT NULL,
  `is_void` boolean NOT NULL DEFAULT FALSE,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_season_week_season_week_no` (`activity_season_id`, `week_no`),
  KEY `ix_season_week_period` (`period_id`, `activity_season_id`),
  CONSTRAINT `fk_season_week_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `fk_season_week_period` FOREIGN KEY (`period_id`, `activity_season_id`)
    REFERENCES `season_period` (`id`, `activity_season_id`),
  CONSTRAINT `ck_season_week_week_no` CHECK (`week_no` >= 1),
  CONSTRAINT `ck_season_week_seven_days` CHECK (`end_date` = `start_date` + INTERVAL 6 DAY)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
