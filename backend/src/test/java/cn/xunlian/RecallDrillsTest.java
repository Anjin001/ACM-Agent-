package cn.xunlian;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecallDrillsTest {
    @Test
    void variationsAreReproducibleDistinctAndHaveOneValidChoice() {
        var topics = List.of("二分","背包DP","并查集","Dijkstra","前缀和与差分","字符串","树上遍历","动态规划",
                "递归","模拟","计算几何","复杂度分析","构造","贪心","数学","双指针","数据结构","拓扑排序","快速幂");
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
}
