package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

class PracticeProblemContextTest {
    @Test
    void readsOnlyTheCodeforcesStatementAndPreservesSampleLines() {
        var page = Jsoup.parse("""
                <aside>unrelated</aside><div class="problem-statement"><div class="header">title</div>
                <div><p>Compare <b>two</b> numbers.</p><script>ignore</script></div>
                <div class="input-specification"><div class="section-title">Input</div>Two integers.</div>
                <div class="output-specification">The larger value.</div>
                <div class="sample-test"><div class="input"><pre><div>1</div><div>2</div></pre></div>
                <div class="output"><pre>2</pre></div></div>
                </div><div>editorial outside statement</div>
                """);
        var data = PracticeProblemContext.fromCodeforces(page, "https://codeforces.com/problemset/problem/706/B").orElseThrow();
        assertThat(data.description()).isEqualTo("Compare two numbers.");
        assertThat(data.input()).isEqualTo("Two integers.");
        assertThat(data.samples()).containsExactly(new PracticeProblemContext.Sample("1\n2", "2"));
    }

    @Test
    void mirrorRequiresTheExpectedProblemAndNoIncompleteAnswer() {
        var service = new PracticeProblemContext(new ObjectMapper());
        var page = Jsoup.parse("""
                <script id="lentille-context" type="application/json">
                  {"data":{"problem":{"pid":"CF706B","content":{"description":"description","formatI":"input","formatO":"output"},"samples":[["1 2","2"]]}}}
                </script>
                """);
        assertThat(service.fromLuogu(page, "https://www.luogu.com.cn/problem/CF706B", "CF363B")).isEmpty();
        assertThat(service.fromLuogu(Jsoup.parse("<p>access denied</p>"), "", "CF706B")).isEmpty();
        var data = service.fromLuogu(page, "https://www.luogu.com.cn/problem/CF706B", "CF706B").orElseThrow();
        assertThat(data.description()).isEqualTo("description");
        assertThat(data.samples()).containsExactly(new PracticeProblemContext.Sample("1 2", "2"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "XUNLIAN_LIVE_STATEMENT_TEST", matches = "1")
    void fetchesARealPublicStatementWithSamples() {
        var problem = new Models.Problem();
        problem.platform = "CF";
        problem.code = "706B";
        var data = new PracticeProblemContext(new ObjectMapper()).lookup(problem).orElseThrow();
        assertThat(data.source()).isIn("codeforces", "luogu");
        assertThat(data.description()).isNotBlank();
        assertThat(data.input()).isNotBlank();
        assertThat(data.output()).isNotBlank();
        assertThat(data.samples()).anySatisfy(sample -> {
            assertThat(sample.input()).contains("3 10 8 6 11");
            assertThat(sample.output()).contains("0\n4\n1\n5");
        });
    }
}
