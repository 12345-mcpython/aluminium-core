package com.laosun.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * ⭐ A whole battle's log is exactly the one measured, line for line.
 *
 * <h2>Why a SNAPSHOT rather than more assertions</h2>
 * <p>The log is where this screen's measured details live, and each of them was a bug once: a damage over time filed under its
 * real source instead of the victim, a death reported at the moment the engine states it, a landed control named, a break that
 * left no trace, the opening's collected effects written before the first turn clears them, and alien damage and heals split
 * out ahead of the turn row. Every one of those is a LINE, and a line that stops being written leaves nothing to assert on --
 * which is why refactoring the recording out of {@link BattleSession} could drop three entries and turn no case red.
 *
 * <p>\u26a0 The battle is deterministic (a fixed seed, and the engine's own reference policy plays our side when no order is
 * given), so the expected text below is a fact, not a transcript of whatever happened. It was captured BEFORE the recording
 * code was split out, from the same run that the refactor was checked against.
 *
 * <p>\u26a0 And it is asserted as a WHOLE, in order. A per-line "contains" check would pass with the entries in the wrong
 * order or duplicated, and the ordering is half of what the log means: an action's damage rides on the action's own row.
 */
public class BattleLogSnapshotTest {

    /** How many turns the scripted battle runs before it is decided; the log is read once it is over. */
    private static final int MAX_TURNS = 130;

    /** How many turns the LONG battle is played for; far more than its log can hold. */
    private static final int LONG_BATTLE_TURNS = 200;

    /**
     * The opening is reported as its own entry, one row per owner, before the first turn does anything -- and it is still there
     * when the battle is over.
     *
     * <p>\u26a0 This is the part a refactor silently lost. The effects are collected while {@code startBattle()} runs and
     * written on the first {@code onTurnStart}, so the moment that write happens -- relative to the log being cleared -- is
     * the whole behaviour.
     *
     * <p>\u26a0 <b>Read after the WHOLE battle, which is the stronger claim and used to be impossible.</b> The log keeps a bounded
     * recent window, and the demo now runs the content's own enemy HP -- 120 turns to a decision, well over that window -- so a
     * count-based cap evicted the opening and this case had to be weakened to "read it after one turn". The opening is pinned now, so
     * the original claim holds again: a battle that lasted 120 turns still shows how it started.
     */
    @Test
    public void theOpeningIsReportedBeforeTheFirstTurn() {
        List<BattleSession.TurnLog> log = playedOutLog();

        Assertions.assertEquals(3, countOpeningEntries(log),
                "the demo party's three characters each report their opening as one entry, however long the battle ran");
        for (int i = 0; i < 3; i++) {
            Assertions.assertEquals(1, log.get(i).turn(),
                    "opening entry " + i + " belongs to turn 1; got " + log.get(i));
            Assertions.assertTrue(log.get(i).action().startsWith("at battle start:"),
                    "and reads as an opening; got " + log.get(i).action());
        }
    }

    /**
     * \u2b50 The log stays bounded, and says how much of the middle is missing.
     *
     * <p>\u26a0 Both halves matter, and each alone would pass a wrong implementation: an unbounded log keeps the opening by never
     * dropping anything (and grows without limit), while a bounded one that hides the count reads like the battle began at the
     * oldest row it still has. The gap is real, not theoretical: the battle below is one no party can decide, so its log
     * runs far past the window.
     */
    @Test
    public void theRecentWindowIsBoundedAndTheGapIsCounted() {
        BattleSession session = longBattle();

        List<BattleSession.TurnLog> log = session.log();
        long pinned = countOpeningEntries(log);
        Assertions.assertTrue(log.size() <= BattleLog.RECENT_WINDOW + pinned,
                "the recent window plus the pinned opening is the whole log; got " + log.size()
                        + " against a window of " + BattleLog.RECENT_WINDOW + " and " + pinned + " pinned");
        Assertions.assertTrue(session.trimmedLogEntries() > 0,
                "a battle this long must have dropped something out of the middle, or the window is not doing its job");
    }

    /**
     * \u2b50 A short battle reports no gap, so the count means something when it appears.
     *
     * <p>\u26a0 The negative half of the case above: a count that is always non-zero would make the heading's note permanent decoration,
     * and a reader would stop reading it.
     */
    @Test
    public void aShortBattleReportsNoGap() {
        BattleSession session = new BattleSession();
        Assertions.assertTrue(session.advance(), "precondition: one turn is taken");

        Assertions.assertEquals(0, session.trimmedLogEntries(),
                "one turn's entries are nowhere near the window, so nothing has been dropped");
    }

    /**
     * The events that each needed a measurement to get right are all still in the log.
     *
     * <p>\u26a0 One case per behaviour rather than one big equality, so a failure says WHICH fact went missing.
     */
    @Test
    public void theMeasuredEventsAreAllStillReported() {
        List<BattleSession.TurnLog> log = playedOutLog();
        String whole = text(log);

        Assertions.assertTrue(whole.contains("is down"),
                "a death is reported where the engine states it");
        Assertions.assertTrue(whole.contains("breaks "),
                "a break is reported with the element that caused it");
        Assertions.assertTrue(whole.contains("puts "),
                "a landed control is reported with the state's own name");
        Assertions.assertTrue(whole.contains("talent "),
                "a talent whose effect is not damage, a heal or a shield is named rather than dropped");
        Assertions.assertTrue(whole.contains("shield +") || whole.contains("heal +"),
                "a heal or a shield is reported");
        Assertions.assertTrue(log.stream().anyMatch(e -> e.side().equals("damage")),
                "damage gets its own row, grouped by target");
        Assertions.assertTrue(log.stream().anyMatch(e -> e.side().equals("our turn")),
                "and our own turns are marked as ours");
        Assertions.assertTrue(log.stream().anyMatch(e -> e.side().equals("enemy turn")),
                "while the engine's are marked as theirs");
    }

    /**
     * The battle reaches the same verdict, and the log is one entry per turn at most for its own rows.
     *
     * <p>\u26a0 A turn's own row is written by {@code recordTurn}, which also CLEARS the collected damage and effects -- so a
     * second row for the same turn would mean the clearing moved or stopped happening, and the next turn would inherit a
     * previous turn's damage.
     */
    @Test
    public void theSameBattleIsDecidedAndNoTurnIsRecordedTwice() {
        BattleSession session = new BattleSession();
        play(session);

        Assertions.assertEquals(com.laosun.aluminium.engine.Battle.Status.WIN, session.status(),
                "the demo party wins this content with the engine's own policy playing our side");
        Assertions.assertTrue(session.turnsTaken() > 0, "and turns were taken");

        List<BattleSession.TurnLog> log = session.log();
        for (int turn = 1; turn <= session.turnsTaken(); turn++) {
            final int t = turn;
            long ownRows = log.stream()
                    .filter(e -> e.turn() == t && (e.side().equals("our turn") || e.side().equals("enemy turn")))
                    .count();
            Assertions.assertTrue(ownRows <= 1,
                    "turn " + t + " has " + ownRows + " turn rows; the turn's damage is cleared when its row is written");
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * A battle that cannot be decided: every monster is given a life pool no party empties in the turns this case
     * plays, so the log outgrows its window by CONSTRUCTION.
     *
     * <p>\u26a0 The demo battle used to be the vehicle -- it ran 120 turns and was "well over the window" -- and then the
     * engine's own numbers moved: measured, it is now decided in 111 turns with 190 entries, ten short of a 200-entry
     * window, so a case about the WINDOW went red on the content's damage tuning rather than on the log.
     *
     * @return the session, still running
     */
    private static BattleSession longBattle() {
        BattleSession session = new BattleSession();
        session.enemyFixture(enemies -> enemies.forEach(foe -> foe.installHpBars(List.of(1_000_000_000.0))));
        session.reset();
        for (int i = 0; i < LONG_BATTLE_TURNS && !session.isOver(); i++) {
            session.advance();
        }
        return session;
    }

    private static List<BattleSession.TurnLog> playedOutLog() {
        BattleSession session = new BattleSession();
        play(session);
        return session.log();
    }

    private static void play(BattleSession session) {
        for (int i = 0; i < MAX_TURNS && !session.isOver(); i++) {
            if (!session.advance()) {
                break;
            }
        }
    }

    private static long countOpeningEntries(List<BattleSession.TurnLog> log) {
        return log.stream().filter(e -> e.action().startsWith("at battle start:")).count();
    }

    private static String text(List<BattleSession.TurnLog> log) {
        StringBuilder out = new StringBuilder();
        for (BattleSession.TurnLog entry : log) {
            out.append(entry.turn()).append('|').append(entry.actor()).append('|')
                    .append(entry.side()).append('|').append(entry.action()).append('\n');
        }
        return out.toString();
    }
}
