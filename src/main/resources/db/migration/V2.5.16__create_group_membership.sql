-- 출결-04(#282): 그룹 구성원(ADV 팀·멘멘·일반 스터디의 실제 배정). backend-docs erd/attendance.md "group_membership"으로 만든다.
-- 그룹장(admin_group_leader)과는 별개 관계다. 그룹장이 구성원이면 두 표에 모두 행이 있다.
-- soft delete를 쓰지 않는다. 해제하면 행을 지운다. 같은 그룹 중복 배정은 uk_group_membership_group_enrollment가 막는다.
-- ERD는 FK 두 개만 적고 "같은 반기는 서비스에서 검증"이라 했지만, admin_group_leader(V2.5.5)처럼 activity_season_id를 두고
--   복합 FK 두 개로 그룹·등록이 같은 반기일 때만 저장되게 한다. 반기 FK는 두 복합 FK가 이미 고정하므로 따로 두지 않는다.
-- ix_group_membership_group은 fk_group_membership_group의 인덱스다. 없으면 MySQL이 FK 이름으로 인덱스를 따로 만든다.
-- ADV 팀·멘멘의 반기 내 같은 유형 중복 소속 금지는 서비스가 등록 행을 잠근 뒤 검사한다(DB 제약으로 나타낼 수 없음).
CREATE TABLE `group_membership` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `group_id` bigint NOT NULL,
  `enrollment_id` bigint NOT NULL,
  `activity_season_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_group_membership_group_enrollment` (`group_id`, `enrollment_id`),
  KEY `ix_group_membership_group` (`group_id`, `activity_season_id`),
  KEY `ix_group_membership_enrollment` (`enrollment_id`, `activity_season_id`),
  CONSTRAINT `fk_group_membership_group` FOREIGN KEY (`group_id`, `activity_season_id`)
    REFERENCES `activity_group` (`id`, `activity_season_id`),
  CONSTRAINT `fk_group_membership_enrollment` FOREIGN KEY (`enrollment_id`, `activity_season_id`)
    REFERENCES `member_enrollment` (`id`, `activity_season_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
