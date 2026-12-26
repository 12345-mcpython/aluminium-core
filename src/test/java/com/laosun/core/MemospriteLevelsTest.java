package com.laosun.core;

import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.entity.Summon;
import com.laosun.aluminium.entity.SummonFactory;
import com.laosun.aluminium.enums.SkillType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The two archive aggregate levels reach every matching servant data slot and survive battle start. */
public class MemospriteLevelsTest {

    @Test
    public void requestedAggregateLevelsReachEachMatchingMemospriteSkillRow() {
        BattleSession.Loadout loadout = new BattleSession.Loadout(1409, 80, null, List.of(), false, 0);
        Character hero = BattleSession.characterOf(loadout, Map.of(
                SkillType.COMMON, 4, SkillType.SUMMON_SKILL, 8, SkillType.SUMMON_TALENT, 9));

        Assertions.assertEquals(4, hero.skillLevel(hero.getSkills().get(SkillType.COMMON)),
                "an ordinary character skill keeps its own requested level");
        Summon littleIca = SummonFactory.memosprite(hero);
        littleIca.setMaster(hero);
        Assertions.assertEquals(8, littleIca.skillLevel(littleIca.skillAt(1)),
                "the active memosprite skill reads the requested SUMMON_SKILL level");
        for (int passiveSlot : List.of(3, 5, 6)) {
            Assertions.assertEquals(9, littleIca.skillLevel(littleIca.skillAt(passiveSlot)),
                    "passive memosprite row " + passiveSlot + " reads the requested SUMMON_TALENT level");
        }
    }

    @Test
    public void requestedAggregateLevelsSurviveBattleStart() {
        BattleSession session = new BattleSession();
        Map<SkillType, Integer> levels = Map.of(SkillType.SUMMON_SKILL, 8, SkillType.SUMMON_TALENT, 9);
        session.resetWithLoadouts(List.of(new BattleSession.Loadout(1409, 80, null, List.of(), false, 0)),
                Set.of(), Map.of(1409, levels));

        Character started = session.party().getFirst();
        Assertions.assertEquals(2, started.memospriteSkillLevelBonus(1),
                "the aggregate level is filed as a raise over the spec's base");
        Assertions.assertEquals(3, started.memospriteSkillLevelBonus(3));
        Summon littleIca = SummonFactory.memosprite(started);
        littleIca.setMaster(started);
        Assertions.assertEquals(8, littleIca.skillLevel(littleIca.skillAt(1)));
        Assertions.assertEquals(9, littleIca.skillLevel(littleIca.skillAt(3)));
        Assertions.assertEquals(9, littleIca.skillLevel(littleIca.skillAt(5)));
        Assertions.assertEquals(9, littleIca.skillLevel(littleIca.skillAt(6)));
    }

    @Test
    public void aMemospriteWithManyRowsAppliesEachAggregateLevelOnlyToItsOwnCategory() {
        Character cyrene = BattleSession.characterOf(
                new BattleSession.Loadout(1415, 80, null, List.of(), false, 0),
                Map.of(SkillType.SUMMON_SKILL, 7, SkillType.SUMMON_TALENT, 8));

        for (int slot : List.of(1, 2, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26)) {
            Assertions.assertEquals(1, cyrene.memospriteSkillLevelBonus(slot),
                    "active row " + slot + " follows SUMMON_SKILL only");
        }
        for (int slot : List.of(3, 5)) {
            Assertions.assertEquals(2, cyrene.memospriteSkillLevelBonus(slot),
                    "passive row " + slot + " follows SUMMON_TALENT only");
        }
    }

    @Test
    public void onlyMemospriteOwnersAcceptAggregateLevelsWithinTheirDataBounds() {
        BattleSession.Loadout plain = new BattleSession.Loadout(1001, 80, null, List.of(), false, 0);
        IllegalArgumentException absent = Assertions.assertThrows(IllegalArgumentException.class,
                () -> BattleSession.characterOf(plain, Map.of(SkillType.SUMMON_SKILL, 6)));
        Assertions.assertTrue(absent.getMessage().contains("has no memosprite"));

        BattleSession.Loadout owner = new BattleSession.Loadout(1409, 80, null, List.of(), false, 0);
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> BattleSession.characterOf(owner, Map.of(SkillType.SUMMON_SKILL, 0)));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> BattleSession.characterOf(owner, Map.of(SkillType.SUMMON_TALENT, 11)));

        Assertions.assertEquals(Map.of(SkillType.SUMMON_SKILL, 6, SkillType.SUMMON_TALENT, 6),
                MemospriteLevels.baseLevels(1409));
        Assertions.assertTrue(MemospriteLevels.baseLevels(1001).isEmpty());
    }
}
