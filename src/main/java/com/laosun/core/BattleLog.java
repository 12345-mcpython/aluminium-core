package com.laosun.core;

import com.laosun.aluminium.enums.DamageElement;
import com.laosun.aluminium.enums.DamageType;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.entity.Enemy;
import com.laosun.aluminium.entity.GluttonyHp;
import com.laosun.aluminium.damage.Damage;
import com.laosun.aluminium.battle.BattleDriver;
import com.laosun.aluminium.battle.BattleListener;
import com.laosun.aluminium.battle.SkillPolicy;
import com.laosun.aluminium.skill.Skill;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.laosun.core.BattleSession.TurnLog;

/**
 * Everything the battle log is: its entries, the state one turn is recorded from, and the engine listener that fills it.
 *
 * <h2>Why this was split out of {@link BattleSession}</h2>
 * <p>The log is the one part of the session that both READS and WRITES a turn's state -- the actor, the skill it was given,
 * the damage and the effects that settled -- and it does so from the engine's own callbacks rather than from the session's
 * control flow. Kept inside, the two interleaved: the turn counter was incremented in {@code advance()} and read by six
 * recording methods, so "which turn is this entry filed under" had to be worked out from both ends at once.
 *
 * <p>⚠ The behaviour is UNCHANGED, and that is asserted rather than hoped for: {@code BattleLogSnapshotTest} pins the opening
 * entry's position and one case per measured event, because a line that stops being written leaves nothing for an ordinary
 * case to fail on. This move was caught changing the log once already, which is why the ordering in
 * {@link BattleSession#reset()} is load-bearing and why the snapshot exists.
 *
 * <p>⚠ What did NOT move: the log FILTER is a display choice and stays with the session, and the wording lives in
 * {@link BattleLogText}, which reads no state.
 */
final class BattleLog {

    /**
     * How many entries the RECENT window keeps.
     *
     * <p>\u26a0 A window, not the whole log, since the opening became pinned: the log a reader can see is this window plus
     * {@link #opening}, and {@link #trimmed()} says how much fell out of the middle. Measured, the reason both exist: the demo now runs
     * the content's own enemy HP and needs 120 turns to a decision, which is well over 200 entries -- so a plain cap deleted the
     * battle's OPENING, the rows that say which zones and states were up before anybody acted.
     */
    static final int RECENT_WINDOW = 200;

    /** Turns finished, numbered from 1 to match the engine; see {@link #nextTurn()}. */
    private int turnsTaken;

    /** The last turn's actor and action, for a "what just happened" line. */
    private String lastActor = "";
    private String lastAction = "";

    /**
     * The battle's opening, one row per owner, kept for the whole battle.
     *
     * <p>\u26a0 Pinned because it is the only record of the state the fight STARTED in -- which zone, which freeze, which skill levels --
     * and because it is the first thing a count-based cap throws away on a long battle. It is a handful of rows, one per owner that had
     * a battle-start rule, so keeping it costs nothing.
     */
    private final Deque<TurnLog> opening = new ArrayDeque<>();

    /** What the recent turns did, newest last, capped by {@link #RECENT_WINDOW}. */
    private final Deque<TurnLog> log = new ArrayDeque<>();

    /**
     * How many entries fell out of the middle of the log.
     *
     * <p>\u26a0 Reported rather than hidden: a log that silently starts at turn 74 reads like the battle began there. The screen says how
     * many are missing, so the gap is a fact rather than a puzzle.
     */
    private int trimmed;

    /** The actor the current turn is being played for, filled in by the listener. */
    private CanHit turnActor;

    /** The choice the engine made this turn, filled in by the listener. */
    private Skill turnSkill;

    /**
     * Damage settled since the acting unit's action was chosen.
     *
     * <p>⚠ Collected rather than logged immediately, because one action settles several instances: the main hit, then break
     * damage, then super break damage, each announced separately.
     */
    private final List<BattleSession.DamageLine> turnDamage = new ArrayList<>();

    /**
     * Heals and shields settled during the current turn, in the order they happened.
     *
     * <p>⚠ The cause is stored explicitly rather than assumed to be the acting unit, because it often is not.
     */
    private final List<EffectLine> turnEffects = new ArrayList<>();

    /**
     * What each enemy's HP-bar and 贪饕 state looked like the last time a hit settled on it.
     *
     * <p>⚠ The engine announces a bar change on its trigger bus, which no listener of this log is attached to, so
     * the two facts a reader needs -- "a new bar opened" and "the lock held / was released" -- are read from the
     * monster itself, before and after. Recorded per monster, and empty at the start of a battle so the first hit
     * only establishes the baseline.
     */
    private final Map<Enemy, EnemyShape> enemyShapes = new LinkedHashMap<>();

    /** One monster's observable bar / 贪饕 state, as this log last saw it. */
    private record EnemyShape(int bar, boolean gluttonyTriggered, boolean gluttonyReleased) {
    }

    /** How many turns have finished. */
    int turnsTaken() {
        return turnsTaken;
    }

    /**
     * The turn number an entry written NOW belongs to.
     *
     * <p>⚠ {@code turnsTaken + 1}, not {@code turnsTaken}: a turn's callbacks run before it is counted, so the entries they
     * write belong to the turn in progress. Logging the raw counter put three inserted-ultimate rows under "turn 0" and left
     * every later one behind.
     */
    int nextTurn() {
        return turnsTaken + 1;
    }

    /** Counts the turn that has just been taken. */
    void turnTaken() {
        turnsTaken++;
    }

    /** The engine's own counter, set back to where a fresh battle starts. */
    void resetCounter() {
        turnsTaken = 0;
    }

    /** The last turn's actor name, for a "what just happened" line. */
    String lastActor() {
        return lastActor;
    }

    /** The last turn's action, for a "what just happened" line. */
    String lastAction() {
        return lastAction;
    }

    /**
     * The entries, oldest first: the battle's opening, then the recent window.
     *
     * @return an immutable view; the log keeps changing underneath a scrolling window
     */
    List<TurnLog> entries() {
        List<TurnLog> all = new ArrayList<>(opening.size() + log.size());
        all.addAll(opening);
        all.addAll(log);
        return List.copyOf(all);
    }

    /**
     * How many entries fell out of the middle, for the header that says so.
     *
     * @return the number dropped from the recent window
     */
    int trimmed() {
        return trimmed;
    }

    /**
     * Forgets what the PREVIOUS battle left pending, before a new one starts collecting.
     *
     * <p>\u26a0 Called before the new battle is started, never after: the opening effects are collected WHILE the battle starts,
     * so clearing here keeps them and drops the old ones. {@link #clear()} runs after the start and deliberately leaves these
     * two lists alone -- which is why a restart used to STACK: measured, three restarts in a row filed every opening effect
     * three times under "at battle start", because nothing ever emptied the list between battles.
     */
    void resetPending() {
        turnDamage.clear();
        turnEffects.clear();
    }

    /** Throws the log away, for a new battle. */
    void clear() {
        lastActor = "";
        lastAction = "";
        log.clear();
        opening.clear();
        trimmed = 0;
        turnActor = null;
        turnSkill = null;
        enemyShapes.clear();
    }

    /**
     * Records what every given enemy's bar / 贪饕 state is right now, writing nothing.
     *
     * <p>⚠ The session calls this when a battle starts and whenever a wave enters. Without it the first hit on a
     * monster would only establish the baseline, and a change that happens ON that first hit -- which is exactly
     * when a one-hit bar opens and when the 贪饕 lock first triggers -- would never be written.
     *
     * @param units the units on the field
     */
    void watch(Iterable<? extends CanHit> units) {
        for (CanHit unit : units) {
            if (unit instanceof Enemy enemy && !enemyShapes.containsKey(enemy)) {
                enemyShapes.put(enemy, shapeOf(enemy));
            }
        }
    }

    private static EnemyShape shapeOf(Enemy enemy) {
        GluttonyHp gluttony = enemy.getGluttony();
        return new EnemyShape(enemy.getHpBarIndex(),
                gluttony != null && gluttony.isFirstTriggered(),
                gluttony != null && gluttony.isDisabled());
    }

    /**
     * Writes out what changed on a monster between the previous settled hit and this one.
     *
     * <p>⚠ Called for EVERY settled instance, including one that a shield absorbed: the state is read from the
     * monster, not from this hit's numbers, so a hit that opened a bar and a hit that did not are told apart by
     * the monster and not by {@code applied}.
     *
     * @param defender the unit the hit landed on, possibly null
     */
    private void noteEnemyShape(CanHit defender) {
        if (!(defender instanceof Enemy enemy)) {
            return;
        }
        EnemyShape now = shapeOf(enemy);
        EnemyShape before = enemyShapes.put(enemy, now);
        if (before == null) {
            return;
        }
        if (now.bar() > before.bar()) {
            appendLog(new TurnLog(turnsTaken + 1, partner(enemy), "event",
                    "opens HP bar " + (now.bar() + 1) + " of " + enemy.getHpBarCount()));
        }
        if (now.gluttonyTriggered() && !before.gluttonyTriggered()) {
            appendLog(new TurnLog(turnsTaken + 1, partner(enemy), "event",
                    "gluttony lock holds: survives the mortal hit and refills"));
        }
        if (now.gluttonyReleased() && !before.gluttonyReleased()) {
            appendLog(new TurnLog(turnsTaken + 1, partner(enemy), "event",
                    "gluttony lock released: the next mortal hit kills"));
        }
    }

    /**
     * Writes one entry the SESSION decided on rather than one the engine reported.
     *
     * <p>⚠ Not every entry comes from a callback: an inserted ultimate resolves ahead of the action it cuts into, and only the
     * session knows it happened. It is filed under {@link #nextTurn()}, the same turn a callback firing now would use.
     *
     * @param entry the entry
     */
    void write(TurnLog entry) {
        appendLog(entry);
    }

    /**
     * One heal or shield, with who caused it.
     *
     * @param cause  who healed or shielded -- not necessarily whose turn it is
     * @param target who received it
     * @param text   the phrase to show, already carrying the amount
     */
    private record EffectLine(CanHit cause, String target, String text) {
    }
    /** The listener the driver is given, so the engine's events reach this log. */
    BattleListener listener() {
        return new Listener();
    }

    /**
     * The engine's per-turn events, turned into log entries.
     *
     * <p>Implemented here rather than in the screen so the screen stays a formatter: what a turn did is a fact about
     * the battle, and a fact belongs with the battle.
     *
     * <p>Note: {@code onAction} is the only callback that carries the engine's actual choice. Blood and targets are
     * deliberately not recorded -- this listener is not told about damage, and inventing a line like "X hit Y for 400"
     * from a before/after diff would be a guess dressed as a record.
     */
    private final class Listener implements BattleListener {

        @Override
        public void onTurnStart(CanHit actor, int turn) {
            // \u26a0 Anything collected BEFORE this turn is not this turn's, and it used to be discarded here: measured, ten rules
            // fired at battle start in the demo party (\u59ec\u5b50's damage-taken zone and charge, \u4e09\u6708\u4e03's freeze, \u7f57\u5239's \u7ed3\u754c and four skill-level
            // raises, and a resistance check) and NOT ONE reached the log -- the effects were collected and then cleared.
            //
            // A collected effect always belongs to some moment, and the moment before the first turn is the opening. So the ones
            // that arrived first are written as their own entry, which is what makes a battle's opening explain itself.
            appendOpeningEffects();
            turnActor = actor;
            turnSkill = null;
            // A new turn owns whatever damage follows it, including the damage over time that settles at the very
            // start of one -- which is why this clears rather than the action, that happens later.
            turnDamage.clear();
            turnEffects.clear();
        }

        @Override
        public void onAction(CanHit actor, SkillPolicy.Decision decision) {
            turnActor = actor;
            turnSkill = decision.skill();
            // Anything collected so far was settled before this action -- a burn, or a counter-attack. It must not be
            // filed under the action, so it is written out on its own first.
            flushUnownedDamage();
        }

        @Override
        public void onDamage(Damage damage, double applied, double hpLoss, double shieldAbsorbed, boolean died) {
            noteEnemyShape(damage == null ? null : damage.getDefender());
            if (applied <= 0) {
                return;                     // absorbed to nothing: a number no reader needs, and it reads as a hit
            }
            String target = damage.getDefender() == null ? "?" : damage.getDefender().getName();
            CanHit by = damage.getAttacker();
            // \u26a0 The engine states the death HERE, and this is the only place it can be reported: `takeDamage` sets
            // `death = true` as the damage lands, so a check after the turn had already missed it -- measured, a battle that
            // ended with two deaths and not one line about either.
            if (died) {
                appendLog(new TurnLog(turnsTaken + 1, partner(damage.getDefender()), "event", "is down"));
            }
            // \u26a0 A DOT is NOT the acting unit's doing, however much it looks like it: it settles at the start of the
            // victim's turn and its attacker is whoever applied it. Filing it under the victim's action made a monster
            // appear to damage itself -- `\u51b0\u950b used COMMON - 132 to \u51b0\u950b` -- and credited the wrong unit.
            // It is written out at once, naming its real source.
            //
            // \u26a0 The discriminator is the engine's own `isDot()`, not `== DOT`: a weakness break's bleed is
            // `BREAK_DOT`, which the engine states is still a DOT, and keying on the single value let a break's bleed
            // fall through to the turn's collected damage -- where it was written out with NOBODY's name on it.
            if (damage.getType() != null && damage.getType().isDot()) {
                appendLog(new TurnLog(turnsTaken + 1, by == null ? "?" : by.getName(), "damage",
                        BattleLogText.shortNumber(applied) + " to " + target));
                return;
            }
            // ⚠ ADDITIONAL is the engine's own word for an off-turn extra hit: a talent's follow-up, or a counter. It is
            // the only honest discriminator -- a talent's hit carries no cast category of its own (SkillCategory.of(TALENT)
            // is UNSPECIFIED), so there is nothing else to key on.
            // \u26a0 ADDITIONAL and TALENT are both off-turn extra hits, and TALENT is the engine's newer name for "damage from a
            // Talent-slot rule" -- which a COUNTER also is: measured, March 7th's counter rule and Himeko's Talent follow-up both
            // say `skill: "TALENT"`. `Damage` carries no rule id and no target selector, so the two cannot be told apart here, and
            // the single `[extra]` mark is kept rather than printing a guess as a fact.
            boolean offTurn = damage.getType() == DamageType.ADDITIONAL || damage.getType() == DamageType.TALENT;
            turnDamage.add(new BattleSession.DamageLine(by, target, applied, shieldAbsorbed, offTurn));
        }

        @Override
        public void onHeal(CanHit healer, CanHit target, double healed) {
            if (healed <= 0) {
                return;
            }
            turnEffects.add(new EffectLine(healer, partner(target),
                    "heal +" + BattleLogText.shortNumber(healed) + (target == null ? "" : " to " + target.getName())));
        }

        @Override
        public void onShield(CanHit provider, CanHit target, double granted) {
            if (granted <= 0) {
                return;
            }
            turnEffects.add(new EffectLine(provider, partner(target),
                    "shield +" + BattleLogText.shortNumber(granted) + (target == null ? "" : " to " + target.getName())));
        }

        @Override
        public void onRule(CanHit owner, String op) {
            // ⚠ A talent whose effect is not damage, a heal or a shield reaches NO other hook: measured, forty-four rule effects
            // fired in twenty turns and only six of them were visible anywhere. This is the line that makes the rest visible,
            // which is what "why is there no talent notification" was asking for.
            // \u26a0 APPLY_CONTROL is skipped here because `onControl` reports it properly -- with the state's own name and the
            // unit it landed on -- and this text says neither. Measured: both lines appeared for the same application.
            if ("APPLY_CONTROL".equals(op)) {
                return;
            }
            turnEffects.add(new EffectLine(owner, owner == null ? "?" : owner.getName(),
                    "talent " + BattleLogText.ruleLabel(op)));
        }

        @Override
        public void onBroken(CanHit attacker, CanHit target, DamageElement element) {
            // \u26a0 Never logged before: the engine broadcast a break to the buff hooks only, so seven breaks in one battle left
            // no trace. The element is the engine's, and it is what a reader needs -- it says which weakness was exploited.
            appendLog(new TurnLog(turnsTaken + 1, partner(attacker), "event",
                    "breaks " + partner(target) + " (" + element + ")"));
        }

        @Override
        public void onControl(CanHit applier, CanHit target, String name) {
            // \u26a0 The state's own name, from the engine's table. The turn row already said `talent applied a control`, which
            // does not say WHICH state or on whom -- and `\u51bb\u7ed3` is the engine's word, so nothing here can drift from it.
            appendLog(new TurnLog(turnsTaken + 1, partner(applier), "event",
                    "puts " + name + " on " + partner(target)));
        }

        @Override
        public void onTurnSkipped(CanHit unit, boolean broken) {
            // \u26a0 Reported ONLY when the cause is a break, because a controlled skip is already on the turn's own row: the log
            // says `held -- cannot act` for it, and a second line saying "is controlled and cannot act" was a restatement --
            // measured, both appeared for the same turn.
            //
            // A BREAK skip is not a restatement: `label()` reports the break on the turn row only while `isBroken()` is true,
            // and on the turn the countdown is skipped the unit can still be reported as acting, so this line is what says the
            // turn was lost to the break.
            if (broken) {
                appendLog(new TurnLog(turnsTaken + 1, partner(unit), "event", "loses its turn to the break"));
            }
        }

        @Override
        public void onBreakRecovered(CanHit unit) {
            appendLog(new TurnLog(turnsTaken + 1, partner(unit), "event", "recovers from the break"));
        }

        @Override
        public void onBattleEnd(BattleDriver.Result result) {
            // \u26a0 The outcome was only in the header, which the next battle replaces; the log outlives it. Wording rather than
            // the record's own `toString`, which printed `Result[outcome=FINISHED, status=WIN, turns=54, rounds=11]` -- a dump,
            // not a sentence.
            appendLog(new TurnLog(turnsTaken + 1, "battle", "event", result == null
                    ? "ends"
                    : "ends: " + result.status() + " after " + result.turns() + " turns"));
        }

        @Override
        public void onTurnEnd(CanHit actor, int turn) {
        // ⚠ BEFORE recordTurn: it ends with `turnDamage.clear()`, so a split placed after it iterates an empty
        // list. Measured: March 7th's counter damage reached the listener and still never appeared.
        writeAlienDamage();
        // \u26a0 And heals, for the same reason: a heal from the acting unit rides on its turn's row, and one from anything else
        // has no row to ride on. Measured: two heals settled while another unit was acting, and the log said nothing about either.
        writeAlienHeals();
            recordTurn(actor, turn);
        }
    }

    /**
     * Writes out damage that settled BEFORE the turn's action was announced, on its own line.
     *
     * <p>Damage over time settles at the start of a turn, before that turn's action, so it belongs to no action. Folding
     * it into the next one would claim the action caused it.
     *
     * <p>⚠ Delegates to {@link #writeAlienDamage()} rather than writing its own row. The split is the same one -- damage
     * the acting unit did not cause -- and this method used to join it all under an EMPTY actor, so a reader could not
     * tell who dealt it. One place now decides how such damage is grouped and whose name it carries.
     */
    private void flushUnownedDamage() {
        writeAlienDamage();
    }

    /**
     * Writes out heals caused by somebody other than the acting unit.
     *
     * <p>⚠ The same gap as {@link #writeAlienDamage()}: the turn row carries only the acting unit's own effects, so a heal from
     * a state on another unit -- a regeneration, or a field -- was dropped in silence.
     */
    private void writeAlienHeals() {
        Map<String, List<String>> byCause = new LinkedHashMap<>();
        List<EffectLine> own = new ArrayList<>();
        for (EffectLine effect : turnEffects) {
            if (effect.cause() == turnActor) {
                own.add(effect);
            } else {
                String cause = effect.cause() == null ? "?" : effect.cause().getName();
                byCause.computeIfAbsent(cause, key -> new ArrayList<>()).add(effect.text());
            }
        }
        if (byCause.isEmpty()) {
            return;
        }
        turnEffects.clear();
        turnEffects.addAll(own);
        for (Map.Entry<String, List<String>> entry : byCause.entrySet()) {
            // \u26a0 Only the lines that carry a number. The rule observer also records generic text (`talent healed`,
            // `talent dispelled`) for the same firing, and repeating it turned `heal +949 to Himeko` into a sentence with the fact
            // buried in the middle. A heal that reports no amount is the rule's noise, not the event.
            List<String> facts = entry.getValue().stream().filter(text -> text.matches(".*\\d.*")).toList();
            if (facts.isEmpty()) {
                continue;
            }
            appendLog(new TurnLog(turnsTaken + 1, entry.getKey(), "event", String.join(", ", facts)));
        }
    }

    /**
     * Writes out damage caused by somebody other than the acting unit.
     *
     * <p>⚠ Needed because the separation happens too late to do at announce time: the action is announced when the turn
     * starts, and a counter fires later, as the hit lands. Anything produced in between must be written out at turn end
     * or it is dropped, since the turn line only carries the acting unit's own damage.
     */
    private void writeAlienDamage() {
        Map<String, List<BattleSession.DamageLine>> byCause = new LinkedHashMap<>();
        List<BattleSession.DamageLine> own = new ArrayList<>();
        for (BattleSession.DamageLine line : turnDamage) {
            if (line.by() == turnActor) {
                own.add(line);
            } else {
                String cause = line.by() == null ? "?" : line.by().getName();
                byCause.computeIfAbsent(cause, key -> new ArrayList<>()).add(line);
            }
        }
        if (byCause.isEmpty()) {
            return;
        }
        turnDamage.clear();
        turnDamage.addAll(own);
        for (Map.Entry<String, List<BattleSession.DamageLine>> entry : byCause.entrySet()) {
            appendLog(new TurnLog(turnsTaken + 1, entry.getKey(), "damage", BattleLogText.describeDamage(entry.getValue())));
        }
    }

    /**
     * Writes out heals and shields caused by somebody other than the acting unit.
     */
    private void writeAlienEffects() {
        Map<String, List<String>> byCause = new LinkedHashMap<>();
        List<EffectLine> own = new ArrayList<>();
        for (EffectLine effect : turnEffects) {
            if (effect.cause() == turnActor) {
                own.add(effect);
            } else {
                String cause = effect.cause() == null ? "?" : effect.cause().getName();
                byCause.computeIfAbsent(cause, key -> new ArrayList<>()).add(effect.text());
            }
        }
        if (byCause.isEmpty()) {
            return;
        }
        turnEffects.clear();
        turnEffects.addAll(own);
        for (Map.Entry<String, List<String>> entry : byCause.entrySet()) {
            appendLog(new TurnLog(turnsTaken + 1, entry.getKey(), "damage",
                    String.join(", ", entry.getValue())));
        }
    }

    /**
     * Writes the effects collected before the first turn, ONE ENTRY PER OWNER.
     *
     * <p>\u26a0 Why this exists at all. `driver.startBattle()` fires every `BATTLE_START` rule, and each reaches `onRule`, which
     * collects its effect into `turnEffects`. Then the first `onTurnStart` CLEARS that list -- so the effects of ten rules in the demo
     * party alone (\u59ec\u5b50's damage-taken zone and charge, \u4e09\u6708\u4e03's freeze, \u7f57\u5239's \u7ed3\u754c and four skill-level raises, and a resistance
     * check) were collected and thrown away without ever being written. Nothing said where the Fire zone, the freeze or the \u7ed3\u754c came
     * from.
     *
     * <p>\u26a0 Per OWNER, not one joined line. Measured with one line: five rules from three characters were joined under the name of
     * whichever fired first, so \u4e09\u6708\u4e03's and \u7f57\u5239's effects were filed under \u59ec\u5b50 and the row was truncated. Grouping by the owner each
     * effect already carries makes the actor right and the line short.
     */
    private void appendOpeningEffects() {
        for (TurnLog entry : openingEntries()) {
            appendOpening(entry);
        }
    }

    /**
     * The entries {@link #appendOpeningEffects()} would write, built without consuming anything.
     *
     * <p>\u26a0 Split out so a screen can SHOW the opening before the first turn has written it. The grouping is the one
     * place that decides which owner a rule belongs to, and two copies of it would drift. Nothing here mutates
     * `turnEffects`, so the first turn still writes exactly what it wrote before.
     *
     * @return one entry per owner, oldest first; empty when nothing was collected
     */
    private List<TurnLog> openingEntries() {
        if (turnEffects.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> byOwner = new LinkedHashMap<>();
        for (EffectLine effect : turnEffects) {
            String who = effect.cause() == null ? "?" : effect.cause().getName();
            // \u26a0 The `talent ` prefix is dropped here: inside a turn's row it says which of several things happened, but under
            // `at battle start:` it only repeats that a rule fired -- measured, the lines read "at battle start: talent raised a
            // skill level, talent changed a resource, talent ...".
            byOwner.computeIfAbsent(who, key -> new ArrayList<>())
                    .add(effect.text().startsWith("talent ")
                            ? effect.text().substring("talent ".length())
                            : effect.text());
        }
        List<TurnLog> entries = new ArrayList<>(byOwner.size());
        for (Map.Entry<String, List<String>> entry : byOwner.entrySet()) {
            entries.add(new TurnLog(turnsTaken + 1, entry.getKey(), "event",
                    "at battle start: " + String.join(", ", entry.getValue())));
        }
        return entries;
    }

    /**
     * The opening effects a screen may show BEFORE the first turn has written them.
     *
     * <p>\u26a0 Read-only, and empty once any turn has been taken: `turnEffects` then holds whatever the CURRENT turn
     * collected, which is not the opening, and reporting it here would file a turn's own damage under
     * "at battle start". The entries are the very ones the first `onTurnStart` writes, so a screen that shows them and
     * the log that writes them cannot disagree.
     *
     * @return the entries, oldest first; empty once any turn has been taken
     */
    List<TurnLog> pendingOpening() {
        return turnsTaken == 0 ? List.copyOf(openingEntries()) : List.of();
    }




    /**
     * Appends one turn to the log, dropping the oldest entry once the cap is reached.
     *
     * @param actor the unit whose turn ended
     * @param turn  its turn number
     */
    private void recordTurn(CanHit actor, int turn) {
        CanHit who = actor == null ? turnActor : actor;
        String name = who == null ? "(nobody)" : who.getName();
        String kind = who instanceof Character ? "our turn" : "enemy turn";
        String what = label(who, turnSkill);
        // ⚠ The damage this action caused, appended to the SAME line as the action that caused it. That pairing is the
        // point: "used COMMON" alone says nothing about what happened, and a separate damage line would leave the reader
        // matching two lines up by position.
        //
        // Only damage attributed to this unit is taken; anything else was already written out before the action.
        List<BattleSession.DamageLine> mine = new ArrayList<>();
        for (BattleSession.DamageLine line : turnDamage) {
            if (line.by() == who) {
                mine.add(line);
            }
        }
        StringBuilder extra = new StringBuilder();
        if (!mine.isEmpty()) {
            extra.append("  - ").append(BattleLogText.describeDamage(mine));
        }
        // Heals and shields caused by the ACTING unit, after the damage: what it did, then what it gave back.
        List<String> ownEffects = new ArrayList<>();
        for (EffectLine effect : turnEffects) {
            if (effect.cause() == who) {
                ownEffects.add(effect.text());
            }
        }
        if (!ownEffects.isEmpty()) {
            extra.append(extra.isEmpty() ? "  - " : ", ").append(String.join(", ", ownEffects));
        }
        what = what + extra;
        // ⚠ Consumed here, so whoever writes out the REST must do it before this call -- see the turn-end handler, which
        // splits the aliens first. Placing that split after this cleared the list and it silently did nothing: measured,
        // March 7th's counter damage reached the listener and still never appeared.
        turnDamage.clear();
        turnEffects.clear();
        appendLog(new TurnLog(turn, name, kind, what));
        lastActor = name;
        lastAction = what;
    }

    /**
     * A unit's name as the log writes it. See {@link BattleLogText#partner}.
     *
     * @param unit the unit, possibly null
     * @return its name, or {@code "?"}
     */
    private static String partner(CanHit unit) {
        return BattleLogText.partner(unit);
    }

    /**
     * What a unit did this turn. See {@link BattleLogText#actionLabel}.
     *
     * @param actor the acting unit, possibly null
     * @param skill the skill it was given, or null when it never acted
     * @return the phrase
     */
    private static String label(CanHit actor, Skill skill) {
        return BattleLogText.actionLabel(actor, skill);
    }



    /**
     * Appends one entry to the recent window, dropping the oldest once the window is full.
     *
     * @param entry the entry to add
     */
    private void appendLog(TurnLog entry) {
        if (log.size() >= RECENT_WINDOW) {
            log.removeFirst();
            trimmed++;
        }
        log.addLast(entry);
    }

    /**
     * Pins one opening entry, which the window never drops.
     *
     * <p>\u26a0 A separate method rather than a flag on {@link #appendLog}, because "this row is the battle's opening" is decided where the
     * row is BUILT ({@link #appendOpeningEffects}), and a caller that had to pass the flag could pass it for a turn's row as well.
     *
     * @param entry the opening entry
     */
    private void appendOpening(TurnLog entry) {
        opening.addLast(entry);
    }
}
