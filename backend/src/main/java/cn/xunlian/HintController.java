package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;

import static cn.xunlian.HintService.*;
import static cn.xunlian.Models.Account;
import static cn.xunlian.Models.Problem;

@RestController
@RequestMapping("/api/hints")
public class HintController {
    private final SessionSupport sessions;
    private final HintService hints;
    private final AsyncTaskExecutor executor;

    public HintController(SessionSupport sessions, HintService hints,
                          @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        this.sessions = sessions;
        this.hints = hints;
        this.executor = executor;
    }

    @GetMapping("/{problemId}")
    public HintState state(@PathVariable String problemId, HttpSession session) {
        return hints.get(sessions.userId(session), problemId);
    }

    @PostMapping("/request")
    public HintState request(@RequestBody HintRequest request, HttpSession session) {
        Account account = sessions.sessionAccount(session);
        return hints.unlock(account, hints.problem(request.problemId()), request.taskId(), request.level(), false).state();
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String problemId, HttpSession session) {
        Account account = sessions.sessionAccount(session);
        Problem problem = hints.problem(problemId);
        SseEmitter emitter = new SseEmitter(60000L);
        executor.execute(() -> {
            try {
                Delivery delivery = hints.unlock(account, problem, null, null, true);
                String content = delivery.hint().content();
                // Only emit validated and persisted text, including on model failure.
                int start = 0;
                while (start < content.length()) {
                    int count = Math.min(80, content.codePointCount(start, content.length()));
                    int end = content.offsetByCodePoints(start, count);
                    emitter.send(SseEmitter.event().name("chunk")
                            .data(Map.of("delta", content.substring(start, end)), MediaType.APPLICATION_JSON));
                    start = end;
                }
                emitter.send(SseEmitter.event().name("done").data(delivery.state(), MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (IOException | RuntimeException ex) {
                emitter.completeWithError(ex);
            }
        });
        return emitter;
    }
}
