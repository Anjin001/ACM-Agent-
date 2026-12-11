package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
class PracticeProblemContext {
    private static final Pattern CF_CODE = Pattern.compile("([1-9][0-9]{0,6})([A-Z][0-9]{0,2})");
    private final ObjectMapper json;
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, .75f, true);
    record Sample(String input, String output) {}
    record Statement(String source, String sourceUrl, String description, String input, String output, List<Sample> samples) {}
    private record Cached(Statement statement, long fetchedAt) {}

    PracticeProblemContext(ObjectMapper json) { this.json = json; }

    Optional<Statement> lookup(Models.Problem problem) {
        if (problem == null || !"CF".equals(problem.platform) || problem.code == null) return Optional.empty();
        String code = problem.code.toUpperCase(Locale.ROOT);
        var match = CF_CODE.matcher(code);
        if (!match.matches()) return Optional.empty();
        synchronized (cache) {
            Cached existing = cache.get(code);
            if (existing != null && System.currentTimeMillis() - existing.fetchedAt() < 30 * 60_000)
                return Optional.of(existing.statement());
        }
        // Build URLs from the catalog's validated CF code, never an arbitrary URL or browser tab.
        String origin = "https://codeforces.com/problemset/problem/" + match.group(1) + "/" + match.group(2);
        String mirror = "https://www.luogu.com.cn/problem/CF" + code;
        Optional<Statement> result = fetch(origin).flatMap(page -> fromCodeforces(page, origin));
        if (result.isEmpty()) result = fetch(mirror).flatMap(page -> fromLuogu(page, mirror, "CF" + code));
        result.ifPresent(statement -> {
            synchronized (cache) {
                cache.put(code, new Cached(statement, System.currentTimeMillis()));
                if (cache.size() > 128) cache.remove(cache.keySet().iterator().next());
            }
        });
        return result;
    }

    private Optional<Document> fetch(String url) {
        try {
            var response = Jsoup.connect(url).timeout(4000).maxBodySize(400_000)
                    .userAgent("Xunlian/0.1 (ACM problem statement reader)").header("Accept", "text/html")
                    .followRedirects(false).execute();
            return response.statusCode() == 200 ? Optional.of(response.parse()) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    static Optional<Statement> fromCodeforces(Document page, String source) {
        Element root = page.selectFirst(".problem-statement");
        if (root == null) return Optional.empty();
        root.select("script, style, iframe, object, .section-title, .header").remove();
        Element body = root.children().stream().filter(e -> e.normalName().equals("div") && !e.hasAttr("class")).findFirst().orElse(null);
        Element in = root.selectFirst(".input-specification");
        Element out = root.selectFirst(".output-specification");
        List<Sample> rows = new ArrayList<>();
        for (Element sample : root.select(".sample-test")) {
            var inputs = sample.select(".input pre");
            var outputs = sample.select(".output pre");
            for (int i = 0; i < Math.min(Math.min(inputs.size(), outputs.size()), 3 - rows.size()); i++)
                rows.add(new Sample(sampleText(inputs.get(i)), sampleText(outputs.get(i))));
            if (rows.size() >= 3) break;
        }
        return statement("codeforces", source, visible(body), visible(in), visible(out), rows);
    }

    Optional<Statement> fromLuogu(Document page, String source, String expectedPid) {
        Element data = page.selectFirst("script#lentille-context[type=application/json]");
        if (data == null) return Optional.empty();
        try {
            JsonNode problem = json.readTree(data.data()).path("data").path("problem");
            if (!expectedPid.equals(problem.path("pid").asText())) return Optional.empty();
            JsonNode content = problem.path("content");
            List<Sample> rows = new ArrayList<>();
            for (JsonNode sample : problem.path("samples")) {
                if (rows.size() >= 3) break;
                if (sample.isArray() && sample.size() == 2)
                    rows.add(new Sample(limit(sample.path(0).asText(), 1200), limit(sample.path(1).asText(), 1200)));
            }
            return statement("luogu", source, content.path("description").asText(),
                    content.path("formatI").asText(), content.path("formatO").asText(), rows);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static Optional<Statement> statement(String source, String url, String description, String in, String out, List<Sample> samples) {
        if (description.isBlank() || in.isBlank() || out.isBlank()) return Optional.empty();
        return Optional.of(new Statement(source, url, limit(description, 5000), limit(in, 2500),
                limit(out, 1800), List.copyOf(samples)));
    }

    private static String visible(Element element) {
        return element == null ? "" : element.text();
    }

    private static String sampleText(Element pre) {
        var lines = pre.children().select("div").stream().filter(e -> e.parent() == pre).map(Element::text).toList();
        return limit(lines.isEmpty() ? pre.wholeText() : String.join("\n", lines), 1200);
    }

    private static String limit(String text, int max) {
        text = text.strip();
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
