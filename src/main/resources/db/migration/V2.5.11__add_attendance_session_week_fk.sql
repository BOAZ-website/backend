-- 출결-03(#281): 출석부 주차(attendance_session.week_id)에 season_week FK를 건다. V2.5.6에서 대상 테이블이 없어 미뤄 둔 것이다.
-- 출석부가 가리키는 주차는 지울 수 없다. 반기 수정(ATT-04)은 주차를 지우기 전에 이 참조를 먼저 확인해 409로 거부한다.
ALTER TABLE `attendance_session`
  ADD CONSTRAINT `fk_attendance_session_week` FOREIGN KEY (`week_id`) REFERENCES `season_week` (`id`);
