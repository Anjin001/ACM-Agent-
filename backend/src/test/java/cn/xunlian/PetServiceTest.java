package cn.xunlian;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static cn.xunlian.Models.*;
import static org.junit.jupiter.api.Assertions.*;

class PetServiceTest {

    @Test
    void rewardsFishByDifficultyAndDeduplicatesSameProblem() {
        Workspace ws = new Workspace();
        ws.pet.fish = 0;
        ws.pet.totalFishEarned = 0;

        Problem easy = new Problem();
        easy.id = "CF-100-A";
        easy.platform = "CF";
        easy.code = "100A";
        easy.rating = 900;

        Problem hard = new Problem();
        hard.id = "CF-1900-D";
        hard.platform = "CF";
        hard.code = "1900D";
        hard.rating = 1800;

        int first = PetService.rewardForSolve(ws.pet, easy, easy.id, "独立通过");
        assertEquals(1, first);
        // Same problem solved again does not double-reward, but adding review notes gives +1 once.
        int duplicate = PetService.rewardForSolve(ws.pet, easy, easy.id, "独立通过");
        assertEquals(0, duplicate);
        Feedback feedback = new Feedback();
        feedback.id = "review";
        feedback.problemId = easy.id;
        feedback.outcome = "independent";
        feedback.note = "下次测空数组";
        int noteBonus = PetService.review(ws.pet, easy, feedback, false).snacks();
        assertEquals(1, noteBonus);
        int duplicateNote = PetService.review(ws.pet, easy, feedback, false).snacks();
        assertEquals(0, duplicateNote);

        int hardReward = PetService.rewardForSolve(ws.pet, hard, hard.id, "OJ AC");
        assertEquals(3, hardReward);
        assertEquals(4, ws.pet.fish);
        assertEquals(1, ws.pet.snacks);
    }

    @Test
    void feedingLevelsUpEvolvesAndUnlocksBalloons() {
        Workspace ws = new Workspace();
        ws.pet.fish = 5;
        ws.pet.exp = 0;
        ws.pet.level = 1;

        // Lv1 -> Lv2 needs 40 EXP (2 fish)
        Map<String, Object> r1 = PetService.feed(ws.pet, "fish", 2);
        assertEquals(true, r1.get("ok"));
        assertEquals(true, r1.get("leveledUp"));
        assertEquals(false, r1.get("evolved"));
        assertEquals(2, ws.pet.level);
        assertEquals(3, ws.pet.fish);
        assertTrue(PetService.isBalloonUnlocked("cyan", ws.pet.level));
        assertFalse(PetService.isBalloonUnlocked("blue", ws.pet.level));

        // Lv2 -> Lv3 needs 60 EXP (3 fish) -> evolves to stage 2
        Map<String, Object> r2 = PetService.feed(ws.pet, "fish", 3);
        assertEquals(true, r2.get("ok"));
        assertEquals(true, r2.get("leveledUp"));
        assertEquals(true, r2.get("evolved"));
        assertEquals(3, ws.pet.level);
        assertEquals(2, PetService.stageForLevel(ws.pet.level));
        assertEquals(0, ws.pet.fish);

        // Feeding when empty returns ok=false, empty=true
        Map<String, Object> empty = PetService.feed(ws.pet, "fish", 1);
        assertEquals(false, empty.get("ok"));
        assertEquals(true, empty.get("empty"));
    }

    @Test
    void cfInitialSyncSetsBaselineAndSubsequentSyncRewardsIncrementally() {
        Workspace ws = new Workspace();
        ws.pet.fish = 0;
        int init = PetService.rewardForCfSync(ws.pet, Set.of("P1", "P2", "P3", "P4", "P5", "P6", "P7"), true, Map.of());
        assertEquals(0, init);
        assertEquals(0, ws.pet.fish);

        // Repeat same problems: 0
        assertEquals(0, PetService.rewardForCfSync(ws.pet, Set.of("P1", "P2"), false, Map.of()));

        Problem p8 = new Problem();
        p8.id = "P8";
        p8.code = "1600C";
        p8.rating = 1600;
        int inc = PetService.rewardForCfSync(ws.pet, Set.of("P8"), false, Map.of("P8", p8));
        assertEquals(3, inc);
        assertEquals(3, ws.pet.fish);
    }
}
