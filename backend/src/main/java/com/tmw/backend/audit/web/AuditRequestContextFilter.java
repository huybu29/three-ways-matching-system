package com.tmw.backend.audit.web;

import com.tmw.backend.audit.api.AuditContext;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.common.filter.TraceIdFilter;
import com.tmw.backend.common.security.CurrentActorProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AuditRequestContextFilter extends OncePerRequestFilter {

    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    private final CurrentActorProvider currentActorProvider;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            String traceId = extractTraceId(request);
            String ipAddress = extractClientIp(request);
            UUID actorId = extractActorId();
            List<String> roles = extractActorRoles();

            response.setHeader(HEADER_REQUEST_ID, traceId);
            response.setHeader(TraceIdFilter.TRACE_ID_HEADER, traceId);
            AuditContextHolder.setContext(new AuditContext(actorId, roles, traceId, ipAddress));

            filterChain.doFilter(request, response);
        } finally {
            AuditContextHolder.clear();
        }
    }

    private static String extractTraceId(HttpServletRequest request) {
        String mdcTraceId = MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY);
        if (mdcTraceId != null && !mdcTraceId.isBlank()) {
            return mdcTraceId.trim();
        }
        String traceHeader = request.getHeader(TraceIdFilter.TRACE_ID_HEADER);
        if (traceHeader != null && !traceHeader.isBlank()) {
            return traceHeader.trim();
        }
        String header = request.getHeader(HEADER_REQUEST_ID);
        return (header != null && !header.isBlank()) ? header.trim() : UUID.randomUUID().toString();
    }

    private static String extractClientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private UUID extractActorId() {
        String raw = currentActorProvider.getCurrentActor();
        if (raw == null || raw.isBlank() || "ANONYMOUS".equalsIgnoreCase(raw)) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static List<String> extractActorRoles() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return List.of();
        }
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
    }
}