package com.laosun.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * A session loadout carries the character's 奇缘星魂 into the assembled battle character.
 */
public class BattleExRankTest {

    @Test
    public void theSessionBuildsTheCharacterWithItsDeclaredExRank() {
        BattleSession session = new BattleSession();
        BattleSession.Loadout equipped = new BattleSession.Loadout(1204, 80, null, List.of(), true);
        session.resetWithLoadouts(List.of(equipped), Set.of());

        Assertions.assertTrue(session.party().getFirst().isExRank());
        Assertions.assertTrue(session.party().getFirst().getBuffManager().hasState("char:1204/ex_enhance"),
                "the EX-rank opening mechanics actually ran on the session's battle character");
    }

    @Test
    public void theOldFourFieldLoadoutLeavesTheExRankOff() {
        BattleSession.Loadout plain = new BattleSession.Loadout(1204, 80, null, List.of());
        Assertions.assertFalse(plain.exRank());
        Assertions.assertFalse(BattleSession.characterOf(plain).isExRank());
    }
}
