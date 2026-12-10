package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {
    private final SessionSupport sessions;
    private final ReviewScheduleService reviews;

    public ReviewController(SessionSupport sessions, ReviewScheduleService reviews) {
        this.sessions = sessions;
        this.reviews = reviews;
    }

    @GetMapping("/due")
    public ReviewScheduleService.Due due(HttpSession session) {
        return reviews.due(sessions.userId(session));
    }

    @GetMapping("/mistakes")
    public ReviewScheduleService.Mistakes mistakes(@RequestParam(defaultValue = "all") String cause,
                                                   @RequestParam(defaultValue = "all") String status,
                                                   HttpSession session) {
        return reviews.mistakes(sessions.userId(session), cause, status);
    }

    @PostMapping("/{problemId}/checkin")
    public ReviewScheduleService.Due checkin(@PathVariable String problemId,
                                              @RequestBody ReviewScheduleService.Checkin body, HttpSession session) {
        return reviews.checkin(sessions.userId(session), problemId, body);
    }
}
