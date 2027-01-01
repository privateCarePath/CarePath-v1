package com.carepath.web;

import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.atomic.AtomicBoolean;

import com.carepath.web.dto.ErrorResponse;
import tools.jackson.databind.ObjectMapper;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.firewall.RequestRejectedHandler;

/**
 * The usual error shape for requests that are refused where neither the advice nor {@link ApiErrorController} is
 * reached. As there, the answer comes from the status alone and nothing of the request is in it.
 */
@Configuration(proxyBeanMethods = false)
class ServerErrorConfig {

    /**
     * Spring Security refuses an unsafe address or header. By default it sends the request on to {@code /error}, where
     * the same header is refused again and the answer stays empty. A header can be refused late, so what a controller
     * has begun is dropped, and what is already sent is left alone.
     */
    @Bean
    RequestRejectedHandler refusedRequests(ObjectMapper mapper) {
        return (request, response, refused) -> {
            if (response.isCommitted()) {
                return;
            }
            response.resetBuffer();
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(), body(HttpStatus.BAD_REQUEST));
        };
    }

    /**
     * Tomcat answers with an HTML page of its own when it can't read the request, or when the body stops halfway while
     * a filter reads it. Spring Boot adds that page's valve; the one added last writes first.
     */
    @Bean
    WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> tomcatErrors(ObjectMapper mapper) {
        return factory -> factory.addContextCustomizers(
                context -> context.getParent().getPipeline().addValve(new JsonErrorValve(mapper)));
    }

    private static ErrorResponse body(HttpStatus status) {
        return ErrorResponse.withCode(status.value(), status.getReasonPhrase(), ErrorCodes.messageFor(status.value()),
                ErrorCodes.codeFor(status.value()));
    }

    private static final class JsonErrorValve extends ErrorReportValve {

        private final ObjectMapper mapper;

        JsonErrorValve(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        /** The conditions are those of {@link ErrorReportValve}: an error that nobody answered, and a caller who listens. */
        @Override
        protected void report(Request request, Response response, Throwable thrown) {
            if (response.getStatus() < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
                return;
            }
            AtomicBoolean listening = new AtomicBoolean();
            response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, listening);
            if (!listening.get()) {
                return;
            }
            try {
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding("UTF-8");
                Writer writer = response.getReporter();
                if (writer != null) {
                    writer.write(mapper.writeValueAsString(body(ErrorCodes.statusOrInternal(response.getStatus()))));
                    response.finishResponse();
                }
            } catch (IOException | IllegalStateException gone) {
                // The caller left meanwhile, or the answer has begun: nothing more can be said.
            }
        }
    }
}
