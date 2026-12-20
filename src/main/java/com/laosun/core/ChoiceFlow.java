package com.laosun.core;

import com.laosun.aluminium.enums.SkillType;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.skill.Skill;

import java.util.List;

/**
 * Where the player is in choosing an action, and what the keys do there.
 *
 * <h2>Why this is a separate object</h2>
 * The screen draws state and the session owns the battle; neither should also own "the player is halfway through
 * picking a target". That is a <b>flow</b>, it has its own states and its own illegal transitions, and mixing it into
 * either neighbour is how a UI ends up with a key handler that cannot be reasoned about.
 *
 * <p>It exists because a turn cannot be taken until a decision is made, and the engine asks only once, inside
 * {@code step()}. So the choice is assembled here first and handed over whole -- see
 * {@link SidedPolicy.PlayerPolicy} for why that keeps the interface from blocking.
 *
 * <h2>The states</h2>
 * <pre>
 *   ORDERS   the unit is ours and nothing has been chosen: pick a skill
 *   TARGETS  a skill is chosen and it wants aiming: pick a target, or go back
 *   WATCHING it is not ours to choose (the engine plays the enemy): just take turns
 * </pre>
 */
public final class ChoiceFlow {

    /**
     * How many entries the log is scrolled back from the newest, where {@code 0} means "follow the newest".
     *
     * <p>Lives here rather than in the view because it is state about what the PLAYER is looking at, like the highlighted
     * row: the view is rebuilt every frame and would otherwise forget it.
     */
    private int logScroll;

    /** What the screen should be asking for. */
    public enum Stage {
        /** It is our turn and nothing has been chosen yet. */
        ORDERS,
        /** A skill is chosen; now it needs a target. */
        TARGETS,
        /** Not ours to decide. */
        WATCHING
    }

    private final BattleSession session;

    private SkillType chosenSlot;
    private Skill chosenSkill;
    private List<CanHit> targets = List.of();
    private int targetIndex;

    /** Which skill is highlighted while choosing, so the list can be walked with the keyboard. */
    private int skillIndex;

    /**
     * @param session the battle being played
     */
    public ChoiceFlow(BattleSession session) {
        this.session = session;
    }

    /**
     * Which stage the player is in.
     *
     * <p>Derived rather than stored: it is a function of the battle's state plus what has been chosen, and keeping a
     * separate copy of that in a field is how a screen ends up asking for a target long after the turn it belonged to
     * has gone.
     *
     * @return the stage
     */
    public Stage stage() {
        if (!session.awaitingOrders()) {
            return Stage.WATCHING;
        }
        return chosenSkill == null ? Stage.ORDERS : Stage.TARGETS;
    }

    /**
     * The skills offered in the {@link Stage#ORDERS} stage.
     *
     * @return the options, in display order
     */
    public List<BattleSession.SkillOption> skills() {
        return session.availableSkills();
    }

    /**
     * Which skill is highlighted.
     *
     * @return an index into {@link #skills()}, or {@code -1} when there are none
     */
    public int skillIndex() {
        return skills().isEmpty() ? -1 : Math.min(skillIndex, skills().size() - 1);
    }

    /**
     * Moves the highlighted skill, wrapping around.
     *
     * <p>Wrapping because a list that stops at either end is just a place to get stuck, and the list is at most three
     * long -- the ends are one key press apart anyway.
     *
     * @param step {@code +1} or {@code -1}
     */
    public void moveSkill(int step) {
        int size = skills().size();
        if (size == 0) {
            return;
        }
        skillIndex = Math.floorMod(skillIndex + step, size);
    }

    /**
     * Highlights a skill directly, for the number keys.
     *
     * @param index the position, ignored when out of range
     */
    public void highlightSkill(int index) {
        if (index >= 0 && index < skills().size()) {
            skillIndex = index;
        }
    }

    /**
     * The skill chosen so far.
     *
     * @return the skill, or {@code null} while still choosing
     */
    public Skill chosenSkill() {
        return chosenSkill;
    }

    /**
     * The slot of the chosen skill, for display.
     *
     * @return the slot, or {@code null} while still choosing
     */
    public SkillType chosenSlot() {
        return chosenSlot;
    }

    /**
     * The targets offered in the {@link Stage#TARGETS} stage.
     *
     * @return the legal targets
     */
    public List<CanHit> targets() {
        return targets;
    }

    /**
     * Which target is currently highlighted.
     *
     * @return an index into {@link #targets()}, or {@code -1} when there are none
     */
    public int targetIndex() {
        return targets.isEmpty() ? -1 : targetIndex;
    }

    /**
     * The highlighted target.
     *
     * @return the target, or {@code null} when there are none
     */
    public CanHit target() {
        return targets.isEmpty() ? null : targets.get(targetIndex);
    }

    /**
     * Picks the skill currently highlighted.
     *
     * <p>The keyboard path: walk the list, then confirm. Returns {@code false} when the highlighted skill cannot be
     * used, leaving the player where they are rather than failing silently -- the row is already saying why.
     *
     * @return {@code true} when a skill was chosen
     */
    public boolean chooseHighlighted() {
        return chooseSkill(skillIndex());
    }

    /**
     * Picks the skill in the given position, or does nothing when it cannot be used.
     *
     * <p>⚠ An unusable skill is refused here rather than at the engine. The engine would refuse it too, and the turn
     * would then be spent doing nothing -- which from a player's seat is indistinguishable from the key not working.
     * Refusing up front, with the screen already showing why, is the honest behaviour.
     *
     * @param index the position in {@link #skills()}
     * @return {@code true} when a skill was chosen
     */
    public boolean chooseSkill(int index) {
        List<BattleSession.SkillOption> options = skills();
        if (index < 0 || index >= options.size()) {
            return false;
        }
        BattleSession.SkillOption option = options.get(index);
        if (!option.usable()) {
            return false;
        }
        chosenSlot = option.slot();
        chosenSkill = option.skill();
        targets = session.targetsFor(chosenSkill);
        targetIndex = 0;
        return true;
    }

    /**
     * Highlights a target directly, for a click on its row.
     *
     * <p>\u26a0 A method rather than a loop of {@link #moveTarget(int)} steps at the call site: a click knows WHICH row it wants, and
     * turning that into a difference is arithmetic about this list, kept in the one place that must not disagree with it.
     * {@code highlightSkill(int)} is the same shape.
     *
     * @param index an index into {@link #targets()}; out of range does nothing
     */
    public void highlightTarget(int index) {
        if (index >= 0 && index < targets.size()) {
            targetIndex = index;
        }
    }

    public void moveTarget(int step) {
        if (targets.isEmpty()) {
            return;
        }
        targetIndex = Math.floorMod(targetIndex + step, targets.size());
    }

    /**
     * Confirms the choice and hands it to the session.
     *
     * <p>Does not take the turn: the caller decides when to advance, so that confirming and stepping stay separate
     * things a test can look at one at a time.
     *
     * @return {@code true} when an order was placed
     */
    public boolean confirm() {
        CanHit target = target();
        if (chosenSkill == null || target == null) {
            return false;
        }
        session.order(chosenSkill, List.of(target));
        clear();
        return true;
    }

    /**
     * Abandons the choice in progress, returning to the skill list.
     *
     * <p>Also forgets any order already placed, so that a decision made and then reconsidered cannot be spent on a
     * later turn by accident.
     */
    public void back() {
        clear();
        session.forgetOrders();
    }

    /**
     * Drops the choice in progress, used after a turn has been taken.
     */
    public void clear() {
        chosenSlot = null;
        chosenSkill = null;
        targets = List.of();
        targetIndex = 0;
        skillIndex = 0;
    }

    /**
     * How far back the log is scrolled.
     *
     * @return entries scrolled back from the newest; {@code 0} follows the newest
     */
    public int logScroll() {
        return logScroll;
    }

    /**
     * Scrolls the log back.
     *
     * <p>Clamped at zero rather than wrapping: a log that wrapped from the oldest entry to the newest would move the
     * reader somewhere unrelated to where they were.
     *
     * @param step how many entries to go back; negative scrolls forwards
     */
    public void scrollLog(int step) {
        // ⚠ Widened before adding, because "as far back as there is" is spelled Integer.MAX_VALUE and
        // `logScroll + Integer.MAX_VALUE` overflows to a negative number -- measured: Home landed on the NEWEST entry,
        // the exact opposite of what it means. Clamping the step first keeps the sum inside int range.
        int room = Integer.MAX_VALUE - logScroll;
        int bounded = Math.max(-logScroll, Math.min(step, room));
        logScroll = Math.max(0, logScroll + bounded);
    }

    /**
     * Clamps the scroll to what has actually been logged.
     *
     * <p>Needed because entries keep arriving while the reader is scrolled back: without the clamp the offset can exceed
     * the log and the panel would draw nothing at all.
     *
     * @param entries how many entries the log holds
     */
    public void clampLogScroll(int entries) {
        int max = Math.max(0, entries - 1);
        logScroll = Math.min(logScroll, max);
    }

    /**
     * Returns the log to the newest entry.
     */
    public void followLog() {
        logScroll = 0;
    }
}
