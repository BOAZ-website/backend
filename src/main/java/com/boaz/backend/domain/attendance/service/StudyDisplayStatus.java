package com.boaz.backend.domain.attendance.service;

/** 스터디 회차 표시 상태. 저장하지 않고 {@link StudyBoard}가 계산한다. */
public enum StudyDisplayStatus {
    /** 예정. 마감 전이고 제출·기록이 없다. */
    PLANNED,
    /** 마감 뒤 제출·기록이 없다. */
    NOT_SUBMITTED,
    /** 승인 대기. 승인된 회차를 정정 제출한 경우도 같다. */
    PENDING,
    /** 제출을 승인했다. */
    CONFIRMED,
    /** 제출 없이 직접 입력으로 전원을 채웠다. */
    DIRECT_COMPLETED,
    /** 제출 없이 직접 입력으로 일부만 채웠다. */
    DIRECT_PARTIAL
}
