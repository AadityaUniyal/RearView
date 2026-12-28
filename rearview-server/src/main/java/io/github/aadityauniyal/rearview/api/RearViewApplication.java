package io.github.aadityauniyal.rearview.api;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The web server: the REST API under {@code /api}, on Spring MVC and embedded Tomcat. Only this package is scanned,
 * so the rest of RearView stays plain Java that the API is handed, not Spring beans it finds by itself.
 */
@SpringBootApplication
public class RearViewApplication {

    /** Starts the server on a port, 0 for any free one. It runs until the context is closed or the JVM stops. */
    public static ConfigurableApplicationContext start(int port) {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be 0 to 65535: " + port);
        }
        SpringApplication application = new SpringApplication(RearViewApplication.class);
        application.setDefaultProperties(Map.of("server.port", port));
        return application.run();
    }
}
