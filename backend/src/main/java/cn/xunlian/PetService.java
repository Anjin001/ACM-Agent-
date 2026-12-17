package cn.xunlian;

import java.time.Instant;
import java.util.*;

import static cn.xunlian.Models.*;

/**
 * 毛怪桌宠成长与小鱼干奖励服务：
 * - 做题（IDE/OJ 通过、复盘打卡、陪练完成、CF 同步新 AC）自动按难度发放小鱼干并去重
 * - 投喂小鱼干增加经验与元气，驱动 4 阶段形象进化与 CF 配色气球解锁
 * - 桌面端与 Web 主台共享同一只毛怪状态
 */
public final class PetService {
    private PetService() {}
    public static final int EXP_PER_FISH = 20;
    public static final int ENERGY_PER_FISH = 25;
    private static final int MAX_LOGS = 12;

    public record BalloonSkin(String id, String name, String rankLabel, int unlockLevel) {}
    public record StageInfo(int stage, String name, String subtitle, int minLevel, Integer nextStageLevel) {}

    public static final List<BalloonSkin> BALLOON_SKINS = List.of(
            new BalloonSkin("green", "经典 AC 绿", "Pupil", 1),
            new BalloonSkin("cyan", "碧青气球", "Specialist", 2),
            new BalloonSkin("blue", "靛蓝气球", "Expert", 4),
            new BalloonSkin("purple", "幽紫气球", "Candidate Master", 6),
            new BalloonSkin("orange", "琥珀橙气球", "Master", 8),
            new BalloonSkin("red", "宗师红气球", "Grandmaster", 10),
            new BalloonSkin("gold", "区域赛金气球", "Gold Medal", 10)
    );

    public static final List<StageInfo> STAGES = List.of(
            new StageInfo(1, "奶团毛怪", "软萌新手期 · 握着第一只 AC 气球", 1, 3),
            new StageInfo(2, "刷题学徒", "解锁程序员圆框眼镜与精致领结", 3, 6),
            new StageInfo(3, "赛场选手", "披上竞赛披风、胸挂金牌与星光气球", 6, 10),
            new StageInfo(4, "区域赛毛怪王", "加冕迷你金冠与代码符文光环", 10, null)
    );

    private static PetState ensure(PetState pet) {
        if (pet.rewardedProblemIds == null) pet.rewardedProblemIds = new LinkedHashSet<>();
        if (pet.bonusKeys == null) pet.bonusKeys = new LinkedHashSet<>();
        pet.snacks = Math.max(0, pet.snacks);
        pet.stars = Math.max(0, pet.stars);
        if (pet.recentLogs == null) pet.recentLogs = new ArrayList<>();
        pet.theme = "light";
        if (pet.level < 1) pet.level = 1;
        if (pet.fish < 0) pet.fish = 0;
        if (pet.exp < 0) pet.exp = 0;
        if (pet.energy < 0) pet.energy = 0;
        if (pet.energy > 100) pet.energy = 100;
        recomputeLevel(pet);
        if (!isBalloonUnlocked(pet.balloonColor, pet.level)) {
            pet.balloonColor = "green";
        }
        return pet;
    }

    /** 每升一级所需经验：前期节奏爽快（Lv.1→2 仅需 2 条鱼干），后期平稳递增。 */
    public static int expForNextLevel(int level) {
        int lv = Math.max(1, level);
        if (lv >= 10) return 220;
        return 20 + lv * 20;
    }

    public static int cumulativeExpBefore(int level) {
        int total = 0;
        for (int i = 1; i < Math.max(1, level); i++) {
            total += expForNextLevel(i);
        }
        return total;
    }

    public static int stageForLevel(int level) {
        if (level >= 10) return 4;
        if (level >= 6) return 3;
        if (level >= 3) return 2;
        return 1;
    }

    public static StageInfo stageInfo(int stage) {
        int idx = Math.max(1, Math.min(STAGES.size(), stage)) - 1;
        return STAGES.get(idx);
    }

    public static boolean isBalloonUnlocked(String colorId, int level) {
        for (BalloonSkin skin : BALLOON_SKINS) {
            if (skin.id().equals(colorId)) {
                return level >= skin.unlockLevel();
            }
        }
        return false;
    }

    public static void recomputeLevel(PetState pet) {
        int lv = 1;
        int remaining = Math.max(0, pet.exp);
        while (remaining >= expForNextLevel(lv)) {
            remaining -= expForNextLevel(lv);
            lv++;
        }
        pet.level = lv;
    }

    /** 根据题目难度计算过题基础小鱼干：入门/1200下 +1，中等/1200-1599 +2，难题/1600+ +3。 */
    public static int fishForProblem(Problem problem) {
        if (problem == null) return 1;
        if (problem.rating != null) {
            if (problem.rating >= 1600) return 3;
            if (problem.rating >= 1200) return 2;
            return 1;
        }
        String diff = Objects.toString(problem.difficulty, "");
        if (diff.contains("省选") || diff.contains("NOI") || diff.contains("提高+")) return 3;
        if (diff.contains("普及+") || diff.contains("提高")) return 2;
        if (problem.minLevel >= 1600) return 3;
        if (problem.minLevel >= 1200) return 2;
        return 1;
    }

    public record Rewards(int fish, int snacks, int stars) {}

    static int rewardForSolve(PetState pet, Problem problem, String key, String source) {
        ensure(pet);
        if (key == null || key.isBlank() || !pet.rewardedProblemIds.add(key)) return 0;
        int fish = fishForProblem(problem);
        pet.fish += fish;
        pet.totalFishEarned += fish;
        String code = problem == null ? key : problem.platform + " " + problem.code;
        appendLog(pet, new PetLog("earn", fish, 0, source + " · " + code, Instant.now().toString()));
        return fish;
    }

    static int bonus(PetState pet, String key, String reason, boolean star) {
        if (!pet.bonusKeys.add(key)) return 0;
        PetLog log = new PetLog("earn", 0, 0, reason, Instant.now().toString());
        if (star) {
            pet.stars++;
            log.deltaStars = 1;
        } else {
            pet.snacks++;
            log.deltaSnacks = 1;
        }
        appendLog(pet, log);
        return 1;
    }

    public static Rewards review(PetState pet, Problem problem, Feedback feedback, boolean verified) {
        ensure(pet);
        String code = problem == null ? feedback.problemId : problem.code;
        int fish = "stuck".equals(feedback.outcome) ? 0 : rewardForSolve(pet, problem, feedback.problemId, "完成训练");
        boolean recorded = List.of(Objects.toString(feedback.mistakeNote, ""), Objects.toString(feedback.confirmedCause, ""),
                Objects.toString(feedback.editorialNotes, ""), Objects.toString(feedback.note, "")).stream()
                .anyMatch(text -> text.codePoints().filter(Character::isLetterOrDigit).limit(2).count() >= 2);
        int snacks = recorded && !pet.rewardedProblemIds.contains("note:" + feedback.problemId)
                ? bonus(pet, "review:" + feedback.id, "认真复盘 · " + code, false) : 0;
        int stars = verified ? bonus(pet, "retest:" + feedback.problemId, "独立复测 · " + code, true) : 0;
        return new Rewards(fish, snacks, stars);
    }

    public static int rewardForCfSync(PetState pet, Set<String> newlySolved, boolean initialSync,
                                      Map<String, Problem> catalogById) {
        if (newlySolved == null || newlySolved.isEmpty()) return 0;
        ensure(pet);
        if (initialSync) {
            pet.rewardedProblemIds.addAll(newlySolved);
            return 0;
        }
        int total = 0;
        for (String id : newlySolved) {
            total += rewardForSolve(pet, catalogById == null ? null : catalogById.get(id), id, "CF 新通过");
        }
        return total;
    }

    public static Map<String, Object> feed(PetState pet, String item, int count) {
        ensure(pet);
        int remaining = switch (item) {
            case "fish" -> pet.fish;
            case "snack" -> pet.snacks;
            case "star" -> pet.stars;
            default -> throw new IllegalArgumentException("未知食物");
        };
        String label = "star".equals(item) ? "星果" : "snack".equals(item) ? "点心" : "小鱼干";
        if (count < 1 || count > 5 || remaining < count) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("ok", false);
            empty.put("empty", remaining == 0);
            empty.put("message", label + "库存不足，可先完成一道练习或复盘。");
            empty.put("pet", view(pet));
            return empty;
        }
        int actual = count;
        int oldLevel = pet.level;
        int oldStage = stageForLevel(oldLevel);
        Set<String> oldBalloons = new HashSet<>(unlockedBalloonIds(oldLevel));

        int expGained = actual * ("star".equals(item) ? 40 : "snack".equals(item) ? 10 : EXP_PER_FISH);
        switch (item) {
            case "fish" -> { pet.fish -= actual; pet.totalFishFed += actual; }
            case "snack" -> pet.snacks -= actual;
            case "star" -> pet.stars -= actual;
        }
        pet.exp += expGained;
        pet.energy = Math.min(100, pet.energy + actual * ENERGY_PER_FISH);
        pet.lastFedAt = Instant.now().toString();
        recomputeLevel(pet);

        int newLevel = pet.level;
        int newStage = stageForLevel(newLevel);
        boolean leveledUp = newLevel > oldLevel;
        boolean evolved = newStage > oldStage;
        List<String> newlyUnlockedBalloons = unlockedBalloonIds(newLevel).stream()
                .filter(id -> !oldBalloons.contains(id))
                .toList();

        String reason = "投喂" + label + (actual > 1 ? " × " + actual : "");
        if (evolved) reason += " · 进化为" + stageInfo(newStage).name();
        else if (leveledUp) reason += " · 升至 Lv." + newLevel;
        PetLog log = new PetLog("feed", "fish".equals(item) ? -actual : 0, expGained, reason, pet.lastFedAt);
        if ("star".equals(item)) log.deltaStars = -actual;
        if ("snack".equals(item)) log.deltaSnacks = -actual;
        appendLog(pet, log);
        String message = "吃掉" + label + "，经验 +" + expGained + "！";
        if (leveledUp) message += "毛怪升到 Lv." + newLevel + "。";
        if (evolved) message += "解锁「" + stageInfo(newStage).name() + "」！";
        if (!newlyUnlockedBalloons.isEmpty()) {
            message += "新外观 · " + BALLOON_SKINS.stream().filter(s -> newlyUnlockedBalloons.contains(s.id()))
                    .map(BalloonSkin::name).collect(java.util.stream.Collectors.joining("、"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("fed", actual);
        out.put("expGained", expGained);
        out.put("leveledUp", leveledUp);
        out.put("oldLevel", oldLevel);
        out.put("newLevel", newLevel);
        out.put("evolved", evolved);
        out.put("oldStage", oldStage);
        out.put("newStage", newStage);
        out.put("newlyUnlockedBalloons", newlyUnlockedBalloons);
        out.put("message", message);
        out.put("pet", view(pet));
        return out;
    }

    public static Map<String, Object> customize(PetState pet, String theme, String balloonColor) {
        ensure(pet);
        pet.theme = "light";
        if (balloonColor != null && !balloonColor.isBlank()) {
            String c = balloonColor.strip().toLowerCase(Locale.ROOT);
            if (isBalloonUnlocked(c, pet.level)) {
                pet.balloonColor = c;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("pet", view(pet));
        return out;
    }

    public static List<String> unlockedBalloonIds(int level) {
        return BALLOON_SKINS.stream()
                .filter(s -> level >= s.unlockLevel())
                .map(BalloonSkin::id)
                .toList();
    }

    public static Map<String, Object> view(PetState pet) {
        ensure(pet);
        int stage = stageForLevel(pet.level);
        StageInfo info = stageInfo(stage);
        int levelStartExp = cumulativeExpBefore(pet.level);
        int nextLevelExp = expForNextLevel(pet.level);
        int levelExp = Math.max(0, pet.exp - levelStartExp);

        List<Map<String, Object>> skins = new ArrayList<>();
        for (BalloonSkin s : BALLOON_SKINS) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", s.id());
            item.put("name", s.name());
            item.put("rankLabel", s.rankLabel());
            item.put("unlockLevel", s.unlockLevel());
            item.put("unlocked", pet.level >= s.unlockLevel());
            skins.add(item);
        }

        List<Map<String, Object>> stages = new ArrayList<>();
        for (StageInfo s : STAGES) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("stage", s.stage());
            item.put("name", s.name());
            item.put("subtitle", s.subtitle());
            item.put("minLevel", s.minLevel());
            item.put("unlocked", pet.level >= s.minLevel());
            stages.add(item);
        }

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("fish", pet.fish);
        map.put("snacks", pet.snacks);
        map.put("stars", pet.stars);
        map.put("totalFishEarned", pet.totalFishEarned);
        map.put("totalFishFed", pet.totalFishFed);
        map.put("exp", pet.exp);
        map.put("level", pet.level);
        map.put("levelExp", levelExp);
        map.put("nextLevelExp", nextLevelExp);
        map.put("progress", Math.min(1.0, nextLevelExp <= 0 ? 1.0 : (double) levelExp / nextLevelExp));
        map.put("stage", stage);
        map.put("stageName", info.name());
        map.put("stageSubtitle", info.subtitle());
        map.put("nextStageLevel", info.nextStageLevel());
        map.put("energy", pet.energy);
        map.put("theme", pet.theme);
        map.put("balloonColor", pet.balloonColor);
        map.put("lastFedAt", pet.lastFedAt);
        map.put("rewardedCount", pet.rewardedProblemIds.stream().filter(id -> !id.startsWith("note:")).count());
        map.put("balloonSkins", skins);
        map.put("stages", stages);
        map.put("recentLogs", pet.recentLogs);
        return map;
    }

    private static void appendLog(PetState pet, PetLog log) {
        pet.recentLogs.add(0, log);
        if (pet.recentLogs.size() > MAX_LOGS) {
            pet.recentLogs.subList(MAX_LOGS, pet.recentLogs.size()).clear();
        }
    }
}
