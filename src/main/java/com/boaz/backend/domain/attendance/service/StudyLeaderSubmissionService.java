package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.service.EvidenceFilePolicy.EvidenceFile;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * HOST 스터디 회차 제출·재제출(ATT-71). ADV 제출({@link AdvLeaderSubmissionService})처럼 파일 업로드를 DB 트랜잭션과 나눈다: 요청만
 * 보는 400 → 잠금 없는 사전 검사 → S3 업로드 → 잠그고 다시 검사해 저장({@link StudyLeaderSubmissionWriter}).
 *
 * <p>트랜잭션을 열지 않는다. 다른 트랜잭션 안에서 부르면 업로드가 트랜잭션 안에서 일어나므로 그렇게 부르지 않는다.
 */
@Service
@RequiredArgsConstructor
public class StudyLeaderSubmissionService {

    private final StudyLeaderSubmissionWriter writer;
    private final SubmissionEvidenceStorage evidenceStorage;

    /**
     * @param photos {@code photo} 파트. 없으면 null
     * @param pdfs   {@code pdf} 파트. 없으면 null
     */
    public StudyLeaderSubmissionResponse submit(Admin admin, Set<Permission> permissions, Long groupId, int roundNo,
                                                StudyLeaderSubmissionRequest request, List<MultipartFile> photos,
                                                List<MultipartFile> pdfs) {
        validate(request);
        Optional<EvidenceFile> photo = EvidenceFilePolicy.single(photos, SubmissionEvidence.EvidenceType.PHOTO);
        Optional<EvidenceFile> pdf = EvidenceFilePolicy.single(pdfs, SubmissionEvidence.EvidenceType.PDF);
        writer.precheck(admin, permissions, groupId, roundNo, request, photo.isPresent(), pdf.isPresent());
        return evidenceStorage.uploadAndSave("study/" + groupId + "/" + roundNo,
                Stream.concat(photo.stream(), pdf.stream()).toList(),
                uploaded -> writer.save(admin, permissions, groupId, roundNo, request, uploaded));
    }

    /** 요청만으로 보는 400 {@code INVALID_INPUT_VALUE}: {@code version} 필드 누락, 같은 등록·출결 행 중복, 스터디에 없는 상태. */
    private static void validate(StudyLeaderSubmissionRequest request) {
        if (!request.getVersion().isPresent()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        record Slot(Long enrollmentId, StudyRow row) {
        }
        Set<Slot> seen = new HashSet<>();
        for (StudyLeaderSubmissionRequest.Item item : request.getItems()) {
            if (!seen.add(new Slot(item.getEnrollmentId(), item.getStudyRow()))
                    || !StudyBoard.ALLOWED_STATUSES.contains(item.getStatus())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }
}
