package com.tmw.backend.goodsreceipt.dto;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record GoodsReceiptLineRequest(
        @NotNull(message = "Dòng đơn hàng (po_line_id) không được để trống")
        @JsonProperty("po_line_id")
        UUID poLineId,

        @NotNull(message = "Số lượng nhập kho (received_qty) không được để trống")
        @DecimalMin(value = "0.0001", message = "Số lượng nhập kho (received_qty) phải lớn hơn 0")
        @JsonProperty("received_qty")
        BigDecimal receivedQty,

        @Size(max = 500, message = "Ghi chú dòng nhập kho tối đa 500 ký tự")
        String notes
) {
}