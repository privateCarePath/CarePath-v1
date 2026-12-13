package eg.wmsolutions.hospital.common;

import java.util.Map;

/** Error body: a stable code for the frontend, a safe Arabic message, optional field errors. Never stack traces. */
public record ApiError(String code, String message, Map<String, String> fields) {
    public static ApiError of(String code, String message) {
        return new ApiError(code, message, Map.of());
    }
}
