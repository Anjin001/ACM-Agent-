package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@RestController
@RequestMapping("/api")
public class SyncController {
    private final SessionSupport sessions;
    private final CoachStore store;
    private final CodeforcesClient cf;
    private final CoachMemory memory;
    private final CfVerificationService verification;

    public SyncController(SessionSupport sessions,
            CoachStore store,
            CodeforcesClient cf,
            CoachMemory memory,
            CfVerificationService verification) {
        this.sessions = sessions;
        this.store = store;
        this.cf = cf;
        this.memory = memory;
        this.verification = verification;
    }

    @PostMapping("/sync")
    public CodeforcesClient.Job sync(@RequestBody(required=false) SyncRequest request, HttpSession session) {
        long id = sessions.userId(session);
        String handle = store.snapshot(id).workspace().profile.handle;
        if (handle.isBlank()) bad("请先在个人设置中填写 CF handle");
        String mode = request == null || request.mode() == null ? "incremental" : request.mode();
        if (!Set.of("full", "incremental").contains(mode)) bad("请选择完整同步或快速同步");
        memory.event(id, "sync", "开始同步 CF 公开提交记录（" + ("full".equals(mode) ? "完整" : "快速") + "）");
        return cf.start(id, handle, mode);
    }

    @PostMapping("/sync/cancel")
    public CodeforcesClient.Job cancelSync(HttpSession session) { return cf.cancel(sessions.userId(session)); }

    @GetMapping("/sync")
    public CodeforcesClient.Job syncStatus(HttpSession session) { return cf.status(sessions.userId(session)); }

    @GetMapping("/cf/verify")
    public Map<String, Object> verificationStatus(HttpSession session) {
        return verification.status(sessions.sessionAccount(session));
    }

    @PostMapping("/cf/verify/start")
    public Map<String, Object> startVerification(HttpSession session) {
        return verification.start(sessions.sessionAccount(session));
    }

    @PostMapping("/cf/verify/check")
    public Map<String, Object> checkVerification(HttpSession session) {
        return verification.check(sessions.sessionAccount(session));
    }
}
