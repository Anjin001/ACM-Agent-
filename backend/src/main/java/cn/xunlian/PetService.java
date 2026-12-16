package cn.xunlian;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

import static cn.xunlian.Models.*;

/**
 * 毛怪桌宠成长与小鱼干奖励服务：
 * - 做题（IDE/OJ 通过、复盘打卡、陪练完成、CF 同步新 AC）自动按难度发放小鱼干并去重
 * - 投喂小鱼干增加经验与元气，驱动 4 阶段形象进化与 CF 配色气球解锁
 * - 桌面端与 Web 主台共享同一只毛怪状态
 */
@Service
public class PetService {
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

    public static PetState ensure(Workspace workspace) {
        if (workspace.pet == null) {
            workspace.pet = new PetState();
        }
        PetState pet = workspace.pet;
        if (pet.rewardedProblemIds == null) pet.rewardedProblemIds = new ArrayList<>();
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

    public static int rewardForSolve(Workspace workspace, Problem problem, String fallbackProblemId,
                                     String sourceLabel, boolean solved, boolean hasReviewNotes) {
        PetState pet = ensure(workspace);
        String key = problem != null && problem.id != null ? problem.id : Objects.toString(fallbackProblemId, "").trim();
        if (key.isEmpty()) return 0;

        String label = problem != null && problem.code != null && !problem.code.isBlank()
                ? (problem.platform != null ? problem.platform + " " : "") + problem.code
                : key;

        int earned = 0;
        String now = Instant.now().toString();

        if (solved && !pet.rewardedProblemIds.contains(key)) {
            int baseFish = fishForProblem(problem);
            pet.rewardedProblemIds.add(key);
            pet.fish += baseFish;
            pet.totalFishEarned += baseFish;
            earned += baseFish;
            appendLog(pet, new PetLog("earn", baseFish, 0, sourceLabel + " " + label, now));
        }

        String noteKey = "note:" + key;
        if (hasReviewNotes && !pet.rewardedProblemIds.contains(noteKey)) {
            pet.rewardedProblemIds.add(noteKey);
            pet.fish += 1;
            pet.totalFishEarned += 1;
            earned += 1;
            appendLog(pet, new PetLog("earn", 1, 0, "认真复盘奖励 · " + label, now));
        }
        return earned;
    }

    public static int rewardForCfSync(Workspace workspace, Set<String> newlySolved, boolean initialSync,
                                      Map<String, Problem> catalogById) {
        if (newlySolved == null || newlySolved.isEmpty()) return 0;
        PetState pet = ensure(workspace);
        String now = Instant.now().toString();
        List<String> unrewarded = new ArrayList<>();
        for (String pid : newlySolved) {
            if (pid != null && !pid.isBlank() && !pet.rewardedProblemIds.contains(pid)) {
                unrewarded.add(pid);
            }
        }
        if (unrewarded.isEmpty()) return 0;

        if (initialSync) {
            pet.rewardedProblemIds.addAll(unrewarded);
            int bonus = Math.min(5, Math.max(1, unrewarded.size()));
            pet.fish += bonus;
            pet.totalFishEarned += bonus;
            appendLog(pet, new PetLog("earn", bonus, 0, "CF 首次同步启航礼包（" + unrewarded.size() + " 题）", now));
            return bonus;
        }

        int totalEarned = 0;
        int cap = 15;
        for (String pid : unrewarded) {
            pet.rewardedProblemIds.add(pid);
            if (totalEarned >= cap) continue;
            Problem p = catalogById == null ? null : catalogById.get(pid);
            int gain = Math.min(cap - totalEarned, fishForProblem(p));
            if (gain <= 0) continue;
            pet.fish += gain;
            pet.totalFishEarned += gain;
            totalEarned += gain;
            String label = p != null && p.code != null ? "CF " + p.code : pid;
            appendLog(pet, new PetLog("earn", gain, 0, "CF 同步新 AC · " + label, now));
        }
        return totalEarned;
    }

    public static Map<String, Object> feed(Workspace workspace, int requestedCount) {
        PetState pet = ensure(workspace);
        int count = Math.max(1, Math.min(5, requestedCount));
        if (pet.fish <= 0) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("ok", false);
            empty.put("empty", true);
            empty.put("message", "小鱼干罐头空啦！快去过一道题或写一份复盘给毛怪赚小鱼干吧～");
            empty.put("pet", view(workspace));
            return empty;
        }
        int actual = Math.min(count, pet.fish);
        int oldLevel = pet.level;
        int oldStage = stageForLevel(oldLevel);
        Set<String> oldBalloons = new HashSet<>(unlockedBalloonIds(oldLevel));

        int expGained = actual * EXP_PER_FISH;
        pet.fish -= actual;
        pet.totalFishFed += actual;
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

        String reason = actual > 1
                ? "连喂 " + actual + " 条小鱼干"
                : "投喂小鱼干";
        if (evolved) {
            reason += " · 进化为「" + stageInfo(newStage).name() + "」";
        } else if (leveledUp) {
            reason += " · 升至 Lv." + newLevel;
        }
        appendLog(pet, new PetLog("feed", -actual, expGained, reason, pet.lastFedAt));

        String message;
        if (evolved) {
            StageInfo st = stageInfo(newStage);
            message = "✨ 咔哧咔哧！毛怪进化成「" + st.name() + "」（Lv." + newLevel + "）啦！" + st.subtitle() + "！";
        } else if (leveledUp) {
            message = "🎉 吃饱升级！毛怪升到了 Lv." + newLevel + "，元气满格陪你冲下一发 AC！";
            if (!newlyUnlockedBalloons.isEmpty()) {
                String skinName = BALLOON_SKINS.stream()
                        .filter(s -> s.id().equals(newlyUnlockedBalloons.get(0)))
                        .map(BalloonSkin::name)
                        .findFirst().orElse("新气球");
                message += " 还解锁了「" + skinName + "」哦！";
            }
        } else {
            message = actual > 1
                    ? "咔哧咔哧！一口气炫了 " + actual + " 条香脆小鱼干，EXP +" + expGained + "，元气满满！"
                    : "咔哧咔哧！好香的小鱼干，EXP +" + expGained + "！继续刷题投喂我呀～";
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
        out.put("pet", view(workspace));
        return out;
    }

    public static Map<String, Object> customize(Workspace workspace, String theme, String balloonColor) {
        PetState pet = ensure(workspace);
        pet.theme = "light";
        if (balloonColor != null && !balloonColor.isBlank()) {
            String c = balloonColor.strip().toLowerCase(Locale.ROOT);
            if (isBalloonUnlocked(c, pet.level)) {
                pet.balloonColor = c;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("pet", view(workspace));
        return out;
    }

    public static List<String> unlockedBalloonIds(int level) {
        return BALLOON_SKINS.stream()
                .filter(s -> level >= s.unlockLevel())
                .map(BalloonSkin::id)
                .toList();
    }

    public static Map<String, Object> view(Workspace workspace) {
        PetState pet = ensure(workspace);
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
        map.put("rewardedCount", pet.rewardedProblemIds.size());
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
