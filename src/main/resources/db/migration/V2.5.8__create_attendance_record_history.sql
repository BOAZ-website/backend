-- 출결-02(#280): 출결 변경 이력. backend-docs erd/attendance.md "attendance_record_history 출결 변경 이력" 정의로 만든다.
-- 출결 기록을 바꾼 트랜잭션에서 한 행씩 추가하고, 기존 행은 고치거나 지우지 않는다.
-- FK를 일부러 걸지 않는다(ERD). 원본 기록을 지운 뒤에도 이력이 남아야 하기 때문이다.
-- before_json은 CREATE에서, after_json은 DELETE에서 NULL이다(ck_attendance_record_history_json).
-- reason은 운영지원팀이 기존 기록을 정정·삭제할 때 받은 사유다. 최초 입력과 제출 승인 반영은 NULL이다.
CREATE TABLE `attendance_record_history` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `record_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `enrollment_id` bigint DEFAULT NULL,
  `guest_id` bigint DEFAULT NULL,
  `action` varchar(10) NOT NULL,
  `before_json` json DEFAULT NULL,
  `after_json` json DEFAULT NULL,
  `reason` text DEFAULT NULL,
  `actor_admin_id` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `ix_attendance_record_history_enrollment_created` (`enrollment_id`, `created_at`),
  KEY `ix_attendance_record_history_record` (`record_id`),
  CONSTRAINT `ck_attendance_record_history_action` CHECK (`action` IN ('CREATE', 'UPDATE', 'DELETE')),
  CONSTRAINT `ck_attendance_record_history_subject` CHECK ((`enrollment_id` IS NULL) <> (`guest_id` IS NULL)),
  CONSTRAINT `ck_attendance_record_history_json` CHECK (
    (`action` = 'CREATE' AND `before_json` IS NULL AND `after_json` IS NOT NULL)
    OR (`action` = 'UPDATE' AND `before_json` IS NOT NULL AND `after_json` IS NOT NULL)
    OR (`action` = 'DELETE' AND `before_json` IS NOT NULL AND `after_json` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
