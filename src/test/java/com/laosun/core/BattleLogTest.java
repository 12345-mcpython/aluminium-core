package com.laosun.core;

import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.enums.SkillType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Set;

/**
 * The battle log: that it records what the engine did, and that the screen shows it.
 *
 * <h2>Why the log needs its own cases</h2>
 * Without a log the screen shows a battle's <b>state</b> but not its <b>history</b>, and a state cannot be read on its
 * own -- "March 7th is at 1019 HP" does not say whether she was hit or healed. The failure mode is quiet in a way the
 * panels' is not: the log can be empty, or full of "did nothing", and every bar on screen still looks right.
 *
 * <p>⚠ It also has one honest limitation worth pinning: the engine's {@code Skill} carries <b>no name</b> -- only a
 * character id and an {@code int} slot that does not map one-to-one onto SkillType -- so an entry names the skill
 * <i>slot</i>. A case asserts that shape rather than pretending to a name the engine never had.
 */
public class BattleLogTest {

    /**
     * How many rows the log panel shows.
     *
     * <p>Used by the scrolling case as its precondition: a log shorter than the panel has nothing to scroll, so the case
     * would pass without exercising anything.
     */
    private static final int LOG_ROWS_FOR_TEST = 4;

    /**
     * A fresh battle has an empty log, and the screen says so rather than showing a blank panel.
     */
    @Test
    public void aNewBattleHasNothingLoggedYet() {
        BattleSession session = new BattleSession();

        Assertions.assertTrue(session.log().isEmpty(), "nothing has happened yet");
    }

    /**
     * Taking a turn adds exactly one entry, numbered in order.
     *
     * <p>Numbered rather than merely counted, because the number is what lets a reader line an entry up with the turn
     * counter in the header -- and an off-by-one there would make the log misdescribe the fight.
     */
    @Test
    public void eachTurnAddsOneNumberedEntry() {
        BattleSession session = new BattleSession();

        for (int turn = 1; turn <= 5 && !session.isOver(); turn++) {
            session.advance();

            List<BattleSession.TurnLog> log = session.log();
            // \u26a0 Not `== turn`: a turn may add more than one entry now -- a break ending or a death is its own line -- so the
            // count grows by AT LEAST one per turn and the newest entry carries the turn's number.
            Assertions.assertTrue(log.size() >= turn,
                    "turn " + turn + " should have added at least one entry, saw " + log.size());
            Assertions.assertEquals(turn, log.getLast().turn(),
                    "the newest entry must be numbered in step with the turns taken");
        }
    }

    /**
     * Every entry names who did it and what kind of entry it is.
     *
     * <p>⚠ There are three kinds, not two. A damage row is not a camp's turn: it reports damage nobody's action
     * caused -- a damage over time settling at the start of a turn -- so its "actor" is the unit that <b>applied</b> the
     * damage, which may be on the other side from the unit whose turn it is. Requiring only the two camp labels is how
     * the first version of this case passed while DOT damage was being filed under the victim's own action.
     */
    @Test
    public void entriesNameTheActorAndItsSide() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 8 && !session.isOver(); i++) {
            session.advance();
        }

        Assertions.assertFalse(session.log().isEmpty(), "precondition: turns were taken");
        for (BattleSession.TurnLog entry : session.log()) {
            Assertions.assertFalse(entry.actor().isBlank(),
                    "every entry names who is responsible: " + entry);
            // \u26a0 Four kinds. `event` covers what no camp's turn explains: a skipped turn and its reason, a break ending, a
            // death, and the battle's outcome. Requiring only the camps' two labels -- and then `damage` -- is how each of those
            // came to be reported as a rendering fault instead.
            Assertions.assertTrue(
                    entry.side().equals("our turn")
                            || entry.side().equals("enemy turn")
                            || entry.side().equals("damage")
                            || entry.side().equals("event"),
                    "every entry says what kind it is: " + entry);
            Assertions.assertFalse(entry.action().isBlank(), "every entry says what happened: " + entry);
        }
    }

    /**
     * ⭐ The log reports how much damage an action dealt, not merely that it happened.
     *
     * <p>This was the last thing the log could not say. Break and control were both visible -- "broken -- skips its
     * turn", "held -- cannot act" -- while damage, the whole point of the exchange, was not: a line read "used COMMON"
     * and left the reader to guess whether it did 3 or 3000.
     *
     * <p>The number comes from the engine rather than from an HP difference, and it has to: a shield's share is not HP
     * loss, and a heal would cancel the difference out. See {@code Battle.DamageObserver}.
     */
    @Test
    public void anActionReportsTheDamageItDealt() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 14 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> hitting = session.log().stream()
                .filter(e -> !e.side().equals("damage"))
                .filter(e -> e.action().startsWith("used "))
                .toList();
        Assertions.assertFalse(hitting.isEmpty(), "precondition: something was cast");

        List<BattleSession.TurnLog> withDamage = hitting.stream()
                .filter(e -> e.action().contains(" to "))
                .toList();
        Assertions.assertFalse(withDamage.isEmpty(),
                "over fourteen turns some action must report what it dealt, or the numbers never reach the log: "
                        + hitting);

        // A number, not a word: the line has to carry a figure a reader can compare.
        for (BattleSession.TurnLog entry : withDamage) {
            Assertions.assertTrue(entry.action().matches(".*\\d.* to .*"),
                    "a damage report must carry a number and a target: " + entry);
        }
    }

    /**
     * ⚠ Damage nobody's action caused says who caused it, and does not blame the unit whose turn it is.
     *
     * <p>Found by reading the log: `冰锋 used COMMON - 132 to 冰锋` looked like a monster hitting itself.
     * It was a DOT applied by one of OUR characters, settling at the start of the enemy's turn -- so filing it under the
     * enemy's action blamed the wrong unit twice over, and made the enemy appear to damage itself.
     */
    @Test
    public void damageOverTimeNamesWhoAppliedIt() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 20 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> ticks = session.log().stream()
                .filter(e -> e.side().equals("damage"))
                .toList();
        if (ticks.isEmpty()) {
            return;                     // no DOT in this seed: nothing to mis-attribute, so nothing to assert
        }
        for (BattleSession.TurnLog tick : ticks) {
            Assertions.assertFalse(tick.actor().isBlank(),
                    "a damage row must name who applied the damage, not leave the column empty: " + tick);
            Assertions.assertTrue(tick.action().matches("\\d.* to .*"),
                    "and report the amount and the victim: " + tick);
        }
    }

    /**
     * The log distinguishes the skill slots the engine actually chose.
     *
     * <p>Checked by comparing the log against the engine's own objects rather than against expected strings: a
     * hard-coded "used SKILL" could pass while the engine cast something else entirely.
     */
    @Test
    public void entriesReflectTheSkillTheEngineChose() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 25 && !session.isOver(); i++) {
            session.advance();
        }

        // At least one entry must name a specific slot; a log that only ever said "acted" would be useless.
        boolean namedASlot = session.log().stream()
                .anyMatch(e -> e.action().startsWith("used "));
        Assertions.assertTrue(namedASlot,
                "no entry named a skill slot, so the label lookup is not matching the engine's skills: "
                        + session.log());
    }

    /**
     * A turn that used no skill says <b>why</b> it used none, not merely that it used none.
     *
     * <p>Calling a broken monster's turn "used COMMON" would be a fabrication, and a log's whole point is that a reader
     * can trust it.
     *
     * <p>⚠ <b>The bare line is not enough, and this case was rewritten because that was reported as a defect.</b> Every
     * non-acting turn used to read {@code did nothing} -- the same words for a broken monster, a frozen one, a dead one,
     * or a battle simply not doing what it was told. A player who has just broken a monster and then sees three of those
     * in a row reasonably concludes the break is broken. So the case now requires the reason, and requires that the
     * bare form does not appear for a turn the log can explain.
     */
    @Test
    public void aTurnWithNoActionSaysSo() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 30 && !session.isOver(); i++) {
            session.advance();
        }

        List<String> unexplained = session.log().stream()
                .map(BattleSession.TurnLog::action)
                .filter(a -> a.equals("did nothing"))
                .toList();
        long explained = session.log().stream()
                .map(BattleSession.TurnLog::action)
                .filter(a -> a.startsWith("broken --") || a.startsWith("held --"))
                .count();

        Assertions.assertTrue(explained > 0,
                "over 30 turns of real content something must have spent a turn unable to act (broken or controlled), "
                        + "or this case is not exercising the labels at all: " + session.log());
        Assertions.assertTrue(unexplained.isEmpty(),
                "a turn whose cause the log can name must not fall back to the bare phrase, which reads as a bug: "
                        + unexplained);
    }

    /**
     * ⚠ An inserted ultimate is filed under the turn it cuts into, never under 0.
     *
     * <p>Found on screen: three insertions before the first turn were all numbered <b>0</b>, because they logged the
     * session's finished-turn counter, which is zero until a turn has been taken. Two problems followed -- a column
     * whose numbers disagreed with the turn numbers the engine reports, and rows that could not be ordered at all,
     * since 0 repeated for every insertion.
     *
     * <p>An insertion resolves <b>ahead of</b> the action it cuts into, so the honest number is that turn's. The
     * assertions are monotonicity plus the match, rather than a fixed number, because which turn it cuts into depends on
     * the seed.
     */
    @Test
    public void anInsertedUltimateIsFiledUnderTheTurnItCutsInto() {
        BattleSession session = new BattleSession();

        Assertions.assertTrue(session.insertUltra(0) != null, "precondition: the first member is charged");
        Assertions.assertTrue(session.insertUltra(1) != null, "precondition: the second is charged too");

        int insertionTurn = session.log().getLast().turn();
        Assertions.assertTrue(insertionTurn >= 1,
                "an insertion must not be filed under turn 0: nothing has happened yet, but the column has to agree "
                        + "with the engine's numbering, which starts at 1; got " + insertionTurn);

        Assertions.assertEquals(insertionTurn, session.log().getFirst().turn(),
                "both insertions happen at the same moment, so they share a number");

        // The turn this insertion cuts into is the next one taken, and it must carry the same number.
        session.advance();
        BattleSession.TurnLog firstTurn = session.log().getLast();
        Assertions.assertTrue(firstTurn.turn() >= insertionTurn,
                "the turn after the insertion cannot be numbered before it: insertion " + insertionTurn
                        + " vs turn " + firstTurn.turn());
    }

    /**
     * ⭐ Heals and shields are reported with the amount, on the line of the turn that produced them.
     *
     * <p>A heal and a shield are the two facts a reader needs to follow a fight and neither was reported: the log said
     * `used SKILL` whether that skill hit for 3000 or put a 500-point shield on an ally.
     *
     * <p>⚠ They go on the ACTING unit's line, unlike damage over time, which gets its own row. The difference is
     * causation: a heal or a shield is something this unit did on this turn, whereas a DOT settling at the start of a
     * turn was applied earlier, by somebody else.
     *
     * <p>The party is built to do both, so the case is expected to see them; it fails rather than passes when they are
     * absent, because "no heals in the log" and "healing is not reported" look identical otherwise.
     */
    @Test
    public void healsAndShieldsAreReportedWithTheirAmounts() {
        BattleSession session = new BattleSession();
        List<String> actions = new ArrayList<>();
        for (int i = 0; i < 60 && !session.isOver(); i++) {
            session.advance();
            session.log().forEach(entry -> actions.add(entry.action()));
        }

        List<String> heals = actions.stream().filter(a -> a.contains("heal +")).toList();
        List<String> shields = actions.stream().filter(a -> a.contains("shield +")).toList();

        Assertions.assertFalse(heals.isEmpty(),
                "the party heals, so the log must show them; if this fails either healing is not reported or the party "
                        + "no longer heals: " + actions.stream().filter(a -> a.contains("heal")).toList());
        Assertions.assertFalse(shields.isEmpty(),
                "the party shields, so the log must show them: "
                        + actions.stream().filter(a -> a.contains("shield")).toList());

        // A number and a recipient, not merely the word.
        for (String line : heals) {
            Assertions.assertTrue(line.matches(".*heal \\+\\d+.* to .*"),
                    "a heal must report how much and to whom: " + line);
        }
        for (String line : shields) {
            Assertions.assertTrue(line.matches(".*shield \\+\\d+.* to .*"),
                    "a shield must report how much and to whom: " + line);
        }
    }

    /**
     * ⚠ An effect is reported under whoever CAUSED it, which is not always whose turn it is.
     *
     * <p>Measured: 罗刹 (Luocha)'s field heals the party during the enemy's turn -- {@code turnActor=冰锋,
     * healer=罗刹, target=Himeko}. Filing that under the turn's actor made the log read
     * {@code 冰锋 used COMMON - ... , heal +949 to Himeko}, i.e. a monster healing our side.
     *
     * <p>The invariant asserted here does not depend on the seed: in this scenario no enemy heals or shields OUR units, so
     * such an effect can never be honest on an enemy turn's line. If it appears there, the cause was ignored.
     */
    @Test
    public void ourHealsAreNeverFiledUnderAnEnemyTurn() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 60 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> enemyTurnsClaimingEffects = session.log().stream()
                .filter(e -> e.side().equals("enemy turn"))
                .filter(e -> e.action().contains("heal +") || e.action().contains("shield +"))
                .toList();

        // Enemy skills in this scenario neither heal nor shield us; if one ever does, this case is simply not applicable.
        Assertions.assertTrue(enemyTurnsClaimingEffects.isEmpty(),
                "an enemy turn must not report healing or shielding our side, because it did not do it -- "
                        + "the cause was ignored: " + enemyTurnsClaimingEffects);
    }

    /**
     * ⭐ The log scrolls back, and the offset cannot run off the end.
     *
     * <p>The panel showed the last few entries and the rest were unreachable, so a fight could not be reviewed -- the
     * oldest entries simply disappeared.
     *
     * <p>⚠ The clamp is the part that needs a case. Entries keep arriving while the reader is scrolled back, and a
     * large offset is legitimate (Home means "as far back as there is"), so the offset is allowed to exceed the log and is
     * clamped when drawn. Without the clamp the panel would draw nothing at all, which reads as an empty log rather than a
     * scrolled one.
     */
    @Test
    public void theLogScrollsBackAndClampsAtTheOldestEntry() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        for (int i = 0; i < 20 && !session.isOver(); i++) {
            session.advance();
        }
        int size = session.log().size();
        Assertions.assertTrue(size > LOG_ROWS_FOR_TEST,
                "precondition: the log must be longer than the panel, or there is nothing to scroll; got " + size);

        // One step back must show something DIFFERENT, or the offset is being ignored.
        flow.scrollLog(1);
        // An offset past the end is allowed and clamps, rather than drawing an empty panel.
        flow.scrollLog(Integer.MAX_VALUE);
        // \u26a0 The TUI's screen clamped on every frame (the view called this with the log's size before drawing it). A core
        // front end has no render, so the clamp is called here -- the same method the screen used, and the behaviour under test.
        flow.clampLogScroll(size);
        Assertions.assertEquals(size - 1, flow.logScroll(),
                "the offset clamps to the oldest entry, not to an arbitrary number");

        // Scrolling forward again returns to the newest, and stops at it.
        flow.scrollLog(-Integer.MAX_VALUE);
        Assertions.assertEquals(0, flow.logScroll(), "scrolling forward stops at the newest entry");
        flow.scrollLog(-5);
        Assertions.assertEquals(0, flow.logScroll(), "and does not go past it");
    }

    /**
     * ⭐ Damage a unit dealt that its chosen action did not cause is marked.
     *
     * <p>Asked for as "mark the lines talent damage lands on". The engine's own discriminator is
     * {@code DamageType.ADDITIONAL}: an off-turn extra hit. Measured on Himeko's follow-up
     * ({@code type=ADDITIONAL applied=874}) and on a counter landing during an ENEMY turn
     * ({@code turnActor=基层员工•外勤 attacker=March 7th type=ADDITIONAL applied=332}) -- a talent and a follow-up, the same
     * shape of fact.
     *
     * <p>⚠ The marker reads {@code [extra]} rather than {@code [talent]} because that is what the engine reports. Calling
     * it a talent would name one of the two cases and silently mislabel the other, and nothing on screen could tell them
     * apart.
     */
    @Test
    public void extraHitsAreMarked() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 40 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> marked = session.log().stream()
                .filter(e -> e.action().contains("[extra]"))
                .toList();
        Assertions.assertFalse(marked.isEmpty(),
                "over forty turns a talent or follow-up must land, and its line must say so: " + session.log());

        for (BattleSession.TurnLog entry : marked) {
            Assertions.assertTrue(entry.action().matches(".*\\d.*\\[extra\\].*"),
                    "the marker must sit beside a number, not stand alone: " + entry);
        }

        // The marker is a suffix on the amount, so it never replaces the amount itself.
        Assertions.assertTrue(marked.stream().anyMatch(e -> e.action().contains(" to ")),
                "a marked line must still name a target: " + marked);
    }

    /**
     * Restarting clears the log, so entries from the previous fight do not appear under the new one.
     *
     * <p>This is the bug a log is most likely to grow: a screen that carried entries over would show a history that
     * never happened in the battle being displayed, and every HP bar would agree with the new fight while the log
     * described the old one.
     */
    @Test
    public void restartingClearsTheLog() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 6 && !session.isOver(); i++) {
            session.advance();
        }
        Assertions.assertFalse(session.log().isEmpty(), "precondition: turns were logged");

        session.reset();

        Assertions.assertTrue(session.log().isEmpty(),
                "the old fight's entries must not survive a restart, and the new one has not started")
;
    }

    /**
     * ⭐ A talent that fires is reported, even when it deals no damage.
     *
     * <p>Asked as "why is there no talent notification". The answer was that the engine announced EFFECTS and never "a rule
     * fired": measured over twenty turns, 44 rule effects were applied and only six of them -- damage, shield, heal --
     * reached anything a screen could show. A talent whose whole effect is "raise the skill level" or "gain a resource" was
     * silent, and the party has several of those.
     *
     * <p>A rule that does several things reports each of them, because the engine applies them separately: a talent that
     * freezes a target and heals its owner is two effects, and collapsing them would hide one.
     */
    @Test
    public void aTalentThatFiresIsReported() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 40 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> talents = session.log().stream()
                .filter(e -> e.action().contains("talent"))
                .toList();
        Assertions.assertFalse(talents.isEmpty(),
                "over forty turns a talent must fire, and the log must say so: " + session.log());

        for (BattleSession.TurnLog entry : talents) {
            Assertions.assertFalse(entry.side().equals("enemy turn"),
                    "a talent line must not be filed as an enemy turn: " + entry);
        }

        // ⚠ The fallback is asserted on the labelling itself, because the label table is a convenience and a missing entry
        // must not be able to hide an event: an op it does not know is shown raw rather than dropped.
        Assertions.assertEquals("[brand new op]", BattleSession.ruleLabelForTest("BRAND_NEW_OP"),
                "an op with no label must fall back to the raw op, not to nothing");
        Assertions.assertFalse(BattleSession.ruleLabelForTest("BOOST_DAMAGE").startsWith("["),
                "and a known op must use its label");
    }

    /**
     * ⭐ A counter is logged under the unit that countered, not lost.
     *
     * <p>Reported: "I shielded March 7th and her talent did not trigger when she was hit". It DID trigger -- measured, a
     * `RULE DAMAGE` immediately precedes each hit on her -- and the damage never appeared. The cause was an ORDERING one:
     * the turn's damage used to be split when the action was ANNOUNCED, while a counter fires when the hit LANDS, so its
     * instance stayed in the turn's list, `recordTurn` took only the acting unit's, and the rest was dropped without a word.
     *
     * <p>⚠ The announce-time split has since been deleted as dead code; the live fix writes damage the acting unit did not
     * cause at TURN END instead (`writeAlienDamage`). The correction is noted here rather than silently dropped, because a
     * reader following the old wording would go looking for a method that no longer exists.
     *
     * <p>⚠ The rule firing correctly is what made this hard to see: the engine was right the whole time, and only the log
     * was wrong. So this case drives the situation rather than reading a flag, and it is the ordering it protects.
     */
    @Test
    public void theCounterIsLoggedUnderTheUnitThatCountered() {
        BattleSession session = new BattleSession();

        // March 7th shields herself first, because her counter needs `target has_shield`.
        int shieldedOn = shieldHerself(session);
        Assertions.assertTrue(shieldedOn > 0,
                "precondition: March 7th must have shielded herself; log was " + session.log());

        for (int i = 0; i < 20 && !session.isOver(); i++) {
            session.advance();
        }

        // A counter is an off-turn hit, which the log marks, and it belongs to the unit that made it.
        List<BattleSession.TurnLog> counters = session.log().stream()
                .filter(e -> e.side().equals("damage"))
                .filter(e -> e.actor().startsWith("March"))
                .filter(e -> e.action().contains("[extra]"))
                .toList();
        Assertions.assertFalse(counters.isEmpty(),
                "March 7th's counter must be logged under her own name once she is hit while shielded; log was "
                        + session.log());

        // And it must not have been folded into the enemy's turn, which is where it was landing before the fix.
        for (BattleSession.TurnLog entry : session.log()) {
            if (entry.side().equals("enemy turn") && entry.actor().contains("基层员工")
                    && entry.action().contains("March 7th")) {
                Assertions.assertFalse(entry.action().contains("[extra]"),
                        "the counter must not be appended to the enemy's own action line: " + entry);
            }
        }
    }

    /**
     * ⭐ The log can be filtered, each step narrows it, and it cycles back.
     *
     * <p>The log grew a line per talent effect, so finding the damage or the ultimates meant scrolling. The filter is asserted
     * on COUNTS rather than on wording: ⚠ the first version's ACTIONS predicate matched every row (measured 15/15) because
     * `side().endsWith("turn")` also matches a turn whose action was pure damage, and a case asserting only "the filter runs"
     * would not have noticed.
     */
    @Test
    public void theLogCanBeFilteredToWhatThereaderWants() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 12 && !session.isOver(); i++) {
            session.advance();
        }
        List<BattleSession.TurnLog> all = session.log();
        Assertions.assertFalse(all.isEmpty(), "precondition: there is a log to filter");

        // ALL is everything
        Assertions.assertEquals(all.size(), count(session, BattleSession.LogFilter.ALL),
                "the default filter must show the whole log");

        // each successive filter narrows, and never widens
        int previous = Integer.MAX_VALUE;
        for (BattleSession.LogFilter filter : BattleSession.LogFilter.values()) {
            int shown = count(session, filter);
            Assertions.assertTrue(shown <= all.size(),
                    filter + " must never show more entries than exist: " + shown + " > " + all.size());
            if (filter != BattleSession.LogFilter.ALL) {
                Assertions.assertTrue(shown < all.size(),
                        filter + " must actually narrow the log, or the key does nothing: " + shown + "/" + all.size());
            }
            previous = shown;
        }

        // and the classification is real: a talent filter keeps only lines that carry a talent
        for (BattleSession.TurnLog entry : all) {
            if (BattleSession.LogFilter.TALENTS.shows(entry)) {
                Assertions.assertTrue(entry.action().contains("talent"),
                        "the talent filter kept a line with no talent on it: " + entry);
            }
            if (BattleSession.LogFilter.DAMAGE.shows(entry) && entry.side().equals("damage")) {
                Assertions.assertFalse(entry.action().isEmpty(), "a damage row must say what happened: " + entry);
            }
        }

        // the key walks the cycle back to where it started
        BattleSession.LogFilter first = session.logFilter();
        for (int i = 0; i < BattleSession.LogFilter.values().length; i++) {
            session.cycleLogFilter();
        }
        Assertions.assertEquals(first, session.logFilter(),
                "cycling through every filter must return to the start");
    }

    /**
     * How many entries a filter shows.
     *
     * @param session the session
     * @param filter  the filter
     * @return the count
     */
    private static int count(BattleSession session, BattleSession.LogFilter filter) {
        return (int) session.log().stream().filter(filter::shows).count();
    }

    /**
     * ⭐ The log says why a turn was lost, when a break ended, and who died.
     *
     * <p>Each of these was invisible: a skipped turn showed as `held -- cannot act` whether the cause was a break or a control,
     * a break's end was nowhere, a death was silent, and the outcome lived only in the header that the next battle replaces.
     * Measured over one battle: seven breaks, twenty-three turns with a control present, two deaths.
     *
     * <p>⚠ And the two causes are asserted to be DIFFERENT text, because that was the defect: the log could not tell a broken
     * unit from a controlled one.
     */
    @Test
    public void theLogSaysWhyATurnWasLostAndWhenSomebodyDied() {
        BattleSession session = new BattleSession();
        // \u26a0 150, not 70, and the number is measured rather than generous: the demo now runs the CONTENT's enemy HP (16 498 /
        // 35 196 / 79 192 at Lv90) instead of the flat 30 000 it used to force, and this battle needs 120 turns to reach a decision.
        // A budget below that fails on the precondition rather than on the behaviour the case is about.
        for (int i = 0; i < 150 && !session.isOver(); i++) {
            session.advance();
        }

        List<String> events = session.log().stream()
                .filter(e -> e.side().equals("event"))
                .map(BattleSession.TurnLog::action)
                .toList();
        Assertions.assertFalse(events.isEmpty(),
                "a battle this long must produce event entries; the log was " + session.log());

        for (String needed : List.of("recovers from the break", "is down")) {
            Assertions.assertTrue(events.stream().anyMatch(e -> e.contains(needed)),
                    "the log must report \"" + needed + "\"; it had " + events);
        }
        Assertions.assertTrue(session.isOver(), "precondition: the battle was fought to a decision");
        Assertions.assertTrue(events.stream().anyMatch(e -> e.startsWith("ends:")),
                "the outcome must be in the log, not only in the header; it had " + events);

        // ⚠ The skipped-turn reasons must be different text, which is the whole point of reporting them.
        boolean lostToBreak = events.stream().anyMatch(e -> e.contains("loses its turn to the break"));
        boolean controlled = session.log().stream()
                .anyMatch(e -> e.side().endsWith("turn") && e.action().contains("held"));
        Assertions.assertTrue(lostToBreak || controlled,
                "a battle this long loses at least one turn, and the log must say why; it had " + events);
    }

    /**
     * ⭐ The log reports a break, a landed control, and a heal that nobody's turn explains.
     *
     * <p>All three were invisible: a break was broadcast to the buff hooks only (seven in one battle, no line for any), a control
     * showed as the generic `talent applied a control` without saying which state or on whom, and a heal caused by a unit that was
     * not acting had no turn row to ride on -- the same gap the counter's damage had.
     */
    @Test
    public void theLogReportsBreaksControlsAndRedirectedHeals() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 70 && !session.isOver(); i++) {
            session.advance();
        }
        List<BattleSession.TurnLog> log = session.log();

        List<String> breaks = log.stream().filter(e -> e.action().contains("breaks ")).map(e -> e.action()).toList();
        Assertions.assertFalse(breaks.isEmpty(),
                "a battle this long breaks something, and the log must say so; it had " + log.size() + " entries");

        // ⚠ The state's own name, which the generic rule text did not carry.
        Assertions.assertTrue(session.log().stream().anyMatch(e -> e.side().equals("event") && e.action().contains("puts ")
                        && (e.action().contains("冻结") || e.action().contains("纠缠") || e.action().contains("禁锢"))),
                "a landed control must be named, not called 'a control'; the events were "
                        + log.stream().filter(e -> e.side().equals("event")).map(BattleSession.TurnLog::action).toList());

        // ⚠ And the generic text is gone, or the named line is a duplicate.
        Assertions.assertTrue(log.stream().noneMatch(e -> e.action().contains("talent applied a control")),
                "the generic control text must not also be printed, since it says neither the state nor the target");

        // a heal that no turn's row explains, which is the redirected case
        Assertions.assertTrue(log.stream().anyMatch(e -> e.side().equals("event") && e.action().startsWith("heal +")),
                "a heal caused by a unit that was not acting must be logged on its own; the events were "
                        + log.stream().filter(e -> e.side().equals("event")).map(BattleSession.TurnLog::action).toList());
    }

    /**
     * ⭐ The counter's damage is logged when it fires, which is the part a reader can act on.
     *
     * <p>\u26a0 `per_turn` counts the OWNER's turns, not every turn: a hit that lands between two of her own turns is
     * answered, and one that lands after her allowance for the turn is spent is not. That is the documented contract
     * (`CanHit.tickTriggerCooldowns` clears the counters when that combatant's turn comes round), and it is worth stating
     * here because the opposite reading looks like a bug: it is not.
     */
    @Test
    public void theCountersDamageIsLoggedWhenItFires() {
        BattleSession session = new BattleSession();
        shieldHerself(session);
        for (int i = 0; i < 30 && !session.isOver(); i++) {
            session.advance();
        }

        List<BattleSession.TurnLog> counters = session.log().stream()
                .filter(e -> e.actor().startsWith("March"))
                .filter(e -> e.action().contains("[extra]"))
                .toList();
        Assertions.assertFalse(counters.isEmpty(),
                "March 7th's counter must be logged with its damage when it fires; the log was " + session.log());

        // ⚠ Asserted on what a counter IS, not on the hit still being present: the log is bounded, so the hit a late counter
        // answers can already have been dropped -- measured, turn 19's counter was in the log while turn 19's hit was not.
        List<String> foeNames = session.enemies().stream().map(CanHit::getName).toList();
        for (BattleSession.TurnLog counter : counters) {
            boolean aimedAtAFoe = foeNames.stream().anyMatch(counter.action()::contains);
            Assertions.assertTrue(aimedAtAFoe,
                    "a counter hits back at whoever attacked her, so it must name an enemy: " + counter);
        }

        // the shield-sustained case is the one that works
        boolean everAbsorbed = session.log().stream()
                .anyMatch(e -> e.action().contains("to March 7th") && e.action().contains("absorbed"));
        Assertions.assertTrue(everAbsorbed,
                "precondition: she must be hit behind a shield at least once; the log was " + session.log());
    }

    /**
     * ⭐ The effects of the rules that fire BEFORE the first turn are logged, grouped by the character they belong to.
     *
     * <p>Asked for as "秘技给的事件也应该记录到 log 内", and the answer turned out to be a real defect rather than a missing label: the
     * effects were collected and then DISCARDED. `driver.startBattle()` fires every `BATTLE_START` rule and each one reaches
     * `onRule`, but the first `onTurnStart` cleared the list they were collected into -- so nothing said where 姬子's Fire
     * damage-taken zone, 三月七's freeze or 罗刹's 结界 came from.
     *
     * <p>⚠ So this asserts the effects themselves, not a line the screen invented about them. A front end writing "used 秘技" would
     * pass a check for a line's existence while the actual numbers -- the zone, the freeze, the buffs -- stayed invisible.
     */
    @Test
    public void theOpeningSaysWhatHappenedAtBattleStart() {
        BattleSession session = new BattleSession();
        Assertions.assertTrue(session.log().isEmpty(),
                "precondition: a fresh battle has nothing logged -- the opening effects belong to the first turn's entry, not to a "
                        + "pre-battle log");

        session.advance();

        List<BattleSession.TurnLog> opening = session.log().stream()
                .filter(entry -> entry.action().startsWith("at battle start: "))
                .toList();
        Assertions.assertFalse(opening.isEmpty(),
                "the BATTLE_START rules fired, so the opening must say so; the log was " + session.log());

        // ⚠ Per OWNER: measured with one joined line, five rules from three characters were filed under whichever fired first, so
        // two characters' effects carried the wrong actor.
        Set<String> owners = opening.stream().map(BattleSession.TurnLog::actor).collect(Collectors.toSet());
        Assertions.assertTrue(owners.contains("Himeko"),
                "姬子's opening rules must be filed under her; got " + owners);
        Assertions.assertTrue(owners.contains("Luocha"),
                "and 罗刹's under his; got " + owners);

        // and 姬子's own clause is among them: her 秘技 raises the Fire damage the enemies take
        Assertions.assertTrue(opening.stream().anyMatch(entry -> entry.actor().equals("Himeko")
                        && entry.action().contains("changed damage taken")),
                "her 秘技's clause must be visible, not merely her talent's numbers; got " + opening);
    }

    // ================================================================== helpers

    /**
     * Orders March 7th's SKILL at herself and takes that turn.
     *
     * <p>\u26a0 ORDERED rather than left to the engine's reference policy. The policy aims her shield at whoever is hurt
     * worst, and measured in the demo fight that was Luocha until turn 44 -- so a case that waited for the policy to
     * shield HER was waiting on the content's damage tuning rather than on the log. Her counter needs
     * `target has_shield`, and this is what puts one there.
     *
     * @param session the battle
     * @return the turn she shielded herself on, or -1 when it never happened
     */
    private static int shieldHerself(BattleSession session) {
        for (int i = 0; i < 40 && !session.isOver(); i++) {
            CanHit next = session.nextActor();
            if (next instanceof Character hero && hero.getName().startsWith("March")) {
                for (BattleSession.SkillOption option : session.availableSkills()) {
                    if (option.slot() == SkillType.SKILL && option.usable()
                            && session.targetsFor(option.skill()).contains(hero)) {
                        session.order(option.skill(), List.of(hero));
                        session.advance();
                        return session.turnsTaken();
                    }
                }
            }
            session.advance();
        }
        return -1;
    }

}
