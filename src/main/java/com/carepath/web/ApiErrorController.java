package com.carepath.web;

import com.carepath.web.dto.ErrorResponse;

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
 * servlet error message, the exception and the request URI are never read.
 */
@Controller
public class ApiErrorController implements ErrorController {

    @RequestMapping("${server.error.path:${error.path:/error}}")
    @ResponseBody
    public ResponseEntity<ErrorResponse> error(HttpServletRequest request) {
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = attribute instanceof Integer code ? code : 500;
        HttpStatus resolved = ErrorCodes.statusOrInternal(status);
        return ResponseEntity.status(resolved)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(resolved.value(), resolved.getReasonPhrase(),
                        ErrorCodes.messageFor(resolved.value()), ErrorCodes.codeFor(resolved.value())));
    }
}
