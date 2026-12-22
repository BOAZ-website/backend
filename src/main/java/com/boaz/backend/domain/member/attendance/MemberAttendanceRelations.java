package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.global.common.enums.Track;

import java.util.Collection;
import java.util.Map;

/** 동아리원 API가 출결 도메인에서 읽는 값. 구현은 {@link AttendanceTableRelations}다. */
public interface MemberAttendanceRelations {

    /** 취소되지 않은 반기 등록이 있는지. 반기 상태와 관계없다. */
    boolean hasLiveEnrollment(Long memberId);

    /** 시작 전이거나 진행 중인 그룹({@link GroupProgressPolicy})의 현재 그룹장인지. */
    boolean isCurrentGroupLeader(Long memberId);

    /** ACTIVE 반기에 취소되지 않은 등록의 병행 부문. 등록이 없거나 병행하지 않는 회원은 결과에 없다. */
    Map<Long, Track> currentParallelTracks(Collection<Long> memberIds);
}
