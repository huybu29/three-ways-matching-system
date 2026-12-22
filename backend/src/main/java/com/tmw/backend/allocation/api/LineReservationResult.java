package com.tmw.backend.allocation.api;

import java.math.BigDecimal;
import java.util.UUID;

public record LineReservationResult(
        UUID poLineId,
        BigDecimal requestedQty,
        BigDecimal requestedAmount,
        boolean requireGrn,
        ReservationStatus status,
        CapacitySnapshot currentCapacity,
        String reason
) {
    public boolean reserved() {
        return status == ReservationStatus.RESERVED;
    }

    public static LineReservationResult reserved(
            UUID poLineId,
            BigDecimal requestedQty,
            BigDecimal requestedAmount,
            boolean requireGrn,
            CapacitySnapshot updatedCapacity
    ) {
        return new LineReservationResult(
                poLineId,
                requestedQty,
                requestedAmount,
                requireGrn,
                ReservationStatus.RESERVED,
                updatedCapacity,
                null
        );
    }

    public static LineReservationResult exceeded(
            UUID poLineId,
            BigDecimal requestedQty,
            BigDecimal requestedAmount,
            boolean requireGrn,
            CapacitySnapshot currentCapacity,
            String reason
    ) {
        return new LineReservationResult(
                poLineId,
                requestedQty,
                requestedAmount,
                requireGrn,
                ReservationStatus.CAPACITY_EXCEEDED,
                currentCapacity,
                reason
        );
    }

    public static LineReservationResult notFound(
            UUID poLineId,
            BigDecimal requestedQty,
            BigDecimal requestedAmount,
            boolean requireGrn
    ) {
        return new LineReservationResult(
                poLineId,
                requestedQty,
                requestedAmount,
                requireGrn,
                ReservationStatus.NOT_FOUND,
                null,
                "Không tìm thấy dữ liệu hạn mức cho PO line: " + poLineId
        );
    }
}