package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** HOST의 스터디 회차 입력 화면(ATT-70). 담당 스터디의 회차 제출, 현재 구성원, 현재 증빙이다. */
public record StudyLeaderRoundResponse(
        @Schema(description = "스터디 그룹") Group group,
        @Schema(description = "이 화면의 회차", example = "2") int roundNo,
        @Schema(description = "그룹의 다음 추천 회차. 남은 회차가 없으면 null", nullable = true, example = "2")
        Integer suggestedRoundNo,
        @Schema(description = "이 회차의 주차. 진행일을 모르는 일반 스터디 회차는 이번 주(기간 사이 빈 주면 null), 놓일 주차가 없는 멘멘 "
                + "회차는 null", nullable = true) Week week,
        @Schema(description = "미리 채울 진행일. 정해진 진행일, 없으면 일반 스터디는 오늘. 멘멘은 서버가 정한 날짜", nullable = true,
                example = "2026-07-29") LocalDate suggestedHeldOn,
        @Schema(description = "회차 표시 상태(ATT-49와 같은 값)") StudyDisplayStatus displayStatus,
        @Schema(description = "그 주차의 마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
        @Schema(description = "지금 제출(재제출)할 수 있는지. 마감 뒤에도, 이미 공식 인정된 회차도 막지 않는다. 진행일은 제출할 때 검사한다")
        boolean canSubmit,
        @Schema(description = "제출할 수 없는 이유. WEEK_NOT_STARTED, SEASON_WEEK_VOIDED(멘멘), ROUND_WEEK_NOT_ASSIGNED(멘멘, "
                + "놓일 주차가 없음). 제출할 수 있으면 null", nullable = true) String blockedReason,
        @Schema(description = "고를 수 있는 출결 상태") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "이 회차 제출에 PDF가 필수인지") boolean pdfRequired,
        @Schema(description = "이 회차 제출. 미제출이면 하위 필드가 모두 null") AdvLeaderWeekResponse.Submission submission,
        @Schema(description = "현재 구성원. 기수 내림차순 → 이름 → 동명이인 표시 순") List<Member> members,
        @Schema(description = "이 제출의 현재 증빙") AdvLeaderWeekResponse.Evidences evidences
) {

    @Schema(name = "StudyLeaderRoundGroup")
    public record Group(
            @Schema(description = "스터디 그룹 id", example = "22") Long groupId,
            @Schema(description = "그룹 이름", example = "SQL 스터디") String name,
            @Schema(description = "스터디 종류") ActivityGroup.StudyKind studyKind,
            @Schema(description = "계획 회차 수", example = "7") Integer plannedSessions
    ) {
    }

    @Schema(name = "StudyLeaderRoundWeek")
    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "그룹 실질 주차 번호. 활동 1주차 전·휴강 주차면 null", nullable = true, example = "2")
            Integer activityWeekNo,
            @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강). 일반 스터디는 true여도 실제로 진행했다면 제출할 수 있다") boolean isVoid
    ) {
    }

    @Schema(name = "StudyLeaderRoundMember")
    public record Member(
            @Schema(description = "등록 id", example = "204") Long enrollmentId,
            @Schema(description = "회원 id", example = "4") Long memberId,
            @Schema(description = "이름", example = "박지훈") String name,
            @Schema(description = "동명이인 표시", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "27") Integer term,
            @Schema(description = "입력할 출결 행. 멘멘은 MENMEN·CHINBA, 일반은 GENERAL")
            List<AttendanceSession.StudyRow> studyRows,
            @Schema(description = "기존 제출 항목. 없으면 []") List<Item> items,
            @Schema(description = "공식 인정된 회차의 누적 출석 횟수", example = "5") int presentCount
    ) {
    }

    @Schema(name = "StudyLeaderRoundItem")
    public record Item(
            @Schema(description = "출결 행") AttendanceSession.StudyRow studyRow,
            @Schema(description = "제출한 상태") AttendanceRecord.Status status
    ) {
    }
}
