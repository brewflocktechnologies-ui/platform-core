package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AllocationException;
import com.brewflock.platformservice.allocation.ResourceNotFoundException;
import com.brewflock.platformservice.tenant.TenantNotAllowedException;
import com.brewflock.platformservice.tenant.TenantRequiredException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Same status codes and body shape as the allocation API, for the chat controllers only. */
@RestControllerAdvice(assignableTypes = {VisitorController.class, AgentController.class})
class ChatErrors {

    record ErrorResponse(String error) {}

    @ExceptionHandler({AllocationException.class, TenantRequiredException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse rejected(RuntimeException e) {
        return new ErrorResponse(e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalid(MethodArgumentNotValidException e) {
        var field = e.getBindingResult().getFieldError();
        return new ErrorResponse(field == null ? "Invalid request" : "Invalid value for " + field.getField());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse unreadable(Exception e) {
        return new ErrorResponse("Invalid request");
    }

    @ExceptionHandler({ChatForbiddenException.class, TenantNotAllowedException.class})
    @ResponseStatus(HttpStatus.FORBIDDEN)
    ErrorResponse forbidden(RuntimeException e) {
        return new ErrorResponse(e.getMessage());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ErrorResponse notFound(ResourceNotFoundException e) {
        return new ErrorResponse(e.getMessage());
    }

    @ExceptionHandler({ConcurrencyFailureException.class, DataIntegrityViolationException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse conflict(RuntimeException e) {
        return new ErrorResponse("Conflicting update, please retry");
    }
}
