package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api")
public class ProfileController {
    private final SessionSupport sessions;
    private final StateService stateService;
    private final CoachStore store;
    private final ProfileModeler modeler;
    private final UtilityModeler utility;
    private final AiCoach ai;
    private final LocalAiSettings aiSettings;

    public ProfileController(SessionSupport sessions,
            StateService stateService,
            CoachStore store,
            ProfileModeler modeler,
            UtilityModeler utility,
            AiCoach ai,
            LocalAiSettings aiSettings) {
        this.sessions = sessions;
        this.stateService = stateService;
        this.store = store;
        this.modeler = modeler;
        this.utility = utility;
        this.ai = ai;
        this.aiSettings = aiSettings;
    }

    @GetMapping("/profile/model")
    public ProfileModel profileModel(HttpSession session) {
        long id = sessions.userId(session);
        Workspace workspace = store.snapshot(id).workspace();
        List<Problem> problems = store.problems();
        ProfileModel model = modeler.build(workspace, problems);
        String handle = workspace.profile.handle;
        Set<String> attempted = Set.of();
        Set<String> accepted = Set.of();
        if (!handle.isBlank() && handle.equalsIgnoreCase(workspace.sync.handle) && workspace.sync.syncedAt != null) {
            attempted = store.attempted(id, handle);
            accepted = store.solved(id, handle);
            model.codeforcesCoverage = modeler.platformCoverage(problems, attempted, accepted);
            model.codeforcesCoverageTruncated = workspace.sync.truncated;
        }
        model.skillGroups = AbilityDetails.details(problems, workspace.feedback, accepted);
        model.recurringMistakes = AbilityDetails.mistakes(workspace.feedback);
        model.abilityAreas = modeler.abilityAreas(workspace, problems, attempted, accepted);
        model.utility = utility.build(workspace, problems, Planner.trainingLevel(workspace));
        return model;
    }

    @GetMapping("/profile/utility")
    public UtilitySummary profileUtility(HttpSession session) {
        long id = sessions.userId(session);
        Workspace workspace = store.snapshot(id).workspace();
        return utility.build(workspace, store.problems(), Planner.trainingLevel(workspace));
    }

    @PostMapping("/settings/ai/test")
    public Map<String, Object> testAiSettings(HttpServletRequest request) {
        return ai.testConnection(sessions.localAiAccount(request));
    }

    @PutMapping("/settings/ai")
    public Map<String, Object> saveAiSettings(@RequestBody LocalAiSettings.Update update, HttpServletRequest request) {
        Account account = sessions.localAiAccount(request);
        aiSettings.save(account, update);
        return stateService.state(request.getSession());
    }

    @DeleteMapping("/settings/ai")
    public Map<String, Object> clearAiSettings(HttpServletRequest request) {
        aiSettings.clear(sessions.localAiAccount(request));
        return stateService.state(request.getSession());
    }
}
