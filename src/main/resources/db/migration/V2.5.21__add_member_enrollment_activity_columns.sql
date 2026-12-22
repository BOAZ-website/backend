-- 출결-05(#353): 반기 등록의 BASE 세션 발표 여부, 휴동 시작일, 병행 포기 정보. backend-docs erd/attendance.md
-- "member_enrollment 반기 등록" 정의로 추가한다. 운영지원팀이 ATT-21로 입력한다.
-- 병행 포기 세 값은 모두 있거나 모두 NULL이다. 이 규칙과 등록 구분·반기 기간 규칙은 서비스에서 검사한다.
-- parallel_quit_type은 season_role·parallel_track처럼 varchar + CHECK로 둔다.
ALTER TABLE `member_enrollment`
  ADD COLUMN `base_session_presented` boolean NOT NULL DEFAULT FALSE AFTER `menmen_joined`,
  ADD COLUMN `leave_on` date DEFAULT NULL AFTER `base_session_presented`,
  ADD COLUMN `parallel_quit_on` date DEFAULT NULL AFTER `parallel_track`,
  ADD COLUMN `parallel_quit_type` varchar(20) DEFAULT NULL AFTER `parallel_quit_on`,
  ADD COLUMN `parallel_quit_reason` varchar(200) DEFAULT NULL AFTER `parallel_quit_type`,
  ADD CONSTRAINT `ck_member_enrollment_parallel_quit_type`
    CHECK (`parallel_quit_type` IS NULL OR `parallel_quit_type` IN ('GIVE_UP', 'FORCE_MAJEURE'));
