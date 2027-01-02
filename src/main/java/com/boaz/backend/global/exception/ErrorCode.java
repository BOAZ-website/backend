package com.boaz.backend.global.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {

    // Common
    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "INVALID_INPUT_VALUE", "입력값이 올바르지 않습니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "서버 내부 오류가 발생했습니다."),
    MISSING_PARAMETER(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER", "요청 파라미터가 누락되었습니다."),
    INVALID_PARAMETER_TYPE(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER_TYPE", "파라미터 타입이 올바르지 않습니다."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "해당 리소스에 접근할 권한이 없습니다."),
    CONCURRENT_REQUEST_CONFLICT(HttpStatus.CONFLICT, "CONCURRENT_REQUEST_CONFLICT",
            "다른 요청과 동시에 처리되어 실패했습니다. 잠시 후 다시 시도해 주세요."),

    // Auth / Token
    TOKEN_NOT_FOUND(HttpStatus.UNAUTHORIZED, "TOKEN_NOT_FOUND", "토큰이 존재하지 않습니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "유효하지 않은 토큰입니다."),
    EXPIRED_TOKEN(HttpStatus.UNAUTHORIZED, "EXPIRED_TOKEN", "만료된 토큰입니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "아이디 또는 비밀번호가 올바르지 않습니다."),

    // User
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "사용자를 찾을 수 없습니다."),
    ALREADY_MEMBER(HttpStatus.CONFLICT, "ALREADY_MEMBER", "이미 동아리원으로 등록된 유저입니다."),
    APPLICANT_NOT_PASSED(HttpStatus.BAD_REQUEST, "APPLICANT_NOT_PASSED", "최종 합격한 지원자만 동아리원으로 승격할 수 있습니다."),

    // Admin
    ADMIN_NOT_FOUND(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "해당 계정을 찾을 수 없습니다."),
    DUPLICATE_USERNAME(HttpStatus.CONFLICT, "DUPLICATE_USERNAME", "이미 존재하는 아이디입니다."),
    CANNOT_MODIFY_OWN_ROLE(HttpStatus.FORBIDDEN, "CANNOT_MODIFY_OWN_ROLE", "본인 계정의 역할과 소속은 변경할 수 없습니다."),
    LAST_MASTER(HttpStatus.BAD_REQUEST, "LAST_MASTER", "마지막 서비스운영팀장 계정은 삭제할 수 없습니다. 서비스운영팀장 이관을 먼저 진행해 주세요."),
    MEMBER_NOT_ACTIVE(HttpStatus.CONFLICT, "MEMBER_NOT_ACTIVE", "활동 중인 회원만 운영진 계정을 가질 수 있습니다."),
    DUPLICATE_MEMBER_ACCOUNT(HttpStatus.CONFLICT, "DUPLICATE_MEMBER_ACCOUNT", "이미 관리자 계정이 있는 회원입니다."),
    // 401은 인증 실패에만 쓴다. 프론트엔드는 401에서 토큰 갱신을 시도한다.
    INVALID_CURRENT_PASSWORD(HttpStatus.BAD_REQUEST, "INVALID_CURRENT_PASSWORD", "현재 비밀번호가 올바르지 않습니다."),

    // Member
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "해당 회원을 찾을 수 없습니다."),
    OPTIMISTIC_LOCK_CONFLICT(HttpStatus.CONFLICT, "OPTIMISTIC_LOCK_CONFLICT",
            "다른 사용자가 먼저 수정했습니다. 최신 정보를 다시 불러와 주세요."),
    MEMBER_IDENTITY_LOCKED(HttpStatus.CONFLICT, "MEMBER_IDENTITY_LOCKED",
            "활동 중인 회원의 이름·기수·부문은 수정할 수 없습니다. 서비스운영팀에 정정을 요청해 주세요."),
    MEMBER_HAS_OPERATOR_ADMIN(HttpStatus.CONFLICT, "MEMBER_HAS_OPERATOR_ADMIN",
            "운영진 계정이 있는 회원은 수료/미수료로 변경할 수 없습니다. 운영진 계정을 먼저 삭제해 주세요."),
    MEMBER_HAS_ACTIVE_ADMIN(HttpStatus.CONFLICT, "MEMBER_HAS_ACTIVE_ADMIN",
            "운영진 또는 HOST 계정이 있는 회원은 탈퇴/제명으로 변경할 수 없습니다. 계정을 먼저 삭제해 주세요."),
    MEMBER_NAME_CONFLICT(HttpStatus.CONFLICT, "MEMBER_NAME_CONFLICT",
            "같은 기수·부문에 이름이 같은 회원이 있어 구분할 수 없습니다. 생년월일을 확인해 주세요."),
    MEMBER_IS_GROUP_LEADER(HttpStatus.CONFLICT, "MEMBER_IS_GROUP_LEADER",
            "현재 그룹 리더인 회원은 탈퇴/제명으로 변경할 수 없습니다. 출결 화면에서 리더를 먼저 변경해 주세요."),
    MEMBER_HAS_ENROLLMENTS(HttpStatus.CONFLICT, "MEMBER_HAS_ENROLLMENTS",
            "반기 등록이 있는 회원은 삭제할 수 없습니다. 출결 화면에서 반기 등록을 먼저 취소해 주세요."),
    MEMBER_HAS_ADMIN_REFERENCES(HttpStatus.CONFLICT, "MEMBER_HAS_ADMIN_REFERENCES",
            "관리자 계정을 가진 적이 있는 회원은 삭제할 수 없습니다."),
    MEMBER_NO_ACTIVE_IN_TERM(HttpStatus.CONFLICT, "MEMBER_NO_ACTIVE_IN_TERM", "해당 기수에 활동 중인 회원이 없습니다."),

    // Recruitment
    DUPLICATE_TERM(HttpStatus.CONFLICT, "DUPLICATE_TERM", "이미 존재하는 기수입니다."),
    RECRUITMENT_HAS_REFERENCES(HttpStatus.BAD_REQUEST, "RECRUITMENT_HAS_REFERENCES", "연관된 데이터가 존재하여 삭제할 수 없습니다."),
    DUPLICATE_QUESTION_LABEL(HttpStatus.CONFLICT, "DUPLICATE_QUESTION_LABEL", "이미 존재하는 질문 label입니다."),
    DUPLICATE_QUESTION_ORDER(HttpStatus.CONFLICT, "DUPLICATE_QUESTION_ORDER", "이미 사용 중인 순서 번호입니다."),
    QUESTION_HAS_ANSWERS(HttpStatus.BAD_REQUEST, "QUESTION_HAS_ANSWERS", "연관된 답변 데이터가 존재하여 삭제할 수 없습니다."),
    RECRUITMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "RECRUITMENT_NOT_FOUND", "해당 모집 공고를 찾을 수 없습니다."),
    RECRUITMENT_PERIOD_OVERLAP(HttpStatus.BAD_REQUEST, "RECRUITMENT_PERIOD_OVERLAP", "모집 기간이 다른 공고와 겹칩니다."),
    RECRUITMENT_NOT_AVAILABLE(HttpStatus.BAD_REQUEST, "RECRUITMENT_NOT_AVAILABLE", "현재 지원 가능한 기간이 아닙니다."),
    QUESTIONS_NOT_FOUND(HttpStatus.NOT_FOUND, "QUESTIONS_NOT_FOUND", "등록된 질문이 없습니다."),
    RECRUITMENT_CLOSED(HttpStatus.CONFLICT, "RECRUITMENT_CLOSED", "모집이 마감되었습니다."),
    ALREADY_SUBMITTED(HttpStatus.CONFLICT, "ALREADY_SUBMITTED", "이미 제출된 지원서가 있습니다."),
    APPLICATION_ALREADY_SUBMITTED(HttpStatus.FORBIDDEN, "APPLICATION_ALREADY_SUBMITTED", "제출된 지원서에 접근할 수 없습니다."),
    APPLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND", "지원서를 찾을 수 없습니다."),
    RECRUITMENT_NOT_CLOSED(HttpStatus.BAD_REQUEST, "RECRUITMENT_NOT_CLOSED", "모집이 진행 중인 공고의 지원서는 삭제할 수 없습니다."),
    ANSWER_REQUIRED(HttpStatus.BAD_REQUEST, "ANSWER_REQUIRED", "필수 질문에 답변해주세요."),
    INVALID_TRACK_SELECTION(HttpStatus.BAD_REQUEST, "INVALID_TRACK_SELECTION", "지원 부문을 올바르게 선택해주세요."),
    INVALID_EMAIL_FORMAT(HttpStatus.BAD_REQUEST, "INVALID_EMAIL_FORMAT", "이메일 형식이 올바르지 않습니다."),
    INVALID_PHONE_FORMAT(HttpStatus.BAD_REQUEST, "INVALID_PHONE_FORMAT", "전화번호 형식이 올바르지 않습니다."),
    INVALID_ANSWER_TYPE(HttpStatus.BAD_REQUEST, "INVALID_ANSWER_TYPE", "답변 형식이 올바르지 않습니다."),
    INVALID_BIRTH_DATE_FORMAT(HttpStatus.BAD_REQUEST, "INVALID_BIRTH_DATE_FORMAT", "생년월일 형식이 올바르지 않습니다. (YYYY-MM-DD)"),
    MISSING_CONTACT(HttpStatus.BAD_REQUEST, "MISSING_CONTACT", "이메일을 입력해주세요."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "DUPLICATE_EMAIL", "이미 구독 신청된 이메일입니다."),
    S3_UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "S3_UPLOAD_FAILED", "파일 업로드 중 오류가 발생했습니다."),
    
    // Curriculum
    CURRICULUM_NOT_FOUND(HttpStatus.NOT_FOUND, "CURRICULUM_NOT_FOUND", "해당 커리큘럼을 찾을 수 없습니다."),
    DUPLICATE_TRACK(HttpStatus.CONFLICT, "DUPLICATE_TRACK", "이미 존재하는 트랙입니다."),

    // Review
    REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW_NOT_FOUND", "해당 후기를 찾을 수 없습니다."),

    // FAQ
    FAQ_NOT_FOUND(HttpStatus.NOT_FOUND, "FAQ_NOT_FOUND", "해당 FAQ를 찾을 수 없습니다."),
    DUPLICATE_ORDER_NUM(HttpStatus.CONFLICT, "DUPLICATE_ORDER_NUM", "동일 카테고리에 같은 순서 번호가 이미 존재합니다."),
    INVALID_PARAMETER(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "잘못된 요청 값 입니다."),

    // Archive
    INVALID_PAGINATION(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "페이지 값이 올바르지 않습니다."),

    // Archive Admin
    ARCHIVE_NOT_FOUND(HttpStatus.NOT_FOUND, "ARCHIVE_NOT_FOUND", "해당 아카이브를 찾을 수 없습니다."),
    UNSUPPORTED_ARCHIVE_CATEGORY(HttpStatus.BAD_REQUEST, "UNSUPPORTED_ARCHIVE_CATEGORY", "해당 카테고리는 지원하지 않는 작업입니다."),
    MISSING_HALF(HttpStatus.BAD_REQUEST, "MISSING_HALF", "half가 누락되었습니다."),
    INVALID_URL_FORMAT(HttpStatus.BAD_REQUEST, "INVALID_URL_FORMAT", "링크 URL 형식이 올바르지 않습니다."),
    FUTURE_DATE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "FUTURE_DATE_NOT_ALLOWED", "미래 날짜는 입력할 수 없습니다."),
    INVALID_FILE_TYPE(HttpStatus.BAD_REQUEST, "INVALID_FILE_TYPE", "허용되지 않는 이미지 파일 형식입니다. (jpg, jpeg, png, webp)"),
    /** 기본 메시지는 archive 이미지 검사용. 업로드 한도 초과(GlobalExceptionHandler)는 메시지를 바꿔 응답한다. */
    FILE_SIZE_EXCEEDED(HttpStatus.BAD_REQUEST, "FILE_SIZE_EXCEEDED", "이미지 파일 크기는 5MB를 초과할 수 없습니다."),
    S3_DELETE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "S3_DELETE_FAILED", "파일 삭제 중 오류가 발생했습니다."),

    // Attendance
    SEASON_NOT_FOUND(HttpStatus.NOT_FOUND, "SEASON_NOT_FOUND", "반기를 찾을 수 없습니다."),
    SEASON_ARCHIVED(HttpStatus.CONFLICT, "SEASON_ARCHIVED", "종료된 반기는 수정할 수 없습니다."),
    SEASON_PERIOD_OVERLAP(HttpStatus.BAD_REQUEST, "SEASON_PERIOD_OVERLAP", "방학과 학기 기간이 겹칩니다."),
    SEASON_VOID_WEEK_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "SEASON_VOID_WEEK_LIMIT_EXCEEDED",
            "휴강은 최대 2주까지 지정할 수 있습니다."),
    DUPLICATE_ACTIVITY_SEASON(HttpStatus.CONFLICT, "DUPLICATE_ACTIVITY_SEASON", "같은 연도·반기의 반기가 이미 있습니다."),
    DUPLICATE_BASE_TERM(HttpStatus.CONFLICT, "DUPLICATE_BASE_TERM", "이미 다른 반기의 BASE 기수입니다."),
    DUPLICATE_ADV_TERM(HttpStatus.CONFLICT, "DUPLICATE_ADV_TERM", "이미 다른 반기의 ADV 기수입니다."),
    /** 기본 메시지는 수정(ATT-04)용. 활성화(ATT-05)는 메시지를 바꿔 던진다. */
    SEASON_NOT_DRAFT(HttpStatus.CONFLICT, "SEASON_NOT_DRAFT", "예정 상태의 반기만 수정할 수 있습니다."),
    /** 반기 삭제(ATT-83). DRAFT가 아니거나 출석부·출결 기록·제출이 남은 반기. */
    SEASON_NOT_DELETABLE(HttpStatus.CONFLICT, "SEASON_NOT_DELETABLE", "예정 상태의 반기만 삭제할 수 있습니다."),
    /** 응답 {@code data}에 현재 ACTIVE 반기의 id·이름을 담는다. */
    ACTIVE_SEASON_EXISTS(HttpStatus.CONFLICT, "ACTIVE_SEASON_EXISTS", "진행 중인 반기가 있습니다. 먼저 종료해 주세요."),
    /** 기본 메시지는 반기 수정(ATT-04)용. 휴강 변경(ATT-09)은 메시지를 바꿔 던진다. */
    SEASON_WEEK_IN_USE(HttpStatus.CONFLICT, "SEASON_WEEK_IN_USE", "사용 중인 주차가 있어 기간을 바꿀 수 없습니다."),
    SEASON_SCHEDULE_OUT_OF_RANGE(HttpStatus.CONFLICT, "SEASON_SCHEDULE_OUT_OF_RANGE", "기존 일정이 새 기간을 벗어납니다."),
    WEEK_NOT_FOUND(HttpStatus.NOT_FOUND, "WEEK_NOT_FOUND", "주차를 찾을 수 없습니다."),
    GROUP_NOT_FOUND(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND", "그룹을 찾을 수 없습니다."),
    ENROLLMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "ENROLLMENT_NOT_FOUND", "반기 등록을 찾을 수 없습니다."),
    /** 기본 메시지는 등록 수정(ATT-21)용. 등록 취소(ATT-22)는 메시지를 바꿔 던진다. */
    ENROLLMENT_IN_USE(HttpStatus.CONFLICT, "ENROLLMENT_IN_USE", "출결 기록이나 그룹 소속이 있어 바꿀 수 없습니다."),
    /** 응답 {@code data.member_ids}에 걸린 회원 id를 담는다. MEMBER_WITHDRAWN·MEMBER_EXPELLED·MEMBER_NOT_FOUND도 ATT-19에서는 같다. */
    DUPLICATE_ENROLLMENT(HttpStatus.CONFLICT, "DUPLICATE_ENROLLMENT", "이미 이번 반기에 등록된 회원입니다."),
    MEMBER_WITHDRAWN(HttpStatus.CONFLICT, "MEMBER_WITHDRAWN", "탈퇴한 회원입니다."),
    MEMBER_EXPELLED(HttpStatus.CONFLICT, "MEMBER_EXPELLED", "제명된 회원입니다."),
    /** 추가(ATT-19)는 응답 {@code data.member_ids}에 걸린 회원 id를 담는다. 수정(ATT-21)은 한 명이라 담지 않는다. */
    PARALLEL_NOT_ALLOWED(HttpStatus.CONFLICT, "PARALLEL_NOT_ALLOWED", "병행 감점을 받은 회원은 다시 병행할 수 없습니다."),
    DUPLICATE_GROUP_NAME(HttpStatus.CONFLICT, "DUPLICATE_GROUP_NAME", "같은 이름의 그룹이 이미 있습니다."),
    /** 기본 메시지는 명세 에러 표 문구. 생성(ATT-26)·배정(ATT-29)은 충돌한 회원 이름을 넣은 메시지로 바꿔 던진다. */
    DUPLICATE_GROUP_MEMBERSHIP(HttpStatus.CONFLICT, "DUPLICATE_GROUP_MEMBERSHIP",
            "이미 같은 종류의 다른 그룹에 속한 회원이 있습니다."),
    ENROLLMENT_SEASON_MISMATCH(HttpStatus.BAD_REQUEST, "ENROLLMENT_SEASON_MISMATCH",
            "다른 반기에 등록된 회원은 넣을 수 없습니다."),
    MEMBER_TRACK_MISMATCH(HttpStatus.BAD_REQUEST, "MEMBER_TRACK_MISMATCH", "그룹 부문과 다른 부문의 회원은 넣을 수 없습니다."),
    /** 구성원 해제(ATT-30). 그룹장은 구성원 중에서 고르므로 현재 그룹장은 뺄 수 없다(출결 담당 결정 2026-12-19). */
    GROUP_LEADER_NOT_REMOVABLE(HttpStatus.CONFLICT, "GROUP_LEADER_NOT_REMOVABLE",
            "그룹장은 구성원에서 뺄 수 없습니다. 그룹장을 먼저 바꿔 주세요."),
    /** 기본 메시지는 그룹 수정(ATT-27)용. 그룹 삭제(ATT-28)는 메시지를 바꿔 던진다. */
    GROUP_IN_USE(HttpStatus.CONFLICT, "GROUP_IN_USE", "이미 출결이 있어 바꿀 수 없습니다."),
    /** 직접 입력(ATT-42·50). 같은 팀·주차나 같은 회차에 승인 대기 제출이 있다. */
    SUBMISSION_PENDING(HttpStatus.CONFLICT, "SUBMISSION_PENDING", "승인 대기 중인 제출이 있습니다. 먼저 검토해 주세요."),
    /** ADV 팀 직접 입력(ATT-42). 부문 입력 주차다. */
    ADV_TRACK_ENTRY_WEEK(HttpStatus.CONFLICT, "ADV_TRACK_ENTRY_WEEK", "이 주차는 부문 출석 현황에서 입력합니다."),
    /** ADV 부문 입력(ATT-86). 팀 입력 주차다. */
    ADV_TEAM_ENTRY_WEEK(HttpStatus.CONFLICT, "ADV_TEAM_ENTRY_WEEK", "이 주차는 팀 화면에서 입력합니다."),
    /** 기본 메시지는 그룹 삭제(ATT-28)용. 구성원 배정(ATT-29)·해제(ATT-30)는 메시지를 바꿔 던진다. */
    GROUP_HAS_PENDING_SUBMISSIONS(HttpStatus.CONFLICT, "GROUP_HAS_PENDING_SUBMISSIONS",
            "승인 대기 중인 제출이 있어 삭제할 수 없습니다."),
    SUBMISSION_NOT_FOUND(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "제출을 찾을 수 없습니다."),
    /** 기본 메시지는 ADV 제출(ATT-69)용. 스터디 제출(ATT-71)은 메시지를 바꿔 던진다. */
    SUBMISSION_ITEM_NOT_MEMBER(HttpStatus.BAD_REQUEST, "SUBMISSION_ITEM_NOT_MEMBER", "팀 구성원이 아닌 회원이 있습니다."),
    /** 기본 메시지는 승인(ATT-46)용. HOST 제출(ATT-69·71)은 메시지를 바꿔 던진다. */
    SUBMISSION_EVIDENCE_REQUIRED(HttpStatus.BAD_REQUEST, "SUBMISSION_EVIDENCE_REQUIRED", "증빙 파일이 필요합니다."),
    /** HOST 제출(ATT-69). ADV 리더 입력 시작 주차 전이거나 시작 주차가 정해지지 않았다. */
    LEADER_ENTRY_NOT_OPEN(HttpStatus.CONFLICT, "LEADER_ENTRY_NOT_OPEN", "이 주차는 운영지원팀이 직접 입력합니다."),
    /** HOST 제출(ATT-69·71). 주차 시작일이 Asia/Seoul 기준 오늘보다 뒤다. */
    WEEK_NOT_STARTED(HttpStatus.CONFLICT, "WEEK_NOT_STARTED", "아직 시작하지 않은 주차입니다."),
    SUBMISSION_ALREADY_CONFIRMED(HttpStatus.CONFLICT, "SUBMISSION_ALREADY_CONFIRMED", "이미 승인된 제출은 수정할 수 없습니다."),
    SUBMISSION_NOT_PENDING(HttpStatus.CONFLICT, "SUBMISSION_NOT_PENDING", "검토 대기 중인 제출이 아닙니다."),
    /** 계획 회차 변경(ATT-32). 제출이나 회차 행이 쓴 번호보다 작다. */
    PLANNED_SESSIONS_BELOW_ROUNDS(HttpStatus.CONFLICT, "PLANNED_SESSIONS_BELOW_ROUNDS",
            "이미 사용한 회차 번호보다 적게 줄일 수 없습니다."),
    /** 일반 스터디의 같은 날 회차 제한(ATT-46·50·71). */
    STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED",
            "같은 날 두 번 진행은 스터디 기간에 한 번만 인정됩니다."),
    /** 기본 메시지는 승인(ATT-46)용. HOST 제출(ATT-71)은 메시지를 바꿔 던진다. */
    MENMEN_WEEKLY_ROUND_EXCEEDED(HttpStatus.CONFLICT, "MENMEN_WEEKLY_ROUND_EXCEEDED", "멘멘은 한 주에 한 번만 인정됩니다."),
    /** 제출 승인(ATT-46). {@code overwrite=false}인데 반영할 칸에 운영진이 직접 입력한 기록이 있다. */
    SESSION_HAS_DIRECT_RECORDS(HttpStatus.CONFLICT, "SESSION_HAS_DIRECT_RECORDS", "직접 입력한 기록이 있습니다. 덮어쓸까요?"),
    EVIDENCE_NOT_FOUND(HttpStatus.NOT_FOUND, "EVIDENCE_NOT_FOUND", "증빙 파일을 찾을 수 없습니다."),
    /** 증빙 조회 URL 발급(ATT-45). 보관 기간이 지나 저장소에 파일이 없다. */
    EVIDENCE_EXPIRED(HttpStatus.GONE, "EVIDENCE_EXPIRED", "보관 기간이 지나 파일을 볼 수 없습니다."),
    SEASON_NOT_ACTIVE(HttpStatus.CONFLICT, "SEASON_NOT_ACTIVE", "진행 중인 반기에서만 입력할 수 있습니다."),
    BASE_NOT_STARTED(HttpStatus.CONFLICT, "BASE_NOT_STARTED", "BASE 활동이 시작되기 전 주차에는 출결을 입력할 수 없습니다."),
    SEASON_WEEK_VOIDED(HttpStatus.CONFLICT, "SEASON_WEEK_VOIDED",
            "해당 주차는 공통 휴강으로 지정되어 출결을 입력하거나 승인할 수 없습니다."),
    /** HOST 계정 발급(ATT-81). 요청 {@code enrollment_id}가 경로 그룹의 현재 그룹장 등록과 다르다. */
    LEADER_CHANGED(HttpStatus.CONFLICT, "LEADER_CHANGED", "그룹장이 바뀌었습니다. 새로고침 후 다시 시도해 주세요."),
    SCORE_RULE_SET_NOT_FOUND(HttpStatus.NOT_FOUND,"SCORE_RULE_SET_NOT_FOUND", "점수 규칙 버전을 찾을 수 없습니다."),
    /** 응답 {@code data.missing_rule_keys}에 빠진 필수 키({@code scope}, {@code rule_key})를 담는다. 명세에 없어 #281에서 정했다. */
    SCORE_RULE_SET_INCOMPLETE(HttpStatus.CONFLICT, "SCORE_RULE_SET_INCOMPLETE", "필수 점수 규칙이 빠진 버전입니다.");


    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
