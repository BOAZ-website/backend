package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 그룹 목록·상세 조회(ATT-24·25). 반기의 그룹은 수십 개라 한 번에 읽고 필터·정렬은 여기서 한다.
 *
 * <p>응답은 {@link GroupAssembler}가 만든다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GroupQueryService {

    /** 종류(ADV_TEAM → STUDY) → 스터디 종류(MENMEN → GENERAL) → 기간(방학 → 학기) → 이름 → id. */
    private static final Comparator<GroupResponse> GROUP_ORDER = Comparator
            .comparing(GroupResponse::groupType)
            .thenComparing(GroupResponse::studyKind, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(GroupResponse::periodType, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(GroupResponse::name)
            .thenComparing(GroupResponse::groupId);

    private final ActivitySeasonRepository seasonRepository;
    private final ActivityGroupRepository groupRepository;
    private final GroupAssembler groupAssembler;

    /**
     * 목록 필터. 빈 집합이면 그 조건을 걸지 않는다. 스터디 종류·기간 필터를 주면 그 값이 없는 ADV 팀은 빠진다.
     */
    public record Filter(Set<GroupType> groupTypes, Set<StudyKind> studyKinds, Set<Long> seasonPeriodIds) {

        Predicate<ActivityGroup> predicate() {
            return group -> matches(groupTypes, group.getGroupType())
                    && matches(studyKinds, group.getStudyKind())
                    && matches(seasonPeriodIds, group.getSeasonPeriodId());
        }

        private static <T> boolean matches(Collection<T> allowed, T value) {
            return allowed == null || allowed.isEmpty() || value != null && allowed.contains(value);
        }
    }

    public List<GroupResponse> getGroups(Long seasonId, Filter filter) {
        ActivitySeason season = seasonRepository.findById(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        List<ActivityGroup> groups = groupRepository.findLiveBySeason(seasonId).stream()
                .filter(filter.predicate())
                .toList();
        return groupAssembler.toSummaries(season, groups).stream().sorted(GROUP_ORDER).toList();
    }

    /** 삭제한 그룹은 없는 그룹과 같이 404다. */
    public GroupDetailResponse getGroup(Long groupId) {
        ActivityGroup group = groupRepository.findById(groupId)
                .filter(g -> !g.isDeleted())
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
        return groupAssembler.toDetail(group);
    }
}
