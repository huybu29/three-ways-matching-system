package com.tmw.backend.goodsreceipt.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateGoodsReceiptRequest(
        @NotBlank(message = "Số phiếu nhập kho (grn_number) không được để trống")
        @Size(max = 50, message = "Số phiếu nhập kho tối đa 50 ký tự")
        @JsonProperty("grn_number")
        String grnNumber,

        @NotNull(message = "Đơn đặt hàng (purchase_order_id) không được để trống")
        @JsonProperty("purchase_order_id")
        UUID purchaseOrderId,

        @NotNull(message = "Ngày nhập kho (received_date) không được để trống")
        @JsonProperty("received_date")
        LocalDate receivedDate,

        @Size(max = 500, message = "Ghi chú tối đa 500 ký tự")
        String notes,

        @NotEmpty(message = "Phiếu nhập kho phải có ít nhất 1 dòng hàng")
        @Valid
        List<GoodsReceiptLineRequest> lines
) {
}