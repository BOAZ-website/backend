-- 출결-03(#281): 같은 ADV 기수로 두 반기를 확정하지 못하게 한다(base_term의 uk_activity_season_base_term과 같은 방식).
-- 회칙상 기수는 반년마다 새로 부여되고, ADV 재이수·휴식 뒤 복귀는 회원 단위라 반기의 adv_term은 겹치지 않는다.
-- 같은 adv_term 행이 이미 있으면 이 문장이 실패한다. 반기를 만드는 API가 아직 배포되지 않아 행이 없어야 하므로,
-- dev 배포 전에 아래가 0행인지 확인한다: SELECT adv_term, COUNT(*) FROM activity_season GROUP BY adv_term HAVING COUNT(*) > 1
ALTER TABLE `activity_season` ADD CONSTRAINT `uk_activity_season_adv_term` UNIQUE (`adv_term`);
