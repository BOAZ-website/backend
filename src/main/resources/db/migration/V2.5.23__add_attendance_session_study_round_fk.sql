-- 출결-06(#284): 스터디 출석부의 회차(attendance_session.study_round_id)에 study_round FK를 건다. V2.5.6에서 대상 테이블이 없어 미뤄 둔 것이다.
ALTER TABLE `attendance_session`
  ADD CONSTRAINT `fk_attendance_session_study_round` FOREIGN KEY (`study_round_id`) REFERENCES `study_round` (`id`);
