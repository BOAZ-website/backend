package com.boaz.backend.domain.attendance.service;

/** 그룹 진행 상태. 판정 기준은 {@link GroupProgressPolicy}에 있다. */
public enum GroupProgress {
    /** 반기가 DRAFT. */
    NOT_STARTED,
    /** 반기가 ACTIVE이고, 스터디면 운영 기간이 끝나지 않음. */
    IN_PROGRESS,
    /** 반기가 ARCHIVED이거나, 반기가 ACTIVE인 스터디의 운영 기간이 끝남. */
    ENDED
}
