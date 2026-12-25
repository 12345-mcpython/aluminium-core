package com.laosun.core;

import com.laosun.aluminium.data.GluttonyRules;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Enemy;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * What the session shows of the engine's enemy mechanics: several HP bars, a 贪饕 lock, and an enemy's own
 * extra action. The engine's own cases pin the arithmetic; these pin what a screen is handed.
 */
public class EnemyMechanicsTest {

    /** The content's own monsters: one bar, no lock, no allowance. */
    @Test
    public void anOrdinaryEnemyReportsOneBarNoGluttonyAndNoExtraActions() {
        BattleSession session = new BattleSession();
        for (Enemy foe : session.enemies()) {
            Assertions.assertEquals(1, session.hpBarCount(foe), foe.getName() + " has a single pool");
            Assertions.assertEquals(0, session.hpBarIndex(foe), foe.getName() + " starts on its first bar");
            Assertions.assertNull(session.gluttony(foe), foe.getName() + " carries no gluttony rule");
            Assertions.assertEquals(0, session.extraActionsPerTurn(foe), foe.getName() + " has no allowance");
            Assertions.assertEquals(0, session.extraActionsRemaining(foe), foe.getName() + " has nothing to spend");
        }
        Assertions.assertFalse(session.nextTurnIsFree(), "the opening turn is an ordinary one");
        Assertions.assertFalse(session.nextTurnIsExtraTurn(), "and certainly not an extra turn");
    }

    /** An enemy that acted with an allowance leaves a pending extra turn, and the next advance really plays it. */
    @Test
    public void anExtraTurnIsPlayedByTheEnemyThatEarnedIt() {
        BattleSession session = new BattleSession();
        session.enemyFixture(enemies -> enemies.forEach(enemy -> enemy.setExtraActionsPerTurn(1)));
        session.reset();

        boolean pending = false;
        for (int i = 0; i < 60 && !session.isOver() && !pending; i++) {
            session.advance();
            pending = session.nextTurnIsFree();
        }
        Assertions.assertTrue(pending, "an enemy that really acted with an allowance leaves a pending extra turn");
        Assertions.assertTrue(session.nextTurnIsExtraTurn(),
                "and it is an extra turn rather than an inserted action");

        CanHit free = session.nextActor();
        Assertions.assertTrue(free instanceof Enemy, "the pending turn belongs to an enemy, got " + free);
        String name = free.getName();
        int roundBefore = session.round();
        List<BattleSession.ActionSlot> axis = session.actionAxis();
        Assertions.assertFalse(axis.isEmpty(), "somebody can still act");
        Assertions.assertEquals(free, axis.getFirst().signal().getCanHit(),
                "the earned extra turn puts its actor at the head of the action axis");
        Assertions.assertEquals(0.0, axis.getFirst().actionValue(), 0.001,
                "the pending extra turn is ready to act now");

        session.advance();

        Assertions.assertEquals(name, session.lastActor(),
                "the pending extra turn was played by that enemy rather than swallowed by the next advance");
        Assertions.assertEquals(roundBefore, session.round(), "an extra turn does not advance the round");
        Assertions.assertTrue(session.log().stream().anyMatch(entry -> entry.actor().equals(name)
                        && entry.action().contains("takes an extra turn")),
                "the log says the turn was an extra one");
        Assertions.assertFalse(session.nextTurnIsFree(), "a quota of one grants a single extra turn");
    }

    /** Emptying a bar that is not the last one opens the next bar instead of killing the monster. */
    @Test
    public void emptyingANonFinalBarOpensTheNextOne() {
        BattleSession session = new BattleSession();
        session.enemyFixture(enemies -> enemies.get(0).installHpBars(List.of(1.0, 1_000_000.0)));
        session.reset();
        Enemy foe = session.enemies().get(0);
        Assertions.assertEquals(2, session.hpBarCount(foe), "the fixture states two bars");

        boolean opened = false;
        for (int i = 0; i < 80 && !session.isOver() && !opened; i++) {
            session.advance();
            opened = session.hpBarIndex(foe) == 1;
        }

        Assertions.assertTrue(opened, "emptying the first bar opens the second");
        Assertions.assertFalse(foe.isDeath(), "opening a bar is not a death");
        Assertions.assertEquals(foe.getMaxHp(), foe.getCurrentHp(), 0.001, "the new bar starts full");
        Assertions.assertTrue(session.log().stream().anyMatch(entry -> entry.actor().equals(foe.getName())
                        && entry.action().contains("opens HP bar 2 of 2")),
                "the log says which bar opened");
    }

    /** The first mortal hit on a locked monster is stopped and refilled, and the log says so. */
    @Test
    public void aGluttonyLockStopsTheFirstMortalHit() {
        BattleSession session = new BattleSession();
        session.enemyFixture(enemies -> {
            Enemy foe = enemies.get(0);
            foe.installHpBars(List.of(50.0));
            foe.installGluttony(GluttonyRules.params(1), 0);
        });
        session.reset();
        Enemy foe = session.enemies().get(0);

        BattleSession.Gluttony before = session.gluttony(foe);
        Assertions.assertNotNull(before, "the fixture installs a gluttony rule");
        Assertions.assertTrue(before.active(), "a single-bar monster is armed on its last bar");
        Assertions.assertFalse(before.firstTriggered(), "nothing has triggered the lock yet");

        boolean triggered = false;
        for (int i = 0; i < 80 && !session.isOver() && !triggered; i++) {
            session.advance();
            BattleSession.Gluttony now = session.gluttony(foe);
            triggered = now != null && now.firstTriggered();
        }

        Assertions.assertTrue(triggered, "the first mortal hit triggers the lock");
        Assertions.assertFalse(foe.isDeath(), "the lock keeps the monster alive");
        Assertions.assertEquals(foe.getMaxHp(), foe.getCurrentHp(), 0.001, "the lock refills the monster");
        Assertions.assertTrue(session.log().stream().anyMatch(entry -> entry.actor().equals(foe.getName())
                        && entry.action().contains("gluttony lock holds")),
                "the log says the lock held");
    }
}
