package com.tmw.backend.common.etag;

import java.lang.reflect.Method;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice
public class ETagResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(
            @NonNull MethodParameter returnType,
            @NonNull Class<? extends HttpMessageConverter<?>> converterType
    ) {
        return true;
    }

    @Override
    @Nullable
    public Object beforeBodyWrite(
            @Nullable Object body,
            @NonNull MethodParameter returnType,
            @NonNull MediaType selectedContentType,
            @NonNull Class<? extends HttpMessageConverter<?>> selectedConverterType,
            @NonNull ServerHttpRequest request,
            @NonNull ServerHttpResponse response
    ) {
        if (body == null || response.getHeaders().containsHeader(HttpHeaders.ETAG)) {
            return body;
        }

        Long version = extractVersion(body);
        if (version != null) {
            response.getHeaders().set(HttpHeaders.ETAG, IfMatchInterceptor.formatETag(version));
        }
        return body;
    }

    private Long extractVersion(Object body) {
        if (body instanceof VersionedResource resource) {
            return resource.getVersion();
        }

        try {
            Method versionMethod = findVersionMethod(body.getClass());
            if (versionMethod != null) {
                Object val = versionMethod.invoke(body);
                if (val instanceof Number num) {
                    return num.longValue();
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
    }

    private Method findVersionMethod(Class<?> clazz) {
        try {
            return clazz.getMethod("version");
        } catch (NoSuchMethodException ignored) {
            try {
                return clazz.getMethod("getVersion");
            } catch (NoSuchMethodException ignoredAgain) {
                return null;
            }
        }
    }
}