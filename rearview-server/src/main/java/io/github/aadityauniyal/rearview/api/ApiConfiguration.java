package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.FeedRegistry;
import io.github.aadityauniyal.rearview.admin.FeedTester;
import io.github.aadityauniyal.rearview.admin.PasswordHasher;
import io.github.aadityauniyal.rearview.admin.Sessions;
import io.github.aadityauniyal.rearview.admin.SignInThrottle;
import java.time.Clock;
import org.apache.tomcat.util.buf.EncodedSolidusHandling;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What the API is built from. */
@Configuration(proxyBeanMethods = false)
public class ApiConfiguration {

    /** Every time the API reports comes from this clock, so tests can fix it. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** The cities served, empty at start: whoever starts the server adds them. */
    @Bean
    public Cities cities() {
        return new Cities();
    }

    /** Admin accounts, in memory until whoever starts the server gives them a store. */
    @Bean
    public AdminAccounts adminAccounts(Clock clock) {
        return new AdminAccounts(new PasswordHasher(), new SignInThrottle(clock));
    }

    @Bean
    public Sessions sessions(Clock clock) {
        return new Sessions(clock);
    }

    /** Feeds, in memory and not polled until whoever starts the server gives them a store and a runner. */
    @Bean
    public FeedRegistry feedRegistry(Clock clock) {
        return new FeedRegistry(clock);
    }

    @Bean
    public FeedTester feedTester(Clock clock) {
        return FeedTester.http(clock);
    }

    /**
     * GTFS ids can hold a slash ("534/A"), which a client sends as %2F inside one path segment. Tomcat refuses
     * such paths by default. Passed through, Spring matches paths segment by segment and decodes each variable, so
     * the slash stays inside its id and never splits the path; the admin guard matches the same way, so an encoded
     * slash cannot reach an admin endpoint around it.
     */
    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> encodedSlashesInIds() {
        return factory -> factory.addConnectorCustomizers(connector ->
                connector.setEncodedSolidusHandling(EncodedSolidusHandling.PASS_THROUGH.getValue()));
    }
}
