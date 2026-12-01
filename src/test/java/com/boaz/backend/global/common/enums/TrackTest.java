package com.boaz.backend.global.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Track 열거형 단위 테스트")
class TrackTest {

    @ParameterizedTest(name = "{0} / {1}기 → {2}")
    @CsvSource({
            "ANALYSIS, 1, 분석",
            "ANALYSIS, 27, 분석",
            "ANALYSIS, 28, AI",
            "ANALYSIS, 29, AI",
            "VISUALIZATION, 27, 시각화",
            "VISUALIZATION, 28, 시각화",
            "VISUALIZATION, 29, 시각화",
            "ENGINEERING, 27, 엔지니어링",
            "ENGINEERING, 28, 엔지니어링",
            "ENGINEERING, 29, 엔지니어링",
            "ALL, 27, 전부문",
            "ALL, 28, 전부문",
            "ALL, 29, 전부문"
    })
    @DisplayName("기수(term)에 따른 부문 표시 이름 반환")
    void getDisplayNameByTerm(Track track, int term, String expected) {
        assertThat(track.getDisplayName(term)).isEqualTo(expected);
    }

    @Test
    @DisplayName("기수(term)가 null이면 기존 표시 이름 반환")
    void getDisplayNameWhenTermIsNull() {
        assertThat(Track.ANALYSIS.getDisplayName(null)).isEqualTo("분석");
        assertThat(Track.VISUALIZATION.getDisplayName(null)).isEqualTo("시각화");
        assertThat(Track.ENGINEERING.getDisplayName(null)).isEqualTo("엔지니어링");
        assertThat(Track.ALL.getDisplayName(null)).isEqualTo("전부문");
    }
}
