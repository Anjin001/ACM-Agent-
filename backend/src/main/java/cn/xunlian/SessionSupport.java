package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

import static cn.xunlian.Models.*;

@Component
public class SessionSupport {
    private static final String USER_ID = "userId";
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private final CoachStore store;
    private final CoachMemory memory;

    public SessionSupport(CoachStore store, CoachMemory memory) {
        this.store = store;
        this.memory = memory;
    }

    Long storedUserId(HttpSession session) {
        return session != null && session.getAttribute(USER_ID) instanceof Long id ? id : null;
    }

    Account current(HttpSession session) {
        Long id = storedUserId(session);
        if (id == null) return null;
        Account account = store.findAccount(id);
        // Old sessions could still refer to the shared template.
        return account != null && !"demo".equals(account.username()) ? account : null;
    }

    Account sessionAccount(HttpSession session) {
        return requireAccount(session, "请登录或进入演示空间");
    }

    long userId(HttpSession session) {
        return sessionAccount(session).id();
    }

    long userId(HttpSession session, String message) {
        return requireAccount(session, message).id();
    }

    private Account requireAccount(HttpSession session, String message) {
        Account account = current(session);
        if (account == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
        return account;
    }

    Account codeWorkspaceAccount(HttpSession session) {
        Account account = sessionAccount(session);
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后使用代码工作区");
        return account;
    }

    Account localAiAccount(HttpServletRequest request) {
        Account account = sessionAccount(request.getSession());
        if (account.demo() || !LOOPBACK.contains(request.getRemoteAddr())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请从本机登录个人账号后使用此功能");
        }
        return account;
    }

    Account localJudgeAccount(HttpServletRequest request) {
        if (!LOOPBACK.contains(request.getRemoteAddr())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "本地判题与对拍仅限本机访问");
        }
        return sessionAccount(request.getSession(false));
    }

    Snapshot checked(long userId, long revision) {
        Snapshot snapshot = store.snapshot(userId);
        if (revision != snapshot.revision()) throw revisionConflict();
        return snapshot;
    }

    void authenticate(HttpServletRequest request, Account account) {
        HttpSession session = request.getSession();
        request.changeSessionId();
        session.setAttribute(USER_ID, account.id());
        Workspace workspace = store.snapshot(account.id()).workspace();
        memory.observeGoal(account.id(), workspace.profile);
        if (account.demo() && memory.active(account.id()).stream().noneMatch(item -> "error_pattern".equals(item.kind))) {
            for (Feedback feedback : workspace.feedback) {
                Problem problem = store.problem(feedback.problemId);
                memory.observeFeedback(account.id(), feedback, problem);
                memory.event(account.id(), "feedback", "记录复盘：" + (problem == null ? feedback.problemId : problem.code)
                        + "（" + CoachMemory.outcomeLabel(feedback.outcome) + "）");
            }
        }
    }

    static ResponseStatusException revisionConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "数据已有更新，请刷新后重试");
    }

    static void bad(String message) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
