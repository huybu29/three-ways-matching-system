package com.tmw.backend.matchexception.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class ExceptionDetailsStandard {

    private ExceptionDetailsStandard() {
    }

    public static Map<String, Object> varianceDetails(
            String dimension,
            BigDecimal expectedValue,
            BigDecimal actualValue,
            BigDecimal varianceAbs,
            BigDecimal variancePct,
            BigDecimal toleranceThreshold,
            UUID tolerancePolicyId
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "TOLERANCE_VARIANCE");
        details.put("dimension", dimension);
        details.put("expected_value", scale4(expectedValue));
        details.put("actual_value", scale4(actualValue));
        details.put("variance_abs", scale4(varianceAbs));
        details.put("variance_pct", scale4(variancePct));
        details.put("tolerance_threshold", scale4(toleranceThreshold));
        if (tolerancePolicyId != null) {
            details.put("tolerance_policy_id", tolerancePolicyId.toString());
        }
        return details;
    }

    public static Map<String, Object> missingPoDetails(
            UUID supplierId,
            String invoiceNumber,
            String itemCode,
            BigDecimal invoiceQty
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "MISSING_DOCUMENT");
        details.put("missing_document_type", "PURCHASE_ORDER");
        if (supplierId != null) {
            details.put("supplier_id", supplierId.toString());
        }
        if (invoiceNumber != null) {
            details.put("invoice_number", invoiceNumber);
        }
        if (itemCode != null) {
            details.put("item_code", itemCode);
        }
        if (invoiceQty != null) {
            details.put("invoice_qty", scale4(invoiceQty));
        }
        return details;
    }

    public static Map<String, Object> missingGrnDetails(
            UUID poId,
            UUID poLineId,
            BigDecimal requiredQty,
            BigDecimal receivedQty,
            BigDecimal availableGrnQty
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "MISSING_DOCUMENT");
        details.put("missing_document_type", "GOODS_RECEIPT");
        if (poId != null) {
            details.put("po_id", poId.toString());
        }
        if (poLineId != null) {
            details.put("po_line_id", poLineId.toString());
        }
        details.put("required_qty", scale4(requiredQty));
        details.put("received_qty", scale4(receivedQty));
        details.put("available_grn_qty", scale4(availableGrnQty));
        return details;
    }

    public static Map<String, Object> taxMismatchDetails(
            String mismatchField,
            Object expectedValue,
            Object actualValue
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "TAX_COMPLIANCE");
        details.put("mismatch_field", mismatchField);
        details.put("expected_value", expectedValue);
        details.put("actual_value", actualValue);
        return details;
    }

    private static BigDecimal scale4(BigDecimal value) {
        return value == null ? null : value.setScale(4, RoundingMode.HALF_UP);
    }
    public static Map<String, Object> capacityExceededDetails(
            UUID poId,
            UUID poLineId,
            BigDecimal availableCapacityQty,
            BigDecimal requestedQty,
            BigDecimal availableCapacityAmount,
            BigDecimal requestedAmount,
            String reason
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "CAPACITY");
        if (poId != null) {
            details.put("po_id", poId.toString());
        }
        if (poLineId != null) {
            details.put("po_line_id", poLineId.toString());
        }
        details.put("available_capacity_qty", scale4(availableCapacityQty));
        details.put("requested_qty", scale4(requestedQty));
        details.put("available_capacity_amount", scale4(availableCapacityAmount));
        details.put("requested_amount", scale4(requestedAmount));
        details.put("expected_value", scale4(availableCapacityQty));
        details.put("actual_value", scale4(requestedQty));
        if (reason != null) {
            details.put("reason", reason);
        }
        return details;
    }

    public static Map<String, Object> noCandidatePoDetails(
            UUID supplierId,
            String invoiceNumber,
            String itemCode,
            BigDecimal invoiceQty
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schema_version", "1.0");
        details.put("category", "MISSING_DOCUMENT");
        details.put("missing_document_type", "CANDIDATE_PURCHASE_ORDER");
        if (supplierId != null) {
            details.put("supplier_id", supplierId.toString());
        }
        if (invoiceNumber != null) {
            details.put("invoice_number", invoiceNumber);
        }
        if (itemCode != null) {
            details.put("item_code", itemCode);
        }
        details.put("invoice_qty", scale4(invoiceQty));
        details.put("expected_value", "MATCHING_PO");
        details.put("actual_value", "NO_PO_FOUND");
        return details;
    }
}