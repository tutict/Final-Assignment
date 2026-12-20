package com.tutict.finalassignmentbackend.exception.global;

import com.github.dockerjava.api.exception.UnauthorizedException;
import com.tutict.finalassignmentbackend.dto.response.ApiResponse;
import com.tutict.finalassignmentbackend.dto.response.FieldErrorDetail;
import com.tutict.finalassignmentbackend.exception.BusinessException;
import com.tutict.finalassignmentbackend.exception.EntityNotFoundException;
import com.tutict.finalassignmentbackend.exception.OptimisticLockException;
import com.tutict.finalassignmentbackend.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentbackend.reliability.LedgerConnectionPolicy;
import com.tutict.finalassignmentbackend.reliability.ReliabilityMetrics;
import com.tutict.finalassignmentbackend.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentbackend.reliability.IdempotencyInProgressException;
import org.springframework.http.HttpHeaders;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.ws.rs.ForbiddenException;
import org.apache.kafka.common.errors.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLTransientConnectionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger = Logger.getLogger(GlobalExceptionHandler.class.getName());

    @Autowired(required = false)
    private ReliabilityMetrics reliabilityMetrics;

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleResourceNotFoundException(ResourceNotFoundException ex) {
        logger.log(Level.WARNING, "Resource not found: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("NOT_FOUND", messageOrDefault(ex.getMessage(), "Resource not found")));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgumentException(IllegalArgumentException ex) {
        logger.log(Level.WARNING, "Illegal argument: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("INVALID_ARGUMENT", messageOrDefault(ex.getMessage(), "Invalid argument")));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthorizedException(UnauthorizedException ex) {
        logger.log(Level.WARNING, "Unauthorized: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error("UNAUTHORIZED", "Unauthorized"));
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ApiResponse<Void>> handleForbiddenException(ForbiddenException ex) {
        logger.log(Level.WARNING, "Forbidden: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error("FORBIDDEN", "Forbidden"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException ex) {
        logger.log(Level.WARNING, "Access denied: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error("FORBIDDEN", "Forbidden"));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthorized(AuthenticationException ex) {
        logger.log(Level.WARNING, "Unauthorized: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error("UNAUTHORIZED", "Please login first"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataIntegrityViolationException(DataIntegrityViolationException ex) {
        logger.log(Level.WARNING, "Data integrity violation: {0}", ex.getMessage());
        String detail = ex.getMostSpecificCause() == null ? "" : String.valueOf(ex.getMostSpecificCause().getMessage());
        String columnDetail = detail.startsWith("Data truncation: ")
                ? detail.substring("Data truncation: ".length()) : detail;
        if (!(ex instanceof DuplicateKeyException)
                && (columnDetail.startsWith("Data truncated for column")
                || columnDetail.startsWith("Data too long for column"))) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "字段取值或长度无效，请检查输入"));
        }
        if (detail.contains("fk_offense_type")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "违法代码不存在，请先在违法类型字典中登记"));
        }
        if (detail.contains("fk_offense_driver")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "驾驶员不存在"));
        }
        if (detail.contains("fk_offense_vehicle")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "车辆不存在"));
        }
        if (detail.contains("fk_fine_offense")
                || detail.contains("fk_appeal_offense")
                || detail.contains("fk_deduction_offense")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "违法记录不存在"));
        }
        if (detail.contains("fk_deduction_driver") || detail.contains("fk_fine_driver")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "驾驶员不存在"));
        }
        if (detail.contains("fk_payment_fine")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("INVALID_ARGUMENT", "罚款记录不存在"));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("CONFLICT", "\u6570\u636e\u7ea6\u675f\u51b2\u7a81"));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<List<FieldErrorDetail>>> handleMethodArgumentNotValidException(
            MethodArgumentNotValidException ex) {
        logger.log(Level.WARNING, "Validation failed: {0}", ex.getMessage());
        return validationError(ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldErrorDetail(
                        error.getField(),
                        translateMessage(messageOrDefault(error.getDefaultMessage(), "校验失败"))))
                .toList());
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<List<FieldErrorDetail>>> handleBindException(BindException ex) {
        logger.log(Level.WARNING, "Binding failed: {0}", ex.getMessage());
        return validationError(ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldErrorDetail(
                        error.getField(),
                        translateMessage(messageOrDefault(error.getDefaultMessage(), "校验失败"))))
                .toList());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<List<FieldErrorDetail>>> handleConstraintViolationException(
            ConstraintViolationException ex) {
        logger.log(Level.WARNING, "Constraint violation: {0}", ex.getMessage());
        return validationError(ex.getConstraintViolations().stream()
                .map(this::toFieldError)
                .toList());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingServletRequestParameterException(
            MissingServletRequestParameterException ex) {
        logger.log(Level.WARNING, "Missing request parameter: {0}", ex.getParameterName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(
                        "MISSING_PARAMETER",
                        "缺少必要请求参数: " + ex.getParameterName()));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingRequestHeaderException(
            MissingRequestHeaderException ex) {
        logger.log(Level.WARNING, "Missing request header: {0}", ex.getHeaderName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("MISSING_HEADER", "Missing required header: " + ex.getHeaderName()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentTypeMismatchException(
            MethodArgumentTypeMismatchException ex) {
        logger.log(Level.WARNING, "Argument type mismatch: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("INVALID_ARGUMENT", "Invalid request argument: " + ex.getName()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpMessageNotReadableException(
            HttpMessageNotReadableException ex) {
        logger.log(Level.WARNING, "Request body is not readable: {0}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("BAD_REQUEST", "Invalid request body"));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        return ResponseEntity.badRequest()
                .body(ApiResponse.error(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(OptimisticLockException.class)
    public ResponseEntity<ApiResponse<Void>> handleOptimisticLock(OptimisticLockException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("CONFLICT", ex.getMessage()));
    }

    @ExceptionHandler(IdempotencyReplayException.class)
    public ResponseEntity<ApiResponse<Void>> handleIdempotencyReplay(IdempotencyReplayException ex) {
        return ResponseEntity.status(208)
                .body(ApiResponse.ok(null));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ApiResponse<Void>> handleIdempotencyConflict(IdempotencyConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("IDEMPOTENCY_CONFLICT", ex.getMessage()));
    }

    @ExceptionHandler(IdempotencyInProgressException.class)
    public ResponseEntity<ApiResponse<Void>> handleIdempotencyInProgress(IdempotencyInProgressException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(ApiResponse.error("IDEMPOTENCY_IN_PROGRESS", ex.getMessage()));
    }

    @ExceptionHandler({EntityNotFoundException.class, EmptyResultDataAccessException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("NOT_FOUND", "Resource not found"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingRoute(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("NOT_FOUND", "Resource not found"));
    }

    @ExceptionHandler({CannotGetJdbcConnectionException.class, SQLTransientConnectionException.class})
    public ResponseEntity<ApiResponse<Void>> handleConnectionWait(HttpServletRequest request, Exception ex) {
        if (LedgerConnectionPolicy.connectionWaitOnLedgerWrite(request.getMethod(), request.getRequestURI())) {
            return connectionWaitResponse();
        }
        logger.log(Level.SEVERE, "Database connection failed", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("DATA_ACCESS", "Database connection failed"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        logger.log(Level.WARNING, "Unsupported media type: {0}", ex.getContentType());
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiResponse.error("UNSUPPORTED_MEDIA_TYPE", "Unsupported content type"));
    }
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        Set<HttpMethod> supported = ex.getSupportedHttpMethods();
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        if (supported != null && !supported.isEmpty()) {
            builder.header(HttpHeaders.ALLOW,
                    supported.stream().map(HttpMethod::name).sorted().collect(Collectors.joining(", ")));
        }
        return builder.body(ApiResponse.error("METHOD_NOT_ALLOWED", "Method not allowed: " + ex.getMethod()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericException(HttpServletRequest request, Exception ex) {
        if (request != null
                && LedgerConnectionPolicy.connectionWait(ex)
                && LedgerConnectionPolicy.connectionWaitOnLedgerWrite(request.getMethod(), request.getRequestURI())) {
            return connectionWaitResponse();
        }
        logger.log(Level.SEVERE, "Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("INTERNAL_ERROR", "Internal server error"));
    }

    private ResponseEntity<ApiResponse<Void>> connectionWaitResponse() {
        if (reliabilityMetrics != null) {
            reliabilityMetrics.dependencyTimeout();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(ApiResponse.error("DEPENDENCY_TIMEOUT", "Database connection wait exceeded 200ms"));
    }

    private ResponseEntity<ApiResponse<List<FieldErrorDetail>>> validationError(List<FieldErrorDetail> errors) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.<List<FieldErrorDetail>>builder()
                        .success(false)
                        .errorCode("VALIDATION_ERROR")
                        .message("\u8bf7\u6c42\u53c2\u6570\u6821\u9a8c\u5931\u8d25")
                        .data(errors)
                        .build());
    }

    private FieldErrorDetail toFieldError(ConstraintViolation<?> violation) {
        String path = violation.getPropertyPath() == null ? "" : violation.getPropertyPath().toString();
        int lastDot = path.lastIndexOf('.');
        String field = lastDot >= 0 ? path.substring(lastDot + 1) : path;
        return new FieldErrorDetail(field, translateMessage(violation.getMessage()));
    }

    private static String messageOrDefault(String message, String fallback) {
        return message == null || message.isBlank() ? fallback : message;
    }

    private static String translateMessage(String message) {
        if (message == null) {
            return "校验失败";
        }
        return switch (message) {
            case "must not be blank" -> "不能为空";
            case "must not be null" -> "不能为空";
            case "must be positive" -> "必须大于 0";
            default -> message;
        };
    }
}
