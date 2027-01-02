-- 외래 키 체크 해제 (실행 오류 방지)
SET FOREIGN_KEY_CHECKS = 0;

-- 모든 테이블 초기화
TRUNCATE refresh_token;
TRUNCATE users;
TRUNCATE member;
TRUNCATE admin;
TRUNCATE recruitment;
TRUNCATE application_question;
TRUNCATE archive;
TRUNCATE applicants;
TRUNCATE applicant_answer;
TRUNCATE applicant_eval;
TRUNCATE curriculum;
TRUNCATE faq;
TRUNCATE review;
TRUNCATE subscription;
TRUNCATE admin_permission_override;
TRUNCATE admin_group_leader;
TRUNCATE score_rule;
TRUNCATE score_rule_set;

-- 외래 키 체크 재활성화
SET FOREIGN_KEY_CHECKS = 1;

-- 임시 데이터

-- member 임시 데이터: id 1~9는 같은 id의 admin 계정 소유자. 이름·기수·부문은 admin과 같다.
-- id 10~12는 계정이 없는 회원. 10·11은 같은 기수·부문·이름이라 name_suffix로 구분한다(동명이인). 12는 수료 회원이다.
INSERT INTO member (id, term, track, name, name_suffix, phone, email, birth_date, university, major, source_user_id, status, version, created_at, updated_at)
VALUES (1, 27, 'ENGINEERING', '김보아즈', NULL, '010-0000-0001', 'member1@example.com', '2001-03-01', '보아즈대학교', '컴퓨터공학', NULL, 'ACTIVE', 0, NOW(), NOW()),
       (2, 27, 'ANALYSIS', '이보아즈', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (3, 27, 'ENGINEERING', '최차기', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (4, 27, 'ENGINEERING', '박엔지', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (5, 27, 'ANALYSIS', '정분석', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (6, 27, 'VISUALIZATION', '한시각', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (7, 27, 'ENGINEERING', '장서운', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (8, 27, 'ANALYSIS', '윤영지', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (9, 26, 'VISUALIZATION', '김대표', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (10, 28, 'ANALYSIS', '김민수', '01', NULL, NULL, '2001-05-10', NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (11, 28, 'ANALYSIS', '김민수', '03', NULL, NULL, '2003-08-20', NULL, NULL, NULL, 'ACTIVE', 0, NOW(), NOW()),
       (12, 25, 'VISUALIZATION', '오수료', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'COMPLETED', 0, NOW(), NOW());

-- admin 임시 데이터 (비밀번호: Boaz1234!)
-- id=1: 현재 대표진(ENGINEERING) — 본인 부문만 조회/평가/최종결정
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (1, 'boaz_super', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'SUPER', '김보아즈', 'ENGINEERING', 27, '대표진', NULL, 1, FALSE, NOW(), NOW());

-- id=2: 서비스운영팀 TEAM(ANALYSIS) — 본인 부문 평가자
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (2, 'boaz_team', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'TEAM', '이보아즈', 'ANALYSIS', 27, '서비스운영팀', 1, 2, FALSE, NOW(), NOW());

-- id=3: 차기 대표진(SUPER + 차기대표진) — 전 부문 조회/평가/최종결정 권한
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (3, 'boaz_next_rep', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'SUPER', '최차기', 'ENGINEERING', 27, '차기대표진', 1, 3, FALSE, NOW(), NOW());

-- id=4: ENGINEERING 부문 평가자(TEAM)
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (4, 'boaz_eng_eval', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'TEAM', '박엔지', 'ENGINEERING', 27, '서비스운영팀', 1, 4, FALSE, NOW(), NOW());

-- id=5: ANALYSIS 부문 평가자(TEAM)
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (5, 'boaz_ana_eval', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'TEAM', '정분석', 'ANALYSIS', 27, '서비스운영팀', 1, 5, FALSE, NOW(), NOW());

-- id=6: VISUALIZATION 부문 평가자(TEAM)
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (6, 'boaz_vis_eval', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'TEAM', '한시각', 'VISUALIZATION', 27, '서비스운영팀', 1, 6, FALSE, NOW(), NOW());

-- 권한 재설계로 늘어난 기본 세트 키를 로컬에서 밟을 수 있게 하는 시드 3건.
-- (MASTER,서비스운영팀)·(TEAM,운영지원팀)·(HOST,그룹리더)

-- id=7: 서운팀장(MASTER, is_leader=true) — 다른 부문 서류 평가와 최종 합불 수정만 X, 나머지 전권
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (7, 'boaz_master', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'MASTER', '장서운', 'ENGINEERING', 27, '서비스운영팀', 1, 7, TRUE, NOW(), NOW());

-- id=8: 운영지원팀(TEAM) — 출결 전반·점수 규칙·HOST 계정 발급
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (8, 'boaz_ops_support', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'TEAM', '윤영지', 'ANALYSIS', 27, '운영지원팀', 1, 8, FALSE, NOW(), NOW());

-- id=9: 그룹리더(HOST) — 기본 세트는 본인 계정 수정 하나뿐.
--       입력탭 _OWN_GROUP_ 권한은 회원(member_id=9)이 ACTIVE 반기 그룹의 현재 그룹장일 때 admin_group_leader 에서
--       매 요청 파생된다. 이 시드에는 그룹장 행이 없어 지금 이 계정은 본인 계정 수정만 할 수 있다.
INSERT INTO admin (id, username, password, role, name, track, term, team_name, created_by, member_id, is_leader, created_at, updated_at)
VALUES (9, 'boaz_group_leader', '$2a$10$7GogA3bv05pd830JHPishOFHtneEqmpZgE2s9fZuoARQxDZGg6N.y', 'HOST', '김대표', 'VISUALIZATION', 26, '그룹리더', 1, 9, FALSE, NOW(), NOW());

-- users 임시 데이터
INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (1, 'kakao', 'dummy_kakao_001', '김엔지', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (2, 'kakao', 'dummy_kakao_002', '이분석', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (3, 'kakao', 'dummy_kakao_003', '박시각', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (4, 'kakao', 'dummy_kakao_004', '스웨거테스터', 'OUTSIDER', NOW(), NOW());

-- CSV 추출 필터(decision=PASS/FAIL/ALL) 테스트용 user (id=5~10)
INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (5, 'kakao', 'dummy_kakao_005', '합격엔지', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (6, 'kakao', 'dummy_kakao_006', '불합격엔지', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (7, 'kakao', 'dummy_kakao_007', '합격분석', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (8, 'kakao', 'dummy_kakao_008', '불합격분석', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (9, 'kakao', 'dummy_kakao_009', '합격시각', 'OUTSIDER', NOW(), NOW());

INSERT INTO users (id, provider, provider_id, nickname, member_type, created_at, updated_at)
VALUES (10, 'kakao', 'dummy_kakao_010', '불합격시각', 'OUTSIDER', NOW(), NOW());

-- recruitment 임시 데이터
-- id=1: 26기
INSERT INTO recruitment (id, term, start_date, end_date, schedule, brochure_url, created_at, updated_at)
VALUES (1, 26, '2026-03-01 00:00:00', '2026-04-30 23:59:59',
'[
  { "step": "서류 모집", "start": "2026-03-01", "end": "2026-03-29", "sequence": 1 },
  { "step": "서류 합격 발표", "start": "2026-04-04", "end": "2026-04-04", "sequence": 2 },
  { "step": "면접", "start": "2026-04-06", "end": "2026-04-07", "sequence": 3 },
  { "step": "최종 합격 발표", "start": "2026-04-10", "end": "2026-04-10", "sequence": 4 }
]', 'https://example.com/brochure.pdf', NOW(), NOW());

-- id=2: 27기
INSERT INTO recruitment (id, term, start_date, end_date, schedule, brochure_url, created_at, updated_at)
VALUES (2, 27, '2026-06-01 00:00:00', '2026-08-31 23:59:59',
'[
  { "step": "서류 모집", "start": "2026-05-01", "end": "2026-08-31", "sequence": 1 },
  { "step": "서류 합격 발표", "start": "2026-09-05", "end": "2026-09-05", "sequence": 2 },
  { "step": "면접", "start": "2026-09-07", "end": "2026-09-08", "sequence": 3 },
  { "step": "최종 합격 발표", "start": "2026-09-12", "end": "2026-09-12", "sequence": 4 }
]', 'https://example.com/brochure27.pdf', NOW(), NOW());

-- application_question 임시 데이터 (recruitment_id = 1, 26기 - 현재 활성, Swagger 테스트용)
INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (1, 1, 'COMMON', 'TEXT', 'COMMON1', 'RECRUITMENT 동기는 무엇인가요? (500자 이내)', null, null, 500, 1, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (2, 1, 'COMMON', 'TEXT', 'COMMON2', '본인을 나타낼 수 있는 기존의 ACTIVITY 경험 (500자 이내)', null, null, 500, 2, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (3, 1, 'COMMON', 'TEXT', 'COMMON5', '추가적으로 자신의 ACTIVITY 중에서 특히 어필하고 싶은 PROJECT가 있다면.. (500자 이내)', null, null, 500, 99, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (4, 1, 'VISUALIZATION', 'TABLE', 'VISUALIZATION1', '데이터 VISUALIZATION 관련 TOOL 활용 경험', null, '{"rows":["Tableau", "Python"], "columns":["경험 없음", "관련 PROJECT 경험 있음"]}', null, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (5, 1, 'VISUALIZATION', 'TEXT', 'VISUALIZATION2', '본인이 진행했던 VISUALIZATION를 통해 인사이트를 도출한 경험.. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (6, 1, 'ENGINEERING', 'TABLE', 'ENGINEERING1', '데이터 ENGINEERING 관련 경험', null, '{"rows":["데이터베이스", "서버 및 클라우드 서비스"], "columns":["경험 없음", "관련 PROJECT 경험 있음"]}', null, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (7, 1, 'ENGINEERING', 'TEXT', 'ENGINEERING2', '데이터 ENGINEERING 분야 중 관심있는 세부 분야와 해당 분야와 관련된 경험 및 ACTIVITY.. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (8, 1, 'ANALYSIS', 'TEXT', 'ANALYSIS1', '[빅데이터 / 인공지능 / 머신러닝 / 통계 및 수학] 관련 수강 과목 혹은 세미나 경험.. (300자 이내)', null, null, 300, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (9, 1, 'ANALYSIS', 'TEXT', 'ANALYSIS2', '본인이 진행했던 [머신러닝 / 딥러닝 / 데이터ANALYSIS] 관련 PROJECT를 소개.. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

-- application_question 임시 데이터 (recruitment_id = 2, 27기)
INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (10, 2, 'COMMON', 'TEXT', 'COMMON1', 'BOAZ에 지원하게 된 동기를 작성해주세요. (500자 이내)', null, null, 500, 1, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (11, 2, 'COMMON', 'TEXT', 'COMMON2', '본인의 데이터 관련 경험을 소개해주세요. (500자 이내)', null, null, 500, 2, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (12, 2, 'COMMON', 'TEXT', 'COMMON3', '활동 후 이루고 싶은 목표가 있다면 작성해주세요. (500자 이내)', null, null, 500, 99, false, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (13, 2, 'ENGINEERING', 'TABLE', 'ENGINEERING1', '데이터 ENGINEERING 관련 기술 경험', null, '{"rows":["데이터베이스", "서버 및 클라우드 서비스", "데이터 파이프라인"], "columns":["경험 없음", "학습 경험 있음", "프로젝트 경험 있음"]}', null, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (14, 2, 'ENGINEERING', 'TEXT', 'ENGINEERING2', '데이터 ENGINEERING 분야 관심 세부 분야와 경험을 서술해주세요. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (15, 2, 'VISUALIZATION', 'TABLE', 'VISUALIZATION1', '데이터 VISUALIZATION 관련 도구 경험', null, '{"rows":["Tableau", "Python (matplotlib/seaborn)", "D3.js"], "columns":["경험 없음", "관련 프로젝트 경험 있음"]}', null, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (16, 2, 'VISUALIZATION', 'TEXT', 'VISUALIZATION2', 'VISUALIZATION을 통해 인사이트를 도출한 경험을 서술해주세요. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (17, 2, 'ANALYSIS', 'TEXT', 'ANALYSIS1', '머신러닝 / 딥러닝 관련 수강 과목 혹은 세미나 경험을 작성해주세요. (300자 이내)', null, null, 300, 10, true, NOW(), NOW());

INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (18, 2, 'ANALYSIS', 'TEXT', 'ANALYSIS2', '데이터 ANALYSIS 관련 프로젝트 경험을 소개해주세요. (700자 이내)', null, null, 700, 11, true, NOW(), NOW());

-- 복수선택 TABLE 샘플 (recruitment_id = 2, 면접 가능 시간)
INSERT INTO application_question (id, recruitment_id, category, type, label, content, description, metadata, limit_length, order_num, is_required, created_at, updated_at)
VALUES (19, 2, 'COMMON', 'TABLE', 'COMMON5', '면접 가능 시간 (복수 선택).',
        '면접은 대면으로 진행될 예정입니다. 가능한 면접 시간을 모두 체크해주시기 바랍니다.\n응답이 없을 경우, 모든 면접 시간이 불가능한 것으로 간주될 수 있으니 반드시 작성 부탁드립니다.',
        '{"rows":["7월 4일(토)","7월 5일(일)"],"columns":["11:00~13:00","13:00~15:00","15:00~17:00"],"multiple":true}',
        null, 98, true, NOW(), NOW());

-- archive 임시 데이터
INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (1, 27, 'PROJECT', '나. 자연어처리 발표', 'NLP팀', 'ANALYSIS', 'https://example.com/img1.png', '{"slideshare":"https://slideshare.net/1"}', '2025-12-01', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (2, 26, 'PROJECT', '라. 실시간 처리 발표', '스트림팀', 'ENGINEERING', 'https://example.com/img2.png', '{"slideshare":"https://slideshare.net/2"}', '2025-08-15', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (3, 26, 'PROJECT', '다. 데이터 파이프라인 발표', '파이프팀', 'ENGINEERING', 'https://example.com/img3.png', '{"slideshare":"https://slideshare.net/3"}', '2025-08-15', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (4, 26, 'PROJECT', '가. AI 추천 시스템 발표', '추천팀', 'ANALYSIS', 'https://example.com/img4.png', '{"slideshare":"https://slideshare.net/4"}', '2025-08-15', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (5, 25, 'PROJECT', '바. 미정 프로젝트 B', NULL, 'VISUALIZATION', 'https://example.com/img5.png', '{"slideshare":"https://slideshare.net/5"}', NULL, NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (6, 25, 'PROJECT', '마. 미정 프로젝트 A', NULL, 'ANALYSIS', 'https://example.com/img6.png', '{"slideshare":"https://slideshare.net/6"}', NULL, NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (7, 26, 'BLOG', 'Spark 기반 대용량 데이터 처리', NULL, 'ENGINEERING', 'https://example.com/blog1.png', '{"medium":"https://medium.com/@boaz/spark"}', '2025-03-05', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (8, 26, 'BLOG', 'Kafka 기반 스트리밍 아키텍처 정리', NULL, 'ENGINEERING', 'https://example.com/blog2.png', '{"medium":"https://medium.com/@boaz/kafka"}', '2025-03-05', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (9, 25, 'BLOG', '추천 시스템 협업 필터링 구현 과정', NULL, 'ANALYSIS', 'https://example.com/blog3.png', '{"medium":"https://medium.com/@boaz/cf"}', '2025-01-20', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (10, 25, 'BLOG', 'Spring Boot 예외 처리 구조 정리', NULL, 'ENGINEERING', 'https://example.com/blog4.png', '{"medium":"https://medium.com/@boaz/spring"}', NULL, NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (11, 26, 'ACTIVITY', '다. VISUALIZATION 세션', NULL, 'VISUALIZATION', 'https://example.com/act1.png', '{"instagram":"https://instagram.com/p/1"}', '2025-04-10', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (12, 26, 'ACTIVITY', '나. ENGINEERING 워크샵', NULL, 'ENGINEERING', 'https://example.com/act2.png', '{"instagram":"https://instagram.com/p/2"}', '2025-04-10', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (13, 26, 'ACTIVITY', '가. ANALYSIS 스터디 세션', NULL, 'ANALYSIS', 'https://example.com/act3.png', '{"instagram":"https://instagram.com/p/3"}', '2025-04-10', NOW(), NOW());

INSERT INTO archive (id, term, category, title, team_name, track, image_url, links, content_date, created_at, updated_at)
VALUES (14, 25, 'ACTIVITY', '26기 신입기수 OT', NULL, 'ALL', 'https://example.com/act4.png', '{"instagram":"https://instagram.com/p/4"}', '2025-03-01', NOW(), NOW());

-- applicant 임시 데이터
-- user OneToOne 적용: user_id=1~3 각 트랙 1명씩
-- status=SUBMITTED, submitted_at 설정, final_decision 명시(NOT NULL, DB 기본값 없음)
INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (1, 1, 1, 'SUBMITTED', 'ENGINEERING', '김엔지', 'eng@example.com', '01011111111', '한국대학교', '컴퓨터공학', '["통계학"]', 7, 'COMPLETED_OR_EXEMPT', '2002-01-01', '2026-08', false, 'PENDING', '2026-03-14 22:19:27', '2026-03-14 22:19:27', '2026-03-14 22:19:27');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (3, 1, 2, 'SUBMITTED', 'ANALYSIS', '이분석', 'ana@example.com', '01022222222', '한국대학교', '통계학', null, 7, 'COMPLETED_OR_EXEMPT', '2002-01-01', '2026-08', false, 'PASS', '2026-03-14 22:21:18', '2026-03-14 22:21:18', '2026-03-14 22:21:18');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (4, 1, 3, 'SUBMITTED', 'VISUALIZATION', '박시각', 'vis@example.com', '01033333333', '한국대학교', '시각디자인', null, 7, 'NOT_COMPLETED', '2002-01-01', '2026-08', false, 'PENDING', '2026-03-14 22:21:58', '2026-03-14 22:21:58', '2026-03-14 22:21:58');

-- CSV 추출 필터 테스트용 지원자 (recruitment_id=1, term 26)
-- 각 부문별로 final_decision=PASS 1명 + FAIL 1명을 두어, decision=PASS/FAIL/ALL 추출 결과가 명확히 구분되도록 함
-- (기존 id=1 ENG=PENDING, id=3 ANA=PASS, id=4 VIS=PENDING 는 그대로 유지)
INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (5, 1, 5, 'SUBMITTED', 'ENGINEERING', '합격엔지', 'eng_pass@example.com', '01051110001', '한국대학교', '컴퓨터공학', null, 8, 'COMPLETED_OR_EXEMPT', '2001-05-10', '2026-02', false, 'PASS', '2026-03-15 09:00:00', '2026-03-15 09:00:00', '2026-03-15 09:00:00');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (6, 1, 6, 'SUBMITTED', 'ENGINEERING', '불합격엔지', 'eng_fail@example.com', '01051110002', '한국대학교', '소프트웨어', null, 6, 'NOT_COMPLETED', '2002-07-22', '2026-08', false, 'FAIL', '2026-03-15 09:10:00', '2026-03-15 09:10:00', '2026-03-15 09:10:00');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (7, 1, 7, 'SUBMITTED', 'ANALYSIS', '합격분석', 'ana_pass@example.com', '01052220001', '한국대학교', '통계학', '["수학"]', 7, 'COMPLETED_OR_EXEMPT', '2001-11-03', '2026-02', true, 'PASS', '2026-03-15 09:20:00', '2026-03-15 09:20:00', '2026-03-15 09:20:00');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (8, 1, 8, 'SUBMITTED', 'ANALYSIS', '불합격분석', 'ana_fail@example.com', '01052220002', '한국대학교', '경제학', null, 5, 'NOT_COMPLETED', '2003-02-14', '2027-02', false, 'FAIL', '2026-03-15 09:30:00', '2026-03-15 09:30:00', '2026-03-15 09:30:00');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (9, 1, 9, 'SUBMITTED', 'VISUALIZATION', '합격시각', 'vis_pass@example.com', '01053330001', '한국대학교', '시각디자인', null, 8, 'COMPLETED_OR_EXEMPT', '2001-08-30', '2026-02', false, 'PASS', '2026-03-15 09:40:00', '2026-03-15 09:40:00', '2026-03-15 09:40:00');

INSERT INTO applicants (id, recruitment_id, user_id, status, track, name, email, phone, university, major, minor_double_major, last_semester, military_status, birth_date, graduation_date, grad_school_plan, final_decision, submitted_at, created_at, updated_at)
VALUES (10, 1, 10, 'SUBMITTED', 'VISUALIZATION', '불합격시각', 'vis_fail@example.com', '01053330002', '한국대학교', '산업디자인', null, 6, 'NOT_COMPLETED', '2002-04-18', '2026-08', false, 'FAIL', '2026-03-15 09:50:00', '2026-03-15 09:50:00', '2026-03-15 09:50:00');

-- applicant_answer 임시 데이터 (id=1, ENGINEERING)
INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (1, 1, 'COMMON1답변', null, '2026-03-14 22:19:27', '2026-03-14 22:19:27');

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (1, 2, 'COMMON2답변', null, '2026-03-14 22:19:27', '2026-03-14 22:19:27');

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (1, 6, null, '{"데이터베이스": "경험 없음", "서버 및 클라우드 서비스": "경험 없음"}', '2026-03-14 22:19:27', '2026-03-14 22:19:27');

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (1, 7, '엔지2답변', null, '2026-03-14 22:19:27', '2026-03-14 22:19:27');

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (1, 3, 'COMMON5답변', null, '2026-03-14 22:19:27', '2026-03-14 22:19:27');

-- applicant_answer 임시 데이터 (id=3, ANALYSIS)
INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (3, 1, 'COMMON1답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (3, 2, 'COMMON2답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (3, 8, 'ANALYSIS1답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (3, 9, 'ANALYSIS2답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (3, 3, 'COMMON5답변', null, NOW(), NOW());

-- applicant_answer 임시 데이터 (id=4, VISUALIZATION)
INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (4, 1, 'COMMON1답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (4, 2, 'COMMON2답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (4, 4, null, '{"Python": "경험 없음", "Tableau": "경험 없음"}', NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (4, 5, 'VISUALIZATION2답변', null, NOW(), NOW());

INSERT INTO applicant_answer (applicant_id, question_id, answer_text, answer_json, created_at, updated_at)
VALUES (4, 3, 'COMMON5답변', null, NOW(), NOW());

-- applicant_eval 임시 데이터 (지원서 평가 #170)
-- 평가자 풀: 해당 부문 평가자 + 차기 대표진(전 부문). 미평가자(예: 차기대표진 id=3)는 조회 시 null로 표시됨.
-- 지원자 1(ENGINEERING): 부문 평가자 = id 1(현재 대표진/ENG), id 4(ENG 평가자), id 3(차기대표진/미평가)
INSERT INTO applicant_eval (applicant_id, admin_id, decision, score, memo, interview_question, created_at, updated_at)
VALUES (1, 4, 'PASS', 9, '기술 이해도가 높고 프로젝트 경험이 적절함.', '추천 시스템 프로젝트에서 콜드스타트 문제를 어떻게 해결했나요?', NOW(), NOW());

INSERT INTO applicant_eval (applicant_id, admin_id, decision, score, memo, interview_question, created_at, updated_at)
VALUES (1, 1, 'HOLD', 6, '포트폴리오는 좋으나 면접에서 확인 필요.', null, NOW(), NOW());

-- 지원자 3(ANALYSIS): 부문 평가자 = id 2(ANALYSIS 운영진), id 5(ANALYSIS 평가자), id 3(차기대표진/미평가)
INSERT INTO applicant_eval (applicant_id, admin_id, decision, score, memo, interview_question, created_at, updated_at)
VALUES (3, 5, 'PASS', 8, '데이터 분석 프로젝트 경험이 풍부함.', '협업 필터링 구현 과정에서 가장 어려웠던 점은 무엇이었나요?', NOW(), NOW());

INSERT INTO applicant_eval (applicant_id, admin_id, decision, score, memo, interview_question, created_at, updated_at)
VALUES (3, 2, 'FAIL', 3, '기초 통계 이해가 부족해 보임.', null, NOW(), NOW());

-- 지원자 4(VISUALIZATION): 부문 평가자 = id 6(VIS 평가자), id 3(차기대표진/미평가)
INSERT INTO applicant_eval (applicant_id, admin_id, decision, score, memo, interview_question, created_at, updated_at)
VALUES (4, 6, 'HOLD', 5, '시각화 도구 경험이 보통 수준.', '인터랙티브 대시보드를 만든다면 어떤 도구를 선택하겠습니까?', NOW(), NOW());

-- Curriculum 임시데이터
INSERT INTO curriculum (track, curriculum_steps, created_at, updated_at) VALUES
('ANALYSIS', '[
  {"step": 1, "title": "데이터 ANALYSIS 기초", "description": "통계 기초, 파이썬 기초"},
  {"step": 2, "title": "탐색적 데이터 ANALYSIS", "description": "Pandas, Numpy 활용"},
  {"step": 3, "title": "머신러닝 기초", "description": "Scikit-learn 활용"},
  {"step": 4, "title": "딥러닝 기초", "description": "TensorFlow, PyTorch 기초"},
  {"step": 5, "title": "PROJECT", "description": "실전 ANALYSIS PROJECT 수행"}
]', NOW(), NOW());

INSERT INTO curriculum (track, curriculum_steps, created_at, updated_at) VALUES
('VISUALIZATION', '[
  {"step": 1, "title": "VISUALIZATION 기초", "description": "Matplotlib, Seaborn 기초"},
  {"step": 2, "title": "대시보드 제작", "description": "Tableau, Power BI 활용"},
  {"step": 3, "title": "웹 VISUALIZATION", "description": "D3.js, Plotly 활용"},
  {"step": 4, "title": "스토리텔링", "description": "데이터 기반 인사이트 전달"},
  {"step": 5, "title": "인터랙티브 VISUALIZATION", "description": "React 기반 차트 제작"},
  {"step": 6, "title": "PROJECT", "description": "실전 VISUALIZATION PROJECT 수행"}
]', NOW(), NOW());

INSERT INTO curriculum (track, curriculum_steps, created_at, updated_at) VALUES
('ENGINEERING', '[
  {"step": 1, "title": "데이터 ENGINEERING 기초", "description": "SQL, 데이터베이스 기초"},
  {"step": 2, "title": "데이터 파이프라인", "description": "Airflow, ETL 구축"},
  {"step": 3, "title": "클라우드 인프라", "description": "AWS, GCP 기초"},
  {"step": 4, "title": "데이터 웨어하우스", "description": "Redshift, BigQuery 활용"},
  {"step": 5, "title": "실시간 처리", "description": "Kafka, Spark Streaming"},
  {"step": 6, "title": "데이터 품질 관리", "description": "데이터 검증 및 모니터링"},
  {"step": 7, "title": "MLOps 기초", "description": "모델 배포 및 파이프라인 자동화"},
  {"step": 8, "title": "PROJECT", "description": "실전 데이터 파이프라인 구축"}
]', NOW(), NOW());

-- faq 임시데이터 - RECRUITMENT
INSERT INTO faq (question, answer, category, order_num, created_at, updated_at) VALUES
('BOAZ에 RECRUITMENT하려면 어떤 조건이 필요한가요?', '학부생 및 대학원생이라면 누구나 RECRUITMENT 가능합니다. 전공 제한 없이 데이터에 관심 있는 분이라면 환영합니다.', 'RECRUITMENT', 1, NOW(), NOW()),
('RECRUITMENT서는 어디서 작성할 수 있나요?', '공식 홈페이지의 RECRUITMENT하기 버튼을 통해 작성하실 수 있습니다. 모집 기간에만 접수가 가능합니다.', 'RECRUITMENT', 2, NOW(), NOW()),
('비전공자도 RECRUITMENT할 수 있나요?', '네, 가능합니다. 전공보다는 데이터 ANALYSIS에 대한 열정과 학습 의지를 더 중요하게 봅니다.', 'RECRUITMENT', 3, NOW(), NOW()),
('서류 합격 후 면접은 어떤 방식으로 진행되나요?', '면접은 개인 면접으로 진행되며, RECRUITMENT 동기와 간단한 데이터 관련 질문으로 구성됩니다.', 'RECRUITMENT', 4, NOW(), NOW()),
('모집은 1년에 몇 번 진행되나요?', '매 학기 초(3월, 9월)에 신규 기수 모집이 진행됩니다.', 'RECRUITMENT', 5, NOW(), NOW());

-- faq 임시데이터 - ACTIVITY
INSERT INTO faq (question, answer, category, order_num, created_at, updated_at) VALUES
('BOAZ에서는 어떤 ACTIVITY을 하나요?', '스터디, 세미나, PROJECT 등 다양한 ACTIVITY을 진행합니다. 트랙별로 ANALYSIS, VISUALIZATION, ENGINEERING 중 하나를 선택해 심화 학습합니다.', 'ACTIVITY', 1, NOW(), NOW()),
('ACTIVITY 기간은 얼마나 되나요?', '한 기수의 ACTIVITY 기간은 약 6개월(한 학기)입니다.', 'ACTIVITY', 2, NOW(), NOW()),
('PROJECT는 어떤 방식으로 진행되나요?', '팀을 구성해 실제 데이터를 활용한 PROJECT를 수행하며, 학기 말에 발표회를 통해 결과를 공유합니다.', 'ACTIVITY', 3, NOW(), NOW()),
('ACTIVITY비나 RECRUITMENT 혜택이 있나요?', 'ACTIVITY 우수자에게는 소정의 RECRUITMENT금 및 수료증이 제공되며, 외부 대회 참가 시 RECRUITMENT을 받을 수 있습니다.', 'ACTIVITY', 4, NOW(), NOW()),
('세미나는 얼마나 자주 열리나요?', '격주로 정기 세미나가 진행되며, 외부 연사 초청 특강도 비정기적으로 열립니다.', 'ACTIVITY', 5, NOW(), NOW());

-- faq 임시데이터 - ETC
INSERT INTO faq (question, answer, category, order_num, created_at, updated_at) VALUES
('BOAZ SNS 채널이 있나요?', '인스타그램과 링크드인을 운영 중입니다. 공식 홈페이지에서 링크를 확인하실 수 있습니다.', 'ETC', 1, NOW(), NOW()),
('이전 기수의 PROJECT 결과물을 볼 수 있나요?', '네, 공식 홈페이지 및 GitHub에서 이전 기수의 PROJECT 결과물을 확인하실 수 있습니다.', 'ETC', 2, NOW(), NOW()),
('문의는 어디로 하면 되나요?', '공식 이메일 또는 인스타그램 DM으로 문의 주시면 빠르게 답변드리겠습니다.', 'ETC', 3, NOW(), NOW());

-- review 임시데이터 - ANALYSIS
INSERT INTO review (name, track, term, content, image_url, created_at, updated_at) VALUES
('김ANALYSIS', 'ANALYSIS', 15, 'BOAZ에서 데이터 ANALYSIS을 공부하며 정말 많이 성장했습니다. 실전 PROJECT를 통해 이론으로만 알던 머신러닝을 직접 적용해볼 수 있어서 좋았어요.', 'https://example.com/images/review1.jpg', NOW(), NOW()),
('이통계', 'ANALYSIS', 16, '비전공자였지만 BOAZ 덕분에 데이터 ANALYSIS의 기초부터 차근차근 배울 수 있었습니다. 스터디원들과 함께 성장하는 경험이 값졌어요.', 'https://example.com/images/review2.jpg', NOW(), NOW()),
('박파이썬', 'ANALYSIS', 17, 'ANALYSIS 트랙에서 Pandas부터 딥러닝까지 폭넓게 배웠습니다. 캐글 대회에도 참가하며 실력을 쌓을 수 있었던 점이 가장 좋았습니다.', null, NOW(), NOW());

-- review 임시데이터 - VISUALIZATION
INSERT INTO review (name, track, term, content, image_url, created_at, updated_at) VALUES
('최시각', 'VISUALIZATION', 15, 'Tableau와 D3.js를 활용한 VISUALIZATION PROJECT가 정말 인상 깊었습니다. 데이터를 보기 좋게 표현하는 방법을 배운 것이 현업에서도 큰 도움이 되고 있어요.', 'https://example.com/images/review4.jpg', NOW(), NOW()),
('정대시', 'VISUALIZATION', 16, 'VISUALIZATION 트랙에서 단순한 차트를 넘어 스토리텔링까지 배울 수 있었습니다. 데이터로 사람들을 설득하는 방법을 익힌 게 큰 수확이었어요.', 'https://example.com/images/review5.jpg', NOW(), NOW()),
('한인터', 'VISUALIZATION', 17, 'React 기반 인터랙티브 대시보드를 만들어보는 경험이 정말 좋았습니다. 프론트엔드와 데이터를 연결하는 시각을 갖게 되었어요.', null, NOW(), NOW());

-- review 임시데이터 - ENGINEERING
INSERT INTO review (name, track, term, content, image_url, created_at, updated_at) VALUES
('강파이프', 'ENGINEERING', 15, 'Airflow로 데이터 파이프라인을 구축하고 AWS에 배포하는 경험이 정말 값졌습니다. ENGINEERING 트랙을 통해 백엔드와 데이터를 연결하는 시야가 넓어졌어요.', 'https://example.com/images/review7.jpg', NOW(), NOW()),
('윤클라우드', 'ENGINEERING', 16, 'Kafka와 Spark로 실시간 데이터 처리를 경험한 것이 가장 기억에 남습니다. 실제 서비스에 가까운 환경에서 실습할 수 있어서 좋았어요.', 'https://example.com/images/review8.jpg', NOW(), NOW()),
('오엠엘', 'ENGINEERING', 17, 'MLOps 파이프라인을 직접 구축해보며 모델 배포의 전 과정을 이해할 수 있었습니다. 취업 준비에도 큰 도움이 된 경험이었어요.', null, NOW(), NOW());

-- score_rule_set·score_rule 임시 데이터 (반기 확정 #281)
-- 반기 확정(ATT-03)에 쓸 기본 점수 규칙 버전. RequiredScoreRuleKeys(코드 상수)의 필수 키를 모두 넣는다.
-- 점수 값은 출결 규정 합의 전 자리 표시값이다. 명세에 정해진 값은 STUDY_CHINBA_PRESENT 0.50점뿐이라 나머지는 0점으로 둔다.
INSERT INTO score_rule_set (id, name, calc_version, unexcused_late_bundle_size, study_complete_max_absences, created_at, created_by)
VALUES (1, '기본 규칙(로컬)', 1, 3, 2, NOW(), 1);

INSERT INTO score_rule (rule_set_id, scope, rule_key, points) VALUES
    (1, 'SESSION', 'PRESENT', 0.00),
    (1, 'SESSION', 'LATE', 0.00),
    (1, 'SESSION', 'EARLY_LEAVE', 0.00),
    (1, 'SESSION', 'EXCUSED_ABSENCE', 0.00),
    (1, 'SESSION', 'APPROVED_ABSENCE', 0.00),
    (1, 'SESSION', 'REMOTE', 0.00),
    (1, 'SESSION', 'UNEXCUSED_LATE', 0.00),
    (1, 'SESSION', 'UNEXCUSED_ABSENCE', 0.00),
    (1, 'SESSION', 'FIRST_JOIN_BONUS', 0.00),
    (1, 'SESSION', 'PARALLEL_COMPLETE', 0.00),
    (1, 'SESSION', 'PARALLEL_QUIT', 0.00),
    (1, 'SESSION', 'PARALLEL_ABSENCE', 0.00),
    (1, 'EVENT_GENERAL', 'PRESENT', 0.00),
    (1, 'EVENT_GENERAL', 'LATE', 0.00),
    (1, 'EVENT_GENERAL', 'EARLY_LEAVE', 0.00),
    (1, 'EVENT_GENERAL', 'EXCUSED_ABSENCE', 0.00),
    (1, 'EVENT_GENERAL', 'APPROVED_ABSENCE', 0.00),
    (1, 'EVENT_GENERAL', 'UNEXCUSED_LATE', 0.00),
    (1, 'EVENT_GENERAL', 'UNEXCUSED_ABSENCE', 0.00),
    (1, 'EVENT_NEWBIE', 'PRESENT', 0.00),
    (1, 'EVENT_NEWBIE', 'LATE', 0.00),
    (1, 'EVENT_NEWBIE', 'EARLY_LEAVE', 0.00),
    (1, 'EVENT_NEWBIE', 'EXCUSED_ABSENCE', 0.00),
    (1, 'EVENT_NEWBIE', 'APPROVED_ABSENCE', 0.00),
    (1, 'EVENT_NEWBIE', 'UNEXCUSED_LATE', 0.00),
    (1, 'EVENT_NEWBIE', 'UNEXCUSED_ABSENCE', 0.00),
    (1, 'EVENT_NEWBIE', 'EXCUSED', 0.00),
    (1, 'EVENT_NEWBIE', 'FORCE_MAJEURE', 0.00),
    (1, 'EVENT_NEWBIE', 'FIRST_ONLY', 0.00),
    (1, 'EVENT_NEWBIE', 'SECOND_ONLY', 0.00),
    (1, 'EVENT_CHECK', 'PRESENT_FIRST', 0.00),
    (1, 'EVENT_CHECK', 'PRESENT_SECOND', 0.00),
    (1, 'EVENT_CHECK', 'LATE', 0.00),
    (1, 'EVENT_CHECK', 'EARLY_LEAVE', 0.00),
    (1, 'EVENT_CHECK', 'EXCUSED_ABSENCE', 0.00),
    (1, 'EVENT_CHECK', 'APPROVED_ABSENCE', 0.00),
    (1, 'EVENT_CHECK', 'UNEXCUSED_LATE', 0.00),
    (1, 'EVENT_CHECK', 'UNEXCUSED_ABSENCE', 0.00),
    (1, 'STUDY', 'STUDY_PERFECT', 0.00),
    (1, 'STUDY', 'STUDY_COMPLETE', 0.00),
    (1, 'STUDY', 'STUDY_FAIL', 0.00),
    (1, 'STUDY', 'STUDY_NONE_COMPLETED', 0.00),
    (1, 'STUDY', 'STUDY_LEADER', 0.00),
    (1, 'STUDY', 'STUDY_CHINBA_PRESENT', 0.50);
