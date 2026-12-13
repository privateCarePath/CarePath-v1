package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.security.SecurityProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * One-time command for a new install; runs only when CAREPATH_BOOTSTRAP_HOSPITAL is set, then exits:
 * <pre>
 * docker compose run --rm -e CAREPATH_BOOTSTRAP_HOSPITAL="مستشفى النور" -e CAREPATH_BOOTSTRAP_ADMIN=admin backend
 * </pre>
 * Prints a single-use link for the admin to set a password. Refuses if the username already exists.
 */
@Component
@ConditionalOnProperty(prefix = "carepath.bootstrap", name = "hospital")
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE) // before any other start-up task, then exit
public class BootstrapRunner implements ApplicationRunner {
    private final HospitalBootstrap bootstrap;
    private final ApplicationContext context;
    private final SecurityProperties props;
    private final String hospital;
    private final String admin;
    private final String baseUrl;

    public BootstrapRunner(HospitalBootstrap bootstrap, ApplicationContext context, SecurityProperties props,
                           @Value("${carepath.bootstrap.hospital}") String hospital,
                           @Value("${carepath.bootstrap.admin:admin}") String admin,
                           @Value("${carepath.bootstrap.base-url:}") String baseUrl) {
        this.bootstrap = bootstrap;
        this.context = context;
        this.props = props;
        this.hospital = hospital;
        this.admin = admin;
        this.baseUrl = baseUrl;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code;
        try {
            HospitalBootstrap.Result r = bootstrap.create(hospital, admin);
            String base = !baseUrl.isBlank() ? baseUrl
                    : props.allowedOrigins().isEmpty() ? "https://carepath.hospital.local" : props.allowedOrigins().get(0);
            System.out.println();
            System.out.println("==== CarePath Hospital: first run ====");
            System.out.println("Hospital: " + hospital.strip());
            System.out.println("Admin username: " + admin);
            System.out.println("SETUP LINK (single use, valid " + props.passwordSetupTtl().toHours() + " h): "
                    + base.replaceAll("/+$", "") + "/setup-password#token=" + r.setupToken());
            System.out.println("Open it on a hospital computer, set the admin password, then add staff from Settings > Users.");
            System.out.println();
            code = 0;
        } catch (RuntimeException e) {
            System.err.println("BOOTSTRAP FAILED: " + e.getMessage());
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}
