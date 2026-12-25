package com.laosun.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * A session loadout carries the ordinary Eidolon rank into the assembled battle character, independently of its
 * 奇缘星魂 and its other configuration.
 */
public class BattleEidolonTest {

    @Test
    public void theSessionBuildsTheCharacterWithItsDeclaredEidolonRank() {
        BattleSession session = new BattleSession();
        BattleSession.Loadout ranked = new BattleSession.Loadout(1204, 80, null, List.of(), false, 6);
        session.resetWithLoadouts(List.of(ranked), Set.of());

        Assertions.assertEquals(6, session.party().getFirst().getEidolonRank());
        Assertions.assertFalse(session.party().getFirst().isExRank(),
                "ordinary Eidolons do not turn on the separate EX rank");
    }

    @Test
    public void theOldShapesLeaveOrdinaryEidolonsOffAndTheRankCanBeSetAlone() {
        BattleSession.Loadout fourFields = new BattleSession.Loadout(1204, 80, null, List.of());
        BattleSession.Loadout fiveFields = new BattleSession.Loadout(1204, 80, null, List.of(), true);
        Assertions.assertEquals(0, fourFields.eidolonRank());
        Assertions.assertEquals(0, fiveFields.eidolonRank());
        Assertions.assertEquals(0, BattleSession.characterOf(fourFields).getEidolonRank());
        Assertions.assertTrue(fiveFields.exRank());

        BattleSession.Loadout ranked = new BattleSession.Loadout(1204, 80, null, List.of(), false, 2);
        Assertions.assertEquals(2, BattleSession.characterOf(ranked).getEidolonRank());
    }

    @Test
    public void anEidolonRankOutsideTheEnginesRangeIsRefused() {
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new BattleSession.Loadout(1204, 80, null, List.of(), false, -1));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new BattleSession.Loadout(1204, 80, null, List.of(), false, 7));
    }
}
