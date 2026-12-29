package com.boaz.backend.domain.attendance.service;

/** 스터디 이수 판정. {@link StudyBoard}가 계산한다. */
public enum StudyResult {
    /** 판정 전. */
    NOT_EVALUATED,
    /** 개근. */
    PERFECT,
    /** 이수. */
    COMPLETE,
    /** 미이수. */
    FAIL
}
