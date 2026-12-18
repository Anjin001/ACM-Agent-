package cn.xunlian;

import java.util.*;

import static cn.xunlian.Models.Question;
import static cn.xunlian.RecallDrills.*;

/** Stable IDs let a submitted sheet be graded or reopened even after another tab gets new questions. */
final class LearningQuestions {
    static final List<String> ROUTES = List.of("foundation", "algorithms");
    // Preserve original IDs and freeze the version of generated questions used in saved assessments.
    private static final String VERSION = "-v1-";
    static final int SET_COUNT = 13;
    private final Map<String, Question> byId = new HashMap<>();
    private final Map<String, List<List<Question>>> sheets = new LinkedHashMap<>();

    LearningQuestions(List<Question> originals) {
        for (String route : ROUTES) {
            var base = originals.stream().filter(q -> route.equals(q.route())).toList();
            List<List<Question>> sets = new ArrayList<>();
            for (int n = 0; n < SET_COUNT; n++) {
                List<Question> set = new ArrayList<>();
                for (int slot = 0; slot < base.size(); slot++) {
                    Question q = n == 0 ? base.get(slot) : variant(base.get(slot), slot, n);
                    if (byId.put(q.id(), q) != null) throw new IllegalStateException("Duplicate question " + q.id());
                    set.add(q);
                }
                sets.add(List.copyOf(set));
            }
            sheets.put(route, List.copyOf(sets));
        }
    }

    static String originalId(String id) {
        int marker = id.indexOf(VERSION);
        return marker < 0 ? id : id.substring(0, marker);
    }

    Question question(String id) { return byId.get(id); }

    int setOf(Question q) {
        int marker = q.id().indexOf(VERSION);
        return marker < 0 ? 0 : Integer.parseInt(q.id().substring(marker + VERSION.length()));
    }

    List<Question> sheet(String route, int index) { return sheets.get(route).get(index); }

    // Look up the entire set from server-owned IDs, never trust submitted order or accept mixed sheets.
    List<Question> submitted(String route, Map<String, Integer> answers) {
        if (answers == null || answers.isEmpty()) return List.of();
        Question first = question(answers.keySet().iterator().next());
        if (first == null || !first.route().equals(route)) return List.of();
        var selected = sheet(route, setOf(first));
        if (answers.size() != selected.size() || selected.stream().anyMatch(q -> !answers.containsKey(q.id()))) {
            return List.of();
        }
        return selected;
    }

    private static Question variant(Question base, int slot, int n) {
        int round = (n - 1) / 2;
        int seed = base.id().hashCode() & 0x7fff;
        // Alternate applications and direct checks, so adjacent sheets change more than just the numbers.
        boolean applied = (slot + n) % 2 == 0;
        Drill drill = applied
                ? application(base.id(), 2 + (round + slot) % 6, new Random(seed * 53L + n))
                : make(base.topic(), "", base.id(), "", seed, round, false);
        return new Question(base.id() + VERSION + n, base.route(), base.topic(), drill.prompt(),
                drill.options(), drill.answer(), drill.explanation(), hints(base.id(), applied));
    }

    private static Drill application(String id, int x, Random rng) {
        return switch (id) {
            case "f-loop" -> {
                int count = 3 + x % 3;
                int end = x + 2 * count;
                yield number(rng, "模拟", "Python 中 sum(range(" + x + ", " + end + ", 2)) 的结果是多少？",
                        count * (x + count - 1), "每次增加 2，最后一项是 " + (end - 2) + "。共 " + count
                                + " 项，首尾两项的平均值为 " + (x + count - 1) + "。");
            }
            case "f-empty" -> number(rng, "模拟", "数组 a 的长度为 n，下标从 0 开始。要访问倒数第 " + x
                    + " 个元素 a[n−" + x + "]，n 最小为多少？", x, "最小合法下标是 0，所以 n−" + x + " ≥ 0。");
            case "f-function" -> number(rng, "递归", "f(0) 返回 0，正整数 n 对应的 f(n) 返回 n + f(n−1)。f(" + x
                    + ") 的返回值是多少？", x * (x + 1) / 2, "逐层展开，得到从 1 加到 " + x + " 的和，即 "
                    + x + " × " + (x + 1) + " / 2。");
            case "f-complexity" -> number(rng, "复杂度分析", "从 i = 1 开始，当 i < " + (1 << x)
                    + " 时执行 i *= 2。循环体共执行几次？", x, "执行 k 次后 i = 2^k。第 " + x + " 次后恰好达到上界，循环停止。");
            case "f-prefix" -> number(rng, "前缀和与差分", "s[i] 表示数组前 i 项之和，下标从 1 开始。已知 s["
                    + (x - 1) + "] = " + (2 * x) + "，s[" + (x + 3) + "] = " + (5 * x + 1)
                    + "。第 " + x + " 项至第 " + (x + 3) + " 项的和是多少？", 3 * x + 1,
                    "保留左端点。区间和是 s[" + (x + 3) + "] − s[" + (x - 1) + "]，即 " + (5*x+1) + " − " + (2*x) + "。");
            case "f-binary" -> number(rng, "二分", "有序数组 [" + (x - 1) + ", " + x + ", " + x + ", "
                    + (x + 1) + ", " + (x + 3) + "] 中，有几个数不超过 " + (x + (x % 2)) + "？",
                    3 + x % 2, "两个 " + x + " 都要保留。第一个严格大于上限的元素下标（从 0 开始）就是所求数量。");
            case "a-dijkstra" -> number(rng, "Dijkstra", "有向图只有 S→A 权 " + x + "、S→B 权 " + (x + 4)
                    + "、A→B 权 2、B→T 权 3。Dijkstra 算出的 S 到 T 的最短距离是多少？", x + 5,
                    "经 A 到达 B 的距离为 " + (x + 2) + "，比直达 B 短 2。最后再加上 B→T 的 3。");
            case "a-knapsack" -> number(rng, "背包DP", "零一背包容量为 " + (2*x) + "。两件物品的（重量，价值）分别为（"
                    + x + "，" + (x+2) + "）和（" + (x+1) + "，" + (x+3) + "）。最大总价值是多少？", x+3,
                    "两件总重 " + (2*x+1) + "，超出容量 1。每件只能取一次，单独选第二件最优。");
            case "a-dsu" -> number(rng, "并查集", "两个互不连通的分量各有 " + x + " 和 " + (x+1)
                    + " 个点。并查集合并它们后，新增多少对能互相到达的无序点对？", x*(x+1),
                    "新增点对的两端分属原来的两个分量。每一对只计算一次，共 " + x + " × " + (x+1) + " 对。");
            case "a-tree" -> number(rng, "树上遍历", "有根树上 u、v 深度为 " + x + "、" + (x+3)
                    + "，最近公共祖先深度为 " + (x/2) + "。u 到 v 的简单路径有几条边？", 2*x+3-2*(x/2),
                    "两点各自走到公共祖先，距离相加得到 " + x + " + " + (x+3) + " − 2 × " + (x/2) + "。");
            case "a-kmp" -> number(rng, "KMP", "用 KMP 在字符串 " + "a".repeat(x+3)
                    + " 中查找模式串 aaa。允许匹配重叠，一共能找到几次？", x+1,
                    "一次匹配后仍可复用后缀 aa。长度为 " + (x+3) + " 的串有 " + (x+1) + " 个长度为 3 的窗口。");
            case "a-dp" -> number(rng, "动态规划", "面值 2 和 3 的硬币数量不限，恰好凑出 " + (3*x-1)
                    + " 元最少需要几枚？", x, "每枚至多 3 元，至少需要 " + x + " 枚。取 " + (x-1) + " 枚 3 元和 1 枚 2 元即可。");
            default -> throw new IllegalArgumentException("Unknown diagnostic question: " + id);
        };
    }

    private static List<String> hints(String id, boolean applied) {
        return switch (id) {
            case "f-loop" -> List.of("先找起始值。", applied ? "相邻项相差 2。" : "相邻项相差 1。", "不取右端点，写出各项再求和。");
            case "f-empty" -> List.of("从下标 0 开始。", "长度为 n 时，最大下标为 n−1。", applied ? "让 n 减去倒数的序号恰好为 0。" : "下标必须严格小于 n。");
            case "f-function" -> List.of("先找递归终点。", "从 f(0) 向上推。", applied ? "每一层加的是当前的 n。" : "忽略打印，返回时每层加 2。");
            case "f-complexity" -> applied
                    ? List.of("列出 i 的前几个值。", "第 k 次翻倍后 i 是 2 的 k 次方。", "i 等于上界时不再执行。")
                    : List.of("固定第一个下标。", "只取第二个下标更大的情况。", "累加 n−1、n−2 一直到 1。");
            case "f-prefix" -> List.of("从右端点的前缀和开始。", "左端点的值应保留。", "只减去左端点前一项的前缀和。");
            case "f-binary" -> List.of("先看条件中是否包括等号。", "注意相同元素出现的位置。", applied ? "找第一个严格超过上限的位置。" : "找不到时返回数组长度。");
            case "a-dijkstra" -> applied
                    ? List.of("先比较到 B 的两条路径。", "从 S 到 A 后尝试松弛 B。", "选较短的距离，再加上 B 到 T 的边权。")
                    : List.of("先比较从 S 直接到达两点的距离。", "经 B 再到 A 时要计入负权边。", "将 A 首次出队的距离减去真正的最短距离。");
            case "a-knapsack" -> applied
                    ? List.of("每件只能用一次。", "检查两件能否同时装入。", "比较所有不超过容量的组合。")
                    : List.of("先看物品能用几次。", "正序更新可能读取本轮结果。", "零一背包倒序，完全背包正序。");
            case "a-dsu" -> applied
                    ? List.of("只统计新连通的点对。", "每个分量各选一个点。", "两边的选择独立，用乘法计数。")
                    : List.of("初始每个点独立。", "合并前先比较根。", "已连通的两个点不会再减少分量数。");
            case "a-tree" -> applied
                    ? List.of("路径经过最近公共祖先。", "分别求两个点向上走的步数。", "两点深度和需要减去两倍祖先深度。")
                    : List.of("把孤立点也看作树。", "森林中每条边都能把两个分量连接起来。", "分量数等于顶点数减去边数。");
            case "a-kmp" -> applied
                    ? List.of("每个合法起点都要考虑。", "一次匹配成功后仍可保留两个 a。", "起点右侧至少还要有两个字符。")
                    : List.of("先比较首尾字符。", "真前缀不能包含整个字符串。", "用逐渐缩短的前缀和等长后缀比较。");
            case "a-dp" -> applied
                    ? List.of("每枚硬币最多贡献 3 元。", "先估计硬币数下界。", "尝试把一枚 3 元换成 2 元。")
                    : List.of("考虑最后一步的长度。", "到达第 i 阶之前只能在 i−1 或 i−2 阶。", "到第 0 阶的空走法也算 1 种。");
            default -> throw new IllegalArgumentException("Missing hints for " + id);
        };
    }
}
