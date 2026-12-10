package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@RestController
@RequestMapping("/api")
public class MemoryController {
    private static final Set<String> MEMORY_KINDS = Set.of("goal", "error_pattern", "code_issue", "strength", "constraint");

    private final SessionSupport sessions;
    private final MemoryStore memoryStore;
    private final CoachMemory memory;

    public MemoryController(SessionSupport sessions, MemoryStore memoryStore, CoachMemory memory) {
        this.sessions = sessions;
        this.memoryStore = memoryStore;
        this.memory = memory;
    }

    @GetMapping("/memory")
    public Map<String, Object> memory(HttpSession session) {
        long id = sessions.userId(session);
        return Map.of("observations", memoryStore.list(id, false), "events", memoryStore.events(id, 12));
    }

    @PostMapping("/memory")
    public Map<String, Object> addMemory(@RequestBody MemoryRequest body, HttpSession session) {
        long id = sessions.userId(session);
        if (body.statement() == null || body.statement().isBlank() || body.statement().length() > 200) bad("观察内容需要 1～200 个字符");
        String kind = body.kind() != null && MEMORY_KINDS.contains(body.kind()) ? body.kind() : "goal";
        Observation item = memoryStore.upsert(id, kind, body.statement().trim(), body.detail(), "manual", null, 1.0);
        memory.event(id, "memory", "手动补充观察：" + item.statement);
        return Map.of("observations", memoryStore.list(id, false), "events", memoryStore.events(id, 12));
    }

    @PatchMapping("/memory/{id}")
    public Map<String, Object> correctMemory(@PathVariable String id, @RequestBody MemoryCorrection body, HttpSession session) {
        long userId = sessions.userId(session);
        if (body.statement() != null && body.statement().length() > 200) bad("观察内容最多 200 个字符");
        Observation item = memoryStore.correct(userId, id, body.statement(), body.active());
        memory.event(userId, "memory", (Boolean.FALSE.equals(body.active()) ? "停用观察：" : "更正观察：") + item.statement);
        return Map.of("observations", memoryStore.list(userId, false), "events", memoryStore.events(userId, 12));
    }

    @DeleteMapping("/memory/{id}")
    public Map<String, Object> deleteMemory(@PathVariable String id, HttpSession session) {
        long userId = sessions.userId(session);
        memoryStore.remove(userId, id);
        return Map.of("deleted", id);
    }
}
