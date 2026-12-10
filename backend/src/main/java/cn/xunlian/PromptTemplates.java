package cn.xunlian;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class PromptTemplates {
    final String planRefine = load("plan-refine");
    final String codeReview = load("code-review");
    final String connectionTest = load("connection-test");
    final String socraticHint = load("socratic-hint");
    final String stressDiagnosis = load("stress-diagnosis");
    final String contestDebrief = load("contest-debrief");
    final String growthReport = load("growth-report");
    final String coachAgent = load("coach-agent");

    private static String load(String name) {
        try (var stream = new ClassPathResource("prompts/" + name + ".txt").getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException ex) {
            throw new IllegalStateException("无法加载模型提示模板 " + name, ex);
        }
    }
}
