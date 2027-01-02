-- 출결-05-3(#388): 반기 등록의 휴동 시작일을 휴동 여부로 바꾼다. backend-docs erd/attendance.md "member_enrollment 반기 등록"으로
-- 맞춘다. 운영지원팀이 ATT-21로 입력한다. leave_on(V2.5.21)은 배포된 적이 없어 옮길 값이 없다.
ALTER TABLE `member_enrollment`
  DROP COLUMN `leave_on`,
  ADD COLUMN `is_on_leave` boolean NOT NULL DEFAULT FALSE AFTER `base_session_presented`;
