package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/teams")
public class TeamController {
    private final SessionSupport sessions;
    private final TeamService teams;

    public TeamController(SessionSupport sessions, TeamService teams) {
        this.sessions = sessions;
        this.teams = teams;
    }

    @GetMapping
    public TeamService.Teams list(HttpSession session) {
        return teams.list(sessions.userId(session));
    }

    @PostMapping
    public TeamService.Detail create(@RequestBody TeamService.Create body, HttpSession session) {
        return teams.create(sessions.userId(session), body);
    }

    @PostMapping("/join")
    public TeamService.Detail join(@RequestBody TeamService.Join body, HttpSession session) {
        return teams.join(sessions.userId(session), body);
    }

    @GetMapping("/{id}")
    public TeamService.Detail detail(@PathVariable String id, HttpSession session) {
        return teams.detail(sessions.userId(session), id);
    }

    @PostMapping("/{id}/assignments")
    public TeamService.Detail assign(@PathVariable String id, @RequestBody TeamService.Assign body, HttpSession session) {
        return teams.assign(sessions.userId(session), id, body);
    }
}
