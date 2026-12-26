package com.tmw.backend.identity.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public record LoginResponse(
        @JsonProperty("access_token")
        String accessToken,

        /** Hệ thống chưa hỗ trợ refresh token; trường này chỉ xuất hiện khi có giá trị thật. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("refresh_token")
        String refreshToken,

        @JsonProperty("expires_in")
        long expiresIn,

        @JsonProperty("token_type")
        String tokenType,

        @JsonProperty("user")
        UserProfileResponse user
) {
    public LoginResponse(
            String accessToken,
            String refreshToken,
            long expiresIn,
            UserProfileResponse user
    ) {
        this(accessToken, refreshToken, expiresIn, "Bearer", user);
    }
}