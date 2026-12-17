package com.tmw.backend.invoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VoidInvoiceRequest(
        @NotBlank(message = "Bắt buộc nhập lý do hủy hóa đơn (reason)")
        @Size(max = 500, message = "Lý do hủy tối đa 500 ký tự")
        String reason
) {
}