-- 출결-03(#281): 점수 규칙 버전의 점수값. backend-docs erd/attendance.md "score_rule 점수 규칙" 정의로 만든다.
-- 한 버전 안에서 같은 범위·키는 하나다(uk_score_rule_set_scope_key). 0점도 행으로 두고, 행이 없으면 0점이 아니라 누락이다.
-- rule_key는 값을 고정하지 않는다. 범위별 필수 키 목록은 application.yml(attendance.score.required-rule-keys)에 둔다.
CREATE TABLE `score_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `rule_set_id` bigint NOT NULL,
  `scope` varchar(20) NOT NULL,
  `rule_key` varchar(50) NOT NULL,
  `points` decimal(5,2) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_score_rule_set_scope_key` (`rule_set_id`, `scope`, `rule_key`),
  CONSTRAINT `fk_score_rule_set` FOREIGN KEY (`rule_set_id`) REFERENCES `score_rule_set` (`id`),
  CONSTRAINT `ck_score_rule_scope` CHECK (`scope` IN ('SESSION', 'EVENT_GENERAL', 'EVENT_NEWBIE', 'EVENT_CHECK', 'STUDY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
