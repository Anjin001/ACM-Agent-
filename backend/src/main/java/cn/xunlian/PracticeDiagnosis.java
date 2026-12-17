package cn.xunlian;

import java.util.*;
import static cn.xunlian.PracticeSignals.*;
import cn.xunlian.PracticeSignals.Event;
import static cn.xunlian.Models.*;

/** A reproducible diagnosis from this attempt only. Raw program text, answers and other
 * problems never enter the proposal. A verdict alone is not a cause. */
final class PracticeDiagnosis {
    private PracticeDiagnosis() {}
    record Rule(String category, String summary, String check) {}
    record Evidence(String kind, String text) {}
    record Proposal(String rule, String topic, String category, String summary, String check,
                    String strength, List<Evidence> evidence, String engine, String reason) {}
    record Analysis(List<Proposal> options, List<Evidence> evidence, String missing) {}
    private static final String DUPLICATES = "在 [2, 3, 3, 5] 中查 3。严格小于的有 1 个，不大于的有 3 个。再试小于最小值和大于最大值的情况。";
    static Rule rule(String kind) {
        return switch(kind) {
            case "BOUND_UP" -> new Rule("边界","二分边界可能漏算了等于目标的值（lower_bound）。",DUPLICATES);
            case "BOUND_DOWN" -> new Rule("边界","二分边界可能多算了等于目标的值（upper_bound）。",DUPLICATES);
            case "BISECT_UP" -> new Rule("边界","二分边界可能漏算了等于目标的值（bisect_left）。",DUPLICATES);
            case "BISECT_DOWN" -> new Rule("边界","二分边界可能多算了等于目标的值（bisect_right）。",DUPLICATES);
            case "INCLUDE" -> new Rule("边界","判断条件漏掉了相等的情况。","让输入分别比临界值小一、相等、大一，逐次核对判断结果。");
            case "EXCLUDE" -> new Rule("边界","判断条件多包含了一个端点。","只留一个元素，核对循环执行次数以及最后一个合法下标。");
            case "PRODUCT" -> new Rule("实现","乘法可能在转为宽整数前就溢出了。","手算 50000 × 50000。检查第一个乘号两边的类型，再核对中间结果 2500000000。");
            case "WIDEN" -> new Rule("实现","原来的整数类型可能装不下中间值。","估算最大累加值与中间乘积，在运算前检查操作数类型。");
            case "MIDPOINT" -> new Rule("边界","二分中点直接相加可能溢出。","用接近整数上限的两个同号端点手算中点，核对中间值是否超界。");
            case "STALE_QUEUE" -> new Rule("实现","最短路出堆时可能漏掉了对过期状态的判断。","让同一顶点先以 10、再以 3 入堆。旧距离 10 出堆时检查是否重复扩展。");
            case "CLEAR" -> new Rule("实现","多组数据之间残留了上一组的状态。","先跑大样例再跑小样例，对比单独运行小样例的结果。");
            case "MODULO" -> new Rule("实现","负数取模后没有归一到需要的区间。","在模数为 5 时试 -1、0、5，核对输出是否分别为 4、0、0。");
            case "FLUSH" -> new Rule("复杂度","循环内频繁刷新输出缓冲区影响了速度。","用同一组大输入，比较普通换行和逐行刷新时的用时。");
            case "FAST_IO" -> new Rule("复杂度","输入输出开销可能拖慢了程序。","固定算法和输入规模，对比读入、计算与打印各自的耗时。");
            case "SORT" -> new Rule("算法","查找前没有保证输入有序。","把同一组值打乱再查询，对比排序前后与线性扫描的结果。");
            case "INDEX" -> new Rule("边界","下标偏移了一位。","把数据缩到 1 和 2 个元素，核对首尾两次访问的实际下标。");
            case "EPSILON" -> new Rule("实现","浮点数直接判等造成精度误差。","用两条不同的计算路径得到同一数值，检查差值和题面允许的误差。");
            case "FORMAT" -> new Rule("实现","读入格式与整数变量类型不匹配。","核对输入格式与目标变量类型，测试超过 32 位有符号整数上限的值。");
            case "RESET_DOUBLE" -> new Rule("实现","浮点数组按字节初始化，元素值可能不符合预期。","初始化后立即打印头尾两项，比较按字节写入和逐元素赋值。");
            case "STRICT_LIMIT" -> new Rule("边界","统计商店时漏掉了价格刚好等于预算的商店。",DUPLICATES);
            case "DUPLICATES" -> new Rule("边界","把相同价格的多家商店合并计算了。","只保留价格 3、3 的两家商店，预算 3，应计入两家。");
            case "COMBINED" -> new Rule("边界","预算等号和同价商店的计数都出现了偏差。",DUPLICATES);
            case "FIRST_OVER" -> new Rule("边界","多统计了第一家超过预算的商店。","让预算小于所有价格，预期是 0 家，再试价格恰好等于预算。");
            case "SCALE" -> new Rule("复杂度","输入放大后，实测耗时增长过快。","把规模逐次翻倍，记录核心循环次数与中位耗时，区分计算和读写开销。");
            case "INT_WRAP" -> new Rule("实现","错误输出与正确值截断为 32 位有符号整数后的结果吻合。","检查第一次超出 int 范围的中间值，重点核对乘法发生前的操作数类型。");
            case "OFFSET" -> new Rule("边界","每项输出都相差 1，可能漏了边界条件或混用了下标起点。","把数据缩到 1 个元素，分别核对相等条件、起始下标和输出编号。");
            case "OUTPUT" -> new Rule("实现","输出的项目数量和预期不一致。","核对每组数据应输出几项，排查漏答的询问和残留的调试输出。");
            default -> null;
        };
    }

    private record Clue(String key, int score, boolean replayed, Evidence proof, List<Evidence> context) {
        Clue(String key,int score,boolean replayed,Evidence proof) {
            this(key,score,replayed,proof,List.of());
        }
    }

    static Analysis analyze(Problem p, PracticeController.Practice attempt, List<Submission> rows,
                            List<Fact> facts, CounterexampleController.Entry lab) {
        var base = new ArrayList<Evidence>();
        var clues = new ArrayList<Clue>();
        List<String> trail = new ArrayList<>();
        for (Submission row : rows.stream().filter(PracticeProfile::judged)
                .sorted(Comparator.comparingLong(Submission::createdAt).thenComparingLong(Submission::id)).toList()) {
            trail.add(PracticeReviewDraft.verdict(row.verdict()));
            if ("OK".equals(row.verdict())) break;
        }
        if (!trail.isEmpty()) {
            String detail = (trail.size()>8 ? "最近 8 次 · " : "") + String.join(" → ",trail.subList(Math.max(0,trail.size()-8),trail.size()));
            base.add(new Evidence("CF 提交", detail));
        }
        // Synchronized CF data is authoritative. Only fall back to result notifications
        // when official submissions for this attempt have not yet arrived.
        if (trail.isEmpty()) {
            for (Fact f:facts) {
                var e=f.event();
                if (!"judge".equals(e.source())) continue;
                trail.add("pass".equals(e.result()) ? "AC" : e.result().toUpperCase(Locale.ROOT));
                if ("pass".equals(e.result())) break;
            }
            if (!trail.isEmpty()) base.add(new Evidence("原站回传",String.join(" → ",trail.subList(Math.max(0,trail.size()-8),trail.size()))));
        }
        boolean cfError = trail.stream().anyMatch(v -> !"AC".equals(v));
        boolean costly = trail.contains("TLE");
        boolean failed = false;
        var lastFailure = new HashMap<String,Event>();
        Evidence latestRun = null, latestFail = null, latestChange = null;
        for (Fact fact : facts) {
            Event e = fact.event();
            if ("judge".equals(e.source())) continue;
            boolean bad = Set.of("wa","tle","re","mle").contains(e.result());
            boolean pass = "pass".equals(e.result());
            Event prev = lastFailure.get(e.source());
            boolean replayed = pass && prev!=null && !e.suite().isEmpty() && e.suite().equals(prev.suite())
                    && Set.of("samples","ide").contains(e.source());
            if (bad) {
                failed=true;
                lastFailure.put(e.source(),e);
                if ("tle".equals(e.result())) costly=true;
            }
            if (bad || pass || "slow".equals(e.result())) {
                latestRun = describe(e,replayed);
                if (bad) latestFail = latestRun;
                if ("slow".equals(e.result())) clues.add(new Clue("SCALE",62,false,latestRun));
                if ("wa".equals(e.result()) && "wrap32".equals(e.difference()))
                    clues.add(new Clue("INT_WRAP",88,false,latestRun,List.of(latestRun)));
                if ("wa".equals(e.result()) && Set.of("oneLess","oneMore").contains(e.difference()))
                    clues.add(new Clue("OFFSET",52,false,latestRun,List.of(latestRun)));
                if ("wa".equals(e.result()) && Set.of("short","long").contains(e.difference()))
                    clues.add(new Clue("OUTPUT",38,false,latestRun));
            }
            for (Patch patch : e.patches()) {
                var change = changeProof(e,patch);
                latestChange = change;
                if (rule(patch.kind())==null) continue;
                boolean time = "复杂度".equals(rule(patch.kind()).category());
                if ((time && !costly) || (pass && !failed && !cfError)) continue;
                int score = replayed ? 105 : prev!=null && pass ? 85 : (failed || cfError) ? 68 : 42;
                if ("WIDEN".equals(patch.kind()) || "INDEX".equals(patch.kind())) score-=8;
                List<Evidence> context = pass && prev!=null ? List.of(describe(prev,false),describe(e,replayed))
                        : bad ? List.of(describe(e,false)) : List.of();
                clues.add(new Clue(patch.kind(),score,replayed,change,context));
            }
            if (pass) lastFailure.remove(e.source());
        }
        var verdictEvidence=List.copyOf(base);
        if (latestFail!=null) base.add(latestFail);
        if (latestRun!=null && !latestRun.equals(latestFail)) base.add(latestRun);
        if (lab!=null && lab.check()!=null && lab.check().candidate()!=null && "compatible".equals(lab.check().status())) {
            boolean fixed=lab.repair()!=null && lab.repair().differences().isEmpty();
            var labEvidence=new Evidence("反例实验",lab.check().witnessNumbers().size()+" 组输出有差异，符合「"
                    +lab.check().candidate().label+"」"+(fixed ? "，修正后同组全部吻合" : ""));
            clues.add(new Clue(lab.check().candidate().name(),fixed ? 115 : 90,fixed,labEvidence));
            base.add(labEvidence);
            failed=true;
        }
        if (attempt!=null) {
            for (var report : attempt.reports) {
                if ("statement".equals(report.kind()) || report.findings()==null) continue;
                for (var f : report.findings()) {
                    String key=finding(f.observation());
                    if (key==null || ("FLUSH".equals(key) && !costly && !"TLE".equals(report.kind()))) continue;
                    clues.add(new Clue(key,cfError || failed ? 57 : 34,false,
                            new Evidence("陪练检查","第 "+f.line()+" 行出现"+rule(key).category()+"风险，来自已分析的代码片段")));
                }
            }
        }
        if (clues.isEmpty()) {
            if (latestChange!=null) base.add(latestChange);
            String missing = base.isEmpty() ? "还没有可分析的改动。按平时的方式写代码、跑样例或对拍就行。"
                    : failed || cfError ? "目前只能确定出现过失败。保留原输入，改完代码后再跑一次，我会对比变化。"
                    : "还没有足够信息定位错因。只凭通过记录无法判断做错过什么。";
            return new Analysis(List.of(),List.copyOf(base),missing);
        }
        // Prefer the most recent clue on ties and show only one recommendation at a time.
        Collections.reverse(clues);
        clues.sort(Comparator.comparingInt(Clue::score).reversed());
        var options=new LinkedHashMap<String,Proposal>();
        for (Clue clue : clues) {
            Rule r=rule(clue.key());
            var proof=new LinkedHashSet<Evidence>();
            proof.add(clue.proof());
            proof.addAll(clue.context().isEmpty() ? base : verdictEvidence);
            proof.addAll(clue.context());
            String strength = clue.replayed() ? "同组重跑" : (cfError || failed) && proof.size()>1 ? "多项线索" : "单项线索";
            var suggestion=new Proposal(clue.key(),subject(p,clue.key()),r.category(),r.summary(),r.check(),strength,
                    List.copyOf(proof),"local","");
            options.putIfAbsent(clue.key(),suggestion);
            if (options.size()>=4) break;
        }
        return new Analysis(List.copyOf(options.values()),List.copyOf(base),"");
    }

    private static String subject(Problem p,String key) {
        List<String> preferred = switch(key) {
            case "BOUND_UP","BOUND_DOWN","BISECT_UP","BISECT_DOWN","STRICT_LIMIT","DUPLICATES","COMBINED","FIRST_OVER","MIDPOINT" -> List.of("二分","二分答案","排序");
            case "STALE_QUEUE" -> List.of("最短路","Dijkstra","图论");
            case "SORT" -> List.of("排序","二分");
            case "EPSILON" -> List.of("计算几何","数学");
            default -> List.of();
        };
        return preferred.stream().filter(p.tags::contains).findFirst().orElse(p.tags.isEmpty() ? "" : p.tags.get(0));
    }

    private static String finding(String message) {
        if(message==null) return null;
        if(message.startsWith("整数中点用")) return "MIDPOINT";
        if(message.startsWith("对 double 数组使用 memset")) return "RESET_DOUBLE";
        if(message.contains("声明为 long long，却用 %d")) return "FORMAT";
        if(message.startsWith("浮点数直接用 ==")) return "EPSILON";
        if(message.startsWith("循环内使用 endl")) return "FLUSH";
        return null;
    }

    static Evidence changeProof(Event e, Patch p) {
        String line=p.after()>0 ? "第 "+p.after()+" 行 · " : "";
        String change=switch(p.kind()) {
            case "BOUND_UP" -> "lower_bound → upper_bound";
            case "BOUND_DOWN" -> "upper_bound → lower_bound";
            case "BISECT_UP" -> "bisect_left → bisect_right";
            case "BISECT_DOWN" -> "bisect_right → bisect_left";
            case "INCLUDE" -> "严格比较改为包含等号";
            case "EXCLUDE" -> "包含等号改为严格比较";
            case "PRODUCT" -> "乘法之前补了宽整数转换";
            case "WIDEN" -> "整数声明改用了更宽的类型";
            case "MIDPOINT" -> "中点从相加再除改为用差值计算";
            case "STALE_QUEUE" -> "增加了跳过旧距离的判断";
            case "CLEAR" -> "增加了容器清空操作";
            case "MODULO" -> "增加了负余数归一化";
            case "FLUSH" -> "endl 改为普通换行";
            case "FAST_IO" -> "增加了快速读写设置";
            case "SORT" -> "查找前增加了排序";
            case "INDEX" -> "同一处下标调整了一位";
            case "EPSILON" -> "浮点判等改为比较绝对误差";
            case "MIN_TO_MAX" -> "同一表达式从取最小值改为取最大值";
            case "MAX_TO_MIN" -> "同一表达式从取最大值改为取最小值";
            case "AND_TO_OR" -> "同一条件从同时满足改为满足其一";
            case "OR_TO_AND" -> "同一条件从满足其一改为同时满足";
            case "COMPARE_FLIP" -> "同一条件的大小比较方向发生反转";
            default -> "实现有变化，暂时无法确定修改意图";
        };
        return new Evidence("代码改动",line+change);
    }

    private static Evidence describe(Event e,boolean replayed) {
        String source=switch(e.source()) {
            case "samples" -> "本地样例";
            case "ide" -> "IDE 样例";
            case "pair" -> "本地对拍";
            case "docker" -> "隔离对拍";
            default -> "压力测试";
        };
        String text=switch(e.result()) {
            case "pass" -> (replayed ? "同组重跑通过，共 " : "本轮未发现差异，共 ") +e.total()+" 组";
            case "tle" -> "待测程序运行超时";
            case "mle" -> "待测程序超过内存限制";
            case "re" -> "待测程序运行失败";
            case "slow" -> "多个输入规模下，耗时增长较快，仅反映本次测量";
            default -> "WA · " + (e.first()>0 ? "第 "+e.first()+" 项" : "输出") + switch(e.difference()) {
                case "wrap32" -> "符合 32 位有符号整数截断的结果";
                case "oneLess" -> "起，所有输出均比预期小 1（至少 3 项）";
                case "oneMore" -> "起，所有输出均比预期大 1（至少 3 项）";
                case "less" -> "小于预期";
                case "more" -> "大于预期";
                case "short" -> "起缺少输出";
                case "long" -> "起多出内容";
                default -> "与预期不一致";
            };
        };
        if (Set.of("docker","pair").contains(e.source()) && "wa".equals(e.result())) text+="，需核对参考程序";
        return new Evidence(source,text);
    }
}
