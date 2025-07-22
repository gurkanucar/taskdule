package com.gucardev.taskdule.infrastructure.exception;

import com.gucardev.taskdule.infrastructure.config.message.MessageUtil;
import com.gucardev.taskdule.infrastructure.response.ApiResponse;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.persistence.PersistenceException;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

@Hidden // for openapi doc
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler({BusinessException.class})
    public ResponseEntity<ApiResponse<Object>> handleCustomException(BusinessException exception) {
        log.warn("Business exception occurred: {}", exception.getMessage());
        ApiResponse<Object> response = ApiResponse.error(
                exception.getBusinessErrorCode(),
                exception.getMessage(),
                null);
        return new ResponseEntity<>(response, exception.getStatus());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class})
    public final ResponseEntity<ApiResponse<Object>> handleValidationExceptions(Exception ex) {
        Map<String, String> errors = extractValidationErrors(ex);
        log.warn("Validation failed: {}", errors);
        ApiResponse<Object> response = ApiResponse.error("validation.failed",
                ExceptionMessage.DEFAULT_EXCEPTION.getBusinessErrorCode(),
                errors);
        return new ResponseEntity<>(response, HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler({NoResourceFoundException.class})
    public ResponseEntity<ApiResponse<Object>> noResourceFoundException(NoResourceFoundException exception) {
        log.warn("Resource not found: {}", exception.getMessage());
        HttpStatus status = HttpStatus.NOT_FOUND;
        ApiResponse<Object> response = ApiResponse.error(
                status.value(), MessageUtil.getMessage("error.resource.not.found"),
                null);
        return new ResponseEntity<>(response, status);
    }

    @ExceptionHandler({Exception.class})
    public final ResponseEntity<ApiResponse<Object>> handleAllException(Exception ex) {
        String message;
        HttpStatus status = HttpStatus.BAD_REQUEST;
        int errorCode = ExceptionMessage.DEFAULT_EXCEPTION.getBusinessErrorCode();

        if (isDatabaseException(ex)) {
            log.error("Database exception occurred: ", ex);
            message = MessageUtil.getMessage("database.error");
        } else {
            message = ex.getMessage();
        }

        ApiResponse<Object> response = ApiResponse.error(errorCode, message, null);
        return new ResponseEntity<>(response, status);
    }

    private Map<String, String> extractValidationErrors(Exception ex) {
        Map<String, String> errors = new HashMap<>();
        if (ex instanceof MethodArgumentNotValidException methodEx) {
            methodEx.getBindingResult().getAllErrors().forEach(error -> {
                String fieldName = (error instanceof FieldError) ?
                        ((FieldError) error).getField() : error.getObjectName();
                String errorMessage = error.getDefaultMessage();
                errors.put(fieldName, errorMessage);
            });
        } else if (ex instanceof ConstraintViolationException constraintEx) {
            constraintEx.getConstraintViolations().forEach(violation -> {
                String fieldName = violation.getPropertyPath().toString();
                String errorMessage = violation.getMessage();
                errors.put(fieldName, errorMessage);
            });
        }
        return errors;
    }

    private boolean isDatabaseException(Throwable ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof SQLException ||
                    cause instanceof DataAccessException ||
                    cause instanceof PersistenceException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
