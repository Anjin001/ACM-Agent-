package cn.xunlian;

import java.time.*;
import java.util.*;
import java.util.regex.*;

/**
 * 轻量中文处理：时间意图槽位解析 + 复盘错因抽取。
 * 只依赖词典与规则，不引入分词库，保证离线可用、结果可解释、可单测。
 */
public final class Nlp {
    private Nlp() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String WEEKDAY_CHARS = "一二三四五六日";
    private static final String[] WEEKDAY_LABELS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    /** 时间意图：day -> 分钟；0 表示当天休息。 */
    public record TimeIntent(Map<Integer, Integer> overrides, List<String> notes, boolean matched) {
        public static TimeIntent empty() { return new TimeIntent(Map.of(), List.of(), false); }
    }

    /** 一条错因及其可信度（1.0 为常规表述，1.6 为“又/总是”，0.7 为“有点/稍微”）。 */
    public record Cause(String tag, double weight, String phrase) {}

    // ---------------------------------------------------------------- 时间意图

    public static TimeIntent timeIntent(String text) {
        return timeIntent(text, LocalDate.now(ZONE));
    }

    public static TimeIntent timeIntent(String text, LocalDate today) {
        if (text == null || text.isBlank()) return TimeIntent.empty();
        String s = normalize(text);
        Map<Integer, Integer> overrides = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();

        if (s.matches("(?s).*(本周|这周|这星期|整周)(?:剩下的?|所有|全部|的|都|训练|计划|先|暂停|暂时|想|要|只|安排|一律|直接)*?(?:休息|取消|不练|暂停)(?:训练|计划|了|吧|一周|[，。,.!！\\s]|$).*")) {
            for (int day = 0; day < 7; day++) overrides.put(day, 0);
            return new TimeIntent(overrides, List.of("本周暂停训练"), true);
        }
        // Apply defaults first, date-specific exceptions last, independently of sentence order.
        s = s.replaceAll("(周末|双休|工作日)\\s*(?:每天|天天|每日)", "$1");
        Matcher defaults = Pattern.compile("每天|天天|每日|隔日|隔天").matcher(s);
        while (defaults.find()) {
            String part = segment(s, defaults.end());
            int minutes = duration(part);
            if (minutes <= 0 && !isRest(part)) continue;
            boolean alternate = defaults.group().startsWith("隔");
            int start = today.getDayOfWeek().getValue() - 1;
            for (int day = 0; day < 7; day++) {
                overrides.put(day, alternate && (day - start) % 2 != 0 ? 0 : minutes);
            }
            notes.add(minutes == 0 ? "本周暂停训练" : (alternate ? "隔天 " : "每天 ") + minutes + " 分钟");
        }

        Matcher groups = Pattern.compile("周末|双休|工作日").matcher(s);
        while (groups.find()) {
            String part = segment(s, groups.end());
            int minutes = duration(part);
            if (minutes <= 0 && !isRest(part)) continue;
            boolean weekday = groups.group().equals("工作日");
            for (int day = weekday ? 0 : 5; day < (weekday ? 5 : 7); day++) overrides.put(day, minutes);
            notes.add((weekday ? "工作日" : "周末") + (minutes == 0 ? "休息" : "各 " + minutes + " 分钟"));
        }

        // “只有周三有空” → 其余日期让出时间
        Matcher only = Pattern.compile("只有(?:周|星期|礼拜)([一二三四五六日天])(?:才)?(?:有|能|可以)").matcher(s);
        if (only.find()) {
            int keep = weekdayIndex(only.group(1));
            for (int day = 0; day < 7; day++) if (day != keep) overrides.put(day, 0);
            notes.add("只保留" + WEEKDAY_LABELS[keep]);
        }

        Matcher matcher = Pattern.compile("(?:周|星期|礼拜)([一二三四五六日天])(?!分)").matcher(s);
        while (matcher.find()) {
            int day = weekdayIndex(matcher.group(1));
            String tail = segment(s, matcher.end());
            if (isRest(tail)) {
                overrides.put(day, 0);
                notes.add(WEEKDAY_LABELS[day] + "休息");
            } else {
                int minutes = duration(tail);
                if (minutes > 0) {
                    overrides.put(day, minutes);
                    notes.add(WEEKDAY_LABELS[day] + " " + minutes + " 分钟");
                }
            }
        }

        Matcher relative = Pattern.compile("(今天|今晚|明天|明晚|大后天|后天)").matcher(s);
        while (relative.find()) {
            int day = today.getDayOfWeek().getValue() - 1;
            if (relative.group(1).startsWith("明")) day++;
            else if (relative.group(1).startsWith("后")) day += 2;
            else if (relative.group(1).startsWith("大后")) day += 3;
            if (day >= 7) continue;
            String tail = segment(s, relative.end());
            int minutes = duration(tail);
            if (isRest(tail)) {
                overrides.put(day, 0);
                notes.add(WEEKDAY_LABELS[day] + "休息");
            } else if (minutes > 0) {
                overrides.put(day, minutes);
                notes.add(WEEKDAY_LABELS[day] + " " + minutes + " 分钟");
            }
        }

        if (overrides.isEmpty() && s.matches("(?s).*(这周|本周|这星期)[^，。,;；\\n]{0,16}"
                + "(没时间|没空|不能训练|不能练|要考试|很忙)(?:了|训练|刷题|[，。,;；！!\\s]|$).*")) {
            for (int day = 0; day < 7; day++) overrides.put(day, 0);
            notes.add("本周暂停训练");
        }

        return new TimeIntent(overrides, notes, !overrides.isEmpty());
    }

    public static String echo(TimeIntent intent) {
        return intent.matched() ? String.join("；", intent.notes()) : "";
    }

    // ---------------------------------------------------------------- 错因抽取

    private static final Map<String, List<String>> CAUSE_LEXICON = new LinkedHashMap<>();
    static {
        CAUSE_LEXICON.put("边界", List.of("边界", "越界", "开区间", "闭区间", "端点", "等号", "最后一组", "多组数据", "off-by-one"));
        CAUSE_LEXICON.put("复杂度", List.of("超时", "tle", "复杂度", "剪枝", "常数", "卡时限", "跑不过", "n方"));
        CAUSE_LEXICON.put("审题", List.of("题意", "读错", "看漏", "漏看", "没看清", "范围", "输入格式", "理解偏"));
        CAUSE_LEXICON.put("实现", List.of("手误", "初始化", "未初始化", "打错", "写错", "变量名", "细节", "下标", "未清空", "没清空", "溢出", "未开 long long"));
        CAUSE_LEXICON.put("算法", List.of("不会", "没思路", "想不到", "没见过", "模板", "题解", "状态转移卡壳", "正解"));
        CAUSE_LEXICON.put("时间", List.of("时间不够", "来不及", "赶时间", "太慢", "没时间写"));
    }

    private static final List<String> NEGATIONS = List.of("不是", "没有", "并非", "不算", "不全是");
    private static final List<String> INTENSIFIERS = List.of("又", "还是", "总是", "经常", "老是", "反复");
    private static final List<String> SOFTENERS = List.of("有点", "稍微", "偶尔", "一次");

    // Match an actual failure description. Merely naming upper_bound or a heap is not an error.
    private static final Pattern MISSED_EQUALITY = Pattern.compile(
            "(?:lower_bound|upper_bound)(?:(?!没有|并非|不是|没用反)[^，。；,;！？!?]){0,25}(?:用反|搞反|弄反|写反|混淆|选错|用错)"
            + "|(?:等于|恰好相等|刚好相等)[^，。；,;！？!?]{0,15}(?:漏掉|漏算|没算|没计|少算|多算|漏了|没包含)"
            + "|(?:漏掉|漏算|没算|没计|少算|没考虑|没处理)[^，。；,;！？!?]{0,10}(?:等于|相等的|相等时)");
    private static final Pattern STALE_HEAP = Pattern.compile(
            "(?:忘了|忘记|漏掉|漏了|没有|没|未)(?:判断|过滤|跳过|排除|去掉)(?:了)?(?:过期|失效|旧)(?:的)?(?:堆|节点|结点|状态|距离|元素)");

    public static List<Cause> causes(String note) {
        if (note == null || note.isBlank()) return List.of();
        String s = normalize(note).toLowerCase(Locale.ROOT);
        Map<String, Cause> found = new LinkedHashMap<>();
        CAUSE_LEXICON.forEach((tag, words) -> {
            for (String word : words) {
                int at = s.indexOf(word);
                while (at >= 0) {
                    String before = clauseBefore(s, at);
                    // “二分边界写错” describes one failure, not a second implementation mistake.
                    boolean generic = word.equals("写错") && (before.matches(".*(?:边界|端点|等号|区间|上下界)(?:条件)?(?:又|给|都|也)?$")
                            || s.startsWith("了边界", at + word.length()) || s.startsWith("边界", at + word.length()));
                    if (!generic && NEGATIONS.stream().noneMatch(before::contains)) {
                        double weight = 1.0;
                        if (INTENSIFIERS.stream().anyMatch(before::contains)) weight = 1.6;
                        else if (SOFTENERS.stream().anyMatch(before::contains)) weight = 0.7;
                        Cause current = found.get(tag);
                        if (current == null || current.weight() < weight) {
                            found.put(tag, new Cause(tag, weight, word));
                        }
                    }
                    at = s.indexOf(word, at + word.length());
                }
            }
        });
        addDescription(found, s, MISSED_EQUALITY, "边界");
        addDescription(found, s, STALE_HEAP, "实现");
        return found.values().stream()
                .sorted(Comparator.comparingDouble(Cause::weight).reversed())
                .toList();
    }

    private static void addDescription(Map<String, Cause> found, String text, Pattern clue, String category) {
        if (found.containsKey(category)) return;
        Matcher match = clue.matcher(text);
        while (match.find()) {
            String before = clauseBefore(text, match.start());
            if (NEGATIONS.stream().noneMatch(before::contains)) {
                found.put(category, new Cause(category, 1, match.group()));
                return;
            }
        }
    }

    /** 取同一小句内、命中词之前最多 8 个字符，避免否定词跨句误伤。 */
    private static String clauseBefore(String text, int at) {
        String before = text.substring(0, at);
        int cut = -1;
        for (char stop : new char[]{'，', '。', '；', '、', ',', ';', '！', '!'}) {
            cut = Math.max(cut, before.lastIndexOf(stop));
        }
        if (cut >= 0) before = before.substring(cut + 1);
        return before.length() <= 8 ? before : before.substring(before.length() - 8);
    }

    // ---------------------------------------------------------------- 工具

    public static String normalize(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char ch : text.toCharArray()) {
            if (ch >= '０' && ch <= '９') out.append((char) (ch - '０' + '0'));
            else if (ch == '　') out.append(' ');
            else out.append(ch);
        }
        return out.toString().trim();
    }

    private static int weekdayIndex(String ch) {
        if ("天".equals(ch)) return 6;
        int index = WEEKDAY_CHARS.indexOf(ch);
        return index < 0 ? 0 : index;
    }

    private static final Pattern NEXT_TIME = Pattern.compile(
            "每天|天天|每日|隔日|隔天|周末|双休|工作日|今天|今晚|明天|明晚|大后天|后天|(?:周|星期|礼拜)[一二三四五六日天]|[，。；,;！!\\n]");

    private static String segment(String s, int from) {
        Matcher next = NEXT_TIME.matcher(s).region(from, s.length());
        return s.substring(from, next.find() ? next.start() : s.length());
    }

    private static boolean isRest(String window) {
        return window.matches("(?s).*(没时间|没空|不能练|不练(?:了|习了|训练|题|\\s*$|$)|不训|考试|加班|有课|外出|忙|休息|休假|放假|休$).*")
                && duration(window) <= 0;
    }

    private static final String NUM = "([0-9]{1,3}|[一二三四五六七八九十两]{1,3})";
    private static final Pattern HOURS = Pattern.compile("(?i)(?<![0-9.])" + NUM
            + "(?:\\.([0-9]{1,2}))?\\s*个?\\s*(半)?\\s*(?:小时|钟头|h(?![a-z]))"
            + "(?:\\s*(半)|\\s*" + NUM + "\\s*(?:分钟|min(?![a-z])))?");
    private static final Pattern MINUTES = Pattern.compile("(?i)(?<![0-9.])" + NUM + "\\s*(?:分钟|min(?:utes?)?s?(?![a-z]))");
    // A bare 二分/三分 is an algorithm. Never take the trailing digits of a CF rating as minutes.
    private static final Pattern SHORT_MINUTES = Pattern.compile(
            "(?<![0-9.])([0-9]{1,3}|[一二三四五六七八九]?十[一二三四五六七八九]?|两)\\s*分(?![析数值配差段类解题治组布钟])");

    /** Duration in minutes. Match the same eight-hour daily limit as the settings form. */
    public static int duration(String text) {
        if (text == null) return 0;
        String s = normalize(text);
        Matcher hours = HOURS.matcher(s);
        if (hours.find()) {
            int total = number(hours.group(1)) * 60;
            if (hours.group(2) != null) total += (int) Math.round(Double.parseDouble("0." + hours.group(2)) * 60);
            if (hours.group(3) != null || hours.group(4) != null) total += 30;
            if (hours.group(5) != null) total += number(hours.group(5));
            return Math.min(480, total);
        }
        if (s.contains("半小时") || s.contains("半个小时") || s.contains("半个钟头") || s.contains("两刻钟")) return 30;
        if (s.contains("一刻钟")) return 15;
        Matcher minutes = MINUTES.matcher(s);
        if (!minutes.find()) {
            minutes = SHORT_MINUTES.matcher(s);
            if (!minutes.find()) return 0;
        }
        return Math.min(480, number(minutes.group(1)));
    }

    private static int number(String token) {
        if (token.matches("[0-9]+")) return Integer.parseInt(token);
        String t = token.replace("两", "二");
        int ten = t.indexOf('十');
        if (ten >= 0) {
            int before = ten == 0 ? 1 : digit(t.charAt(0));
            int after = ten == t.length() - 1 ? 0 : digit(t.charAt(ten + 1));
            return before * 10 + after;
        }
        if (t.length() == 1) return digit(t.charAt(0));
        return 0;
    }

    private static int digit(char ch) {
        return switch (ch) {
            case '一' -> 1;
            case '二' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> 0;
        };
    }
}
