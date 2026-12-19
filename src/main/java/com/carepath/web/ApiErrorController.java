package com.carepath.web;

import com.carepath.security.RateLimitUnavailableException;
import com.carepath.web.dto.ErrorResponse;
import com.carepath.service.GenericError;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * The container's error fallback, in the same {@link ErrorResponse} shape as the
 * advice. It replaces Boot's {@code BasicErrorController}, whose
 * {@code {timestamp,status,error,path}} body has no {@code code} and echoes the
 * request URI. It is reached when a failure never got to the advice: a
 * {@code sendError} from a servlet filter, an exception thrown by a filter, or a
 * container-level rejection.
 *
 * <p>The code and message come from the status alone ({@link ErrorCodes}). The
 * servlet error message and the request URI are never read; the exception is read
 * only to recognise a fail-closed rate limit (503 RATE_LIMIT_UNAVAILABLE), and its
 * message never reaches the response or the log.
 */
@Controller
public class ApiErrorController implements ErrorController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiErrorController.class);

    @RequestMapping("${server.error.path:${error.path:/error}}")
    @ResponseBody
    public ResponseEntity<ErrorResponse> error(HttpServletRequest request) {
        if (isRateLimitUnavailable(request.getAttribute(RequestDispatcher.ERROR_EXCEPTION))) {
            // A fail-closed bucket tripped inside a servlet filter: same answer as the advice gives.
            log.warn("Rate limiting unavailable inside a servlet filter; answered 503");
            HttpStatus unavailable = HttpStatus.SERVICE_UNAVAILABLE;
            return ResponseEntity.status(unavailable)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ErrorResponse.withCode(unavailable.value(), unavailable.getReasonPhrase(),
                            ErrorCodes.RATE_LIMIT_UNAVAILABLE_MESSAGE, GenericError.RATE_LIMIT_UNAVAILABLE.code()));
        }
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = attribute instanceof Integer code ? code : 500;
        HttpStatus resolved = ErrorCodes.statusOrInternal(status);
        return ResponseEntity.status(resolved)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(resolved.value(), resolved.getReasonPhrase(),
                        ErrorCodes.messageFor(resolved.value()), ErrorCodes.codeFor(resolved.value())));
    }

    /** Only the type is inspected, along the cause chain (bounded, cycle-safe); never a message. */
    private static boolean isRateLimitUnavailable(Object error) {
        Throwable current = error instanceof Throwable t ? t : null;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof RateLimitUnavailableException) {
                return true;
            }
            Throwable cause = current.getCause();
            current = cause == current ? null : cause;
        }
        return false;
    }
}
