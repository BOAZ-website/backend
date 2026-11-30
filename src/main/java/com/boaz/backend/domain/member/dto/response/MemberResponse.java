package com.boaz.backend.domain.member.dto.response;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;

@Getter
public class MemberResponse {

    @Schema(description = "회원 ID", example = "100")
    private final Long memberId;

    @Schema(description = "정보 수정 요청에 다시 보낼 값", example = "3")
    private final Long version;

    @Schema(description = "원본 이름", example = "김민수")
    private final String name;

    @Schema(description = "출생연도 끝 두 자리. 없으면 null", example = "98", nullable = true)
    private final String nameSuffix;

    @Schema(description = "표시 이름. suffix가 있으면 구분자 없이 연결", example = "김민수98")
    private final String displayName;

    @Schema(description = "입부 기수", example = "27")
    private final Integer term;

    @Schema(description = "부문", example = "ENGINEERING")
    private final Track track;

    @Schema(description = "회원 상태", example = "ACTIVE")
    private final Member.Status status;

    @Schema(description = "현재 반기 등록의 병행 부문. 없으면 null", example = "ANALYSIS", nullable = true)
    private final Track parallelTrack;

    @Schema(description = "전화번호", example = "010-0000-0000", nullable = true)
    private final String phone;

    @Schema(description = "이메일", example = "member@example.com", nullable = true)
    private final String email;

    @Schema(description = "생년월일", example = "1998-03-15", nullable = true)
    private final LocalDate birthDate;

    @Schema(description = "학교", example = "예시대학교", nullable = true)
    private final String university;

    @Schema(description = "전공", example = "컴퓨터공학", nullable = true)
    private final String major;

    protected MemberResponse(Member member, Track parallelTrack) {
        this.memberId = member.getId();
        this.version = member.getVersion();
        this.name = member.getName();
        this.nameSuffix = member.getNameSuffix();
        this.displayName = member.getDisplayName();
        this.term = member.getTerm();
        this.track = member.getTrack();
        this.status = member.getStatus();
        this.parallelTrack = parallelTrack;
        this.phone = member.getPhone();
        this.email = member.getEmail();
        this.birthDate = member.getBirthDate();
        this.university = member.getUniversity();
        this.major = member.getMajor();
    }

    public static MemberResponse of(Member member, Track parallelTrack) {
        return new MemberResponse(member, parallelTrack);
    }
}
