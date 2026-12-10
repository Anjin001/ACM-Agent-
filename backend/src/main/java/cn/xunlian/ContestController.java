package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/contests")
public class ContestController {
    private final SessionSupport sessions;
    private final VirtualContestService contests;

    public ContestController(SessionSupport sessions, VirtualContestService contests) {
        this.sessions = sessions;
        this.contests = contests;
    }

    @GetMapping
    public VirtualContestService.Contests list(HttpSession session) {
        return contests.list(sessions.userId(session));
    }

    @PostMapping
    public VirtualContestService.ContestDto start(@RequestBody VirtualContestService.Create body, HttpSession session) {
        return contests.start(sessions.userId(session), body);
    }

    @PostMapping("/{id}/mark")
    public VirtualContestService.ContestDto mark(@PathVariable String id, @RequestBody VirtualContestService.Mark body,
                                                 HttpSession session) {
        return contests.mark(sessions.userId(session), id, body);
    }

    @PostMapping("/{id}/finish")
    public VirtualContestService.ContestDto finish(@PathVariable String id, HttpSession session) {
        return contests.finish(sessions.sessionAccount(session), id);
    }
}
