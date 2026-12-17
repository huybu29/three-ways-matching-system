package com.tmw.backend.common.filter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.error.ProblemDetailResponse;
import com.tmw.backend.common.filter.IdempotencyStore.IdempotencyRecord;
import com.tmw.backend.common.security.CurrentActorProvider;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class IdempotencyFilter extends OncePerRequestFilter {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final int MAX_KEY_LENGTH = 128;
    private static final int RETRY_AFTER_SECONDS = 2;
    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final List<String> REPLAYED_HEADERS = List.of("ETag", "Location", "X-Trace-Id");

    private final IdempotencyStore store;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<CurrentActorProvider> actorProvider;
    private final boolean requireOnPost;

    public IdempotencyFilter(
            IdempotencyStore store,
            ObjectMapper objectMapper,
            ObjectProvider<CurrentActorProvider> actorProvider,
            @Value("${app.idempotency.require-on-post:true}") boolean requireOnPost
    ) {
        this.store = store;
        this.objectMapper = objectMapper;
        this.actorProvider = actorProvider;
        this.requireOnPost = requireOnPost;
    }

    public record CachedHttpResponse(
            int status,
            String contentType,
            Map<String, String> headers,
            String bodyBase64
    ) {}

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String method = request.getMethod();
        if (!MUTATING_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return true;
        }
        String path = request.getRequestURI();
        return path.startsWith("/auth/")
                || path.startsWith("/v1/auth/")
                || path.startsWith("/api/auth/")
                || path.startsWith("/api/v1/auth/")
                || path.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        String rawKey = request.getHeader(IDEMPOTENCY_KEY_HEADER);
        boolean isPost = "POST".equalsIgnoreCase(request.getMethod());

        if (!StringUtils.hasText(rawKey)) {
            if (isPost && requireOnPost) {
                writeProblem(
                        request,
                        response,
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_ERROR",
                        "Thiếu header Idempotency-Key",
                        "Header Idempotency-Key là bắt buộc cho yêu cầu POST."
                );
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        String idempotencyKey = rawKey.trim();
        if (idempotencyKey.length() > MAX_KEY_LENGTH) {
            writeProblem(
                    request,
                    response,
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR",
                    "Idempotency-Key không hợp lệ",
                    "Độ dài Idempotency-Key không được vượt quá " + MAX_KEY_LENGTH + " ký tự."
            );
            return;
        }

        CachedBodyHttpServletRequest cachedRequest = new CachedBodyHttpServletRequest(request);
        String actor = resolveActor();
        String requestHash = computeRequestHash(cachedRequest);
        Instant now = Instant.now();

        boolean acquired = store.tryAcquire(idempotencyKey, actor, requestHash, now);
        if (!acquired) {
            IdempotencyRecord existing = store.find(idempotencyKey, actor).orElse(null);
            // Nếu bản ghi cũ đã quá 24h nhưng job dọn chưa chạy tới, thu hồi và thử chiếm quyền lại 1 lần
            if (existing != null && existing.isExpired(now)) {
                store.deleteExpiredRecord(idempotencyKey, actor, now.minus(IdempotencyStore.RETENTION_TTL));
                acquired = store.tryAcquire(idempotencyKey, actor, requestHash, now);
                if (acquired) {
                    executeAndPersist(cachedRequest, response, filterChain, idempotencyKey, actor);
                    return;
                }
                existing = store.find(idempotencyKey, actor).orElse(null);
            }

            handleExistingRecord(cachedRequest, response, existing, requestHash);
            return;
        }

        executeAndPersist(cachedRequest, response, filterChain, idempotencyKey, actor);
    }

    private void executeAndPersist(
            CachedBodyHttpServletRequest cachedRequest,
            HttpServletResponse response,
            FilterChain filterChain,
            String idempotencyKey,
            String actor
    ) throws ServletException, IOException {
        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(cachedRequest, responseWrapper);

            int status = responseWrapper.getStatus();
            if (status >= 500) {
                // Lỗi hệ thống tạm thời: xóa bản ghi IN_PROGRESS để client có thể retry an toàn
                store.releaseInProgress(idempotencyKey, actor);
            } else {
                Map<String, String> headersToSave = new LinkedHashMap<>();
                for (String headerName : REPLAYED_HEADERS) {
                    String headerVal = responseWrapper.getHeader(headerName);
                    if (headerVal != null) {
                        headersToSave.put(headerName, headerVal);
                    }
                }
                CachedHttpResponse cachedResponse = new CachedHttpResponse(
                        status,
                        responseWrapper.getContentType(),
                        headersToSave,
                        Base64.getEncoder().encodeToString(responseWrapper.getContentAsByteArray())
                );
                store.markCompleted(idempotencyKey, actor, objectMapper.writeValueAsString(cachedResponse));
            }
            responseWrapper.copyBodyToResponse();
        } catch (Exception ex) {
            store.releaseInProgress(idempotencyKey, actor);
            throw ex;
        }
    }

    private void handleExistingRecord(
            HttpServletRequest request,
            HttpServletResponse response,
            IdempotencyRecord existing,
            String currentRequestHash
    ) throws IOException {
        if (existing == null) {
            // Bản ghi vừa bị rollback do request trước gặp lỗi 5xx -> báo client thử lại
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
            writeProblem(
                    request,
                    response,
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_IN_PROGRESS",
                    "Yêu cầu trùng khóa đang được xử lý hoặc vừa hủy bỏ",
                    "Vui lòng thử lại yêu cầu sau " + RETRY_AFTER_SECONDS + " giây."
            );
            return;
        }

        if (!existing.requestHash().equals(currentRequestHash)) {
            ErrorCode err = ErrorCode.IDEMPOTENCY_KEY_REUSED;
            writeProblem(
                    request,
                    response,
                    err.getStatus(),
                    err.getCode(),
                    err.getDefaultTitle(),
                    "Idempotency-Key này đã được sử dụng với nội dung yêu cầu (payload/endpoint) khác."
            );
            return;
        }

        if (IdempotencyStore.STATUS_IN_PROGRESS.equals(existing.status())) {
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
            writeProblem(
                    request,
                    response,
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_IN_PROGRESS",
                    "Yêu cầu đang được xử lý",
                    "Yêu cầu có cùng Idempotency-Key đang được xử lý. Vui lòng thử lại sau "
                            + RETRY_AFTER_SECONDS + " giây."
            );
            return;
        }

        // Trạng thái COMPLETED & trùng request_hash -> Phát lại phản hồi cũ
        replayResponse(response, existing.responseJson());
    }

    private void replayResponse(HttpServletResponse response, String responseJson) throws IOException {
        CachedHttpResponse cached = objectMapper.readValue(responseJson, CachedHttpResponse.class);
        response.setStatus(cached.status());
        if (StringUtils.hasText(cached.contentType())) {
            response.setContentType(cached.contentType());
        }
        if (cached.headers() != null) {
            cached.headers().forEach(response::setHeader);
        }
        response.setHeader("X-Idempotency-Replayed", "true");

        if (StringUtils.hasText(cached.bodyBase64())) {
            byte[] bodyBytes = Base64.getDecoder().decode(cached.bodyBase64());
            response.setContentLength(bodyBytes.length);
            response.getOutputStream().write(bodyBytes);
        }
    }

    private String resolveActor() {
        CurrentActorProvider customProvider = actorProvider.getIfAvailable();
        if (customProvider != null) {
            String resolved = customProvider.getCurrentActor();
            if (StringUtils.hasText(resolved)) {
                return truncateActor(resolved);
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && StringUtils.hasText(auth.getName())) {
            return truncateActor(auth.getName());
        }
        return "ANONYMOUS";
    }

    private String truncateActor(String actor) {
        return actor.length() > 100 ? actor.substring(0, 100) : actor;
    }

    private String computeRequestHash(CachedBodyHttpServletRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(request.getMethod().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update(request.getRequestURI().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            String query = request.getQueryString();
            if (query != null) {
                digest.update(query.getBytes(StandardCharsets.UTF_8));
            }
            digest.update((byte) '\n');
            digest.update(request.getCachedBody());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    private void writeProblem(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String code,
            String title,
            String detail
    ) throws IOException {
        String traceId = MDC.get("traceId");
        if (!StringUtils.hasText(traceId)) {
            String headerId = request.getHeader("X-Trace-Id");
            traceId = StringUtils.hasText(headerId) ? headerId : UUID.randomUUID().toString();
        }

        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type("https://api.example.com/errors/" + code.toLowerCase(Locale.ROOT).replace('_', '-'))
                .title(title)
                .status(status.value())
                .code(code)
                .detail(detail)
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(problem));
    }
}