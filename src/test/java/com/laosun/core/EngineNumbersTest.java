package com.laosun.core;

import java.util.ArrayList;
import java.util.List;

import com.laosun.aluminium.buff.AbstractBuff;
import com.laosun.aluminium.buff.StackBuff;
import com.laosun.aluminium.buff.StateBuff;
import com.laosun.aluminium.entity.Enemy;
import com.laosun.aluminium.entity.EnemyFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The numbers on the screen must be the ENGINE's, not this front end's.
 *
 * <p>\u26a0 <b>Why these two cases share a class.</b> Both are the same defect in two shapes: the session used to flatten three enemies an
 * order of magnitude apart to one hard-coded HP, and the detail pane used to hide a layer count behind one row per layer. In both, the
 * screen was readable and said something that was not the engine's answer -- which is exactly what a front end for a battle engine
 * must never do, because the screen is how a rule gets checked.
 */
public class EngineNumbersTest {

    /**
     * \u2b50 The demo enemies keep the HP the content gives them, one scale each.
     *
     * <p>\u26a0 This is the case that would have caught the old code: it compared each enemy against a FRESHLY built one, so a session
     * that overwrote the value failed -- and the old code overwrote all three with 30 000 while its own comment claimed the opposite.
     * Asserting "the three differ" is the second half: one constant for every enemy is the shape of the bug, whatever the constant is.
     *
     * <p>\u26a0 Nothing is pinned to a literal: the expected values come from {@code EnemyFactory} at the demo's own id and level, so a
     * content change moves both sides together and this case keeps meaning what it says.
     */
    @Test
    public void theDemoEnemiesKeepTheContentHp() {
        BattleSession session = new BattleSession();
        List<Enemy> foes = new ArrayList<>(session.enemies());

        Assertions.assertEquals(BattleSession.DEMO_ENEMIES.length, foes.size(),
                "the demo must build exactly the enemies it names; got " + foes.size());

        for (int i = 0; i < foes.size(); i++) {
            double fromContent = EnemyFactory
                    .create(BattleSession.DEMO_ENEMIES[i], BattleSession.DEMO_ENEMY_LEVEL, 1)
                    .getMaxHp();
            Assertions.assertEquals(fromContent, foes.get(i).getMaxHp(), 1e-6,
                    "enemy " + BattleSession.DEMO_ENEMIES[i] + " must keep the content's max HP, not one the TUI chose; got "
                            + foes.get(i).getMaxHp() + " against the content's " + fromContent);
            Assertions.assertEquals(fromContent, foes.get(i).getCurrentHp(), 1e-6,
                    "and must start at full HP, since nothing heals it into place any more");
        }

        long distinct = foes.stream().map(foe -> Math.round(foe.getMaxHp())).distinct().count();
        Assertions.assertEquals(foes.size(), distinct,
                "three different monsters must not share one HP scale -- that is what a flattened demo looks like; got " + foes);
    }

    /**
     * \u2b50 Identical states collapse to one row with a count, and states that differ stay apart.
     *
     * <p>\u26a0 The engine keeps one instance per LAYER, so six layers were six nearly identical rows on a pane that gives a unit five
     * rows -- and the layer count, the number the row does not print, had to be counted by eye.
     */
    @Test
    public void identicalStatesCollapseToOneRowWithACount() {
        List<StateLines.StateLine> states = StateLines.groupStates(List.of(
                new StackBuff("\u6076\u62a5", 2, 6),
                new StackBuff("\u6076\u62a5", 2, 6),
                new StackBuff("\u6076\u62a5", 2, 6)));

        Assertions.assertEquals(1, states.size(), "three identical layers are one row; got " + states);
        Assertions.assertEquals(3, states.get(0).count(), "and the row says how many; got " + states.get(0));
        Assertions.assertTrue(states.get(0).drawn().endsWith("\u00d73"),
                "drawn with the count, not just the text: " + states.get(0).drawn());
    }

    /**
     * \u2b50 A different remaining duration, or a different counter name, is a different row.
     *
     * <p>\u26a0 Both halves were real risks of the grouping. Duration: {@code BuffManager.stacksOf(name)} counts by NAME across every
     * duration, so using it as the key would have folded "2 turns left" into "3 turns left" -- and the next turn ends one and not the
     * other. Name: {@code StackBuff} used to render without its name at all, so two unrelated counters looked identical.
     */
    @Test
    public void statesThatDifferStayApart() {
        List<StateLines.StateLine> states = StateLines.groupStates(List.of(
                new StackBuff("\u6076\u62a5", 2, 6),
                new StackBuff("\u6076\u62a5", 3, 6),
                new StackBuff("\u7b11\u70b9", 2, 10)));

        Assertions.assertEquals(3, states.size(),
                "two durations and two names are three distinct facts; got " + states);
        for (StateLines.StateLine state : states) {
            Assertions.assertEquals(1, state.count(), "none of them is a repeat; got " + state);
            Assertions.assertFalse(state.drawn().contains("\u00d7"),
                    "so none of them carries a count; got " + state.drawn());
        }
        Assertions.assertTrue(states.stream().anyMatch(s -> s.text().contains("\u6076\u62a5")),
                "the counter's name is on the row, or two counters are indistinguishable; got " + states);
        Assertions.assertTrue(states.stream().anyMatch(s -> s.text().contains("\u7b11\u70b9")),
                "and the second counter keeps its own name; got " + states);
    }

    /**
     * \u2b50 The rows keep first-appearance order, so the pane does not reshuffle as layers come and go.
     */
    @Test
    public void theRowsKeepTheOrderTheyFirstAppearedIn() {
        List<AbstractBuff> buffs = List.of(
                new StackBuff("first", 1, 5),
                new StackBuff("second", 1, 5),
                new StackBuff("first", 1, 5));

        List<StateLines.StateLine> states = StateLines.groupStates(buffs);

        Assertions.assertEquals(2, states.size(), "two distinct counters; got " + states);
        Assertions.assertTrue(states.get(0).text().contains("first"),
                "the first one seen stays first, with its count; got " + states);
        Assertions.assertEquals(2, states.get(0).count(), "and its two layers were counted; got " + states.get(0));
        Assertions.assertTrue(states.get(1).text().contains("second"),
                "the second follows; got " + states);
    }

    /**
     * \u2b50 A state's engine IDENTITY is not printed as if it were a name.
     *
     * <p>\u26a0 Measured, when the engine renamed its technique state from \u79d8\u6280 to {@code sys:technique}: the pane would have shown
     * {@code state sys:technique 1t} on every party member, because that state is permanent and every member carries it. The key is
     * code's business; the screen drops the namespace and nothing else, because a rule that guessed at display words would be inventing
     * names the engine does not expose.
     */
    @Test
    public void aSystemsStateIsDrawnWithoutItsNamespace() {
        List<StateLines.StateLine> states =
                StateLines.groupStates(List.of(new StateBuff("sys:technique", 1, true)));

        Assertions.assertEquals(1, states.size(), "one state, one row; got " + states);
        Assertions.assertFalse(states.get(0).text().contains("sys:"),
                "the namespace is bookkeeping and is not drawn; got " + states.get(0).text());
        Assertions.assertTrue(states.get(0).text().contains("technique"),
                "but the identity itself is kept, since no display word exists; got " + states.get(0).text());
    }
}
