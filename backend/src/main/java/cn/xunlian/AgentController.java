package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/coach")
public class AgentController {
    private final SessionSupport sessions;
    private final CoachAgentService agent;

    public AgentController(SessionSupport sessions, CoachAgentService agent) {
        this.sessions = sessions;
        this.agent = agent;
    }

    @PostMapping("/agent")
    public CoachAgentService.Reply ask(@RequestBody CoachAgentService.Ask body, HttpSession session) {
        return agent.coach(sessions.sessionAccount(session), body);
    }
}
