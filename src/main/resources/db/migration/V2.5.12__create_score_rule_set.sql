-- 출결-03(#281): 점수 규칙 버전. backend-docs erd/attendance.md "score_rule_set 점수 규칙 버전" 정의로 만든다.
-- 반기에 속하지 않고 버전으로 쌓으며, 반기가 하나를 고른다(activity_season.score_rule_set_id). 만든 뒤에는 이름만 고친다.
-- 이 파일은 표만 만든다. dev·prod의 첫 버전은 출결 규정 합의 뒤 리뷰받은 SQL로 넣는다(db/README.md "데이터 백필").
-- 생성 계정(created_by)이 DB마다 다르고 점수 값이 아직 정해지지 않아 마이그레이션에 넣지 않는다.
CREATE TABLE `score_rule_set` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) NOT NULL,
  `calc_version` int NOT NULL,
  `unexcused_late_bundle_size` int NOT NULL DEFAULT 3,
  `study_complete_max_absences` int NOT NULL DEFAULT 2,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `created_by` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `ix_score_rule_set_created_by` (`created_by`),
  CONSTRAINT `fk_score_rule_set_created_by` FOREIGN KEY (`created_by`) REFERENCES `admin` (`id`),
  CONSTRAINT `ck_score_rule_set_late_bundle` CHECK (`unexcused_late_bundle_size` > 0),
  CONSTRAINT `ck_score_rule_set_max_absences` CHECK (`study_complete_max_absences` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
