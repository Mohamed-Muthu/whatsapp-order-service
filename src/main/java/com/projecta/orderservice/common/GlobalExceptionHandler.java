package com.projecta.orderservice.common;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.projecta.orderservice.admin.ShopNotFoundException;
import com.projecta.orderservice.admin.UsernameTakenException;
import com.projecta.orderservice.admin.WhatsAppNumberTakenException;
import com.projecta.orderservice.auth.InvalidLoginException;
import com.projecta.orderservice.auth.InvalidRefreshTokenException;
import com.projecta.orderservice.auth.WeakPasswordException;
import com.projecta.orderservice.auth.WrongCurrentPasswordException;
import com.projecta.orderservice.order.InvalidStatusChangeException;
import com.projecta.orderservice.order.OrderNotFoundException;
import com.projecta.orderservice.product.OutOfStockException;
import com.projecta.orderservice.product.ProductNameTakenException;
import com.projecta.orderservice.product.ProductNotFoundException;
import com.projecta.orderservice.product.ProductUnavailableException;
import com.projecta.orderservice.shop.CurrentShop;

import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Turns our exceptions into clear JSON error responses, in one place.
 *
 * ProblemDetail is the standard error format for HTTP APIs (RFC 9457):
 *   {"title":"Conflict","status":409,"detail":"Cannot change order status from DELIVERED to CANCELLED", ...}
 * The iOS app can show "detail" to the shop owner.
 *
 * Extending ResponseEntityExceptionHandler lets us also improve Spring's OWN
 * errors (like a bad request body), so they say WHICH field is wrong.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    // ---------- 400: the request itself is wrong ----------

    /**
     * A validation rule failed (@NotBlank, @Size, ...).
     * Before: "Invalid request content."
     * Now:    "ownerUsername: must not be blank" plus an "errors" map per field.
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        String detail = errors.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("; "));
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    /** A rule on a URL parameter failed, for example ?size=500. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> result.getMethodParameter().getParameterName() + ": " + error.getDefaultMessage()))
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail));
    }

    /**
     * The JSON could not be read at all. We explain the most common causes:
     * a misspelled field name, or a value of the wrong kind.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = "The request body is not valid JSON";
        if (ex.getCause() instanceof UnrecognizedPropertyException unknown) {
            detail = "Unknown field '" + unknown.getPropertyName() + "'. Check the spelling (field names are case-sensitive)";
        } else if (ex.getCause() instanceof InvalidFormatException invalid) {
            detail = "Invalid value '" + invalid.getValue() + "' for field '" + fieldOf(invalid) + "'";
        } else if (ex.getCause() instanceof MismatchedInputException mismatched) {
            detail = "Wrong type of value for field '" + fieldOf(mismatched) + "'";
        }
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail));
    }

    private static String fieldOf(MismatchedInputException ex) {
        return ex.getPath().stream()
                .map(ref -> ref.getPropertyName() != null ? ref.getPropertyName() : "[" + ref.getIndex() + "]")
                .collect(Collectors.joining("."));
    }

    // ---------- 401: we don't know who you are ----------

    @ExceptionHandler(InvalidLoginException.class)
    public ProblemDetail handleInvalidLogin(InvalidLoginException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    // Refresh token unknown, used, expired or logged out: 401, show the login screen.
    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ProblemDetail handleInvalidRefresh(InvalidRefreshTokenException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    // Change password: 400, not 401. A 401 would make the app think the
    // owner is logged out, when they only mistyped their current password.
    @ExceptionHandler({WrongCurrentPasswordException.class, WeakPasswordException.class})
    public ProblemDetail handlePasswordProblem(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    // An old token without a shop: 401 tells the app to log in again.
    @ExceptionHandler(CurrentShop.MissingShopException.class)
    public ProblemDetail handleMissingShop(CurrentShop.MissingShopException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    // ---------- 404: not found (or not yours) ----------

    @ExceptionHandler({OrderNotFoundException.class, ProductNotFoundException.class, ShopNotFoundException.class})
    public ProblemDetail handleNotFound(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    // ---------- 409: the request is fine, but clashes with the current state ----------

    @ExceptionHandler({InvalidStatusChangeException.class, UsernameTakenException.class,
            OutOfStockException.class, ProductUnavailableException.class, ProductNameTakenException.class,
            WhatsAppNumberTakenException.class})
    public ProblemDetail handleConflict(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    /** Two requests changed the same product at the same moment (see Product.version). */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail handleConcurrentChange(ObjectOptimisticLockingFailureException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Someone else changed this at the same moment. Please try again.");
    }
}
