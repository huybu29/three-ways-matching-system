package com.tmw.backend.common.error;

import com.tmw.backend.common.filter.TraceIdFilter;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PessimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;
    private static final String ERROR_TYPE_BASE = "https://api.example.com/errors/";

    private static final String SQLSTATE_LOCK_NOT_AVAILABLE = "55P03";
    private static final String SQLSTATE_DEADLOCK_DETECTED = "40P01";
    private static final String SQLSTATE_SERIALIZATION_FAILURE = "40001";
    private static final String SQLSTATE_QUERY_CANCELED = "57014";
    private static final String SQLSTATE_UNIQUE_VIOLATION = "23505";

    private static final String INVOICE_NATURAL_KEY_INDEX = "uq_invoice_active_natural_key";
    private static final String ACTIVE_MATCH_INDEX = "uq_match_one_active_per_invoice";

    private static final int RETRY_AFTER_DEADLOCK_SECONDS = 1;
    private static final int RETRY_AFTER_LOCK_SECONDS = 2;
    private static final int RETRY_AFTER_TIMEOUT_SECONDS = 3;

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ProblemDetailResponse> handleBusinessException(
            BusinessException ex, HttpServletRequest request
    ) {
        ErrorCode err = ex.getErrorCode();
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail(ex.getMessage())
                .instance(request.getRequestURI())
                .traceId(traceId)
                .errors(ex.getErrors())
                .capacity(err == ErrorCode.ALLOCATION_CAPACITY_EXCEEDED ? ex.getCapacity() : null)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetailResponse> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpServletRequest request
    ) {
        List<ProblemFieldError> fieldErrors = new ArrayList<>();

        ex.getBindingResult().getFieldErrors().forEach(err ->
                fieldErrors.add(new ProblemFieldError(
                        err.getField(),
                        err.getDefaultMessage() != null ? err.getDefaultMessage() : "Giá trị không hợp lệ"
                ))
        );

        ex.getBindingResult().getGlobalErrors().forEach(err ->
                fieldErrors.add(new ProblemFieldError(
                        err.getObjectName(),
                        err.getDefaultMessage() != null ? err.getDefaultMessage() : "Dữ liệu không hợp lệ"
                ))
        );

        return buildValidationResponse(
                "Dữ liệu đầu vào không hợp lệ. Vui lòng kiểm tra danh sách lỗi chi tiết.",
                fieldErrors,
                request
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetailResponse> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request
    ) {
        List<ProblemFieldError> fieldErrors = ex.getConstraintViolations().stream()
                .map(v -> new ProblemFieldError(
                        v.getPropertyPath().toString(),
                        v.getMessage()
                ))
                .toList();

        return buildValidationResponse("Tham số yêu cầu không hợp lệ.", fieldErrors, request);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ProblemDetailResponse> handleMalformedRequest(
            Exception ex, HttpServletRequest request
    ) {
        return buildValidationResponse("Định dạng dữ liệu hoặc kiểu tham số không hợp lệ.", null, request);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ProblemDetailResponse> handleMissingHeader(
            MissingRequestHeaderException ex, HttpServletRequest request
    ) {
        if ("If-Match".equalsIgnoreCase(ex.getHeaderName())) {
            ErrorCode err = ErrorCode.PRECONDITION_REQUIRED;
            String traceId = resolveTraceId(request);
            ProblemDetailResponse problem = ProblemDetailResponse.builder()
                    .type(buildTypeUri(err.getCode()))
                    .title(err.getDefaultTitle())
                    .status(err.getStatus().value())
                    .code(err.getCode())
                    .detail("Thiếu header bắt buộc If-Match.")
                    .instance(request.getRequestURI())
                    .traceId(traceId)
                    .build();
            return buildResponse(err.getStatus(), problem, traceId, null);
        }
        return buildValidationResponse("Thiếu header bắt buộc: " + ex.getHeaderName(), null, request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ProblemDetailResponse> handleMissingParameter(
            MissingServletRequestParameterException ex, HttpServletRequest request
    ) {
        return buildValidationResponse(
                "Thiếu tham số bắt buộc: " + ex.getParameterName(),
                List.of(new ProblemFieldError(ex.getParameterName(), "Tham số bắt buộc")),
                request
        );
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, OptimisticLockException.class})
    public ResponseEntity<ProblemDetailResponse> handleOptimisticLock(
            Exception ex, HttpServletRequest request
    ) {
        ErrorCode err = ErrorCode.VERSION_CONFLICT;
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail("Phiên bản tài nguyên đã thay đổi. Vui lòng tải lại dữ liệu mới nhất và thử lại.")
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    @ExceptionHandler({
            PessimisticLockingFailureException.class,
            PessimisticLockException.class,
            LockTimeoutException.class,
            QueryTimeoutException.class
    })
    public ResponseEntity<ProblemDetailResponse> handlePessimisticLockOrTimeout(
            Exception ex, HttpServletRequest request
    ) {
        ResponseEntity<ProblemDetailResponse> mappedBySqlState = mapBySqlStateIfMatched(ex, request);
        if (mappedBySqlState != null) {
            return mappedBySqlState;
        }

        if (ex instanceof QueryTimeoutException) {
            return buildLockErrorResponse(
                    ErrorCode.DATABASE_TIMEOUT,
                    "Truy vấn cơ sở dữ liệu vượt quá thời gian cho phép. Vui lòng thử lại sau.",
                    RETRY_AFTER_TIMEOUT_SECONDS,
                    null,
                    ex,
                    request
            );
        }

        return buildLockErrorResponse(
                ErrorCode.LOCK_CONFLICT,
                "Tài nguyên đang được xử lý bởi giao dịch khác hoặc hết thời gian chờ khóa. Vui lòng thử lại.",
                RETRY_AFTER_LOCK_SECONDS,
                null,
                ex,
                request
        );
    }

    @ExceptionHandler({CannotGetJdbcConnectionException.class, CannotCreateTransactionException.class})
    public ResponseEntity<ProblemDetailResponse> handleConnectionPoolExhausted(
            Exception ex, HttpServletRequest request
    ) {
        return buildLockErrorResponse(
                ErrorCode.DATABASE_TIMEOUT,
                "Hệ thống tạm thời quá tải kết nối cơ sở dữ liệu. Vui lòng thử lại sau.",
                RETRY_AFTER_TIMEOUT_SECONDS,
                findPostgresSqlState(ex),
                ex,
                request
        );
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetailResponse> handleNotFound(
            NoResourceFoundException ex, HttpServletRequest request
    ) {
        ErrorCode err = ErrorCode.NOT_FOUND;
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail("Không tìm thấy tài nguyên yêu cầu.")
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetailResponse> handleAuthenticationException(
            AuthenticationException ex, HttpServletRequest request
    ) {
        ErrorCode err = ErrorCode.UNAUTHORIZED;
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail(ex.getMessage())
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    @ExceptionHandler({AccessDeniedException.class, DisabledException.class})
    public ResponseEntity<ProblemDetailResponse> handleAccessDeniedException(
            RuntimeException ex, HttpServletRequest request
    ) {
        ErrorCode err = ErrorCode.FORBIDDEN;
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail(ex.getMessage())
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetailResponse> handleUncaughtException(
            Exception ex, HttpServletRequest request
    ) {
        ResponseEntity<ProblemDetailResponse> mappedLockError = mapBySqlStateIfMatched(ex, request);
        if (mappedLockError != null) {
            return mappedLockError;
        }
        ResponseEntity<ProblemDetailResponse> mappedDuplicate = mapUniqueViolationIfMatched(ex, request);
        if (mappedDuplicate != null) {
            return mappedDuplicate;
        }
        // Lỗi phía client do Spring MVC phát hiện (sai method, sai Content-Type...) giữ nguyên mã 4xx
        if (ex instanceof ErrorResponse springError && springError.getStatusCode().is4xxClientError()) {
            return buildSpringClientError(springError, request);
        }

        String traceId = resolveTraceId(request);
        log.error("Unhandled exception [traceId={}, uri={}]", traceId, request.getRequestURI(), ex);

        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(ERROR_TYPE_BASE + "internal-server-error")
                .title("Internal Server Error")
                .status(HttpStatus.INTERNAL_SERVER_ERROR.value())
                .code("INTERNAL_SERVER_ERROR")
                .detail("Đã xảy ra lỗi hệ thống. Vui lòng cung cấp trace_id cho bộ phận kỹ thuật.")
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, problem, traceId, null);
    }

    /**
     * Hai request trùng gửi đồng thời cùng qua được bước kiểm tra ở tầng ứng dụng, request đến sau
     * bị ràng buộc UNIQUE của DB chặn: đây là xung đột dữ liệu (409), không phải lỗi hệ thống.
     */
    private ResponseEntity<ProblemDetailResponse> mapUniqueViolationIfMatched(
            Throwable ex, HttpServletRequest request
    ) {
        SQLException sqlException = findSqlException(ex);
        if (sqlException == null || !SQLSTATE_UNIQUE_VIOLATION.equals(sqlException.getSQLState())) {
            return null;
        }
        String message = String.valueOf(sqlException.getMessage());
        BusinessException mapped;
        if (message.contains(INVOICE_NATURAL_KEY_INDEX)) {
            mapped = new BusinessException(
                    ErrorCode.DUPLICATE_INVOICE,
                    "Hóa đơn trùng lặp: mã số thuế, ký hiệu và số hóa đơn đã tồn tại trong hệ thống"
            );
        } else if (message.contains(ACTIVE_MATCH_INDEX)) {
            mapped = new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Hóa đơn đã có một đối chiếu đang hoạt động"
            );
        } else {
            mapped = new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Dữ liệu vừa gửi trùng với một bản ghi đã tồn tại"
            );
        }
        log.warn("Unique violation mapped [traceId={}, uri={}, code={}]: {}",
                resolveTraceId(request), request.getRequestURI(), mapped.getErrorCode().getCode(), message);
        return handleBusinessException(mapped, request);
    }

    private ResponseEntity<ProblemDetailResponse> buildSpringClientError(
            ErrorResponse springError, HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.valueOf(springError.getStatusCode().value());
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(status.name()))
                .title(status.getReasonPhrase())
                .status(status.value())
                .code(status.name())
                .detail(springError.getBody().getDetail())
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return ResponseEntity.status(status)
                .headers(springError.getHeaders())
                .contentType(PROBLEM_JSON)
                .header(TraceIdFilter.TRACE_ID_HEADER, traceId)
                .body(problem);
    }

    private ResponseEntity<ProblemDetailResponse> mapBySqlStateIfMatched(Throwable ex, HttpServletRequest request) {
        String sqlState = findPostgresSqlState(ex);
        if (sqlState == null) {
            return null;
        }
        return switch (sqlState) {
            case SQLSTATE_LOCK_NOT_AVAILABLE -> buildLockErrorResponse(
                    ErrorCode.LOCK_CONFLICT,
                    "Tài nguyên đang bị khóa bởi giao dịch khác. Vui lòng thử lại sau giây lát.",
                    RETRY_AFTER_LOCK_SECONDS,
                    sqlState,
                    ex,
                    request
            );
            case SQLSTATE_DEADLOCK_DETECTED, SQLSTATE_SERIALIZATION_FAILURE -> buildLockErrorResponse(
                    ErrorCode.DEADLOCK_DETECTED,
                    "Xung đột giao dịch đồng thời trên dữ liệu. Vui lòng gửi lại yêu cầu.",
                    RETRY_AFTER_DEADLOCK_SECONDS,
                    sqlState,
                    ex,
                    request
            );
            case SQLSTATE_QUERY_CANCELED -> buildLockErrorResponse(
                    ErrorCode.DATABASE_TIMEOUT,
                    "Thao tác cơ sở dữ liệu vượt quá giới hạn thời gian xử lý. Vui lòng thử lại sau.",
                    RETRY_AFTER_TIMEOUT_SECONDS,
                    sqlState,
                    ex,
                    request
            );
            default -> null;
        };
    }

    private ResponseEntity<ProblemDetailResponse> buildLockErrorResponse(
            ErrorCode err,
            String detail,
            int retryAfterSeconds,
            String sqlState,
            Throwable ex,
            HttpServletRequest request
    ) {
        String traceId = resolveTraceId(request);
        log.warn("Database lock/timeout mapped [traceId={}, uri={}, sqlState={}, exception={}, code={}, status={}]",
                traceId, request.getRequestURI(), sqlState, ex.getClass().getSimpleName(),
                err.getCode(), err.getStatus().value());

        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail(detail)
                .instance(request.getRequestURI())
                .traceId(traceId)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, retryAfterSeconds);
    }

    private String findPostgresSqlState(Throwable throwable) {
        SQLException sqlException = findSqlException(throwable);
        return sqlException != null ? sqlException.getSQLState() : null;
    }

    private SQLException findSqlException(Throwable throwable) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = throwable;
        while (current != null && visited.add(current)) {
            if (current instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                if (state != null && !state.isBlank()) {
                    return sqlEx;
                }
            }
            current = current.getCause();
        }
        return null;
    }

    private ResponseEntity<ProblemDetailResponse> buildValidationResponse(
            String detail,
            List<ProblemFieldError> fieldErrors,
            HttpServletRequest request
    ) {
        ErrorCode err = ErrorCode.VALIDATION_ERROR;
        String traceId = resolveTraceId(request);
        ProblemDetailResponse problem = ProblemDetailResponse.builder()
                .type(buildTypeUri(err.getCode()))
                .title(err.getDefaultTitle())
                .status(err.getStatus().value())
                .code(err.getCode())
                .detail(detail)
                .instance(request.getRequestURI())
                .traceId(traceId)
                .errors(fieldErrors)
                .build();

        return buildResponse(err.getStatus(), problem, traceId, null);
    }

    private ResponseEntity<ProblemDetailResponse> buildResponse(
            HttpStatus status,
            ProblemDetailResponse body,
            String traceId,
            Integer retryAfterSeconds
    ) {
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(status)
                .contentType(PROBLEM_JSON)
                .header(TraceIdFilter.TRACE_ID_HEADER, traceId);

        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        }

        return builder.body(body);
    }

    private String buildTypeUri(String code) {
        return ERROR_TYPE_BASE + code.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private String resolveTraceId(HttpServletRequest request) {
        String traceId = MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            return traceId;
        }
        String headerId = request.getHeader(TraceIdFilter.TRACE_ID_HEADER);
        return (headerId != null && !headerId.isBlank()) ? headerId.trim() : UUID.randomUUID().toString();
    }
}