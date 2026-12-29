package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

/** 제출 항목. 항목을 넣고 지우는 쪽은 대상 등록을 먼저 공유 잠금한다({@code SeasonWriteGuard} 잠금 순서). */
public interface SubmissionItemRepository extends JpaRepository<SubmissionItem, Long> {

    /** HOST 주차 입력 화면(ATT-68)이 제출 항목을 읽는다. */
    List<SubmissionItem> findBySubmissionId(Long submissionId);

    /** 제출 상세(ATT-44)의 항목과 회원 이름. 정렬은 서비스가 한다. */
    @Query("""
            SELECT i.id AS itemId, i.slotKey AS slotKey, i.studyRow AS studyRow, i.heldOn AS heldOn,
                   i.enrollmentId AS enrollmentId, m.id AS memberId, m.name AS name, m.nameSuffix AS nameSuffix,
                   i.status AS status
            FROM SubmissionItem i
            JOIN MemberEnrollment e ON e.id = i.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE i.submissionId = :submissionId
            """)
    List<ItemRow> findRowsBySubmissionId(@Param("submissionId") Long submissionId);

    interface ItemRow {
        Long getItemId();

        String getSlotKey();

        AttendanceSession.StudyRow getStudyRow();

        LocalDate getHeldOn();

        Long getEnrollmentId();

        Long getMemberId();

        String getName();

        String getNameSuffix();

        AttendanceRecord.Status getStatus();
    }

    /** HOST 재제출(ATT-69)이 지울 항목의 등록을 먼저 공유 잠금하려고 읽는다. */
    @Query("SELECT i.enrollmentId FROM SubmissionItem i WHERE i.submissionId = :submissionId")
    List<Long> findEnrollmentIdsBySubmissionId(@Param("submissionId") Long submissionId);

    /** HOST 재제출(ATT-69)이 항목을 새로 넣기 전에 지운다. 대상 등록을 공유 잠금한 뒤 부른다. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM SubmissionItem i WHERE i.submissionId = :submissionId")
    int deleteBySubmissionId(@Param("submissionId") Long submissionId);

    /**
     * 반기 등록에 제출 항목이 있는지 잠금 읽기로 본다(ATT-21 구분 변경, ATT-22 취소). 호출하는 쪽은 등록 행을 먼저 배타
     * 잠금한다. 이유는 {@link AttendanceRecordRepository#lockAnyByEnrollmentForShare}와 같다.
     */
    @Query(value = "SELECT id FROM submission_item WHERE enrollment_id = :enrollmentId LIMIT 1 FOR SHARE",
            nativeQuery = true)
    List<Long> lockAnyByEnrollmentForShare(@Param("enrollmentId") Long enrollmentId);

    /**
     * 등록이 그 부문 그룹의 제출 항목에 들어 있는지 잠금 읽기로 본다(ATT-21 병행 부문 변경). 제출과 그룹은 일반 읽기이므로
     * 호출하는 쪽은 READ COMMITTED로 등록 행을 먼저 배타 잠금한다.
     */
    @Query(value = "SELECT i.id FROM submission_item i JOIN attendance_submission s ON s.id = i.submission_id"
            + " JOIN activity_group g ON g.id = s.group_id"
            + " WHERE i.enrollment_id = :enrollmentId AND g.track = :track LIMIT 1 FOR SHARE OF i", nativeQuery = true)
    List<Long> lockAnyByEnrollmentAndTrackForShare(@Param("enrollmentId") Long enrollmentId,
                                                   @Param("track") String track);

    /** 등록이 그 그룹의 이 상태 제출에 들어 있는지(ATT-30 구성원 해제). 호출하는 쪽은 그룹을 배타 잠금한다. */
    @Query("SELECT COUNT(i) > 0 FROM SubmissionItem i JOIN AttendanceSubmission s ON s.id = i.submissionId"
            + " WHERE s.groupId = :groupId AND s.status = :status AND i.enrollmentId = :enrollmentId")
    boolean existsInGroup(@Param("groupId") Long groupId, @Param("enrollmentId") Long enrollmentId,
                          @Param("status") AttendanceSubmission.Status status);

    /** 반기의 이 상태 제출 항목이 가진 진행일과 그룹 기간(ATT-04 날짜 범위 검사). 진행일이 없는 항목은 뺀다. */
    @Query("""
            SELECT DISTINCT i.heldOn AS heldOn, g.seasonPeriodId AS seasonPeriodId
            FROM SubmissionItem i
            JOIN AttendanceSubmission s ON s.id = i.submissionId
            JOIN ActivityGroup g ON g.id = s.groupId
            WHERE g.activitySeasonId = :seasonId AND s.status = :status AND i.heldOn IS NOT NULL
            """)
    List<HeldDate> findHeldDates(@Param("seasonId") Long seasonId,
                                 @Param("status") AttendanceSubmission.Status status);

    /** 그룹 스터디 제출마다 항목에 적힌 진행일. 진행일이 없는 멘멘 제출은 나오지 않는다. */
    @Query("""
            SELECT DISTINCT i.submissionId AS submissionId, i.heldOn AS heldOn
            FROM SubmissionItem i JOIN AttendanceSubmission s ON s.id = i.submissionId
            WHERE s.groupId = :groupId AND i.heldOn IS NOT NULL
            """)
    List<SubmissionHeldDate> findStudyHeldDates(@Param("groupId") Long groupId);

    interface SubmissionHeldDate {
        Long getSubmissionId();

        LocalDate getHeldOn();
    }

    interface HeldDate {
        LocalDate getHeldOn();

        /** 스터디의 {@code season_period.id}. ADV 팀이면 null이다. */
        Long getSeasonPeriodId();
    }
}
