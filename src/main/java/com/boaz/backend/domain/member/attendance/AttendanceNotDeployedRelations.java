package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.global.common.enums.Track;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;

/** 출결 배포 전에 쓰는 구현. 출결 데이터가 생긴 뒤 이 구현으로 되돌리면 출결 관계 검사를 건너뛰게 된다. */
@Component
@ConditionalOnProperty(name = "boaz.attendance.relation-check-enabled", havingValue = "false")
public class AttendanceNotDeployedRelations implements MemberAttendanceRelations {

    @Override
    public boolean hasLiveEnrollment(Long memberId) {
        return false;
    }

    @Override
    public boolean isCurrentGroupLeader(Long memberId) {
        return false;
    }

    @Override
    public Map<Long, Track> currentParallelTracks(Collection<Long> memberIds) {
        return Map.of();
    }
}
