package cn.xunlian;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

import static cn.xunlian.Models.Account;

/** Opt-in logins share the same session initialization as a password login. */
@Component
public class RememberMeFilter extends OncePerRequestFilter {
    private final CoachStore store;
    private final CoachMemory memory;

    public RememberMeFilter(CoachStore store, CoachMemory memory) {
        this.store = store;
        this.memory = memory;
    }

    // A local preview and the desktop app may both run on 127.0.0.1.
    static String cookieName(HttpServletRequest request) {
        return "XL_REMEMBER_" + request.getLocalPort();
    }

    private String readToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (cookieName(request).equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    void authenticate(HttpServletRequest request, Account account) {
        memory.initialize(account.id());
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        session.setAttribute("userId", account.id());
    }

    void signIn(HttpServletRequest request, HttpServletResponse response, Account account, boolean remember) {
        String previous = readToken(request);
        authenticate(request, account);
        if (previous != null) store.revokeAuthToken(previous);
        boolean keep = remember && !account.demo();
        if (!keep && previous == null) return;
        Cookie cookie = new Cookie(cookieName(request), keep ? store.issueAuthToken(account.id()) : "");
        cookie.setPath(request.getContextPath() + "/api");
        cookie.setMaxAge(keep ? CoachStore.REMEMBER_SECONDS : 0);
        cookie.setHttpOnly(true);
        cookie.setSecure(request.isSecure());
        cookie.setAttribute("SameSite", "Strict");
        response.addCookie(cookie);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") || path.startsWith("/api/auth/") || path.equals("/api/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        boolean loggedIn = session != null && session.getAttribute("userId") instanceof Long;
        if (!loggedIn) {
            Account account = store.accountByAuthToken(readToken(request));
            if (account != null) authenticate(request, account);
        }
        chain.doFilter(request, response);
    }
}
