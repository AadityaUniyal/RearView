package io.github.aadityauniyal.rearview.api;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Whether the server is up, for a load balancer, a container check or a person. */
@RestController
public class HealthController {

    /**
     * @param status        "up" whenever the server can answer
     * @param startedAt     when the server started, ISO-8601 in UTC
     * @param uptimeSeconds how long it has been running
     */
    public record Health(String status, String startedAt, long uptimeSeconds) {
    }

    private final Clock clock;
    private final Instant startedAt;

    public HealthController(Clock clock) {
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    @GetMapping("/api/health")
    public Health health() {
        return new Health("up", startedAt.toString(), Duration.between(startedAt, clock.instant()).toSeconds());
    }
}
