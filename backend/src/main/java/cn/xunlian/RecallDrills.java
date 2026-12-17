package cn.xunlian;

import java.util.*;

/** Small, reproducible variations. Only the prompt/options cross the wire before the first answer. */
final class RecallDrills {
    private RecallDrills() {}

    record Drill(String skill, String prompt, List<String> options, int answer, String explanation) {}

    static Drill make(String topic, String cause, String origin, String evidence, int seed, int round, boolean advanced) {
        int variant = Math.floorMod(seed + round, 6);
        int x = 2 + Math.floorMod(seed / 7 + round, 6);
        Random rng = new Random(seed * 37L + round);
        // Prefer a concrete failure over a broad tag on a multi-tag problem.
        if (cause.equals("时间")) {
            int budget = 40 + 5 * x;
            int review = 5 + variant;
            int next = 15 + x;
            return number(rng, "比赛 · 止损点", "还剩 " + budget + " 分钟，下一题至少需要 " + next
                    + " 分钟，提交前还要留 " + review + " 分钟检查。当前题最多再投入几分钟？",
                    budget - next - review, "先倒排检查和下一题的预算，再给当前题设一个明确的换题点。");
        }
        if (cause.equals("复杂度") || topic.equals("复杂度分析") || topic.equals("枚举")) {
            int n = x * (advanced ? 10000 : 10);
            long pairs = (long) n * (n - 1) / 2;
            return choice(rng, "循环次数", "当 n = " + n + "，枚举所有满足 0 ≤ i < j < n 的下标对，循环体执行多少次？",
                    "" + pairs, "固定 i 后有 n − i − 1 个 j。总次数是 n(n − 1)/2，乘法中间值也要留够位数。",
                    "" + (pairs + n), "" + (pairs * 2), "" + ((long) n * n));
        }
        if (cause.equals("实现") && evidence.matches("(?s).*(溢出|long long|爆 int|整数范围).*")) {
            int n = 50000 + x * 1000;
            return choice(rng, "整数范围", "C++ 中 int 为 32 位，正整数 n = " + n
                    + "。哪种表达式能安全求出 n²？", "1LL * n * n",
                    "先把左操作数提升为 64 位。乘完后再转换，32 位有符号乘法已经溢出。",
                    "(long long)(n * n)", "n * n * 1LL", "n * n + 0LL");
        }
        if (topic.equals("构造") || topic.equals("位运算") || evidence.contains("二进制拆分")) {
            int k = x + 1;
            int goal = (1 << k) + variant * (1 << (k - 3));
            return number(rng, "构造 · 连续覆盖", "选 k 个正整数，每个数至多用一次。想用子集和覆盖 0 到 " + goal
                    + " 的每个整数，k 最小是多少？", k + 1, "k 个数最多有 2^k 个不同的子集和。用 1, 2, 4, … 连续覆盖到 2^k − 1，所以还要把 0 算进去。");
        }
        if (evidence.contains("首尾相同") || evidence.contains("首尾字符")) {
            int left = x, right = 1 + variant;
            String word = "a".repeat(left) + "bc" + "a".repeat(right);
            return number(rng, "字符串 · 去重计数", "从 " + word + " 中删掉一个连续非空区间，让剩下的字符全是 a（允许空串）。有多少种删除区间？",
                    (1 + left) * (1 + right), "必须删掉中间的 bc。可以分别保留左侧 0 到 " + left + " 个、右侧 0 到 " + right + " 个 a，左右独立选择。");
        }
        if (evidence.contains("十字中心") || evidence.contains("四个方向")) {
            int side = x + 1;
            return number(rng, "模拟 · 重复计数", "以同一个格子为中心，上下左右四条臂各长 " + side
                    + "，每条臂都把中心算入。整个十字一共占多少个格子？", 4 * side - 3, "中心出现 4 次，保留 1 次。其余格子各计一次。");
        }
        if (evidence.contains("前缀 w") || evidence.contains("后缀 ow")) {
            int a = x, b = 1 + variant;
            return number(rng, "字符串 · 子序列计数", "字符串 " + "w".repeat(a) + "o".repeat(b) + "ww"
                    + " 中，按下标选出子序列 wow 有多少种方法？", a * b * 2,
                    "固定中间的 o，左边 w 的个数与右边 w 的个数相乘，再对所有 o 求和。");
        }
        // A generic "边界" label on a combinatorics or transform problem is not
        // evidence of an array indexing error. Specific implementation notes still win.
        if (evidence.contains("数组越界") || evidence.contains("下标越界") || origin.equals("f-empty"))
            return indexing(rng, x);
        if (topic.equals("组合计数")) return counting(rng, x, variant, advanced);
        if (topic.equals("多项式与FFT") || topic.equals("NTT")) {
            int base = 1 << (advanced ? x + 4 : x);
            int left = base / 2 + 1, right = base / 2 + variant - 1;
            int terms = left + right - 1;
            int length = Integer.highestOneBit(terms - 1) << 1;
            return choice(rng, "卷积 · 补零长度", "两个系数数组长度分别为 " + left + " 和 " + right
                    + "。要算完整线性卷积，变换长度只能取 2 的幂。为避免循环回绕，最小长度是？",
                    "" + length, "最高下标为 (" + left + " − 1) + (" + right + " − 1)，共 " + terms
                    + " 项。取不小于项数的最小 2 的幂，刚好相等时不用再翻倍。",
                    "" + length / 2, "" + length * 2, "" + length * 4);
        }
        if (topic.equals("二分") || topic.equals("二分答案")) {
            int[] a = {x - 2, x, x, x, x + 1, x + 4};
            int target = switch (variant) {
                case 2 -> x + 5;
                case 3 -> x - 3;
                case 4 -> x + 2;
                default -> x;
            };
            boolean strict = variant % 2 == 1;
            int index = 0;
            while (index < a.length && (strict ? a[index] <= target : a[index] < target)) index++;
            if (advanced) {
                return number(rng, "二分 · 区间计数", "有序数组 " + Arrays.toString(a)
                        + " 中，有多少个数满足 " + (x - 2) + " < a[i] " + (strict ? "≤ " : "< ") + target + "？",
                        Math.max(0, index - 1), "左端取第一个严格大于 " + (x - 2) + " 的位置 1，右端取第一个"
                                + (strict ? " > " : " ≥ ") + target + " 的位置 " + index + "。右端减左端，空区间按 0 计。");
            }
            return number(rng, "二分 · 插入点", "下标从 0 开始，" + Arrays.toString(a) + " 中第一个"
                    + (strict ? " > " : " ≥ ") + target + " 的位置是？不存在时返回数组长度。",
                    index, (strict ? "严格大于要越过所有相等元素。" : "大于等于要保留最靠左的相等元素。")
                            + (index == a.length ? "没有符合条件的值，返回长度 6。" : "最左的合法下标是 " + index + "。"));
        }
        if (topic.equals("前缀和与差分") || topic.equals("树状数组") || topic.equals("线段树")) {
            int l = variant % 3 + 1, r = l + x;
            return choice(rng, "区间 · 左端点", "s[0] = 0，s[i] 表示前 i 项之和。闭区间 [" + l + ", " + r
                    + "] 的和是？下标从 1 开始。", diff(r, l - 1), "右端要包含第 " + r
                    + " 项，减去左端之前的 " + (l - 1) + " 项。", diff(r, l), diff(r - 1, l - 1), diff(r - 1, l));
        }
        if (topic.equals("并查集") || topic.equals("最小生成树")) {
            int n = 5 + x;
            return number(rng, "并查集 · 重复合并", n + " 个点初始各自成组。依次合并 (1,2)、(2,3)、(3,1)、(4,5)，"
                    + "最后还有几个连通块？", n - 3, "合并前先比较根。第 3 次两端已连通，只有 3 次合并减少了连通块。");
        }
        if (topic.equals("Dijkstra") || topic.equals("最短路") || topic.equals("Bellman-Ford与SPFA")) {
            int direct = x + 1;
            return number(rng, "最短路 · 负边", "有向图只有 S→A 权 " + x + "、S→B 权 " + direct
                    + "、B→A 权 −" + x + " 三条边。若 Dijkstra 把第一次出队的 A 永久定型，会比真实最短距离大多少？",
                    x - 1, "经 B 到 A 的长度为 1，小于 A 第一次出队的 " + x + "。负边可能破坏定型前提。");
        }
        if (topic.equals("树上遍历") || topic.equals("图论") || topic.equals("广度优先搜索")
                || topic.equals("搜索") || topic.equals("深度优先搜索")) {
            int n = 5 + x;
            return number(rng, "图 · 连通性", "一个含 " + n + " 个顶点的无向森林，恰有 " + (n - 3 - variant % 2)
                    + " 条边。用遍历覆盖所有顶点，最少需要从几个起点分别出发？", 3 + variant % 2,
                    "无环时每条边恰好合并两个连通块，所以连通块数等于顶点数减边数。孤立点也算一个。");
        }
        if (topic.equals("背包DP")) {
            boolean complete = variant % 2 == 1;
            int value = x + 2;
            return choice(rng, "背包 · 更新方向", "容量 " + (x * 2) + "，只有一种重量 " + x + "、价值 " + value
                    + " 的物品，" + (complete ? "可以无限取" : "最多取一件") + "。用一维最大价值 DP，哪种更新顺序和答案都正确？",
                    complete ? "升序，" + (2 * value) : "降序，" + value,
                    complete ? "完全背包升序更新，允许再次利用本轮刚算出的状态。" : "零一背包容量降序更新，避免同一件被本轮重复使用。",
                    complete ? "降序，" + value : "升序，" + (2 * value), "升序，" + value, "降序，" + (2 * value));
        }
        if (topic.contains("DP") || topic.equals("动态规划") || topic.equals("记忆化搜索")) {
            int n = x + 1;
            int a = 1, b = 1;
            for (int i = 2; i <= n; i++) { int tmp = a + b; a = b; b = tmp; }
            return number(rng, "递推 · 空状态", "从 0 出发，每步走 1 或 2 阶。到第 " + n + " 阶有多少种不同走法？",
                    b, "按最后一步拆分。dp[0] = 1 表示空走法，dp[1] = 1，此后 dp[i] = dp[i−1] + dp[i−2]。");
        }
        if (topic.contains("字符串") || topic.equals("KMP") || topic.equals("AC自动机") || topic.equals("Trie")) {
            String s = "ab".repeat(2 + variant % 3) + (variant % 2 == 0 ? "a" : "c");
            return number(rng, "字符串 · 前后缀", "字符串 " + s + " 的最长相等真前缀和真后缀有多长？允许重叠。",
                    s.endsWith("c") ? 0 : s.length() - 2, s.endsWith("c") ? "末尾 c 在前面没有出现，不存在非空相等真前后缀。"
                            : "不能取整个串。错开 2 位后前后缀完全匹配，错开 1 位不匹配。");
        }
        if (topic.equals("计算几何") || topic.equals("凸包")) {
            int y = 1 + variant;
            int v = variant % 3 - 1;
            return choice(rng, "几何 · 方向", "A=(0,0)，B=(" + x + "," + y + ")，C=(" + 2*x + "," + (2*y+v)
                    + ")。从 A 走向 B 再到 C，转向如何？", v == 0 ? "共线" : v > 0 ? "左转" : "右转",
                    "用 AB × AC 的符号判断。本题有向叉积为 " + (x*v) + "，正值左转，负值右转，零表示共线。",
                    v == 0 ? "左转" : "共线", v < 0 ? "左转" : "右转");
        }
        if (topic.equals("递归")) {
            return number(rng, "递归 · 返回值", "f(0) 返回 1，n > 0 时 f(n) 先打印 n，再返回 f(n−1) + 2。调用方拿到的 f("
                    + x + ") 返回值是多少？", 2*x+1, "打印是副作用。每次返回向调用方交回上一层结果加 2，基例返回 1。");
        }
        if (origin.equals("f-loop")) {
            return number(rng, "模拟 · 右端点", "在 Python 里，sum(range(" + x + ", " + (x + 4) + ")) 等于多少？",
                    4*x+6, "range 包含起点，不包含终点。累加的是从 " + x + " 到 " + (x+3) + " 的四个数。");
        }
        if (topic.equals("贪心") || topic.equals("排序")) {
            return number(rng, "区间贪心 · 相接", "半开区间 [0," + x + ")、[1," + (x+2) + ")、[" + x + ","
                    + (x+1) + ")、[" + (x+1) + "," + (x+3) + ") 中，最多能选几个互不相交的区间？",
                    3, "按结束时间升序选。半开区间允许下一段从上一段的右端点开始，第 1、3、4 段可以相接。");
        }
        if (topic.equals("数学") || topic.equals("数论")) {
            int mod = x + 1 + variant;
            return number(rng, "取模 · 负数", "令 M = " + mod + "。与 −" + x + " 同余且在 [0, M) 中的整数是多少？",
                    mod - x, "对负数先取余，再加 M 后重新取余，就能得到非负代表元。");
        }
        if (topic.equals("双指针") || topic.equals("单调队列")) {
            int k = variant + 1;
            return number(rng, "滑动窗口 · 长度", "长度为 " + (x+k) + " 的数组，每次右移一格，恰好长为 " + k
                    + " 的连续窗口一共有几个？", x+1, "从 0 开始，最后一个合法起点为 n−k，别漏掉第一个起点。");
        }
        if (topic.equals("哈希与映射") || topic.equals("数据结构") || topic.equals("离散化")) {
            return number(rng, "计数 · 先查再加", "依次读入 " + x + " 个相同的数。每次先把该数之前的出现次数累加到答案，"
                    + "再更新频次。初始频次和答案都为 0，最终答案是多少？", x*(x-1)/2, "每次只会与前面的数配成一对。先加频次会把本次也算进去。");
        }
        if (topic.equals("拓扑排序") || topic.equals("强连通分量")) {
            return number(rng, "拓扑排序 · 环", "有向图只有边 1→2、2→3、3→2，其余 " + x
                    + " 个点均孤立。不断移除入度为 0 的点，最终能移除几个点？", x+1, "顶点 1 和所有孤立点都能移除。2 和 3 互相依赖，入度始终不为 0。");
        }
        if (topic.equals("质数与筛法") || topic.equals("快速幂")) {
            int exp = 2*x + variant;
            return number(rng, "模运算 · 周期", "2 的 " + exp + " 次方除以 7 的余数是多少？",
                    1 << (exp % 3), "2³ ≡ 1 (mod 7)，把指数按 3 取余，再求对应幂。");
        }
        if (cause.equals("实现") || cause.equals("边界")) return indexing(rng, x);
        // A generic reading check is deliberately labelled, never passed off as a test of this algorithm.
        return number(rng, "通用自检 · 读题", "输入首行是组数 T = " + x + "。每组先读一个 n = " + (variant + 2)
                + "，再读 n 个数。包括首行，整个输入共有几个整数？", 1 + x * (variant + 3),
                "把整份输入和单组输入分开。组数只读一次，每组还需读长度，所以共 1 + T × (1 + n) 个整数。");
    }

    private static Drill indexing(Random rng, int x) {
        return choice(rng, "下标 · 空输入", "数组长度可能是 0 到 " + (x + 2) + "，下标从 0 开始。实际长度为 n 时，哪一项恰好判断 a["
                + x + "] 可以访问？", "n > " + x, "长度为 n 时合法下标在 [0, n) 内。下标和长度相等时依然越界。",
                "n ≥ " + x, "n > " + (x + 1), "n > 0");
    }

    private static Drill counting(Random rng, int x, int variant, boolean advanced) {
        int a = 2 + x % 3, b = 2 + variant % 3;
        int k = switch (variant) {
            case 0 -> a + 1;
            case 1 -> a;
            case 2 -> a + b;
            case 3 -> a + b + 1;
            case 4 -> b;
            default -> a + b - 1;
        };
        int lo = Math.max(0, k - a), hi = Math.min(b, k);
        String bounds = "设取 j 个乙类位置，需同时满足 0 ≤ j ≤ " + b + " 和 0 ≤ " + k + " − j ≤ " + a
                + "。合法范围是 [" + lo + ", " + hi + "]。";
        if (!advanced) {
            return number(rng, "组合计数 · 枚举边界", "甲类有 " + a + " 个位置，乙类有 " + b
                    + " 个位置。每个位置最多选一次，恰选 " + k + " 个。所选乙类位置的数量有几种可能？",
                    Math.max(0, hi - lo + 1), bounds + (lo > hi ? "区间为空，没有合法取法。" : "两端都能取，别漏掉加一。"));
        }
        int answer = 0;
        var terms = new StringJoiner(" + ");
        for (int j = lo; j <= hi; j++) {
            int term = choose(b, j) * choose(a, k - j) * (1 << j);
            terms.add(String.valueOf(term));
            answer += term;
        }
        String why = bounds + (lo > hi ? "左端大于右端，取法为 0。"
                : "每项为 C(" + b + ", j) × C(" + a + ", " + k + " − j) × 2^j。合计 " + terms + " = " + answer + "。");
        Set<Integer> distractors = new LinkedHashSet<>();
        for (int value : List.of(choose(a + b, k), 1 << b, answer / 2, answer + 1, answer + 2, answer + 3)) {
            if (value != answer) distractors.add(value);
            if (distractors.size() == 3) break;
        }
        return choice(rng, "组合计数 · 边界与重数", "有 " + a + " 个甲类位置和 " + b
                + " 个乙类位置，各位置互异、至多选一次。恰选 " + k + " 个位置，每个选中的乙类位置还要涂红或白。共有几种方案？",
                String.valueOf(answer), why, distractors.stream().map(String::valueOf).toArray(String[]::new));
    }

    private static int choose(int n, int k) {
        if (k < 0 || k > n) return 0;
        int count = 1;
        for (int i = 1; i <= k; i++) count = count * (n - i + 1) / i;
        return count;
    }

    private static String diff(int end, int before) { return "s[" + end + "] − s[" + before + "]"; }

    private static Drill number(Random rng, String skill, String prompt, int value, String explanation) {
        int low = Math.max(0, value - rng.nextInt(4));
        List<String> wrong = new ArrayList<>();
        for (int i = low; i < low + 4; i++) if (i != value) wrong.add(String.valueOf(i));
        return choice(rng, skill, prompt, "" + value, explanation, wrong.toArray(String[]::new));
    }

    private static Drill choice(Random rng, String skill, String prompt, String answer, String explanation, String... wrong) {
        List<String> options = new ArrayList<>(List.of(wrong));
        options.add(answer);
        Collections.shuffle(options, rng);
        return new Drill(skill, prompt, List.copyOf(options), options.indexOf(answer), explanation);
    }
}
