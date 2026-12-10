package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.xunlian.LocalJudgeService.*;

@RestController
@RequestMapping("/api/judge")
public class JudgeController {
    private final SessionSupport sessions;
    private final LocalJudgeService judge;

    public JudgeController(SessionSupport sessions, LocalJudgeService judge) {
        this.sessions = sessions;
        this.judge = judge;
    }

    @GetMapping("/status")
    public Status status(HttpServletRequest request) {
        sessions.localJudgeAccount(request);
        return judge.status();
    }

    @PostMapping(value = "/run", consumes = MediaType.APPLICATION_JSON_VALUE)
    public RunResult run(HttpServletRequest request, @RequestBody RunRequest body) {
        return judge.run(sessions.localJudgeAccount(request), body);
    }

    @PostMapping(value = "/stress", consumes = MediaType.APPLICATION_JSON_VALUE)
    public StressResult stress(HttpServletRequest request, @RequestBody StressRequest body) {
        return judge.stress(sessions.localJudgeAccount(request), body);
    }

    @GetMapping("/history")
    public List<HistoryEntry> history(HttpServletRequest request) {
        return judge.history(sessions.localJudgeAccount(request).id());
    }
}
