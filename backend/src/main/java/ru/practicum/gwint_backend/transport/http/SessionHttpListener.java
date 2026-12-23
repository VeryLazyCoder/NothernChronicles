package ru.practicum.gwint_backend.transport.http;


import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;
import ru.practicum.gwint_backend.application.GuestSessionService;

@Component
public class SessionHttpListener implements HttpSessionListener {
    private final GuestSessionService guestSessionService;

    public SessionHttpListener(GuestSessionService guestSessionService) {
        this.guestSessionService = guestSessionService;
    }
    @Override
    public void sessionDestroyed(HttpSessionEvent ev){
        if (ev.getSession().getAttribute(SessionController.GUEST_SESSION_ATTR) instanceof String sessionId)
            guestSessionService.removeSession(sessionId);
    }
}
