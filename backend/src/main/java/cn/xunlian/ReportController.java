package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final SessionSupport sessions;
    private final ReportService reports;

    public ReportController(SessionSupport sessions, ReportService reports) {
        this.sessions = sessions;
        this.reports = reports;
    }

    @GetMapping("/growth")
    public ReportService.Growth growth(@RequestParam(defaultValue = "weekly") String period, HttpSession session) {
        return reports.growth(sessions.sessionAccount(session), period);
    }
}
