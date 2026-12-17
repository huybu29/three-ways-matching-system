package com.tmw.backend.common.etag;

import java.util.Objects;
import java.util.Optional;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;

public final class IfMatchContext {

    static final String EXPECTED_VERSION_ATTR = IfMatchContext.class.getName() + ".EXPECTED_VERSION";

    private IfMatchContext() {
    }

    public static Optional<Long> getExpectedVersion() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return Optional.empty();
        }
        Object value = attrs.getAttribute(EXPECTED_VERSION_ATTR, RequestAttributes.SCOPE_REQUEST);
        return (value instanceof Long version) ? Optional.of(version) : Optional.empty();
    }

    public static long requireExpectedVersion() {
        return getExpectedVersion().orElseThrow(() ->
                new BusinessException(ErrorCode.PRECONDITION_REQUIRED, "Thiếu header bắt buộc If-Match.")
        );
    }

   
    public static void verifyVersion(Long actualVersion) {
        long expectedVersion = requireExpectedVersion();
        if (!Objects.equals(expectedVersion, actualVersion)) {
            throw new BusinessException(
                    ErrorCode.VERSION_CONFLICT,
                    "Phiên bản tài nguyên không khớp (If-Match=" + expectedVersion + ", hiện tại=" + actualVersion + ")."
            );
        }
    }
}