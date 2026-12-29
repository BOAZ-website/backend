package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.service.EvidenceFilePolicy.EvidenceFile;
import com.boaz.backend.domain.attendance.service.SubmissionEvidenceStorage.UploadedEvidence;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * HOST ADV 주차 제출·재제출(ATT-69). 파일 업로드를 DB 트랜잭션과 나눈다: 요청만 보는 400 → 잠금 없는 사전 검사 → S3 업로드 →
 * 잠그고 다시 검사해 저장({@link AdvLeaderSubmissionWriter}). 업로드나 저장이 실패하면 이 요청이 올린 파일을 지운다. 교체된 옛
 * 파일은 지우지 않는다.
 *
 * <p>트랜잭션을 열지 않는다. 다른 트랜잭션 안에서 부르면 업로드가 트랜잭션 안에서 일어나므로 그렇게 부르지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AdvLeaderSubmissionService {

    private final AdvLeaderSubmissionWriter writer;
    private final SubmissionEvidenceStorage evidenceStorage;

    /**
     * @param photos {@code photo} 파트. 없으면 null
     * @param pdfs   {@code pdf} 파트. 없으면 null
     */
    public AdvLeaderSubmissionResponse submit(Admin admin, Set<Permission> permissions, Long groupId, Long weekId,
                                              AdvLeaderSubmissionRequest request, List<MultipartFile> photos,
                                              List<MultipartFile> pdfs) {
        validate(request);
        Optional<EvidenceFile> photo = EvidenceFilePolicy.single(photos, SubmissionEvidence.EvidenceType.PHOTO);
        Optional<EvidenceFile> pdf = EvidenceFilePolicy.single(pdfs, SubmissionEvidence.EvidenceType.PDF);
        writer.precheck(admin, permissions, groupId, weekId, request, photo.isPresent());

        List<UploadedEvidence> uploaded = new ArrayList<>();
        try {
            for (EvidenceFile file : Stream.concat(photo.stream(), pdf.stream()).toList()) {
                uploaded.add(evidenceStorage.uploadAdv(groupId, weekId, file));
            }
            return writer.save(admin, permissions, groupId, weekId, request, uploaded);
        } catch (RuntimeException e) {
            evidenceStorage.deleteQuietly(uploaded);
            throw e;
        }
    }

    /** 요청만으로 보는 400 {@code INVALID_INPUT_VALUE}: {@code version} 필드 누락, 같은 등록 중복, HOST가 고를 수 없는 상태. */
    private static void validate(AdvLeaderSubmissionRequest request) {
        if (!request.getVersion().isPresent()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Set<Long> seen = new HashSet<>();
        for (AdvLeaderSubmissionRequest.Item item : request.getItems()) {
            if (!seen.add(item.getEnrollmentId()) || !AdvWeekState.LEADER_STATUSES.contains(item.getStatus())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }
}
