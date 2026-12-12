-- 출결-02(#280): 출결 기록. backend-docs erd/attendance.md "attendance_record 출결 기록" 정의로 만든다.
-- 출석부(attendance_session)의 한 칸이다. 미기록은 상태값이 아니라 행이 없는 것이고, 미기록으로 바꾸면 행을 지운다.
-- 회원(enrollment_id)과 외부 참가자(guest_id) 중 정확히 하나를 채운다(ck_attendance_record_subject).
-- guest_id의 FK는 event_guest 테이블이 아직 없어 걸지 않는다. 행사 이슈에서 event_guest와 함께 추가한다.
-- 활동별 허용 상태, 등록과 출석부의 반기 일치, 명단 포함 여부는 서비스에서 검사한다.
-- version은 같은 칸의 동시 수정을 막는 낙관적 잠금 값이다(JPA @Version).
-- status·modifier·source는 Java enum이지만 다른 출결 테이블과 같이 varchar + CHECK로 둔다.
CREATE TABLE `attendance_record` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` bigint NOT NULL,
  `enrollment_id` bigint DEFAULT NULL,
  `guest_id` bigint DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `modifier` varchar(20) DEFAULT NULL,
  `source` varchar(20) NOT NULL,
  `recorded_by` bigint DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attendance_record_session_enrollment` (`session_id`, `enrollment_id`),
  UNIQUE KEY `uk_attendance_record_session_guest` (`session_id`, `guest_id`),
  KEY `ix_attendance_record_enrollment` (`enrollment_id`),
  KEY `ix_attendance_record_recorded_by` (`recorded_by`),
  CONSTRAINT `fk_attendance_record_session` FOREIGN KEY (`session_id`) REFERENCES `attendance_session` (`id`),
  CONSTRAINT `fk_attendance_record_enrollment` FOREIGN KEY (`enrollment_id`) REFERENCES `member_enrollment` (`id`),
  CONSTRAINT `fk_attendance_record_recorded_by` FOREIGN KEY (`recorded_by`) REFERENCES `admin` (`id`),
  CONSTRAINT `ck_attendance_record_subject` CHECK ((`enrollment_id` IS NULL) <> (`guest_id` IS NULL)),
  CONSTRAINT `ck_attendance_record_status` CHECK (`status` IN ('PRESENT', 'LATE', 'EARLY_LEAVE', 'EXCUSED_ABSENCE',
    'APPROVED_ABSENCE', 'REMOTE', 'UNEXCUSED_LATE', 'UNEXCUSED_ABSENCE', 'ABSENT_STUDY')),
  CONSTRAINT `ck_attendance_record_modifier` CHECK (`modifier` IS NULL OR `modifier` IN ('EXCUSED', 'FORCE_MAJEURE',
    'FIRST_ONLY', 'SECOND_ONLY')),
  CONSTRAINT `ck_attendance_record_source` CHECK (`source` IN ('DIRECT', 'SUBMISSION'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
