package cn.xunlian;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NlpTest {

    @Test
    void parsesChineseDurations() {
        assertThat(Nlp.duration("半小时")).isEqualTo(30);
        assertThat(Nlp.duration("一个半小时")).isEqualTo(90);
        assertThat(Nlp.duration("两小时")).isEqualTo(120);
        assertThat(Nlp.duration("四十分钟")).isEqualTo(40);
        assertThat(Nlp.duration("二十五分钟")).isEqualTo(25);
        assertThat(Nlp.duration("一刻钟")).isEqualTo(15);
        assertThat(Nlp.duration("９０分钟")).isEqualTo(90);
        assertThat(Nlp.duration("随便说说")).isZero();
    }

    @Test
    void fillsWeekdaySlotsAndHandlesNegation() {
        LocalDate tuesday = LocalDate.of(2026, 11, 10);
        Nlp.TimeIntent intent = Nlp.timeIntent("这周六抽半小时，周四没时间", tuesday);
        assertThat(intent.matched()).isTrue();
        assertThat(intent.overrides()).containsEntry(5, 30).containsEntry(3, 0);
        assertThat(Nlp.echo(intent)).contains("周六 30 分钟").contains("周四休息");
    }

    @Test
    void supportsDailyWeekendAndRelativeDays() {
        LocalDate tuesday = LocalDate.of(2026, 11, 10);
        assertThat(Nlp.timeIntent("每天30分钟", tuesday).overrides()).hasSize(7);

        Nlp.TimeIntent weekend = Nlp.timeIntent("周末两小时", tuesday);
        assertThat(weekend.overrides()).containsEntry(5, 120).containsEntry(6, 120);

        Nlp.TimeIntent tomorrow = Nlp.timeIntent("明天一小时", tuesday);
        assertThat(tomorrow.overrides()).containsEntry(2, 60);
    }

    @Test
    void algorithmsAndRatingNumbersAreNotDurations() {
        assertThat(Nlp.duration("二分、三分和二分图匹配，练 1900 分题")).isZero();
        assertThat(Nlp.duration("1900分")).isZero();
        assertThat(Nlp.duration("二分钟")).isEqualTo(2);
        assertThat(Nlp.duration("30分")).isEqualTo(30);
        assertThat(Nlp.duration("1.5h")).isEqualTo(90);
        assertThat(Nlp.duration("一个小时三十分钟")).isEqualTo(90);
        assertThat(Nlp.duration("2个半小时")).isEqualTo(150);
        assertThat(Nlp.duration("9小时")).isEqualTo(480);
        assertThat(Nlp.timeIntent("本周不练二分，只练图论").overrides()).isEmpty();
        assertThat(Nlp.timeIntent("每天只练二分和三分").overrides()).isEmpty();
        for (String request : List.of("本周只练二分和搜索，每天训练 90 分钟。",
                "每天训练 90 分钟，本周只练二分和搜索。", "每天只练二分、搜索 90 分钟", "CF 1900分，每日 90min"))
            assertThat(Nlp.timeIntent(request).overrides().values()).as(request).hasSize(7).containsOnly(90);
    }

    @Test
    void dailyScheduleCanHaveExceptionsInEitherOrder() {
        LocalDate tuesday = LocalDate.of(2026, 11, 10);
        for (String request : List.of("周日休息，每天90分钟，周六2小时", "每天 90 分钟周六两小时周日休息"))
            assertThat(Nlp.timeIntent(request,tuesday).overrides()).hasSize(7)
                    .containsEntry(0,90).containsEntry(4,90).containsEntry(5,120).containsEntry(6,0);
        assertThat(Nlp.timeIntent("工作日 45 分钟，周末每天一个半小时，明天休息",tuesday).overrides())
                .hasSize(7).containsEntry(0,45).containsEntry(2,0).containsEntry(4,45)
                .containsEntry(5,90).containsEntry(6,90);
        assertThat(Nlp.timeIntent("隔天 60 分钟",tuesday).overrides()).containsEntry(1,60).containsEntry(2,0);
    }

    @Test
    void extractsCausesAndRespectsNegation() {
        List<String> tags = Nlp.causes("又是二分边界写错，最后还超时了").stream().map(Nlp.Cause::tag).toList();
        assertThat(tags).contains("边界", "复杂度");

        List<String> negated = Nlp.causes("不是边界问题，是确实没思路").stream().map(Nlp.Cause::tag).toList();
        assertThat(negated).contains("算法").doesNotContain("边界");
    }

    @Test
    void weightsIntensifiedCausesHigher() {
        double strong = Nlp.causes("总是边界写错").get(0).weight();
        double soft = Nlp.causes("有点边界问题").get(0).weight();
        assertThat(strong).isGreaterThan(soft);
    }
    @Test
    void preciseProgrammingReportsAreNotDoubleCountedOrGuessedFromNames() {
        for (String text : List.of("等于预算的那一件没算进去", "lower_bound 和 upper_bound 用反了", "二分边界写错，漏了等号"))
            assertThat(Nlp.causes(text)).extracting(Nlp.Cause::tag).containsExactly("边界");
        assertThat(Nlp.causes("Dijkstra 忘了跳过过期堆元素")).extracting(Nlp.Cause::tag).containsExactly("实现");
        assertThat(Nlp.causes("这次用了 upper_bound 和 lower_bound")).isEmpty();
        assertThat(Nlp.causes("upper_bound 没有用反")).isEmpty();
        assertThat(Nlp.causes("lower_bound 没问题，比较函数用反了")).isEmpty();
        assertThat(Nlp.causes("刚好等于预算。另一问漏算了")).isEmpty();
        assertThat(Nlp.causes("不是忘了跳过过期堆元素")).isEmpty();
        assertThat(Nlp.causes("不是等于预算的那件没算进去")).isEmpty();
        assertThat(Nlp.causes("边界写错，另外变量名写错")).extracting(Nlp.Cause::tag)
                .containsExactlyInAnyOrder("边界", "实现");
    }
}
