package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

import static cn.xunlian.Models.*;

@Component
public class StateService {
    private final SessionSupport sessions;
    private final CoachStore store;
    private final LocalAiSettings aiSettings;
    private final TopicService topics;
    private final AiCoach ai;
    private final CodeforcesClient cf;
    private final CfVerificationService verification;

    public StateService(SessionSupport sessions, CoachStore store, LocalAiSettings aiSettings, TopicService topics,
                        AiCoach ai, CodeforcesClient cf, CfVerificationService verification) {
        this.sessions = sessions;
        this.store = store;
        this.aiSettings = aiSettings;
        this.topics = topics;
        this.ai = ai;
        this.cf = cf;
        this.verification = verification;
    }

    public Map<String, Object> state(HttpSession session) {
        Account account = sessions.sessionAccount(session);
        long id = account.id();
        Snapshot snapshot = store.snapshot(id);
        LocalAiSettings.Status modelSettings = aiSettings.status(account);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("revision", snapshot.revision());
        result.put("workspace", snapshot.workspace());
        result.put("username", account.demo() ? "demo" : account.username());
        result.put("demo", account.demo());
        result.put("demoIsolated", true);
        result.put("handleVerified", verification.isVerified(id, snapshot.workspace().profile.handle));
        result.put("problems", store.referencedProblems(snapshot.workspace()));
        result.put("catalogTotal", store.problems().size());
        result.put("topics", topics.topics());
        result.put("solvedIds", store.excluded(id, snapshot.workspace()));
        result.put("cfSolvedIds", store.solved(id, snapshot.workspace().profile.handle));
        result.put("aiConfigured", ai.configured(modelSettings));
        result.put("aiSettings", modelSettings);
        CodeforcesClient.Job job = cf.status(id);
        result.put("syncJob", job.handle.equalsIgnoreCase(snapshot.workspace().profile.handle) ? job : new CodeforcesClient.Job());
        return result;
    }
}
