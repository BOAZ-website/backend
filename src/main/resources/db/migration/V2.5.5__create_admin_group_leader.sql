-- 출결-01(#279): 그룹장 지정 이력. backend-docs erd/attendance.md "admin_group_leader — 설계요약 4장 구조"로 만든다.
-- 옛 구조(V2.1.3, admin_id·UNIQUE(group_id))는 어느 공유 DB에도 실행되지 않았다(main에 마이그레이션 없음, dev 서버 없음).
-- 그래서 V2.1.3을 지우고, 참조하는 member_enrollment(V2.5.3)·activity_group(V2.5.4)보다 뒤인 이 파일에서 새로 만든다.
-- 반기 등록 ↔ 그룹(N:M)을 잇는 중간 테이블이다. 그룹장은 admin_id가 아니라 enrollment_id로 가리킨다.
--   관리자 계정은 enrollment → member → admin.member_id로 찾고, 계정이 없는 그룹장도 지정할 수 있다.
-- 교체하면 기존 행에 revoked_at을 채우고 새 행을 넣는다(이력). revoked_at이 NULL인 행이 현재 그룹장이다.
-- current_group_id는 생성 컬럼(현재 그룹장이면 group_id, 해임됐으면 NULL)이다. UNIQUE를 걸어 그룹당 현재 그룹장을 1명으로 한다.
--   해임된 행은 NULL이라 UNIQUE에서 빠진다. 앱은 이 컬럼을 쓰지 않고 엔티티에 매핑하지 않는다.
-- fk_admin_group_leader_group·fk_admin_group_leader_enrollment는 activity_season_id를 같이 쓰는 복합 FK다.
--   그룹장의 반기 등록과 그룹이 같은 반기일 때만 둘 다 통과한다.
CREATE TABLE `admin_group_leader` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `group_id` bigint NOT NULL,
  `enrollment_id` bigint NOT NULL,
  `activity_season_id` bigint NOT NULL,
  `assigned_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  `current_group_id` bigint GENERATED ALWAYS AS (IF(`revoked_at` IS NULL, `group_id`, NULL)) STORED,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_current_group_leader` (`current_group_id`),
  KEY `ix_admin_group_leader_group` (`group_id`, `activity_season_id`),
  KEY `ix_admin_group_leader_enrollment` (`enrollment_id`, `activity_season_id`),
  CONSTRAINT `fk_admin_group_leader_group` FOREIGN KEY (`group_id`, `activity_season_id`)
    REFERENCES `activity_group` (`id`, `activity_season_id`),
  CONSTRAINT `fk_admin_group_leader_enrollment` FOREIGN KEY (`enrollment_id`, `activity_season_id`)
    REFERENCES `member_enrollment` (`id`, `activity_season_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
