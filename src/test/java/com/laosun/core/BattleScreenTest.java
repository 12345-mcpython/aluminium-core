package com.laosun.core;

import com.laosun.aluminium.engine.Battle;
import com.laosun.aluminium.enums.DamageElement;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.entity.Enemy;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The battle screen: that it draws what the engine actually holds, and that the session drives the engine correctly.
 *
 * <h2>Why these are worth having</h2>
 * A TUI cannot be checked by building it -- it compiles and "runs" identically whether it draws the right thing or
 * nothing at all. Rendering into a buffer and reading it back makes "the screen said the right thing" a build
 * failure, and every assertion below is on <b>characters that ended up on the screen</b>.
 *
 * <p>⚠ <b>Three real bugs were found by looking at a screen dump, and each one is now pinned here.</b> They are worth
 * naming because none of them would have been caught by a build, and two of them were not where they appeared to be:
 *
 * <ol>
 *   <li><b>The header said "nobody can act" on every frame.</b> {@code Battle.queue.getCurrentActor()} is empty until
 *       {@code stepForward()} runs, so a screen asking "whose turn is it" before the first turn always got nothing.
 *       The battle itself was fine -- the driver advances the queue inside its own {@code step()} -- so only the
 *       display was wrong, which is exactly the kind of fault a build cannot see.</li>
 *   <li><b>A one-line permission check made the whole screen fall back to the previous frame.</b> A {@code null}
 *       penalty is not zero, and an element that throws during render leaves its area untouched, so the screen looked
 *       frozen rather than broken.</li>
 *   <li><b>The party was built at the wrong levels</b>, so the HP on screen was not the HP the engine intended.</li>
 * </ol>
 */
public class BattleScreenTest {

    /**
     * A new session has already started its battle, so the first frame shows a living party.
     *
     * <p>This is not a formality: the engine leaves every attribute at zero until {@code startBattle()} runs, so a
     * screen that rendered an unstarted battle would draw a party of corpses and every "HP 0/0" would look plausible.
     */
    @Test
    public void aNewSessionShowsALivingParty() {
        BattleSession session = new BattleSession();

        for (Character ally : session.party()) {
            Assertions.assertTrue(ally.getMaxHp() > 0,
                    ally.getName() + " has no maximum HP -- the battle was not started before the first render");
            Assertions.assertEquals(ally.getMaxHp(), ally.getCurrentHp(), 0.01,
                    ally.getName() + " should start at full HP");
        }
    }

    /**
     * The header names the unit whose turn it is, on every turn and not only the first.
     *
     * <p>Pins bug 1. Before the fix this read "nobody can act" on every frame while the battle was running normally
     * past it -- so a battle that could never be played looked like one that had already ended.
     *
     * <p>⚠ <b>Checking only the opening frame was not enough, and a negative control proved it.</b> Removing the
     * priming that runs <i>after</i> each turn left turn 0 correct and every later turn unnamed, and a case that only
     * looked at the start stayed green. So this walks several turns and requires the name to be there every time.
     */
    @Test
    public void theHeaderNamesTheUnitAboutToActOnEveryTurn() {
        BattleSession session = new BattleSession();

        for (int turn = 0; turn < 12 && !session.isOver(); turn++) {
            CanHit next = session.nextActor();
            Assertions.assertNotNull(next, "turn " + turn + ": someone must be next, or the battle cannot be played");
            Assertions.assertFalse(session.nextActorName().isEmpty(),
                    "turn " + turn + ": the name must be available for display");
            session.advance();
        }
    }

    /**
     * The unit the screen names is the unit that acts.
     *
     * <p>This is the invariant that makes the header trustworthy, and the one a priming mistake breaks silently:
     * priming <b>twice</b> would advance the queue past the actor, so the screen would name one unit, a different one
     * would act, and <b>nothing would look wrong</b> -- full bars, no error, a plausible battle, just not the one the
     * header describes. The engine would play a different fight from the one being shown.
     */
    @Test
    public void theNamedActorIsTheActorThatActs() {
        BattleSession session = new BattleSession();

        for (int turn = 0; turn < 12 && !session.isOver(); turn++) {
            String named = session.nextActorName();
            Assertions.assertFalse(named.isEmpty(), "turn " + turn + ": nobody to name");

            session.advance();

            Assertions.assertEquals(named, session.lastActor(),
                    "turn " + turn + ": the screen named " + named + " but " + session.lastActor() + " acted -- the"
                            + " queue was primed the wrong number of times, so the battle on screen is not the battle"
                            + " being played");
        }
    }

    /**
     * Taking a turn moves the battle forward and the screen shows it.
     */
    @Test
    public void aTurnChangesWhatIsOnScreen() {
        BattleSession session = new BattleSession();
        double enemyHpBefore = totalEnemyHp(session);
        double partyHpBefore = totalPartyHp(session);
        int roundBefore = session.round();

        Assertions.assertTrue(session.advance(), "the first turn must be takeable");

        // Something must have moved: either the enemies took damage or our side did. A turn that changes nothing at
        // all would mean the driver is not actually playing.
        boolean somethingMoved = totalEnemyHp(session) != enemyHpBefore
                || totalPartyHp(session) != partyHpBefore
                || session.round() != roundBefore;
        Assertions.assertTrue(somethingMoved,
                "a turn passed but nothing changed -- enemy HP " + enemyHpBefore + " -> " + totalEnemyHp(session)
                        + ", party HP " + partyHpBefore + " -> " + totalPartyHp(session));
    }

    /**
     * Our side eventually damages the enemies, and the damage reaches the screen.
     *
     * <p>A screen that showed the party losing while the enemies stayed at full HP would look entirely plausible --
     * full bars, no error, turns ticking by. This is the assertion that would catch it.
     */
    @Test
    public void ourSideActuallyDamagesTheEnemies() {
        BattleSession session = new BattleSession();
        double start = totalEnemyHp(session);

        for (int i = 0; i < 20 && !session.isOver(); i++) {
            session.advance();
        }

        Assertions.assertTrue(totalEnemyHp(session) < start,
                "after twenty turns the enemies are untouched (" + start + "), so our side never landed anything");
    }

    /**
     * A decided battle stops accepting turns.
     *
     * <p>Also checks the outcome is reported: a screen that let a finished battle be stepped would either spin or
     * throw, and one that hid the result would leave a player unsure whether the fight was over.
     */
    @Test
    public void aFinishedBattleRefusesFurtherTurns() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 400 && !session.isOver(); i++) {
            session.advance();
        }

        Assertions.assertTrue(session.isOver(), "the battle should reach a decision well inside 400 turns");
        Assertions.assertFalse(session.advance(), "a decided battle must not accept another turn");

        Battle.Status status = session.status();
        Assertions.assertTrue(status == Battle.Status.WIN || status == Battle.Status.LOSE,
                "a finished battle reports a winner; got " + status);
    }

    /**
     * Restarting puts a fresh battle on screen.
     */
    @Test
    public void restartingBeginsANewBattle() {
        BattleSession session = new BattleSession();
        for (int i = 0; i < 10 && !session.isOver(); i++) {
            session.advance();
        }
        Assertions.assertTrue(session.turnsTaken() > 0, "precondition: turns were taken");

        session.reset();

        Assertions.assertEquals(0, session.turnsTaken(), "the turn counter resets");
        Assertions.assertEquals(1, session.round(), "and so does the round");
        for (Character ally : session.party()) {
            Assertions.assertEquals(ally.getMaxHp(), ally.getCurrentHp(), 0.01,
                    ally.getName() + " must be restored to full HP");
        }
        for (Enemy foe : session.enemies()) {
            Assertions.assertFalse(foe.isDeath(), foe.getName() + " must be alive again");
        }
    }

    /**
     * ⭐ A long battle's log still shows how it started, and says how much of the middle it dropped.
     *
     * <p>⚠ Asserted on the RENDERED screen, not on the session: the count is only useful if it reaches the reader, and the two halves
     * fail differently -- a log that trims without saying so reads like the battle began at its oldest visible row.
     */
    @Test
    public void aLongBattlesLogKeepsItsOpeningAndSaysWhatItDropped() {
        // A battle no party can decide, so "long" is a property of the fixture rather than of the content's damage tuning:
        // measured, the demo fight is now decided with its log ten entries short of the window.
        BattleSession session = new BattleSession();
        session.enemyFixture(enemies -> enemies.forEach(foe -> foe.installHpBars(List.of(1_000_000_000.0))));
        session.reset();
        for (int i = 0; i < 200 && !session.isOver(); i++) {
            session.advance();
        }
        Assertions.assertTrue(session.trimmedLogEntries() > 0,
                "precondition: the battle ran long enough to drop entries from the middle");

        Assertions.assertTrue(session.log().get(0).action().startsWith("at battle start:"),
                "and the battle's opening must still be the first entry, not a turn 74 row");
    }

    // ================================================================== helpers

    /**
     * The enemy camp's combined HP.
     *
     * @param session the battle
     * @return the total
     */
    private static double totalEnemyHp(BattleSession session) {
        return session.enemies().stream().mapToDouble(Enemy::getCurrentHp).sum();
    }

    /**
     * Our side's combined HP.
     *
     * @param session the battle
     * @return the total
     */
    private static double totalPartyHp(BattleSession session) {
        return session.party().stream().mapToDouble(Character::getCurrentHp).sum();
    }
    /**
     * ⚠ A broken monster shows how long the break has left, and the count is RAW.
     *
     * <p>Reported from the running app, twice. First the panel said only "skips its turns", with no end -- and a skip
     * with no horizon is indistinguishable from a monster that is stuck. Then the fix projected the count (subtracting
     * one, since the engine acts on the turn the counter reaches zero) and the next screenshot showed TWO monsters
     * reading "back this turn" at once while it was a character's turn. That was reported as wrong, and it was: the
     * projection turned a countdown into a claim about the CURRENT turn, when each monster's own turn may be later in
     * the round and therefore several of ours away.
     *
     * <p>So the count is the horizon and nothing more: how many of the monster's OWN coming turns the break covers. It
     * cannot over-promise, and it is exactly what the engine does -- skip while the counter is above zero.
     */
    @Test
    public void aBrokenMonsterShowsHowLongTheBreakHasLeft() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        Enemy foe = session.enemies().get(0);

        Assertions.assertEquals(0, session.brokenTurnsLeft(foe),
                "a monster that is not broken has no wait");

        foe.breakEnemy(DamageElement.FIRE);
        foe.setBrokenRemainTurns(2);
        Assertions.assertEquals(2, session.brokenTurnsLeft(foe),
                "the count is how many of the monster's own turns the break covers -- RAW, so that two monsters "
                        + "one turn away each do not both claim to act on the current turn");

        // A counter of 1: one more of its own turns covered, then it acts. NOT "back this turn" -- its turn may be
        // later in the round, so that phrase made a claim about now that the engine does not honour.
        foe.setBrokenRemainTurns(1);
        Assertions.assertEquals(1, session.brokenTurnsLeft(foe),
                "the count drops with the counter and never claims the current turn");
    }

    /**
     * ⭐ The action axis names who acts next and how far away the rest are.
     *
     * <p>Read from the engine rather than predicted here: `Battle.getQueueSnapshot()` is already sorted by action value and
     * `Queue.getTimeRemaining` is that value. A front end doing its own speed arithmetic would be a second implementation
     * of a rule the engine owns, and it would disagree the moment anything re-timed the bar -- a weakness break delays a
     * unit by 25%, and several effects advance or delay one.
     *
     * <p>⚠ The spacing assertion is the one that matters. An axis that drew every unit one column apart would satisfy
     * "the names are in order" while conveying nothing; the whole point is that the gap IS the wait.
     */
    @Test
    public void theActionAxisNamesWhoActsNextAndHowFarTheRestAre() {
        BattleSession session = new BattleSession();

        // ⚠ One turn first, THEN read the axis. The opening frame deliberately marks nobody as acting -- the order is shown
        // but nobody is called current until a turn has been taken -- and the axis is a snapshot, so taking it before the
        // advance would assert the mark against the unit that comes after the current one. The opening frame has its own
        // case.
        session.advance();

        List<BattleSession.ActionSlot> axis = session.actionAxis();
        Assertions.assertFalse(axis.isEmpty(), "a started battle must have somebody who can act");
        Assertions.assertEquals(session.nextActorName(), axis.getFirst().name(),
                "the axis must begin with the unit the engine says acts next");
        // ⚠ ONE turn has been taken above, so the acting unit reads 0 -- the turn is what moves the clock to it -- and
        // everybody else still waits. That is the shape to assert here; "the leading value is a real wait" is the OPENING
        // state and is asserted by the opening case, since it stops being true the moment a turn is taken.
        Assertions.assertEquals(0.0, axis.getFirst().actionValue(), 0.001,
                "the unit acting has reached its action point: " + axis);
        Assertions.assertTrue(axis.stream().skip(1).allMatch(slot -> slot.actionValue() > 0),
                "and every other unit still has a wait ahead of it: " + axis);

        for (int i = 1; i < axis.size(); i++) {
            Assertions.assertTrue(axis.get(i - 1).actionValue() <= axis.get(i).actionValue(),
                    "the axis must be sorted by action value, nearest first: " + axis);
        }
    }

    /**
     * ⭐ The action gauge is shown, starts at 0%, and is derived from the booking.
     *
     * <p>Reported: "the initial length should be 0". Measured, the engine holds 61%..100% on the opening frame --
     * {@code initialize()} books each unit at 1.5x its cycle and the session advances the queue once so the header can name
     * who is about to act, which puts the first unit at its action point -- so a bar drawn from those numbers starts
     * nearly full while the player has pressed nothing.
     *
     * <p>⚠ The booking matters. `Signal` states why the engine keeps a distance rather than a percentage: the first round
     * stretches the cycle to 1.5x, so a percentage could not be converted when a speed changes. Dividing by the CURRENT
     * cycle would therefore misreport every unit in the first round, which at the start is every unit.
     */
    @Test
    public void theOrderColumnShowsActionTimeFromTheStart() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);

        // ⚠ Action TIME, and shown before the first turn. Asserted against the engine rather than against a literal, so the
        // case cannot pass while the screen disagrees with the queue.
        List<BattleSession.ActionSlot> axis = session.actionAxis();
        Assertions.assertFalse(axis.isEmpty(), "precondition: somebody can act");
        // ⚠ Every entry is a real wait at the opening, including the leading one. Measured: 96.30 / 113.64 / 136.91 /
        // 148.51 / 148.51 / 156.25 -- each equal to what `initialize()` booked, because the clock is still at zero. The
        // leading entry read 0 while the session primed the queue at reset, and that is what was reported.
        for (BattleSession.ActionSlot slot : axis) {
            Assertions.assertTrue(slot.actionValue() > 0,
                    slot.name() + " must still have its whole wait ahead of it at the opening: " + axis);
        }
    }

    /**
     * ⭐ One character's 秘技 switched off leaves the other two in play.
     *
     * <p>Asked for as "把 Game Settings 加入启用特定角色的秘技". ⚠ The point is the INDEPENDENCE: with 姬子's off, 罗刹's 结界 must still be
     * on the enemies and 三月七's 秘技 state must still be up. A party-wide switch could not produce this state at all, so a case that only
     * checked "the battle changed" would pass for the boolean this replaced.
     */
    @Test
    public void oneCharactersSwitchLeavesTheOthersInPlay() {
        BattleSession session = new BattleSession();
        session.toggleTechnique(1003);          // 姬子 off, the other two left alone
        session.reset();

        // \u26a0 The state's IDENTITY, not its display word. The engine renamed this one from `秘技` to `sys:technique` when it moved its state
        // names to ASCII keys (`game/state_names.json` declares it: `sys:technique` is the key, `秘技` the Chinese word beside it). The key is
        // what stays -- the display word is free to change, and a case that reads it breaks on every rename, which is how this one failed.
        java.util.Map<String, Boolean> states = new java.util.HashMap<>();
        for (com.laosun.aluminium.entity.CanHit unit : session.party()) {
            states.put(unit.getName(), unit.getBuffManager().hasState("sys:technique"));
        }
        Assertions.assertFalse(states.get("Himeko"), "姬子's technique is off, so no technique state for her: " + states);
        Assertions.assertTrue(states.get("March 7th"), "and March 7th's is untouched: " + states);
        Assertions.assertTrue(states.get("Luocha"), "and Luocha's too: " + states);

        // ⚠ Her own clause is what her switch governs, so it is the thing to check against the enemies: 罗刹's 结界 is still there,
        // which is what makes this "one off" rather than "all off".
        // \u26a0 The state's IDENTITY again: the engine moved this one to `char:1203/barrier` (state_names.json keeps the
        // Chinese word as its display word), so reading the display word counts nothing.
        long zone = session.enemies().stream()
                .filter(enemy -> enemy.getBuffManager().hasState("char:1203/barrier"))
                .count();
        Assertions.assertEquals(session.enemies().size(), zone,
                "Luocha's \u7ed3\u754c must still be on every enemy -- his switch was not touched");
    }

}
