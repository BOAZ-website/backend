package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.global.common.enums.Track;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** 출결 테이블(반기 등록·그룹·그룹장)을 읽는 {@link MemberAttendanceRelations} 구현. */
@Component
@RequiredArgsConstructor
public class AttendanceTableRelations implements MemberAttendanceRelations {

    private final MemberAttendanceRelationRepository repository;
    private final GroupProgressPolicy groupProgressPolicy;

    @Override
    public boolean hasLiveEnrollment(Long memberId) {
        return repository.existsByMemberIdAndDeletedAtIsNull(memberId);
    }

    @Override
    public boolean isCurrentGroupLeader(Long memberId) {
        return repository.countNotEndedLeaderships(memberId, groupProgressPolicy.today()) > 0;
    }

    @Override
    public Map<Long, Track> currentParallelTracks(Collection<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Track> tracks = new HashMap<>();
        for (MemberAttendanceRelationRepository.ParallelTrackRow row : repository.findCurrentParallelTracks(memberIds)) {
            tracks.putIfAbsent(row.getMemberId(), row.getParallelTrack());
        }
        return tracks;
    }
}
