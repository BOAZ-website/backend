-- 출결-03(#281): 반기의 BASE 부문별 활동 요일. backend-docs erd/attendance.md "season_base_weekday" 정의로 만든다.
-- BASE·멘멘 진행일을 공통 주차와 이 요일로 계산한다. 반기마다 세 부문이 한 행씩이다(세 행 필수는 서비스가 검사한다).
-- track·day_of_week는 Java enum(Track, java.time.DayOfWeek)이지만 다른 출결 테이블과 같이 varchar + CHECK로 둔다.
CREATE TABLE `season_base_weekday` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `activity_season_id` bigint NOT NULL,
  `track` varchar(20) NOT NULL,
  `day_of_week` varchar(10) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_season_base_weekday_season_track` (`activity_season_id`, `track`),
  CONSTRAINT `fk_season_base_weekday_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `ck_season_base_weekday_track` CHECK (`track` IN ('ANALYSIS', 'VISUALIZATION', 'ENGINEERING')),
  CONSTRAINT `ck_season_base_weekday_day` CHECK (`day_of_week` IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY',
    'FRIDAY', 'SATURDAY', 'SUNDAY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
