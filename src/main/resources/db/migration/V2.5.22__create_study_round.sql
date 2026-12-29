-- 출결-06(#284): 스터디 회차. backend-docs erd/attendance.md "study_round 스터디 회차" 정의로 만든다.
-- 행이 있다는 것만으로 공식 회차가 아니다. 공식 인정은 제출 승인이나 직접 입력 완료로 서비스가 판정한다.
-- held_on은 승인하거나 직접 입력할 때 채운다. 스터디 그룹인지, 회차 번호가 계획 회차 안인지는 서비스에서 검사한다.
CREATE TABLE `study_round` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `group_id` bigint NOT NULL,
  `round_no` int NOT NULL,
  `held_on` date DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_study_round_group_round` (`group_id`, `round_no`),
  CONSTRAINT `fk_study_round_group` FOREIGN KEY (`group_id`) REFERENCES `activity_group` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
