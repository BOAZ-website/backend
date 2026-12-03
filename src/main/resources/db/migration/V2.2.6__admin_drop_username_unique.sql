-- 시스템 계정(#232): 삭제된 계정의 아이디를 다시 쓸 수 있게 username 전체 UNIQUE를 지운다.
-- 활성 계정끼리의 중복은 V2.2.5의 uk_admin_live_username이 막는다. 이 파일보다 먼저 실행되어야 한다.
-- 인덱스 이름은 V1__init.sql(prod 스키마)의 Hibernate 자동 생성 이름이다.
-- 직전 버전 앱은 이 인덱스 이름을 참조하지 않아 롤백해도 뜬다. 다만 직전 버전 앱은 아이디로 인증하므로,
-- 롤백된 동안에는 삭제된 계정의 아이디로 새 계정을 만들지 않는다(이슈 #232 etc).
ALTER TABLE `admin`
  DROP INDEX `UKgfn44sntic2k93auag97juyij`;
