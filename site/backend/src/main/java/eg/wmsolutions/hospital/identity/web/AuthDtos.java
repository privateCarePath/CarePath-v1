package eg.wmsolutions.hospital.identity.web;

import eg.wmsolutions.hospital.identity.Department;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 128) String password,
            Department department) {
    }

    public record SwitchDepartmentRequest(@NotNull Department department) {
    }

    public record PasswordSetupRequest(
            @NotBlank @Size(max = 100) String token,
            @NotBlank @Size(min = 10, max = 128)
            @Pattern(regexp = "^(?=.*[A-Za-z\\u0600-\\u06FF])(?=.*\\d).+$", message = "letters and digits")
            String newPassword) {
    }
}
