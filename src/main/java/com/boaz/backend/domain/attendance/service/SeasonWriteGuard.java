package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 반기 쓰기 공통 검사. 출결 쓰기 API(출결-03~06)와 HOST 계정 발급이 쓰기 전에 가장 먼저 부른다.
 *
 * <p>반기 행을 공유 잠금({@code FOR SHARE})하고 {@code ARCHIVED} 반기면 409 {@code SEASON_ARCHIVED}로 거부한다.
 * 잠금은 호출한 트랜잭션이 끝날 때까지 유지되므로, 쓰는 동안 반기가 종료되지 않는다. 트랜잭션 밖에서 부르면
 * 잠금이 바로 풀려 의미가 없어서 {@link Propagation#MANDATORY}로 막는다.
 *
 * <p>반기 설정을 바꾸는 API는 공유 잠금 대신 배타 잠금 메서드를 쓴다: 수정(ATT-04)은 {@link #lockDraftForUpdate},
 * 휴강 변경(ATT-09)은 {@link #lockNotArchivedForUpdate}, 활성화(ATT-05)는 {@link #lockAllForUpdate}, 삭제(ATT-83)는
 * {@link #lockDraftForDelete}.
 *
 * <p><b>호출 조건.</b> 같은 트랜잭션에서 반기 엔티티({@link ActivitySeason})를 읽기 전에 부른다. 이미 읽어 둔 엔티티가
 * 영속성 컨텍스트에 있으면 잠금 조회도 그 객체를 그대로 돌려줘서, 그사이 종료({@code ARCHIVED})된 반기를 통과시킬 수
 * 있다. 반기를 먼저 읽어야 하는 호출이 생기면 잠근 뒤 다시 읽도록 바꾼다.
 *
 * <p><b>잠금 순서.</b> 교착 상태를 막기 위해 한 트랜잭션에서 여러 행을 잠글 때는 아래 순서를 지킨다.
 * 반기를 이 클래스로 먼저 잠그고, 그다음 필요한 것만 순서대로 잠근다.
 * <ol>
 *     <li>{@code activity_season}(여러 행이면 id 오름차순)</li>
 *     <li>{@code season_week}(배타 잠금은 반기를 배타 잠금한 요청만. 공유 잠금은 반기를 공유 잠금한 뒤 허용. BASE 출결
 *     입력(ATT-38)은 반기 공유 잠금 뒤 대상 주차를 공유 잠금해 휴강 여부를 잠금 읽기로 본다. 일반 읽기는 반기 잠금 전에
 *     고정된 스냅숏을 봐서 그사이 커밋된 휴강 변경(ATT-09)을 놓친다)</li>
 *     <li>{@code activity_group}</li>
 *     <li>{@code attendance_submission}(그룹을 배타 잠금한 요청만 만들고 고친다)</li>
 *     <li>{@code member}</li>
 *     <li>{@code member_enrollment}</li>
 *     <li>{@code attendance_record}(출결 기록 쓰기는 등록을 공유 잠금한 뒤, 등록 수정·취소는 등록을 배타 잠금한 뒤),
 *     {@code group_membership}(같은 단계. 소속을 넣는 요청은 그룹이나 등록을 먼저 잠그고, 지우는 요청은 대상 등록을
 *     S 이상으로 먼저 잠근다. 같은 소속 행을 다른 인덱스로 지우는 두 DELETE는 등록에서 줄 서지 않으면 교착된다. 반기를
 *     배타 잠금한 반기 삭제는 예외), {@code submission_item}(같은 단계. 항목을 넣고 지우는 요청은 대상 등록을 먼저 공유
 *     잠금한다. 등록 수정·취소가 등록을 배타 잠금한 뒤 항목을 잠금 읽기하므로, 항목을 먼저 지우면 교착된다)</li>
 *     <li>{@code admin_group_leader}</li>
 *     <li>{@code admin}</li>
 * </ol>
 * 함께 지키는 규칙:
 * <ul>
 *     <li>예외: 반기 삭제(ATT-83)는 반기 행을 배타 잠금한 뒤 딸린 행을 FK 자식부터(이 순서의 역순으로) 지운다. 반기에 쓰는
 *     모든 경로가 반기 행을 먼저 잠그므로 그 뒤에 기다리고, 순환 대기가 생기지 않는다. 이 트랜잭션은 READ COMMITTED라
 *     잠근 뒤의 일반 읽기도 최신 커밋을 본다(아래 "잠금 읽기로 재검사" 규칙의 예외).</li>
 *     <li>예외: 그룹 생성(ATT-26)은 새 그룹 행을 등록을 잠그고 검사를 마친 뒤에 넣는다. 커밋 전의 새 행은 다른 요청이 볼 수
 *     없어 먼저 잡아도 막을 상대가 없고, 이름 UNIQUE 대기를 모든 행 잠금 뒤로 미루기 위해서다. 소속을 넣고 지우는 그룹
 *     쓰기와 등록 수정(ATT-21)은 READ COMMITTED라 소속 표에 갭 잠금을 걸지 않고, 등록이나 그룹을 잠근 뒤의 일반 읽기로
 *     소속을 판정한다(아래 "잠금 읽기로 재검사" 규칙의 예외). 등록 취소(ATT-22)는 REPEATABLE READ라 소속 DELETE가 갭
 *     잠금을 걸어, 같은 범위에 소속을 넣는 요청이 취소 커밋까지 기다릴 수 있다(교착 아님).</li>
 *     <li>같은 행의 공유 잠금을 배타 잠금으로 올리지 않는다. 처음부터 필요한 가장 강한 잠금을 건다.</li>
 *     <li>같은 테이블의 여러 행은 기본 키 오름차순으로 잠근다. UNIQUE 충돌이 날 수 있는 INSERT도 키 오름차순으로 넣는다.</li>
 *     <li>없는 키에는 잠금 읽기를 하지 않는다. 갭 잠금 뒤 INSERT가 교착된다. UNIQUE 위반을 잡아 처리한다.</li>
 *     <li>잠금을 기다린 뒤의 존재·상태 검사는 잠금 읽기로 한다. 일반 읽기는 트랜잭션의 첫 읽기 시점 스냅숏을 본다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class SeasonWriteGuard {

    private final ActivitySeasonRepository activitySeasonRepository;

    /**
     * 반기 수정(ATT-04). 반기 행을 배타 잠금({@code FOR UPDATE})하고 DRAFT가 아니면 409 {@code SEASON_NOT_DRAFT}다.
     * 처음부터 배타 잠금을 건다. 공유 잠금을 잡은 뒤 배타로 올리면 같은 일을 하는 두 요청이 서로 기다려 교착된다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ActivitySeason lockDraftForUpdate(Long seasonId) {
        ActivitySeason season = activitySeasonRepository.findByIdForUpdate(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (season.getStatus() != ActivitySeason.Status.DRAFT) {
            throw new CustomException(ErrorCode.SEASON_NOT_DRAFT);
        }
        return season;
    }

    /**
     * 반기 삭제(ATT-83). 부르는 트랜잭션은 READ COMMITTED여야 한다({@code SeasonCommandService#delete}).
     *
     * <p>없는 키에 잠금 읽기를 하지 않으려고 존재를 일반 읽기로 먼저 확인한다(없으면 404 {@code SEASON_NOT_FOUND}). 그다음
     * 반기 행을 배타 잠금하고 잠금 읽기 값으로 다시 판정한다: 그사이 지워졌으면 404, DRAFT가 아니면 409
     * {@code SEASON_NOT_DELETABLE}. 존재 확인은 엔티티를 영속성 컨텍스트에 올리지 않는다. 올리면 잠금 읽기가 그 옛
     * 엔티티를 돌려줘, 그사이 활성화된 반기도 DRAFT로 보인다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockDraftForDelete(Long seasonId) {
        if (!activitySeasonRepository.existsById(seasonId)) {
            throw new CustomException(ErrorCode.SEASON_NOT_FOUND);
        }
        ActivitySeason season = activitySeasonRepository.findByIdForUpdate(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (season.getStatus() != ActivitySeason.Status.DRAFT) {
            throw new CustomException(ErrorCode.SEASON_NOT_DELETABLE);
        }
    }

    /**
     * 휴강 변경(ATT-09). 반기 행을 배타 잠금하고 ARCHIVED면 409 {@code SEASON_ARCHIVED}다. 같은 반기의 휴강 변경끼리
     * 순서대로 처리해, 서로 다른 주차를 동시에 휴강으로 바꿔도 반기 전체 휴강 한도(2주)를 넘지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ActivitySeason lockNotArchivedForUpdate(Long seasonId) {
        ActivitySeason season = activitySeasonRepository.findByIdForUpdate(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (season.getStatus() == ActivitySeason.Status.ARCHIVED) {
            throw new CustomException(ErrorCode.SEASON_ARCHIVED);
        }
        return season;
    }

    /**
     * 반기 활성화(ATT-05). 모든 반기 행을 id 오름차순으로 배타 잠금해, 잠근 행의 최신 상태로 ACTIVE 반기를 센다.
     * 반기 여러 행을 잠그는 것은 활성화와 종료뿐이고, 둘 다 id 오름차순이라 서로 교착되지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ActivitySeason> lockAllForUpdate() {
        return activitySeasonRepository.findAllForUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ActivitySeason lockForWrite(Long seasonId) {
        ActivitySeason season = activitySeasonRepository.findByIdForShare(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (season.getStatus() == ActivitySeason.Status.ARCHIVED) {
            throw new CustomException(ErrorCode.SEASON_ARCHIVED);
        }
        return season;
    }
}
