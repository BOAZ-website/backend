-- 출결-05(#283, #353): 제출 항목. backend-docs erd/attendance.md "submission_item 제출 항목" 정의로 만든다.
-- 리더가 낸 승인 전 개인 출결이다. slot_key는 ADV면 'ADV', 스터디면 'R{round_no}:{study_row}'이고 앱이 넣는다.
-- ERD는 status의 NOT NULL 여부를 적지 않았다. 제출 API(ATT-69)가 항목마다 상태를 필수로 받으므로 NOT NULL로 둔다.
-- status CHECK는 attendance_record와 같은 목록이다. 그룹 종류별 허용 상태와 round_no·held_on·study_row 규칙은 서비스에서 검사한다.
CREATE TABLE `submission_item` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `submission_id` bigint NOT NULL,
  `slot_key` varchar(50) NOT NULL,
  `round_no` int DEFAULT NULL,
  `held_on` date DEFAULT NULL,
  `study_row` varchar(10) DEFAULT NULL,
  `enrollment_id` bigint NOT NULL,
  `status` varchar(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_submission_item_slot_enrollment` (`submission_id`, `slot_key`, `enrollment_id`),
  KEY `ix_submission_item_enrollment` (`enrollment_id`),
  CONSTRAINT `fk_submission_item_submission` FOREIGN KEY (`submission_id`) REFERENCES `attendance_submission` (`id`),
  CONSTRAINT `fk_submission_item_enrollment` FOREIGN KEY (`enrollment_id`) REFERENCES `member_enrollment` (`id`),
  CONSTRAINT `ck_submission_item_study_row` CHECK (`study_row` IS NULL OR `study_row` IN ('MENMEN', 'CHINBA', 'GENERAL')),
  CONSTRAINT `ck_submission_item_status` CHECK (`status` IN ('PRESENT', 'LATE', 'EARLY_LEAVE', 'EXCUSED_ABSENCE',
    'APPROVED_ABSENCE', 'REMOTE', 'UNEXCUSED_LATE', 'UNEXCUSED_ABSENCE', 'ABSENT_STUDY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
