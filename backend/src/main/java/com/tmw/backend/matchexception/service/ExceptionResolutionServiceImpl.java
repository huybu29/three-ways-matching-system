package com.tmw.backend.matchexception.service;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matching.api.MatchRematchApi;
import com.tmw.backend.matching.api.ToleranceOverrideRecorder;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ExceptionResolutionServiceImpl {
    private final MatchRematchApi matchRematchApi;
    public enum ResolutionAction {
        OVERRIDE_TOLERANCE,
        REQUEST_CREDIT_NOTE,
        REQUEST_GRN,
        REMATCH,
        DISMISS
    }

    private static final Set<ExceptionType> VARIANCE_TYPES = EnumSet.of(
            ExceptionType.QTY_VARIANCE, ExceptionType.PRICE_VARIANCE, ExceptionType.AMOUNT_VARIANCE
    );

    private final ExceptionFactoryService exceptionFactoryService;
    private final MatchExceptionRepository repository;
    private final ToleranceOverrideRecorder toleranceOverrideRecorder;
    // Inject thêm MatchRematchApi sau khi bổ sung hàm rematch(UUID invoiceId, String reason) ở BE-5

    @Transactional
    @Audited(action = "RESOLVE_EXCEPTION", entityType = "MATCH_EXCEPTION", entityId = "#exceptionId")
    public MatchExceptionDto resolve(
            UUID exceptionId,
            ResolutionAction action,
            String note,
            UUID actorId
    ) {
        if (action == null || actorId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu action hoặc actorId khi xử lý ngoại lệ");
        }
        boolean reasonRequired = (action == ResolutionAction.OVERRIDE_TOLERANCE
                || action == ResolutionAction.DISMISS);
        if (reasonRequired && (note == null || note.isBlank())) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Bắt buộc nhập lý do cho hành động " + action
            );
        }

        MatchException ex = repository.findById(exceptionId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND, "Không tìm thấy ngoại lệ: " + exceptionId
                ));

        IfMatchContext.verifyVersion(ex.getVersion());
        if (ex.getStatus() != ExceptionStatus.OPEN) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Ngoại lệ không còn ở trạng thái OPEN: " + ex.getStatus()
            );
        }

        AuditContextHolder.setManualBeforeSnapshot(snapshotOf(ex));
        String effectiveNote = (note == null || note.isBlank()) ? "Action: " + action : note.trim();

        switch (action) {
            case OVERRIDE_TOLERANCE -> {
                if (ex.getMatchId() == null) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngoại lệ chưa gắn matchId để override dung sai");
                }
                toleranceOverrideRecorder.recordOverride(ex.getMatchId(), ex.getInvoiceLineId(), actorId, effectiveNote);
                ex.waive(actorId, effectiveNote);
                if (VARIANCE_TYPES.contains(ex.getExceptionType())) {
                    // Dung sai được ghi nhận cho cả dòng, nên các ngoại lệ lệch SL/giá/thành tiền cùng dòng đóng theo
                    exceptionFactoryService.waiveOpenExceptions(
                            findSiblingVarianceIds(ex), actorId, effectiveNote
                    );
                }
            }
            case REQUEST_CREDIT_NOTE -> {
                Map<String, Object> nextDetails = mergeActionDetails(ex.getDetails(), action.name(), false);
                ex.refreshOpenContext(ex.getMatchId(), ex.getMessage(), nextDetails);
                ex.resolve(actorId, effectiveNote);
            }
            case REQUEST_GRN -> {
                Map<String, Object> nextDetails = mergeActionDetails(ex.getDetails(), action.name(), false);
                ex.refreshOpenContext(ex.getMatchId(), ex.getMessage(), nextDetails);
                // Giữ OPEN để listener GoodsReceiptCreated cập nhật rematch_recommended = true khi có GRN mới
            }
            case REMATCH -> {
            
                ex.resolve(actorId, effectiveNote);
                repository.saveAndFlush(ex);
                matchRematchApi.rematch(ex.getInvoiceId(), actorId, effectiveNote);
                return ex.toDto();
            }
            case DISMISS -> ex.dismiss(actorId, effectiveNote);
        }

        MatchException saved = repository.saveAndFlush(ex);
        return saved.toDto();
    }

    private List<UUID> findSiblingVarianceIds(MatchException ex) {
        return repository.findAllByMatchIdAndStatus(ex.getMatchId(), ExceptionStatus.OPEN).stream()
                .filter(other -> !other.getId().equals(ex.getId()))
                .filter(other -> VARIANCE_TYPES.contains(other.getExceptionType()))
                .filter(other -> ex.getInvoiceLineId() == null
                        || ex.getInvoiceLineId().equals(other.getInvoiceLineId()))
                .map(MatchException::getId)
                .toList();
    }

    private static Map<String, Object> mergeActionDetails(
            Map<String, Object> current, String actionName, boolean rematchRecommended
    ) {
        Map<String, Object> next = current == null ? new LinkedHashMap<>() : new LinkedHashMap<>(current);
        next.put("requested_action", actionName);
        next.put("rematch_recommended", rematchRecommended);
        return next;
    }

    private static Map<String, Object> snapshotOf(MatchException ex) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", ex.getId());
        map.put("status", ex.getStatus().name());
        map.put("exceptionType", ex.getExceptionType().name());
        map.put("details", ex.getDetails());
        map.put("resolutionNote", ex.getResolutionNote());
        return map;
    }
}