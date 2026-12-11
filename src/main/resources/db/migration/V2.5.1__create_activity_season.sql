-- 출결-01(#279): 반기(Season). backend-docs erd/attendance.md "activity_season 반기" 정의로 만든다.
-- score_rule_set_id는 이슈 범위(테이블 4개) 밖이라 넣지 않는다. 점수 규칙 이슈에서 score_rule_set과 함께 추가한다.
-- half·status는 Java enum이지만 값이 늘어날 수 있어 MySQL ENUM 대신 varchar + CHECK로 둔다(member와 같은 방식).
-- ACTIVE 반기는 최대 1개지만 DB 제약으로 두지 않고, 활성화 트랜잭션이 잠금 후 서비스에서 검사한다(ERD 제약 참고).
CREATE TABLE `activity_season` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(20) NOT NULL,
  `base_term` int NOT NULL,
  `adv_term` int NOT NULL,
  `base_start_on` date NOT NULL,
  `adv_start_on` date NOT NULL,
  `vacation_study_start_on` date NOT NULL,
  `semester_study_start_on` date NOT NULL,
  `year` int NOT NULL,
  `half` varchar(2) NOT NULL,
  `status` varchar(20) NOT NULL,
  `adv_leader_entry_from_week_no` int DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_activity_season_year_half` (`year`, `half`),
  UNIQUE KEY `uk_activity_season_base_term` (`base_term`),
  CONSTRAINT `ck_activity_season_half` CHECK (`half` IN ('H1', 'H2')),
  CONSTRAINT `ck_activity_season_status` CHECK (`status` IN ('DRAFT', 'ACTIVE', 'ARCHIVED')),
  CONSTRAINT `ck_activity_season_adv_entry_week` CHECK (`adv_leader_entry_from_week_no` IS NULL OR `adv_leader_entry_from_week_no` >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
