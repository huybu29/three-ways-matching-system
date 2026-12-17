package com.tmw.backend.common.etag;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class IfMatchInterceptor implements HandlerInterceptor {

    // Hỗ trợ chuẩn HTTP ETag: "3", W/"3", hoặc 3
    private static final Pattern ETAG_VERSION_PATTERN = Pattern.compile("^(?:W/)?\"?(\\d+)\"?$");

    @Override
    public boolean preHandle(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull Object handler
    ) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        boolean requiresIfMatch = handlerMethod.hasMethodAnnotation(RequireIfMatch.class)
                || handlerMethod.getBeanType().isAnnotationPresent(RequireIfMatch.class);

        if (!requiresIfMatch) {
            return true;
        }

        String rawIfMatch = request.getHeader(HttpHeaders.IF_MATCH);
        if (!StringUtils.hasText(rawIfMatch)) {
            throw new BusinessException(
                    ErrorCode.PRECONDITION_REQUIRED,
                    "Thiếu header If-Match bắt buộc cho thao tác cập nhật."
            );
        }

        long parsedVersion = parseETagVersion(rawIfMatch.trim());
        request.setAttribute(IfMatchContext.EXPECTED_VERSION_ATTR, parsedVersion);
        return true;
    }

    public static long parseETagVersion(String rawHeader) {
        Matcher matcher = ETAG_VERSION_PATTERN.matcher(rawHeader);
        if (!matcher.matches()) {
            throw new BusinessException(
                    ErrorCode.VERSION_CONFLICT,
                    "Giá trị header If-Match không hợp lệ: " + rawHeader
            );
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException ex) {
            throw new BusinessException(
                    ErrorCode.VERSION_CONFLICT,
                    "Phiên bản trong header If-Match vượt quá giới hạn hợp lệ."
            );
        }
    }

    public static String formatETag(Long version) {
        return "\"" + version + "\"";
    }
}