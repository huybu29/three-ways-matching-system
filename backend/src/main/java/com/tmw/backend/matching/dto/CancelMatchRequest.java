package com.tmw.backend.matching.dto;

import jakarta.validation.constraints.Size;

public record CancelMatchRequest(
        @Size(max = 500, message = "Lý do hủy đề xuất tối đa 500 ký tự")
        String reason
) {
}

