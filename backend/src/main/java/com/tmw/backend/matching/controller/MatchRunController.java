package com.tmw.backend.matching.controller;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.run.MatchRunResult;
import com.tmw.backend.matching.run.MatchRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Auto-Match một hóa đơn (BE-5, giai đoạn 3).
 *
 * <p>POST cần header Idempotency-Key (IdempotencyFilter của BE-1): gửi lại cùng key trả lại cùng kết quả,
 * không chạy đối chiếu lần hai.</p>
 *
 * <ul>
 *   <li>201 – đã chạy; body cho biết đề xuất AUTO (nếu có), ngoại lệ và trạng thái hóa đơn mới.</li>
 *   <li>409 – hóa đơn đang được chạy ở request khác (khóa NOWAIT), đã có đề xuất PROPOSED/APPROVED,
 *       hoặc hóa đơn không ở trạng thái RECEIVED.</li>
 *   <li>404 – không tìm thấy hóa đơn. 422 – hóa đơn không còn dòng cần đối chiếu.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
public class MatchRunController {

    private final MatchRunService matchRunService;

    @PostMapping("/{invoiceId}/match-runs")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER')")
    public ResponseEntity<MatchRunResponse> run(@PathVariable UUID invoiceId) {
        MatchRunResult result = matchRunService.run(invoiceId, requireCurrentUserId());
        MatchProposalResponse match = result.match() == null ? null : MatchProposalResponse.from(result.match());
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.CREATED);
        if (match != null && match.toEtag() != null) {
            builder.eTag(match.toEtag());
        }
        return builder.body(new MatchRunResponse(
                result.invoiceId(),
                result.invoiceStatus(),
                result.grnRequired(),
                match,
                result.exceptions()
        ));
    }

    public record MatchRunResponse(
            UUID invoiceId,
            InvoiceStatus invoiceStatus,
            boolean grnRequired,
            MatchProposalResponse match,
            List<MatchExceptionDto> exceptions
    ) {
    }

    private static UUID requireCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user && user.id() != null) {
            return user.id();
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED,
                "Không tìm thấy thông tin người dùng đang đăng nhập để chạy đối chiếu");
    }
}
