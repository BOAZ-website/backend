package com.boaz.backend.global.common.enums;

import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;

public enum Track {
    ALL("전부문"), ANALYSIS("분석"), VISUALIZATION("시각화"), ENGINEERING("엔지니어링");

    private static final int AI_DISPLAY_START_TERM = 28;
    private static final String ANALYSIS_AI_DISPLAY_NAME = "AI";

    private final String displayName;

    Track(String displayName) {
        this.displayName = displayName;
    }

    /**
     * 기수(term)에 따른 부문 표시 이름을 반환한다.
     * ANALYSIS는 28기 이상부터 "AI", 27기 이하 또는 기수 미지정(null)이면 기존 "분석"을 반환한다.
     */
    public String getDisplayName(Integer term) {
        if (this == ANALYSIS && term != null && term >= AI_DISPLAY_START_TERM) {
            return ANALYSIS_AI_DISPLAY_NAME;
        }
        return displayName;
    }

    public void validateNotAll() {
        if (this == ALL) {
            throw new CustomException(ErrorCode.INVALID_TRACK_SELECTION);
        }
    }
}