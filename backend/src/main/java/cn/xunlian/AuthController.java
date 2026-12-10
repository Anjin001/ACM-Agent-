package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.WebUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@RestController
@RequestMapping("/api")
public class AuthController {
    private final SessionSupport sessions;
    private final StateService stateService;
    private final CoachStore store;
    private final AuthRateLimiter limiter;

    public AuthController(SessionSupport sessions, StateService stateService, CoachStore store, AuthRateLimiter limiter) {
        this.sessions = sessions;
        this.stateService = stateService;
        this.store = store;
        this.limiter = limiter;
    }

    @GetMapping("/health")
    public Map<String, Object> health() { return Map.of("status", "ok", "version", "0.3.0"); }

    @GetMapping("/bootstrap")
    public Map<String, Object> bootstrap(HttpServletRequest request) {
        HttpSession session = request.getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            if (sessions.current(session) == null) sessions.authenticate(request, store.createEphemeralDemo(null));
            return state(session);
        }
    }

    @GetMapping("/state")
    public Map<String, Object> state(HttpSession session) {
        return stateService.state(session);
    }

    @PostMapping("/auth/demo")
    public Map<String, Object> demo(HttpServletRequest request) {
        HttpSession session = request.getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            sessions.authenticate(request, store.createEphemeralDemo(sessions.storedUserId(session)));
            return state(session);
        }
    }

    @PostMapping("/auth/register")
    public Map<String, Object> register(@RequestBody Credentials credentials, HttpServletRequest request) {
        validateUsername(credentials.username());
        validatePassword(credentials.password());
        if (credentials.username().equalsIgnoreCase("demo")) bad("请使用其他用户名");
        sessions.authenticate(request, store.createAccount(credentials.username(), credentials.password(), false));
        return state(request.getSession());
    }

    @PostMapping("/auth/login")
    public Map<String, Object> login(@RequestBody Credentials credentials, HttpServletRequest request) {
        validateUsername(credentials.username());
        Account account = limiter.authenticate(request.getRemoteAddr(), credentials.username(), () -> {
            if (!validPassword(credentials.password())) return null;
            Account candidate = store.accountByName(credentials.username());
            return candidate != null && store.verifyPassword(candidate, credentials.password()) ? candidate : null;
        });
        if (account == null) {
            validatePassword(credentials.password());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码有误");
        }
        sessions.authenticate(request, account);
        return state(request.getSession());
    }

    @PostMapping("/auth/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Long previousId = sessions.storedUserId(session);
        if (session != null) session.invalidate();
        sessions.authenticate(request, store.createEphemeralDemo(previousId));
        return state(request.getSession());
    }

    private void validateUsername(String username) {
        if (username == null || !username.matches("[A-Za-z0-9_]{3,24}")) bad("用户名需为 3～24 位字母、数字或下划线");
    }

    private void validatePassword(String password) {
        if (!validPassword(password)) bad("密码至少 8 个字符，最多 72 字节");
    }

    private boolean validPassword(String password) {
        return password != null && password.length() >= 8 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
