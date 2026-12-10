package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/atcoder")
public class AtCoderController {
    private final SessionSupport sessions;
    private final AtCoderService atcoder;

    public AtCoderController(SessionSupport sessions, AtCoderService atcoder) {
        this.sessions = sessions;
        this.atcoder = atcoder;
    }

    @GetMapping
    public AtCoderService.Overview overview(HttpSession session) {
        return atcoder.overview(sessions.userId(session));
    }

    @PutMapping("/handle")
    public AtCoderService.Overview handle(@RequestBody AtCoderService.Handle body, HttpSession session) {
        return atcoder.setHandle(sessions.userId(session), body);
    }

    @PostMapping("/sync")
    public AtCoderService.Overview sync(HttpSession session) {
        return atcoder.sync(sessions.userId(session));
    }
}
