package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AssessmentController {
    private final SessionSupport sessions;
    private final AssessmentService assessments;

    public AssessmentController(SessionSupport sessions, AssessmentService assessments) {
        this.sessions = sessions;
        this.assessments = assessments;
    }

    @GetMapping("/assessment")
    public AssessmentService.State assessment(HttpSession session) {
        return assessments.state(sessions.sessionAccount(session).id());
    }

    @PostMapping("/assessment")
    public AssessmentService.State startAssessment(HttpSession session) {
        return assessments.start(sessions.codeWorkspaceAccount(session).id());
    }

    @PostMapping("/assessment/{id}/end")
    public AssessmentService.State endAssessment(@PathVariable String id, HttpSession session) {
        return assessments.end(sessions.codeWorkspaceAccount(session).id(), id);
    }

    @PutMapping("/assessment/{id}/reflection")
    public AssessmentService.State reflectAssessment(@PathVariable String id,
            @RequestBody AssessmentService.Reflection body, HttpSession session) {
        return assessments.reflect(sessions.codeWorkspaceAccount(session).id(), id, body);
    }

    @PostMapping("/assessment/{id}/cancel")
    public AssessmentService.State cancelAssessment(@PathVariable String id, HttpSession session) {
        return assessments.cancel(sessions.codeWorkspaceAccount(session).id(), id);
    }

    @PostMapping("/assessment/{id}/settle")
    public AssessmentService.State settleAssessment(@PathVariable String id, HttpSession session) {
        return assessments.settle(sessions.codeWorkspaceAccount(session).id(), id);
    }
}
