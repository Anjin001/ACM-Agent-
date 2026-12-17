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

/**
 * 记住登录：会话 Cookie 在客户端重启后丢失时，用长期令牌恢复当前账号，
 * 避免桌面客户端/浏览器刷新后回落成演示账号导致数据（如鱼干）看起来不一致。
 */
@Component
public class RememberMeFilter extends OncePerRequestFilter {
    public static final String COOKIE = "XL_REMEMBER";

    private final CoachStore store;

    public RememberMeFilter(CoachStore store) {
        this.store = store;
    }

    public static String readToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        boolean loggedIn = session != null && session.getAttribute("userId") instanceof Long;
        if (!loggedIn) {
            String token = readToken(request);
            if (token != null) {
                Account account = store.accountByAuthToken(token);
                if (account != null) {
                    request.getSession(true).setAttribute("userId", account.id());
                }
            }
        }
        chain.doFilter(request, response);
    }
}
