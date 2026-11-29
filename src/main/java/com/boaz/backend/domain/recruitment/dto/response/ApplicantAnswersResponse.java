package com.boaz.backend.domain.recruitment.dto.response;

import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
public class ApplicantAnswersResponse {

    private final Long applicantId;

    private final List<AnswerDetailResponse> answers;

    public static ApplicantAnswersResponse of(Long applicantId, List<AnswerDetailResponse> answers) {
        return ApplicantAnswersResponse.builder()
                .applicantId(applicantId)
                .answers(answers)
                .build();
    }

    @Getter
    @Builder
    public static class AnswerDetailResponse {

        private final Long questionId;

        private final String label;

        private final ApplicationQuestion.Category category;

        private final ApplicationQuestion.Type type;

        private final String content;

        // 질문 보조 설명 (없으면 null)
        private final String description;

        // 글자 수 제한 (TEXT만 값, TABLE은 null)
        private final Integer limitLength;

        // 표 문항 행·열 정의 (TABLE만 값, TEXT는 null)
        private final JsonNode metadata;

        private final Integer orderNum;

        // 필수 여부 (Boolean 래퍼 유지 — 직렬화 키가 is_required로 나오게)
        private final Boolean isRequired;

        // TEXT → 문자열, TABLE → 객체 (사용자용 AnswerItemResponse와 동일 규약)
        private final JsonNode answer;
    }
}
