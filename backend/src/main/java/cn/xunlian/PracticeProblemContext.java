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
    private static final Pattern LG_CODE = Pattern.compile("([PB][0-9]{4,6}|CF[1-9][0-9]{0,6}[A-Z][0-9]{0,2}|AT_[A-Za-z0-9_]+|UVA[0-9]+|SP[0-9]+)");
    private final ObjectMapper json;
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, CachedIde> ideCache = new LinkedHashMap<>(16, .75f, true);
    record Sample(String input, String output) {}
    record Statement(String source, String sourceUrl, String description, String input, String output, List<Sample> samples) {}
    record IdeStatement(String source, String sourceUrl, String description, String input, String output,
                        String hint, int timeLimitMs, int memoryLimitMb, List<Sample> samples, boolean offlineFallback) {}
    private record Cached(Statement statement, long fetchedAt) {}
    private record CachedIde(IdeStatement statement, long fetchedAt) {}

    private static final Map<String, IdeStatement> BUILTIN_FALLBACKS = Map.of(
            "CF-474-B", new IdeStatement(
                    "builtin-cache",
                    "https://codeforces.com/problemset/problem/474/B",
                    "田鼠 Marmot 找到 n 堆虫子，第 i 堆有 a_i 条虫子。所有虫子按堆顺序从 1 开始连续编号：第 1 堆是 1 到 a_1，第 2 堆是 a_1 + 1 到 a_1 + a_2，以此类推。\n现在有 m 个询问，每个询问给出一条美味虫子的编号 q_j，请你输出它属于第几堆。",
                    "第一行一个整数 n (1 ≤ n ≤ 10^5)，表示虫子堆数。\n第二行 n 个整数 a_1, a_2, ..., a_n (1 ≤ a_i ≤ 10^3，且 Σa_i ≤ 10^6)。\n第三行一个整数 m (1 ≤ m ≤ 10^5)，表示询问次数。\n第四行 m 个整数 q_1, q_2, ..., q_m (1 ≤ q_j ≤ Σa_i)。",
                    "输出 m 行，第 j 行输出一个整数，表示编号为 q_j 的虫子所在的堆编号（从 1 开始）。",
                    "前缀和 s[i] 表示前 i 堆的虫子总数，询问 q_j 即求满足 s[i] ≥ q_j 的最小下标 i（lower_bound）。",
                    1000, 256,
                    List.of(new Sample("5\n2 7 3 4 9\n3\n1 25 11\n", "1\n5\n3\n")),
                    true
            ),
            "CF-706-B", new IdeStatement(
                    "builtin-cache",
                    "https://codeforces.com/problemset/problem/706/B",
                    "Vasiliy 喜欢喝一种叫 Beecola 的饮料。城市里有 n 家商店出售它，第 i 家商店的价格为 x_i 硬币。\nVasiliy 计划连续 q 天买饮料，第 j 天他手里有 m_j 枚硬币。请计算每一天他有多少家商店买得起一瓶饮料（价格 ≤ m_j）。",
                    "第一行一个整数 n (1 ≤ n ≤ 10^5)，表示商店数量。\n第二行 n 个整数 x_i (1 ≤ x_i ≤ 10^5)，表示每家店的价格。\n第三行一个整数 q (1 ≤ q ≤ 10^5)，表示天数。\n接下来 q 行，每行一个整数 m_j (1 ≤ m_j ≤ 10^9)。",
                    "输出 q 行，第 j 行输出第 j 天能买得起饮料的商店总数。",
                    "将价格排序后，对每个 m_j 使用 upper_bound 求 ≤ m_j 的元素个数。",
                    2000, 256,
                    List.of(new Sample("5\n3 10 8 6 11\n4\n1\n10\n3\n11\n", "0\n4\n1\n5\n")),
                    true
            ),
            "CF-279-B", new IdeStatement(
                    "builtin-cache",
                    "https://codeforces.com/problemset/problem/279/B",
                    "Valera 有 t 分钟空闲时间，书架上排着 n 本书，读第 i 本书需要 a_i 分钟。他可以任选一本书 i 作为起点，连续往后读 i, i+1, ... 直到剩余时间不够读下一本。\n求他最多能完整读完多少本书。",
                    "第一行两个整数 n, t (1 ≤ n ≤ 10^5, 1 ≤ t ≤ 10^9)。\n第二行 n 个整数 a_1, a_2, ..., a_n (1 ≤ a_i ≤ 10^4)。",
                    "输出一个整数，表示 Valera 最多可以读完的连续书本数量。",
                    "可用双指针滑动窗口 O(n) 维护区间和 ≤ t，也可用前缀和 + 二分 O(n log n) 求解。",
                    2000, 256,
                    List.of(
                            new Sample("4 5\n3 1 2 1\n", "3\n"),
                            new Sample("3 3\n2 2 3\n", "1\n")
                    ),
                    true
            ),
            "LG-P2249", new IdeStatement(
                    "builtin-cache",
                    "https://www.luogu.com.cn/problem/P2249",
                    "输入 n 个不超过 10^9 的单调不减的非负整数 a_1, a_2, ..., a_n，然后进行 m 次询问。\n对于每次询问，给出一个整数 q，要求输出这个数字在序列中第一次出现的编号（从 1 开始）；如果没有找到，输出 -1。",
                    "第一行两个整数 n, m (1 ≤ n ≤ 10^6, 1 ≤ m ≤ 10^5)。\n第二行 n 个不超过 10^9 的单调不减整数。\n第三行 m 个整数，表示每次询问的数字 q。",
                    "输出一行 m 个整数，以空格隔开，表示每次询问的结果。",
                    "注意数据规模 n ≤ 10^6，C++ 建议使用 ios::sync_with_stdio(false); cin.tie(nullptr); 或 scanf/printf 加速输入输出。",
                    1000, 128,
                    List.of(new Sample("11 3\n1 3 3 3 5 7 9 11 13 15 15\n1 3 6\n", "1 2 -1\n")),
                    true
            ),
            "LG-P1162", new IdeStatement(
                    "builtin-cache",
                    "https://www.luogu.com.cn/problem/P1162",
                    "由数字 0 组成的方阵中，有一任意形状的由数字 1 构成的闭合圈。现要求把闭合圈中的所有空间都填写成 2。\n具体地说，一个 n×n 的由 0 和 1 组成的方阵，保证闭合圈是连通的且内部至少有一个 0，请将闭合圈内的所有 0 改为 2 后输出。",
                    "第一行一个正整数 n (1 ≤ n ≤ 30)。\n接下来 n 行，每行 n 个由 0 和 1 组成的数字（空格分隔）。",
                    "输出 n 行 n 列的方阵，闭合圈内部的 0 替换为 2，其余保持不变。",
                    "经典思路：在方阵外围补一圈 0，从 (0, 0) 做一次 BFS/DFS 标记所有能到达边界的外部 0，未被标记的 0 即为闭合圈内部，输出为 2。",
                    1000, 128,
                    List.of(new Sample(
                            "6\n0 0 0 0 0 0\n0 0 1 1 1 1\n0 1 1 0 0 1\n1 1 0 0 0 1\n1 0 0 0 0 1\n1 1 1 1 1 1\n",
                            "0 0 0 0 0 0\n0 0 1 1 1 1\n0 1 1 2 2 1\n1 1 2 2 2 1\n1 2 2 2 2 1\n1 1 1 1 1 1\n"
                    )),
                    true
            ),
            "LG-P1025", new IdeStatement(
                    "builtin-cache",
                    "https://www.luogu.com.cn/problem/P1025",
                    "将整数 n 分成 k 份，且每份不能为空，任意两个方案不相同（不考虑顺序，例如 1,1,5 与 1,5,1 视为同一种分法）。\n问有多少种不同的分法。",
                    "一行两个整数 n, k (6 < n ≤ 200, 2 ≤ k ≤ 6)。",
                    "输出一个整数，表示不同的分法总数。",
                    "DFS 时强制每一份不小于上一份（非降序枚举）并做上下界剪枝，或用 DP：f[i][j] = f[i-1][j-1] + f[i-j][j]。",
                    1000, 128,
                    List.of(new Sample("7 3\n", "4\n")),
                    true
            )
    );

    PracticeProblemContext(ObjectMapper json) { this.json = json; }

    Optional<Statement> lookup(Models.Problem problem) {
        if (problem == null || problem.code == null) return Optional.empty();
        if ("LG".equalsIgnoreCase(problem.platform)) {
            return lookupLuogu(problem.code.toUpperCase(Locale.ROOT));
        }
        if (!"CF".equalsIgnoreCase(problem.platform)) return Optional.empty();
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

    private Optional<Statement> lookupLuogu(String code) {
        if (!LG_CODE.matcher(code).matches()) return Optional.empty();
        String cacheKey = "LG:" + code;
        synchronized (cache) {
            Cached existing = cache.get(cacheKey);
            if (existing != null && System.currentTimeMillis() - existing.fetchedAt() < 30 * 60_000)
                return Optional.of(existing.statement());
        }
        String url = "https://www.luogu.com.cn/problem/" + code;
        Optional<Statement> result = fetch(url).flatMap(page -> fromLuogu(page, url, code));
        result.ifPresent(statement -> {
            synchronized (cache) {
                cache.put(cacheKey, new Cached(statement, System.currentTimeMillis()));
                if (cache.size() > 128) cache.remove(cache.keySet().iterator().next());
            }
        });
        return result;
    }

    IdeStatement lookupForIde(Models.Problem problem) {
        if (problem == null) {
            return new IdeStatement("unavailable", "", "未找到题目信息。", "", "", "", 2000, 256, List.of(), true);
        }
        String key = problem.id != null ? problem.id : (problem.platform + "-" + problem.code);
        synchronized (ideCache) {
            CachedIde existing = ideCache.get(key);
            if (existing != null && System.currentTimeMillis() - existing.fetchedAt() < 30 * 60_000) {
                return existing.statement();
            }
        }
        Optional<IdeStatement> fetched = Optional.empty();
        if ("CF".equalsIgnoreCase(problem.platform) && problem.code != null) {
            String code = problem.code.toUpperCase(Locale.ROOT);
            var match = CF_CODE.matcher(code);
            if (match.matches()) {
                String origin = "https://codeforces.com/problemset/problem/" + match.group(1) + "/" + match.group(2);
                String mirror = "https://www.luogu.com.cn/problem/CF" + code;
                fetched = fetch(origin).flatMap(page -> fromCodeforcesIde(page, origin));
                if (fetched.isEmpty()) fetched = fetch(mirror).flatMap(page -> fromLuoguIde(page, mirror, "CF" + code));
            }
        } else if ("LG".equalsIgnoreCase(problem.platform) && problem.code != null) {
            String code = problem.code.toUpperCase(Locale.ROOT);
            if (LG_CODE.matcher(code).matches()) {
                String url = "https://www.luogu.com.cn/problem/" + code;
                fetched = fetch(url).flatMap(page -> fromLuoguIde(page, url, code));
            }
        }

        if (fetched.isPresent()) {
            IdeStatement st = fetched.get();
            synchronized (ideCache) {
                ideCache.put(key, new CachedIde(st, System.currentTimeMillis()));
                if (ideCache.size() > 128) ideCache.remove(ideCache.keySet().iterator().next());
            }
            return st;
        }
        IdeStatement builtin = BUILTIN_FALLBACKS.get(key);
        if (builtin != null) return builtin;
        String fallbackUrl = problem.url == null ? "" : problem.url;
        return new IdeStatement(
                "unavailable",
                fallbackUrl,
                "当前网络未能直接拉取完整题面（可能受 OJ 访问限制）。你可以先点击「打开原题」查看题面，或在下方工作区自行编写代码并点击毛怪提交。",
                "请参考原站输入格式。",
                "请参考原站输出格式。",
                "提示：在桌面端打开一次原站或在网络通畅时刷新即可缓存题面与样例。",
                2000, 256,
                List.of(),
                true
        );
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

    static Optional<IdeStatement> fromCodeforcesIde(Document page, String source) {
        Element root = page.selectFirst(".problem-statement");
        if (root == null) return Optional.empty();
        Element cloned = root.clone();
        int timeLimitMs = 2000;
        int memoryLimitMb = 256;
        Element timeEl = cloned.selectFirst(".header .time-limit");
        if (timeEl != null) {
            var m = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*second", Pattern.CASE_INSENSITIVE).matcher(timeEl.text());
            if (m.find()) timeLimitMs = (int) Math.round(Double.parseDouble(m.group(1)) * 1000);
        }
        Element memEl = cloned.selectFirst(".header .memory-limit");
        if (memEl != null) {
            var m = Pattern.compile("([0-9]+)\\s*megabyte", Pattern.CASE_INSENSITIVE).matcher(memEl.text());
            if (m.find()) memoryLimitMb = Integer.parseInt(m.group(1));
        }
        cloned.select("script, style, iframe, object, .section-title, .header").remove();
        Element body = cloned.children().stream().filter(e -> e.normalName().equals("div") && !e.hasAttr("class")).findFirst().orElse(null);
        Element in = cloned.selectFirst(".input-specification");
        Element out = cloned.selectFirst(".output-specification");
        Element note = cloned.selectFirst(".note");
        List<Sample> rows = new ArrayList<>();
        for (Element sample : cloned.select(".sample-test")) {
            var inputs = sample.select(".input pre");
            var outputs = sample.select(".output pre");
            for (int i = 0; i < Math.min(Math.min(inputs.size(), outputs.size()), 6 - rows.size()); i++) {
                rows.add(new Sample(sampleText(inputs.get(i)), sampleText(outputs.get(i))));
            }
            if (rows.size() >= 6) break;
        }
        String desc = paragraphs(body);
        String inText = paragraphs(in);
        String outText = paragraphs(out);
        if (desc.isBlank() || inText.isBlank() || outText.isBlank()) return Optional.empty();
        return Optional.of(new IdeStatement(
                "codeforces", source,
                limit(desc, 7000), limit(inText, 3000), limit(outText, 2400),
                limit(paragraphs(note), 2400),
                Math.max(400, Math.min(timeLimitMs, 10000)),
                Math.max(32, Math.min(memoryLimitMb, 2048)),
                List.copyOf(rows),
                false
        ));
    }

    Optional<IdeStatement> fromLuoguIde(Document page, String source, String expectedPid) {
        Element data = page.selectFirst("script#lentille-context[type=application/json]");
        if (data == null) return Optional.empty();
        try {
            JsonNode problem = json.readTree(data.data()).path("data").path("problem");
            if (!expectedPid.equalsIgnoreCase(problem.path("pid").asText())) return Optional.empty();
            JsonNode content = problem.path("content");
            String background = content.path("background").asText("").strip();
            String description = content.path("description").asText("").strip();
            String mergedDesc = background.isEmpty() ? description : (background + "\n\n" + description);
            String formatI = content.path("formatI").asText("").strip();
            String formatO = content.path("formatO").asText("").strip();
            String hint = content.path("hint").asText("").strip();
            if (mergedDesc.isBlank()) return Optional.empty();
            int timeLimitMs = 1000;
            int memoryLimitMb = 128;
            JsonNode limits = problem.path("limits");
            if (limits.path("time").isArray() && limits.path("time").size() > 0) {
                int t = limits.path("time").get(0).asInt(1000);
                if (t > 0) timeLimitMs = t;
            }
            if (limits.path("memory").isArray() && limits.path("memory").size() > 0) {
                int kb = limits.path("memory").get(0).asInt(131072);
                if (kb > 0) memoryLimitMb = Math.max(16, kb / 1024);
            }
            List<Sample> rows = new ArrayList<>();
            for (JsonNode sample : problem.path("samples")) {
                if (rows.size() >= 6) break;
                if (sample.isArray() && sample.size() == 2) {
                    rows.add(new Sample(limit(sample.path(0).asText(), 1600), limit(sample.path(1).asText(), 1600)));
                }
            }
            return Optional.of(new IdeStatement(
                    "luogu", source,
                    limit(mergedDesc, 7000),
                    limit(formatI.isBlank() ? "见题目描述" : formatI, 3000),
                    limit(formatO.isBlank() ? "见题目描述" : formatO, 2400),
                    limit(hint, 2400),
                    Math.max(400, Math.min(timeLimitMs, 10000)),
                    Math.max(32, Math.min(memoryLimitMb, 2048)),
                    List.copyOf(rows),
                    false
            ));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static String paragraphs(Element element) {
        if (element == null) return "";
        var ps = element.select("p, li");
        if (ps.isEmpty()) return element.text();
        List<String> lines = new ArrayList<>();
        for (Element p : ps) {
            String t = p.text().strip();
            if (!t.isEmpty()) lines.add(t);
        }
        return lines.isEmpty() ? element.text() : String.join("\n\n", lines);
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
