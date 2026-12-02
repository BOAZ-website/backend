package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.global.common.enums.Track;

import java.util.Collection;
import java.util.Map;

/**
 * 동아리원 API가 출결 도메인에서 읽는 값. 출결 테이블이 생기면 그 테이블을 읽는 구현을 추가한다.
 *
 * <p>설정 {@code boaz.attendance.relation-check-enabled}가 없으면 구현 빈이 없어 서버가 시작되지 않는다.
 * 출결 검사를 모르는 사이에 건너뛰지 않게 하려는 것이다.
 */
public interface MemberAttendanceRelations {

    /** 취소되지 않은 반기 등록이 있는지. */
    boolean hasLiveEnrollment(Long memberId);

    /** 시작 전이거나 진행 중인 그룹의 리더인지. */
    boolean isCurrentGroupLeader(Long memberId);

    /** 현재 반기 등록의 병행 부문. 병행하지 않는 회원은 결과에 없다. */
    Map<Long, Track> currentParallelTracks(Collection<Long> memberIds);
}
