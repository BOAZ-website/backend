-- 출결(#408): 쓰지 않기로 한 반기 등록의 BASE 세션 발표 여부를 없앤다. backend-docs erd/attendance.md
-- "member_enrollment 반기 등록"으로 맞춘다. base_session_presented(V2.5.21)는 배포된 적이 없어 옮길 값이 없다.
ALTER TABLE `member_enrollment`
  DROP COLUMN `base_session_presented`;
