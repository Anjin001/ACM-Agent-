package cn.xunlian;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecallDrillsTest {
    @Test
    void variationsAreReproducibleDistinctAndHaveOneValidChoice() {
        var topics = List.of("二分","背包DP","并查集","Dijkstra","前缀和与差分","字符串","树上遍历","动态规划",
                "递归","模拟","计算几何","复杂度分析","构造","组合计数","多项式与FFT","贪心","数学","双指针","数据结构","拓扑排序","快速幂");
        for (String topic : topics) {
            for (int seed = -7; seed <= 7; seed++) {
                for (int round = 0; round < 6; round++) {
                    var d = RecallDrills.make(topic, "算法", "", "", seed, round, seed > 0);
                    assertThat(d).isEqualTo(RecallDrills.make(topic, "算法", "", "", seed, round, seed > 0));
                    assertThat(d.options()).doesNotHaveDuplicates().hasSizeBetween(3,4);
                    assertThat(d.answer()).isBetween(0, d.options().size()-1);
                    assertThat(d.explanation()).isNotBlank();
                    assertThat(d.prompt()).isNotEqualTo(RecallDrills.make(topic, "算法", "", "", seed, round+1, seed > 0).prompt());
                }
            }
        }
    }

    @Test
    void duplicateBoundariesAndEmptyRangesAreCalculatedIndependently() {
        for (int seed = -2; seed <= 9; seed++) {
            int x = 2 + Math.floorMod(seed/7,6);
            int variant = Math.floorMod(seed,6);
            int target = switch (variant) { case 2 -> x+5; case 3 -> x-3; case 4 -> x+2; default -> x; };
            var values = List.of(x-2,x,x,x,x+1,x+4);
            for (boolean hard : List.of(true,false)) {
                var d = RecallDrills.make("二分","边界","","",seed,0,hard);
                long expected = values.stream().filter(n -> !hard || n > x-2)
                        .filter(n -> variant % 2 == 1 ? n <= target : n < target).count();
                assertThat(d.options().get(d.answer())).isEqualTo(String.valueOf(expected));
            }
        }
    }

    // Recover inputs from the visible question and solve them by independent methods.
    // A stable or in-range answer index alone cannot catch a wrong answer key.
    private static int[] numbers(RecallDrills.Drill item) {
        return Pattern.compile("\\d+").matcher(item.prompt()).results().mapToInt(m -> Integer.parseInt(m.group())).toArray();
    }

    private static void check(RecallDrills.Drill d, Object expected) {
        assertThat(d.options().get(d.answer())).as(d.prompt()).isEqualTo(String.valueOf(expected));
    }

    @Test
    void visibleGeometryAndStringQuestionsMatchCrossProductsAndEnumeratedBorders() {
        for (int seed = -32; seed < 32; seed++) {
            for (int round = 0; round < 12; round++) {
                var geometry = RecallDrills.make("计算几何", "边界", "", "", seed, round, true);
                int[] v = numbers(geometry);
                int cross = (v[2] - v[0]) * (v[5] - v[3]) - (v[3] - v[1]) * (v[4] - v[2]);
                check(geometry, cross == 0 ? "共线" : cross > 0 ? "左转" : "右转");
                var borders = RecallDrills.make("字符串", "算法", "", "", seed, round, false);
                String word = borders.prompt().split(" ")[1];
                int longest = 0;
                for (int i = 1; i < word.length(); i++) {
                    if (word.endsWith(word.substring(0, i))) longest = i;
                }
                check(borders, longest);
            }
        }
    }

    private static int ways(int steps) {
        if (steps < 0) return 0;
        return steps == 0 ? 1 : ways(steps - 1) + ways(steps - 2);
    }

    @Test
    void visibleDynamicProgrammingCountingAndModularQuestionsMatchBruteForce() {
        for (int seed = -32; seed < 32; seed++) {
            for (int round = 0; round < 12; round++) {
                var stairs = RecallDrills.make("动态规划", "算法", "", "", seed, round, true);
                check(stairs, ways(numbers(stairs)[3]));
                var data = RecallDrills.make("数据结构", "算法", "", "", seed, round, true);
                int n = numbers(data)[0], pairs = 0;
                for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) pairs++;
                check(data, pairs);
                var power = RecallDrills.make("快速幂", "算法", "", "", seed, round, false);
                int value = 1, exponent = numbers(power)[1];
                for (int i = 0; i < exponent; i++) value = (value * 2) % 7;
                check(power, value);
                var match = RecallDrills.make("字符串", "算法", "", "前缀 w", seed, round, false);
                String word = match.prompt().split(" ")[1];
                int count = 0;
                for (int i = 0; i < word.length(); i++)
                    for (int j = i + 1; j < word.length(); j++)
                        for (int k = j + 1; k < word.length(); k++)
                            if (word.charAt(i) == 'w' && word.charAt(j) == 'o' && word.charAt(k) == 'w') count++;
                check(match, count);
            }
        }
    }

    @Test
    void countingAndConvolutionBoundariesAgreeWithEnumeratedSelectionsAndOutputIndices() {
        for (int seed = -32; seed < 32; seed++) {
            for (int round = 0; round < 12; round++) {
                var basic = RecallDrills.make("组合计数", "边界", "", "", seed, round, false);
                var advanced = RecallDrills.make("组合计数", "边界", "", "", seed, round, true);
                int[] params = numbers(advanced);
                assertThat(numbers(basic)).containsExactly(params);
                int a = params[0], b = params[1], k = params[2], count = 0;
                var valid = new java.util.HashSet<Integer>();
                for (int mask = 0; mask < 1 << (a+b); mask++) {
                    if (Integer.bitCount(mask) != k) continue;
                    int colored = Integer.bitCount(mask >>> a);
                    valid.add(colored);
                    count += 1 << colored;
                }
                check(basic, valid.size());
                check(advanced, count);
                assertThat(advanced.options()).doesNotHaveDuplicates().hasSize(4);
                var fft = RecallDrills.make("多项式与FFT", "边界", "", "", seed, round, true);
                int[] lengths = numbers(fft);
                int largest = (lengths[0] - 1) + (lengths[1] - 1);
                int expected = 1;
                while (expected <= largest) expected *= 2;
                check(fft, expected);
            }
        }
        assertThat(RecallDrills.make("组合计数","边界","","数组越界",4,0,true).skill()).contains("下标");
    }
}
