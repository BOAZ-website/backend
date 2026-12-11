-- 출결-01(#279): 동아리원(member)의 반기 등록. backend-docs erd/attendance.md "member_enrollment 반기 등록" 정의로 만든다.
-- member ↔ activity_season(N:M)을 잇는 중간 테이블이다. 같은 반기에 같은 회원은 한 번만 등록한다(uk_member_enrollment_season_member).
-- 등록 취소(deleted_at)한 회원을 다시 등록하면 새 행을 넣지 않고 같은 행의 deleted_at을 지운다. 그래서 UNIQUE에 deleted_at을 넣지 않는다.
-- uk_member_enrollment_id_season은 중복을 막으려는 것이 아니라, admin_group_leader가 (enrollment_id, activity_season_id)로
-- 거는 복합 FK의 대상이다. 그룹장의 반기 등록과 그룹이 같은 반기인지 DB가 확인한다.
-- season_role·parallel_track은 Java enum이지만 member와 같이 varchar + CHECK로 둔다.
-- parallel_track이 회원 본래 부문(member.track)과 같으면 안 된다는 규칙은 서비스에서 검사한다.
CREATE TABLE `member_enrollment` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `member_id` bigint NOT NULL,
  `activity_season_id` bigint NOT NULL,
  `season_role` varchar(20) NOT NULL,
  `menmen_joined` boolean NOT NULL DEFAULT TRUE,
  `parallel_track` varchar(20) DEFAULT NULL,
  `note` text DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  `deleted_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_member_enrollment_season_member` (`activity_season_id`, `member_id`),
  UNIQUE KEY `uk_member_enrollment_id_season` (`id`, `activity_season_id`),
  KEY `ix_member_enrollment_season_role` (`activity_season_id`, `season_role`),
  KEY `ix_member_enrollment_member` (`member_id`),
  CONSTRAINT `fk_member_enrollment_member` FOREIGN KEY (`member_id`) REFERENCES `member` (`id`),
  CONSTRAINT `fk_member_enrollment_season` FOREIGN KEY (`activity_season_id`) REFERENCES `activity_season` (`id`),
  CONSTRAINT `ck_member_enrollment_season_role` CHECK (`season_role` IN ('BASE', 'ADV', 'COMPLETED')),
  CONSTRAINT `ck_member_enrollment_parallel_track` CHECK (`parallel_track` IS NULL OR `parallel_track` IN ('ANALYSIS', 'VISUALIZATION', 'ENGINEERING'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
