package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PracticeVerificationTest {
    private final ObjectMapper json = new ObjectMapper();
    private final PracticeProblemContext.Statement problem = new PracticeProblemContext.Statement(
            "codeforces", "https://codeforces.com/problemset/problem/706/B", "Run a query", "1 <= n <= 100000", "count",
            List.of(new PracticeProblemContext.Sample("3\n1 2 3", "3"), new PracticeProblemContext.Sample("1\n9", "1")));

    @Test
    void waSeparatesOfficialOutputAndUnverifiedCounterexample() throws Exception {
        var check = PracticeVerification.build("WA", "\nint x;\n", null, problem, json.readTree("""
                {"line":2,"input":"1\\n0","expectedOutput":"0","reason":"covers the boundary"}
                """));
        assertThat(check.sample().input()).isEqualTo("1\n9");
        assertThat(check.sample().expected()).isEqualTo("1");
        assertThat(check.sample().source()).isEqualTo("codeforces");
        assertThat(check.candidate().source()).isEqualTo("model");
        assertThat(check.line()).isEqualTo(2);

        var missing = PracticeVerification.build("WA", "", null, null, json.readTree("""
                {"line":40,"input":"fake","expectedOutput":"fake","reason":"not based on the statement"}
                """));
        assertThat(missing.sample()).isNull();
        assertThat(missing.candidate()).isNull();
        assertThat(missing.line()).isNull();
    }

    @Test
    void tleRequiresGroundedConstraintAndCurrentCodeLine() throws Exception {
        String code = "\nint sum = 0;\nfor (int i=0;i<n;i++) sum++;";
        var valid = PracticeVerification.build("TLE", code, null, problem, json.readTree("""
                {"line":3,"constraintQuote":"1 <= n <= 100000","estimate":"n iterations, at most 100000"}
                """));
        assertThat(valid.line()).isEqualTo(3);
        assertThat(valid.lineSource()).isEqualTo("model");
        assertThat(valid.estimate()).contains("100000");

        var invalid = PracticeVerification.build("TLE", code, null, problem, json.readTree("""
                {"line":999,"constraintQuote":"n <= 1000000","estimate":"invented"}
                """));
        assertThat(invalid.line()).isEqualTo(3);
        assertThat(invalid.lineSource()).isEqualTo("rules");
        assertThat(invalid.estimate()).isEmpty();
        assertThat(invalid.constraint()).isEmpty();
    }
}
