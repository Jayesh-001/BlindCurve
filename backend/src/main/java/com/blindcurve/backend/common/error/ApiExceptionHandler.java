package com.blindcurve.backend.common.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return super.handleExceptionInternal(exception, problem(status), headers, status, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpectedError(Exception exception) {
        LOG.error("Unexpected API failure ({})", exception.getClass().getSimpleName());
        var status = HttpStatus.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(status).body(problem(status));
    }

    @ExceptionHandler(ApiFailure.class)
    ResponseEntity<ProblemDetail> applicationFailure(ApiFailure failure) {
        var problem = ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage());
        if (failure.code() != null) problem.setProperty("code", failure.code());
        return ResponseEntity.status(failure.status()).body(problem);
    }

    private static ProblemDetail problem(HttpStatusCode status) {
        String detail = switch (status.value()) {
            case 400 -> "The request is invalid.";
            case 404 -> "The requested resource was not found.";
            case 405 -> "The request method is not allowed.";
            default -> status.is5xxServerError() ? "The request could not be completed." : "The request was rejected.";
        };
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
