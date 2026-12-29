package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.PasswordHasher;
import io.github.aadityauniyal.rearview.admin.Sessions;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Signing an admin in and out. */
@RestController
public class AdminSessionController {

    public record SignInRequest(String name, String password) {
    }

    /** @param token goes in {@code Authorization: Bearer} on every admin request; it is not shown again */
    public record SignedIn(String name, String token, String signedInAt, String expiresAt) {
    }

    /** @param expiresAt when the session ends unless used before then; using it puts this off */
    public record SessionView(String name, String signedInAt, String expiresAt) {
    }

    private final AdminAccounts accounts;
    private final Sessions sessions;

    public AdminSessionController(AdminAccounts accounts, Sessions sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    @PostMapping("/api/admin/session")
    public ResponseEntity<?> signIn(@RequestBody(required = false) SignInRequest request) {
        if (request == null || request.name() == null || request.password() == null) {
            throw new BadRequestException("name and password are needed");
        }
        char[] password = request.password().toCharArray();
        AdminAccounts.SignIn result;
        try {
            result = accounts.signIn(request.name(), password);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            PasswordHasher.clear(password);
        }
        if (result.busy()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "1")
                    .body(new ApiErrors.Error("the server is busy checking other sign-ins; try again in a moment"));
        }
        if (result.retryAfter().isPresent()) {
            long seconds = Math.max(1, (result.retryAfter().get().toMillis() + 999) / 1000);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", String.valueOf(seconds))
                    .body(new ApiErrors.Error("too many failed sign-ins for this name; try again in " + seconds
                            + " s"));
        }
        if (!result.ok()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ApiErrors.Error("wrong name or password"));
        }
        String token = sessions.start(request.name());
        Sessions.Session session = sessions.use(token).orElseThrow();
        return ResponseEntity.ok(new SignedIn(session.name(), token, session.signedInAt().toString(),
                session.expiresAt().toString()));
    }

    @GetMapping("/api/admin/session")
    public SessionView current(@RequestAttribute(AdminGuard.SESSION) Sessions.Session session) {
        return new SessionView(session.name(), session.signedInAt().toString(), session.expiresAt().toString());
    }

    @DeleteMapping("/api/admin/session")
    public ResponseEntity<Void> signOut(@RequestAttribute(AdminGuard.TOKEN) String token) {
        sessions.end(token);
        return ResponseEntity.noContent().build();
    }
}
