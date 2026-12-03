-- 시스템 계정(#232): 삭제되지 않은 계정끼리만 아이디가 겹치지 않게 한다. backend-docs erd/admin.md "배포 순서" 3단계.
-- 삭제된 계정은 live_username이 NULL이 되어 UNIQUE에서 빠지고, 같은 아이디로 새 계정을 만들 수 있다.
-- 엔티티는 이 컬럼을 매핑하지 않는다(값은 DB가 계산하고 앱이 읽지 않는다).
-- 지금은 username 전체 UNIQUE가 있어 활성 계정의 아이디가 겹친 행이 없으므로 이 UNIQUE는 기존 데이터에서 실패하지 않는다.
-- 컬럼 추가와 UNIQUE를 ALTER 한 문장으로 묶어, 컬럼만 생기고 UNIQUE가 빠진 상태가 남지 않게 한다.
-- 주의: 관리자 인증을 adminId로 조회하는 #224와 같은 배포로 내보낸다. #224 없이 아이디를 재사용하면
--       삭제된 계정의 토큰이 같은 아이디의 새 계정으로 인증된다.
ALTER TABLE `admin`
  ADD COLUMN `live_username` varchar(255) GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, `username`, NULL)) STORED,
  ADD UNIQUE KEY `uk_admin_live_username` (`live_username`);
