package ru.practicum.gwint_backend.transport.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;
import ru.practicum.gwint_backend.application.GuestSessionService;
import ru.practicum.gwint_backend.transport.dto.SessionRequest;
import ru.practicum.gwint_backend.transport.dto.SessionResponse;

import java.util.function.Supplier;

@RestController
public class SessionController {
    public static final String GUEST_SESSION_ATTR = "GWINT_GUEST_SESSION_ID";
    private final GuestSessionService guestSessionService;

    public SessionController(GuestSessionService guestSessionService) {
        this.guestSessionService = guestSessionService;
    }
    @PostMapping(
            value = "/api/session",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<SessionResponse> createOrUpdateSession(
            @RequestBody SessionRequest body,
            HttpServletRequest request
    ){
        var existing = request.getSession(false);
        GuestSessionService.SessionOutcome outcome;
        if (existing != null) {
            synchronized (WebUtils.getSessionMutex(existing)){
                Object attr = existing.getAttribute(GUEST_SESSION_ATTR);
                var sessionId = attr instanceof String s ? s : null;
                outcome = guestSessionService.createOrUpdateSession(sessionId, body.nickname());

                if (!outcome.created())
                    return ResponseEntity.ok(new SessionResponse(outcome.guestSession().nickname()));

                return storeAndReturnCreated(() -> request.getSession(true), outcome);
            }
        }
        outcome = guestSessionService.createOrUpdateSession(null, body.nickname());
        return storeAndReturnCreated(() -> request.getSession(true), outcome);
    }

    private ResponseEntity<SessionResponse> storeAndReturnCreated(
            Supplier<HttpSession> sessionProvider,
            GuestSessionService.SessionOutcome outcome
    ) {
        try {
            var session = sessionProvider.get();
            session.setAttribute(GUEST_SESSION_ATTR, outcome.guestSession().sessionId());
        } catch (RuntimeException e) {
            guestSessionService.removeSession(outcome.guestSession().sessionId());
            throw e;
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new SessionResponse(outcome.guestSession().nickname()));
    }
}
