-- 지원서를 사용자당 1개에서 공고마다 1개로 바꾼다 (#278)
-- user_id 외래 키가 기존 UNIQUE 인덱스를 쓰고 있어서, 삭제와 추가를 한 문장으로 처리하고
-- 새 인덱스는 user_id를 앞에 두어 외래 키가 계속 쓸 수 있게 한다
ALTER TABLE `applicants`
    DROP INDEX `UK8dcjpq7ywwkgrsen3kr8yfj57`,
    ADD CONSTRAINT `uk_applicants_user_recruitment` UNIQUE (`user_id`, `recruitment_id`);
