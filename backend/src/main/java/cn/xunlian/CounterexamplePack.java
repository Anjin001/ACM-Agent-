package cn.xunlian;

import java.util.*;
import java.util.function.ToIntFunction;

/** Versioned, bounded probes; never executes learner code or invokes a model. */
final class CounterexamplePack {
    static final String VERSION = "cf706b-budget-v1";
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

    record Check(String status, Cause candidate, List<Integer> expected, List<Integer> actual,
                 List<Integer> witnessNumbers, List<Integer> contrastNumbers) {}

    static List<Probe> ordered(Cause prior) {
        if (prior == null) return FIXED;
        return FIXED.stream().sorted(Comparator.comparingInt(p -> p.family() == prior ? 0 : 1)).toList();
    }

    static Check check(List<Probe> probes, List<Integer> actual) {
        if (actual.size() != probes.size() || actual.stream().anyMatch(x -> x == null || x < 0 || x > 1_000_000))
            throw new IllegalArgumentException("每组输入填写一个非负整数");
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
