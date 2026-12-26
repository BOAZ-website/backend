-- 출결-05(#283, #353): 리더 제출. backend-docs erd/attendance.md "attendance_submission 리더 제출" 정의로 만든다.
-- 승인 전 제출의 상태다. ADV는 그룹·주차마다, 스터디는 그룹·회차마다 1건이다. 미제출은 상태값이 아니라 행이 없는 것이다.
-- submission_key는 STORED 생성 컬럼이고 엔티티에서는 읽기만 한다. round_no가 NULL이면 ADV, 값이 있으면 스터디 제출이다.
--   재제출은 새 행을 만들지 않고 같은 행을 고치므로, 이 UNIQUE가 제출이 두 건 생기는 것을 막는다.
-- 그룹과 주차가 같은 반기인지, 그룹 종류와 round_no가 맞는지는 서비스에서 검사한다.
-- version은 재제출·승인의 동시 수정을 막는 낙관적 잠금 값이다(JPA @Version).
-- FK 컬럼에는 인덱스를 직접 적는다. 없으면 MySQL이 FK 이름으로 인덱스를 따로 만든다.
CREATE TABLE `attendance_submission` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `group_id` bigint NOT NULL,
  `week_id` bigint NOT NULL,
  `round_no` int DEFAULT NULL,
  `submission_key` varchar(191) GENERATED ALWAYS AS (
    IF(`round_no` IS NULL,
      CONCAT('ADV:', `group_id`, ':', `week_id`),
      CONCAT('STUDY:', `group_id`, ':', `round_no`))) STORED NOT NULL,
  `status` varchar(20) NOT NULL,
  `submitted_by` bigint DEFAULT NULL,
  `submitted_at` datetime(6) DEFAULT NULL,
  `reviewed_by` bigint DEFAULT NULL,
  `reviewed_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_submission_key` (`submission_key`),
  KEY `ix_submission_group_week` (`group_id`, `week_id`),
  KEY `ix_submission_group_round` (`group_id`, `round_no`),
  KEY `ix_submission_week` (`week_id`),
  KEY `ix_submission_submitted_by` (`submitted_by`),
  KEY `ix_submission_reviewed_by` (`reviewed_by`),
  CONSTRAINT `fk_submission_group` FOREIGN KEY (`group_id`) REFERENCES `activity_group` (`id`),
  CONSTRAINT `fk_submission_week` FOREIGN KEY (`week_id`) REFERENCES `season_week` (`id`),
  CONSTRAINT `fk_submission_submitted_by` FOREIGN KEY (`submitted_by`) REFERENCES `admin` (`id`),
  CONSTRAINT `fk_submission_reviewed_by` FOREIGN KEY (`reviewed_by`) REFERENCES `admin` (`id`),
  CONSTRAINT `ck_submission_status` CHECK (`status` IN ('PENDING', 'CONFIRMED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
