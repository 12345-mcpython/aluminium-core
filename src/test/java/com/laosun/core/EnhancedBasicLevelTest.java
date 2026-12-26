package com.laosun.core;

import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.enums.SkillType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** An enhanced basic attack is the basic slot's other row, so it cannot carry a separate level. */
public class EnhancedBasicLevelTest {

    @Test
    public void enhancedBasicReadsTheBasicAttacksLevel() {
        BattleSession.Loadout blade = new BattleSession.Loadout(1205, 80, null, List.of(), false, 0);
        Character withBasic = BattleSession.characterOf(blade, Map.of(
                SkillType.COMMON, 5, SkillType.SKILL, 8));

        Assertions.assertEquals(5, withBasic.skillLevel(withBasic.getSkills().get(SkillType.COMMON)));
        Assertions.assertEquals(5, withBasic.getSkillLevel().get(SkillType.ENHANCED_BASIC),
                "the enhanced-basic view of the level is the basic level");

        Character commonWins = BattleSession.characterOf(blade, Map.of(
                SkillType.COMMON, 5, SkillType.ENHANCED_BASIC, 2));
        Assertions.assertEquals(5, commonWins.skillLevel(commonWins.getSkills().get(SkillType.COMMON)));
        Assertions.assertEquals(5, commonWins.getSkillLevel().get(SkillType.ENHANCED_BASIC));

        Character legacyKeyOnly = BattleSession.characterOf(blade, Map.of(SkillType.ENHANCED_BASIC, 3));
        Assertions.assertEquals(3, legacyKeyOnly.skillLevel(legacyKeyOnly.getSkills().get(SkillType.COMMON)),
                "a legacy ENHANCED_BASIC-only map still sets the basic attack level");
        Assertions.assertEquals(3, legacyKeyOnly.getSkillLevel().get(SkillType.ENHANCED_BASIC));
    }
}
