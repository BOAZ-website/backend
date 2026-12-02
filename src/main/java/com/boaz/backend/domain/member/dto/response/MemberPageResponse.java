package com.boaz.backend.domain.member.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.springframework.data.domain.Page;

import java.util.List;

/** 페이지 필드 이름은 {@code ArchivePageResponse}와 맞춘다. */
@Getter
public class MemberPageResponse {

    @Schema(description = "현재 페이지 번호. 1부터 시작", example = "2")
    private final int currentPage;

    @Schema(description = "전체 페이지 수", example = "3")
    private final int totalPages;

    @Schema(description = "페이지당 항목 수", example = "7")
    private final int size;

    @Schema(description = "현재 페이지 항목 수", example = "7")
    private final int currentSize;

    @Schema(description = "전체 항목 수", example = "18")
    private final long totalSize;

    @Schema(description = "이전 페이지 존재 여부", example = "true")
    private final boolean hasPrevious;

    @Schema(description = "다음 페이지 존재 여부", example = "true")
    private final boolean hasNext;

    @Schema(description = "회원 목록")
    private final List<MemberResponse> members;

    private MemberPageResponse(Page<?> page, List<MemberResponse> members) {
        this.currentPage = page.getNumber() + 1;
        this.totalPages = page.getTotalPages();
        this.size = page.getSize();
        this.currentSize = page.getNumberOfElements();
        this.totalSize = page.getTotalElements();
        this.hasPrevious = page.hasPrevious();
        this.hasNext = page.hasNext();
        this.members = members;
    }

    public static MemberPageResponse of(Page<?> page, List<MemberResponse> members) {
        return new MemberPageResponse(page, members);
    }
}
