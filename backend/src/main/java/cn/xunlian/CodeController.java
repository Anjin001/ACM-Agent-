package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api")
public class CodeController {
    private final SessionSupport sessions;
    private final LocalCodeFiles localFiles;
    private final CodeWorkspaceService codeWorkspaces;
    private final CodeReviewer reviewer;

    public CodeController(SessionSupport sessions, LocalCodeFiles localFiles, CodeWorkspaceService codeWorkspaces, CodeReviewer reviewer) {
        this.sessions = sessions;
        this.localFiles = localFiles;
        this.codeWorkspaces = codeWorkspaces;
        this.reviewer = reviewer;
    }

    @PostMapping("/code/local")
    public LocalCodeFiles.FolderInfo openLocalCode(@RequestBody LocalCodeFiles.OpenFolder body, HttpServletRequest request) {
        return localFiles.open(sessions.localAiAccount(request).id(), body.path());
    }

    @GetMapping("/code/local")
    public Map<String, Object> currentLocalCode(HttpServletRequest request) {
        Account account = sessions.sessionAccount(request.getSession());
        if (account.demo()) return Collections.singletonMap("folder", null);
        return Collections.singletonMap("folder", localFiles.current(account.id()));
    }

    @GetMapping("/code/local/search")
    public List<LocalCodeFiles.Hit> searchLocalCode(@RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "false") boolean content, @RequestParam(defaultValue = "0") int offset,
            HttpServletRequest request) {
        return localFiles.search(sessions.localAiAccount(request).id(), q, content, offset);
    }

    @GetMapping("/code/local/file")
    public LocalCodeFiles.Source viewLocalCode(@RequestParam String file, @RequestParam(defaultValue = "1") int line,
            HttpServletRequest request) {
        return localFiles.view(sessions.localAiAccount(request).id(), file, line);
    }

    @PostMapping("/code/local/scan")
    public LocalCodeFiles.JobState scanLocalCode(@RequestParam(defaultValue = "false") boolean useModel,
            HttpServletRequest request) {
        return localFiles.start(sessions.localAiAccount(request), useModel);
    }

    @GetMapping("/code/local/scan")
    public LocalCodeFiles.JobState localCodeScanStatus(HttpServletRequest request) {
        return localFiles.status(sessions.localAiAccount(request).id());
    }

    @GetMapping("/code/workspace")
    public Map<String, Object> codeWorkspace(HttpSession session) {
        return Collections.singletonMap("report", codeWorkspaces.current(sessions.sessionAccount(session).id()));
    }

    @PostMapping("/code/workspace")
    public CodeWorkspaceService.Report analyzeWorkspace(@RequestBody CodeWorkspaceService.Analyze body, HttpSession session) {
        return codeWorkspaces.analyze(sessions.codeWorkspaceAccount(session), body);
    }

    @PostMapping("/code/workspace/scans")
    public CodeWorkspaceService.ScanProgress startCodeScan(@RequestBody CodeWorkspaceService.StartScan body, HttpSession session) {
        return codeWorkspaces.startFolderScan(sessions.codeWorkspaceAccount(session).id(), body);
    }

    @PostMapping("/code/workspace/scans/{id}/batches")
    public CodeWorkspaceService.ScanProgress scanCodeBatch(@PathVariable String id, @RequestBody CodeWorkspaceService.ScanBatch body, HttpSession session) {
        return codeWorkspaces.scanBatch(sessions.codeWorkspaceAccount(session).id(), id, body);
    }

    @PostMapping("/code/workspace/scans/{id}/finish")
    public CodeWorkspaceService.Report finishCodeScan(@PathVariable String id, HttpSession session) {
        return codeWorkspaces.finishFolderScan(sessions.codeWorkspaceAccount(session), id);
    }

    @DeleteMapping("/code/workspace/scans/{id}")
    public void cancelCodeScan(@PathVariable String id, HttpSession session) {
        codeWorkspaces.cancelFolderScan(sessions.codeWorkspaceAccount(session).id(), id);
    }

    @PostMapping("/code/workspace/chat")
    public CodeWorkspaceService.Report chatAboutWorkspace(@RequestBody CodeWorkspaceService.Ask body, HttpServletRequest request) {
        Account account = sessions.codeWorkspaceAccount(request.getSession());
        LocalCodeFiles.Source source = body.useModel() && body.sourceFile() != null
                ? localFiles.view(sessions.localAiAccount(request).id(), body.sourceFile(), Objects.requireNonNullElse(body.sourceLine(), 1))
                : null;
        if (source != null) source = new LocalCodeFiles.Source(source.file(), source.firstLine(),
                source.lines().stream().limit(40).map(line -> line.substring(0, Math.min(300, line.length()))).toList(), true);
        return codeWorkspaces.ask(account, body, source);
    }

    @DeleteMapping("/code/workspace/{id}")
    public Map<String, Object> clearCodeWorkspace(@PathVariable String id, @RequestParam long revision, HttpSession session) {
        codeWorkspaces.clear(sessions.codeWorkspaceAccount(session).id(), id, revision);
        return Collections.singletonMap("report", null);
    }

    @PostMapping("/code/review")
    public CodeReview review(@RequestBody CodeReviewRequest body, HttpSession session) {
        return reviewer.review(sessions.userId(session), body);
    }

    @GetMapping("/code/review")
    public List<CodeReview> reviews(@RequestParam(defaultValue = "6") int limit, HttpSession session) {
        return reviewer.history(sessions.userId(session), Math.max(1, Math.min(20, limit)));
    }
}
