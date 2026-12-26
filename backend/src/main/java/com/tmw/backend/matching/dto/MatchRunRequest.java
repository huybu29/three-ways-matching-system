package com.tmw.backend.matching.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Tùy chọn khi chạy đối chiếu tự động; bỏ trống toàn bộ thì hệ thống tự chọn chính sách và PO.
 *
 * @param policyId       chính sách dung sai muốn áp dụng, chỉ nhận chính sách không lỏng hơn mức tự chọn
 * @param candidatePoIds chỉ tìm ứng viên trong các PO này, theo đúng thứ tự ưu tiên đã cho
 */
public record MatchRunRequest(
        @JsonProperty("policy_id")
        UUID policyId,

        @JsonProperty("candidate_po_ids")
        @Size(max = 20, message = "Chỉ được chọn tối đa 20 PO ứng viên (candidate_po_ids)")
        List<@NotNull(message = "candidate_po_ids không được chứa giá trị rỗng") UUID> candidatePoIds
) {
    public static final MatchRunRequest AUTOMATIC = new MatchRunRequest(null, List.of());

    public MatchRunRequest {
        candidatePoIds = candidatePoIds == null ? List.of() : candidatePoIds.stream().distinct().toList();
    }
}
