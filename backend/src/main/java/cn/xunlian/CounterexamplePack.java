package cn.xunlian;

import java.util.*;
import java.util.function.ToIntFunction;

/** Versioned, bounded probes; never executes learner code or invokes a model. */
final class CounterexamplePack {
    static final String LEGACY_VERSION = "cf706b-budget-v1";
    static final String VERSION = "cf706b-batch-v2";
    static final String SOURCE = "CF-706-B";
    static final String TARGET = "CF-279-B";

    enum Cause {
        STRICT_LIMIT("把刚好等于预算当作超预算"),
        DUPLICATES("把同价商店合并成一家"),
        COMBINED("预算比较和同价计数都需要检查"),
        FIRST_OVER("多算了第一家超预算商店");
        final String label;
        Cause(String label) { this.label = label; }
    }

    record Probe(String id, List<Integer> prices, int budget, Cause family) {
        Probe { prices = List.copyOf(prices); }
        int expected() { return (int) prices.stream().filter(x -> x <= budget).count(); }
        int predicted(Cause cause) {
            return switch (cause) {
                case STRICT_LIMIT -> (int) prices.stream().filter(x -> x < budget).count();
                case DUPLICATES -> (int) prices.stream().filter(x -> x <= budget).distinct().count();
                case COMBINED -> (int) prices.stream().filter(x -> x < budget).distinct().count();
                case FIRST_OVER -> Math.min(prices.size(), expected() + 1);
            };
        }
        String input() {
            StringJoiner line = new StringJoiner(" ");
            prices.forEach(x -> line.add(String.valueOf(x)));
            return prices.size() + "\n" + line + "\n1\n" + budget;
        }
    }

    private static final List<Probe> FIXED = List.of(
            new Probe("outside", List.of(2, 9), 5, Cause.FIRST_OVER),
            new Probe("same", List.of(4, 4, 9), 5, Cause.DUPLICATES),
            new Probe("at", List.of(5), 5, Cause.STRICT_LIMIT),
            new Probe("mixed", List.of(4, 4, 5), 5, Cause.COMBINED),
            new Probe("below", List.of(2, 4), 5, null),
            new Probe("above", List.of(6, 7), 5, Cause.FIRST_OVER));

    private static final List<Integer> BATCH_PRICES = List.of(2, 4, 4, 5, 9);
    private static final List<Probe> BATCH = List.of(
            new Probe("outside", BATCH_PRICES, 1, Cause.FIRST_OVER),
            new Probe("same", BATCH_PRICES, 6, Cause.DUPLICATES),
            new Probe("at", BATCH_PRICES, 2, Cause.STRICT_LIMIT),
            new Probe("touch", BATCH_PRICES, 4, null),
            new Probe("mixed", BATCH_PRICES, 5, Cause.COMBINED),
            new Probe("max", BATCH_PRICES, 9, null));

    record Check(String status, Cause candidate, List<Integer> expected, List<Integer> actual,
                 List<Integer> witnessNumbers, List<Integer> contrastNumbers) {}

    static List<Probe> ordered(Cause prior) { return ordered(LEGACY_VERSION, prior); }

    static List<Probe> ordered(String version, Cause prior) {
        List<Probe> pack = switch (version) {
            case LEGACY_VERSION -> FIXED;
            case VERSION -> BATCH;
            default -> throw new IllegalArgumentException("不支持的用例版本");
        };
        if (prior == null) return pack;
        return pack.stream().sorted(Comparator.comparingInt(p -> p.family() == prior ? 0 : 1)).toList();
    }

    static String batchInput(List<Probe> probes) {
        if (probes.isEmpty() || probes.stream().anyMatch(p -> !p.prices().equals(BATCH_PRICES)))
            throw new IllegalArgumentException("不能合并旧版用例");
        return BATCH_PRICES.size() + "\n" + BATCH_PRICES.stream().map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(" ")) + "\n" + probes.size() + "\n"
                + probes.stream().map(p -> String.valueOf(p.budget()))
                .collect(java.util.stream.Collectors.joining("\n")) + "\n";
    }

    static List<Integer> parseOutput(String output, int expected) {
        if (output == null || output.length() > 512)
            throw new IllegalArgumentException("请只粘贴程序输出的整数，不要包含提示或调试日志");
        String s = output.strip();
        String[] words = s.isEmpty() ? new String[0] : s.split("(?U)\\s+");
        if (words.length != expected)
            throw new IllegalArgumentException("应有 " + expected + " 个整数，收到 " + words.length + " 个");
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            if (!words[i].matches("[+-]?[0-9]{1,10}"))
                throw new IllegalArgumentException("第 " + (i+1) + " 项不是整数；请去掉提示和调试日志");
            try { numbers.add(Integer.parseInt(words[i])); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("第 " + (i+1) + " 项超出可核对的整数范围"); }
        }
        return List.copyOf(numbers);
    }

    static Check check(List<Probe> probes, List<Integer> actual) {
        if (actual.size() != probes.size() || actual.stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("每个查询应有一个整数输出");
        List<Integer> expected = probes.stream().map(Probe::expected).toList();
        List<Integer> witness = new ArrayList<>();
        for (int i = 0; i < probes.size(); i++) if (!Objects.equals(expected.get(i), actual.get(i))) witness.add(i + 1);
        if (witness.isEmpty()) return new Check("match", null, expected, List.copyOf(actual), List.of(), List.of());
        List<Cause> matches = Arrays.stream(Cause.values()).filter(c ->
                probes.stream().map(p -> p.predicted(c)).toList().equals(actual)).toList();
        Cause candidate = matches.size() == 1 ? matches.get(0) : null;
        return new Check(candidate == null ? "unattributed" : "compatible", candidate, expected, List.copyOf(actual),
                List.copyOf(witness), distinguishingSubset(probes, actual));
    }

    // An exact small set cover: keep every distinction among the reference, named behaviors,
    // and actual output that the full suite could establish. Ties prefer earlier, smaller indices.
    static List<Integer> distinguishingSubset(List<Probe> probes, List<Integer> actual) {
        if (probes.size() > 12) throw new IllegalArgumentException("probe budget");
        List<List<Integer>> signatures = new ArrayList<>();
        signatures.add(probes.stream().map(Probe::expected).toList());
        for (Cause c : Cause.values()) signatures.add(probes.stream().map(p -> p.predicted(c)).toList());
        signatures.add(actual);
        List<Integer> distinctions = new ArrayList<>();
        for (int i = 0; i < signatures.size(); i++) for (int j = i + 1; j < signatures.size(); j++) {
            int mask = 0;
            for (int k = 0; k < probes.size(); k++)
                if (!Objects.equals(signatures.get(i).get(k), signatures.get(j).get(k))) mask |= 1 << k;
            if (mask != 0) distinctions.add(mask);
        }
        for (int size = 1; size <= probes.size(); size++) for (int mask = 1; mask < (1 << probes.size()); mask++) {
            if (Integer.bitCount(mask) != size) continue;
            boolean covers = true;
            for (int distinction : distinctions) if ((distinction & mask) == 0) { covers = false; break; }
            if (!covers) continue;
            List<Integer> list = new ArrayList<>();
            for (int i = 0; i < probes.size(); i++) if ((mask & (1 << i)) != 0) list.add(i + 1);
            return List.copyOf(list);
        }
        return List.of();
    }

    static int firstWitness(List<Probe> probes, ToIntFunction<Probe> program, int limit) {
        if (limit < 1 || limit > probes.size()) throw new IllegalArgumentException("probe budget");
        for (int i = 0; i < limit; i++) if (probes.get(i).expected() != program.applyAsInt(probes.get(i))) return i + 1;
        return limit + 1;
    }
}
