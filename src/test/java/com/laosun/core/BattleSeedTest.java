package com.laosun.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/** The same seed reproduces a battle's random choices; a different seed gives the engine a different stream. */
public class BattleSeedTest {

    @Test
    public void theSameSeedReproducesTheSameBattleLog() {
        BattleSession first = session(424242L);
        BattleSession second = session(424242L);

        Assertions.assertEquals(first.seed(), second.seed());
        Assertions.assertEquals(first.log(), second.log());
        Assertions.assertEquals(first.round(), second.round());
        Assertions.assertEquals(first.isOver(), second.isOver());
        Assertions.assertEquals(first.status(), second.status());
    }

    @Test
    public void aDifferentSeedChangesTheEngineRandomStream() {
        BattleSession first = session(1L);
        BattleSession second = session(2L);

        Assertions.assertEquals(1L, first.seed());
        Assertions.assertEquals(2L, second.seed());
        Assertions.assertNotEquals(first.log(), second.log(),
                "the seed reaches the battle's critical-hit and target random rolls");
    }

    private static BattleSession session(long seed) {
        BattleSession session = new BattleSession();
        session.seed(seed);
        session.reset();
        for (int turn = 0; turn < 30 && !session.isOver(); turn++) {
            session.advance();
        }
        return session;
    }
}
