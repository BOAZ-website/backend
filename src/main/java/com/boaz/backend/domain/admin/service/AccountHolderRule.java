package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;

/**
 * 관리자 계정을 가질 수 있는 회원 상태. 계정 발급 검증({@link AdminService#lockAccountHolder})에서 경로마다 다른 유일한
 * 조건이다(HOST 설계 3.2 "발급 검증").
 */
public enum AccountHolderRule {

    /** 운영진 계정(ADMIN-02·04). ACTIVE 회원만. 아니면 409 {@code MEMBER_NOT_ACTIVE}. */
    OPERATOR {
        @Override
        public void check(Member member) {
            if (member.getStatus() != Member.Status.ACTIVE) {
                throw new CustomException(ErrorCode.MEMBER_NOT_ACTIVE);
            }
        }
    },

    /**
     * 그룹장과 그 HOST 계정(ATT-26·31 그룹장 지정, ATT-81 발급). 수료·미수료 기수도 스터디장을 맡을 수 있어 탈퇴·제명만
     * 거부한다. 탈퇴는 409 {@code MEMBER_WITHDRAWN}, 제명은 409 {@code MEMBER_EXPELLED}.
     */
    GROUP_LEADER {
        @Override
        public void check(Member member) {
            if (member.getStatus() == Member.Status.WITHDRAWN) {
                throw new CustomException(ErrorCode.MEMBER_WITHDRAWN);
            }
            if (member.getStatus() == Member.Status.EXPELLED) {
                throw new CustomException(ErrorCode.MEMBER_EXPELLED);
            }
        }
    };

    /** 호출하는 쪽이 회원을 공유 잠금으로 읽어 넘긴다. */
    public abstract void check(Member member);
}
