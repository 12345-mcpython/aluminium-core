package com.laosun.core;

import com.laosun.aluminium.equipment.Relic;
import com.laosun.aluminium.enums.RelicType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * The unbounded switch also lifts the relic level that scales its main attribute, while leaving the default cap
 * and the engine's own sub-attribute rule in place.
 */
public class RelicLevelCapTest {

    @Test
    public void theMainAttributeLevelCapIsLiftedOnlyWhenUnbounded() {
        BattleSession.RelicSpec overlevelled = relic(16);

        IllegalArgumentException refused = Assertions.assertThrows(IllegalArgumentException.class,
                () -> BattleSession.relicOf(overlevelled, RelicType.HEAD));
        Assertions.assertTrue(refused.getMessage().contains("a relic level must be 0-15"),
                "the default build still refuses a relic above the normal cap: " + refused.getMessage());

        Relic normal = BattleSession.relicOf(relic(15), RelicType.HEAD);
        Relic raised = BattleSession.relicOf(overlevelled, RelicType.HEAD, true);
        Assertions.assertEquals(16, raised.getLevel());
        Assertions.assertTrue(raised.getMainAttribute().value() > normal.getMainAttribute().value(),
                "the main attribute's value follows the raised relic level");
    }

    @Test
    public void theSessionBuildsTheOverlevelledRelicWhenUnbounded() {
        BattleSession.Loadout loadout = new BattleSession.Loadout(1204, 80, null,
                List.of(relic(16)), false);

        BattleSession strict = new BattleSession();
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> strict.resetWithLoadouts(List.of(loadout), Set.of()),
                "a normal session still refuses the overlevelled relic");

        BattleSession unbounded = new BattleSession();
        unbounded.unboundedRelics(true);
        unbounded.resetWithLoadouts(List.of(loadout), Set.of());

        Assertions.assertEquals(1, unbounded.party().size());
        Assertions.assertEquals(16, unbounded.partyLoadouts().getFirst().relics().getFirst().level());
    }

    private static BattleSession.RelicSpec relic(int level) {
        return new BattleSession.RelicSpec(0, "HEAD", 5, level, "HEALTH", List.of());
    }
}
