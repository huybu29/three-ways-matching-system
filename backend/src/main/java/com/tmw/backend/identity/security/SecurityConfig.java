package com.tmw.backend.identity.security;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.tmw.backend.common.filter.IdempotencyFilter;
import com.tmw.backend.common.filter.TraceIdFilter;
import com.tmw.backend.common.security.CurrentActorProvider;
import com.tmw.backend.identity.api.AuthenticatedUser;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final TraceIdFilter traceIdFilter;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final IdempotencyFilter idempotencyFilter;
    private final HandlerExceptionResolver exceptionResolver;
    private final List<String> allowedOrigins;

    public SecurityConfig(
            TraceIdFilter traceIdFilter,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            IdempotencyFilter idempotencyFilter,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
            @Value("${app.cors.allowed-origins:http://localhost:3000}") List<String> allowedOrigins
    ) {
        this.traceIdFilter = traceIdFilter;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.idempotencyFilter = idempotencyFilter;
        this.exceptionResolver = exceptionResolver;
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(Customizer.withDefaults())
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
            .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
            .requestMatchers(HttpMethod.POST, "/auth/login", "/v1/auth/login", "/api/auth/login", "/api/v1/auth/login").permitAll()
            .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
            .requestMatchers(HttpMethod.GET, "/actuator/info", "/actuator/metrics", "/actuator/metrics/**").hasAnyRole("ADMIN", "AUDITOR")

            // Suppliers
            .requestMatchers(HttpMethod.POST, "/api/suppliers").hasRole("ADMIN")
            .requestMatchers(HttpMethod.PUT, "/api/suppliers/*").hasRole("ADMIN")
            .requestMatchers(HttpMethod.PATCH, "/api/suppliers/*").hasRole("ADMIN")

            // Purchase Orders
            .requestMatchers(HttpMethod.POST, "/api/purchase-orders").hasAnyRole("ADMIN", "BUYER", "MATCHER")
            .requestMatchers(HttpMethod.POST, "/api/goods-receipts").hasAnyRole("ADMIN", "BUYER", "MATCHER")
            // Goods Receipts — chưa có trong đoạn bạn dán, kiểm tra dòng x-roles rồi điền vào đây trước khi chạy test

            // Invoices & Matching
            .requestMatchers(HttpMethod.POST, "/api/invoices").hasAnyRole("ADMIN", "ACCOUNTANT", "MATCHER")
            .requestMatchers(HttpMethod.POST, "/api/invoices/*/void").hasAnyRole("ADMIN", "ACCOUNTANT", "APPROVER")
            .requestMatchers(HttpMethod.POST, "/api/invoices/*/match-runs").hasRole("MATCHER")
            .requestMatchers(HttpMethod.POST, "/api/matches").hasRole("MATCHER")
            .requestMatchers(HttpMethod.POST, "/api/matches/*/cancel").hasAnyRole("MATCHER", "APPROVER")
            .requestMatchers(HttpMethod.POST, "/api/matches/*/approve").hasRole("APPROVER")
            .requestMatchers(HttpMethod.POST, "/api/matches/*/reject").hasRole("APPROVER")
            .requestMatchers(HttpMethod.POST, "/api/matches/*/post").hasAnyRole("POSTER", "ACCOUNTANT")

            // Exceptions
            .requestMatchers(HttpMethod.POST, "/api/exceptions/*/resolve").hasAnyRole("MATCHER", "APPROVER")

            // Tolerance Policies
            .requestMatchers(HttpMethod.POST, "/api/tolerance-policies").hasRole("ADMIN")
            .requestMatchers(HttpMethod.PUT, "/api/tolerance-policies/*").hasRole("ADMIN")

            // Audit Logs & Reports
            .requestMatchers(HttpMethod.GET, "/api/audit-logs").hasAnyRole("AUDITOR", "ADMIN")
            .requestMatchers(HttpMethod.GET, "/api/reports/vat-input").hasAnyRole("AUDITOR", "ADMIN", "POSTER", "ACCOUNTANT")

            .anyRequest().authenticated()
        )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                    exceptionResolver.resolveException(
                        request, response, null,
                        new InsufficientAuthenticationException("Token xác thực thiếu hoặc không hợp lệ", authException)
                    )
                )
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    exceptionResolver.resolveException(request, response, null, accessDeniedException)
                )
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(traceIdFilter, JwtAuthenticationFilter.class)
            .addFilterAfter(idempotencyFilter, AuthorizationFilter.class);

        return http.build();
    }

    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilterRegistration(TraceIdFilter filter) {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<IdempotencyFilter> idempotencyFilterRegistration(IdempotencyFilter filter) {
        FilterRegistrationBean<IdempotencyFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public CurrentActorProvider currentActorProvider() {
        return () -> {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
                return user.id().toString();
            }
            return (auth != null && auth.getName() != null) ? auth.getName() : "ANONYMOUS";
        };
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "If-Match", "X-Trace-Id"));
        config.setExposedHeaders(List.of("ETag", "Retry-After", "X-Trace-Id", "X-Idempotency-Replayed"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}