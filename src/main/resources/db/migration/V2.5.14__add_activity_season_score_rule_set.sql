-- 출결-03(#281): 반기가 고른 점수 규칙 버전. backend-docs erd/attendance.md activity_season.score_rule_set_id(NOT NULL).
-- V2.5.1이 점수 규칙 이슈로 미뤄 둔 컬럼이다. 컬럼과 FK를 한 문장으로 넣어, 실패하면 둘 다 적용되지 않는다.
-- 기존 반기 행이 있으면 NOT NULL 컬럼이 0으로 채워져 FK 추가가 실패한다. 반기를 만드는 API가 아직 배포되지 않아
-- 행이 없어야 하므로, dev 배포 전에 activity_season 행 수가 0인지 확인한다(PR 체크리스트).
ALTER TABLE `activity_season`
  ADD COLUMN `score_rule_set_id` bigint NOT NULL AFTER `adv_leader_entry_from_week_no`,
  ADD CONSTRAINT `fk_activity_season_score_rule_set` FOREIGN KEY (`score_rule_set_id`) REFERENCES `score_rule_set` (`id`);
