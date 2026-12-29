-- 출결-05-3(#388): 그룹 구성원의 배정일. backend-docs erd/attendance.md "group_membership"으로 추가한다.
-- 구성원을 배정하는 API(ATT-26·29)가 넣는다. 이 컬럼을 추가하기 전에 만든 행은 NULL로 둔다.
-- V2.5.22·V2.5.23은 #284가 쓴다.
ALTER TABLE `group_membership`
  ADD COLUMN `assigned_on` date DEFAULT NULL AFTER `activity_season_id`;
