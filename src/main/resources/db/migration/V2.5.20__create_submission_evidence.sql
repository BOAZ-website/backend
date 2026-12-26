-- 출결-05(#283, #353): 증빙 파일(사진·PDF)의 위치. backend-docs erd/attendance.md "submission_evidence 증빙 파일" 정의로 만든다.
-- 파일은 비공개 S3에 두고 키만 저장한다. 교체하면 옛 행에 replaced_at을 채우고 새 행을 넣는다. 행과 파일은 지우지 않는다.
-- current_evidence_type은 replaced_at이 NULL인(현재 파일) 행만 값을 갖는 STORED 생성 컬럼이다. UNIQUE는 NULL끼리 겹친다고
--   보지 않으므로, 제출마다 종류별 현재 파일은 하나이고 교체한 파일은 여러 개 남을 수 있다.
-- fk_submission_evidence_submission은 uk_submission_evidence_current(앞 컬럼 submission_id)를 인덱스로 쓴다.
CREATE TABLE `submission_evidence` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `submission_id` bigint NOT NULL,
  `evidence_type` varchar(10) NOT NULL,
  `study_row` varchar(10) DEFAULT NULL,
  `s3_key` varchar(500) NOT NULL,
  `content_type` varchar(100) NOT NULL,
  `file_size` bigint NOT NULL,
  `replaced_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `current_evidence_type` varchar(10) GENERATED ALWAYS AS (IF(`replaced_at` IS NULL, `evidence_type`, NULL)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_submission_evidence_current` (`submission_id`, `current_evidence_type`),
  CONSTRAINT `fk_submission_evidence_submission` FOREIGN KEY (`submission_id`) REFERENCES `attendance_submission` (`id`),
  CONSTRAINT `ck_submission_evidence_type` CHECK (`evidence_type` IN ('PHOTO', 'PDF')),
  CONSTRAINT `ck_submission_evidence_study_row` CHECK (`study_row` IS NULL OR `study_row` IN ('MENMEN', 'CHINBA', 'GENERAL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
