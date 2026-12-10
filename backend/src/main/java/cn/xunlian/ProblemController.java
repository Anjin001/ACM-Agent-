package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api")
public class ProblemController {
    private final SessionSupport sessions;
    private final ProblemLibrary library;

    public ProblemController(SessionSupport sessions, ProblemLibrary library) {
        this.sessions = sessions;
        this.library = library;
    }

    @GetMapping("/problems")
    public ProblemPage problems(HttpSession session,
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="all") String platform,
            @RequestParam(defaultValue="all") String topic, @RequestParam(defaultValue="all") String completion,
            @RequestParam(defaultValue="0") int minRating, @RequestParam(defaultValue="0") int maxRating,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
        return library.search(sessions.userId(session), q, platform, topic, completion, minRating, maxRating, page, pageSize, false);
    }

    @GetMapping("/cf/solved")
    public ProblemPage solvedProblems(HttpSession session,
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="all") String topic,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
        return library.search(sessions.userId(session), q, "CF", topic, "solved", 0, 0, page, pageSize, true);
    }
}
