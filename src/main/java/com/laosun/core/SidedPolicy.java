package com.laosun.core;

import com.laosun.aluminium.engine.Battle;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.battle.AutoPolicy;
import com.laosun.aluminium.battle.SkillPolicy;
import com.laosun.aluminium.skill.Skill;

import java.util.List;

/**
 * Splits the battle by camp: our side is played by a person, the enemies by the engine.
 *
 * <h2>Why this lives here and not in the engine</h2>
 * The engine holds <b>one</b> {@link SkillPolicy}, and that is right -- "who decides" is not a fact about a battle.
 * Handing the engine a policy that is itself a pair is a decision of the <b>caller</b>: a front end wants a human for
 * its own side and the reference opponent for the other. Putting this in the engine would mean the engine knowing
 * which camp is a person's, which it should never need to.
 *
 * <p>Note the split is by the actor's type rather than by its camp: {@code Character} is our side in this engine, and
 * a summon or a monster is not. Asking the type is the same test the engine itself uses when it decides whether a
 * unit is an ally.
 */
public final class SidedPolicy implements SkillPolicy {

    private final SkillPolicy ours;
    private final SkillPolicy theirs;

    /**
     * @param ours   the policy for our characters
     * @param theirs the policy for anything else on the field
     */
    public SidedPolicy(SkillPolicy ours, SkillPolicy theirs) {
        this.ours = ours;
        this.theirs = theirs;
    }

    /**
     * A split with the engine playing everything we do not.
     *
     * @param ours the policy for our characters
     */
    public SidedPolicy(SkillPolicy ours) {
        this(ours, new AutoPolicy());
    }

    @Override
    public Decision choose(Battle battle, CanHit actor) {
        return (actor instanceof Character ? ours : theirs).choose(battle, actor);
    }

    /**
     * The engine's reference opponent, for the enemy camp.
     *
     * @return the policy the other side is played by
     */
    public SkillPolicy opponent() {
        return theirs;
    }

    /**
     * The player's policy, for our side.
     *
     * @return the policy our characters are played by
     */
    public SkillPolicy player() {
        return ours;
    }

    /**
     * What a person decided to do this turn.
     *
     * <h2>Why this is a stored decision rather than a blocking prompt</h2>
     * The engine calls {@link #choose} <b>inside</b> {@code BattleDriver.step()}, and the call is synchronous, so a
     * policy that waited for a key press would block the very loop that delivers it -- the screen would freeze with no
     * way to answer. The way out is to notice that a turn is a boundary: the driver only asks once per turn, so the
     * decision can be made <b>before</b> {@code step()} is called and handed over when asked.
     *
     * <p>That keeps the engine's synchronous shape, keeps everything on one thread (which is what the TUI framework
     * requires -- touching UI state off the render thread is an error), and needs no queue, no lock and no background
     * thread.
     *
     * <p>⚠ When nothing has been chosen this returns {@code null}, which the engine reads as "this unit declines to
     * act". That is what makes the pause work: the screen simply does not call {@code step()} until a person has
     * decided, and if something ever did call it early, the turn would be spent doing nothing rather than crashing.
     */
    public static final class PlayerPolicy implements SkillPolicy {

        /**
         * What decides when the player has not.
         *
         * <p>⚠ Without this the policy returns {@code null} for an unchosen turn, which the engine reads as "this unit
         * declines to act". That is the right refusal for a stray call, and the wrong default for a screen: a front end
         * whose turn key silently accomplished nothing would look broken, and a battle could sit still forever. So an
         * unchosen turn falls back to the reference opponent, and choosing is an <b>override</b> rather than a
         * requirement.
         *
         * <p>This was found by a test rather than by reasoning: with no fallback, the case that checks our side
         * actually damages the enemies went red with every enemy at full HP.
         */
        private final SkillPolicy fallback;

        private Decision pending;

        /**
         * @param fallback what plays our side when the player has not chosen
         */
        public PlayerPolicy(SkillPolicy fallback) {
            this.fallback = fallback;
        }

        /**
         * Records what to do on the next turn.
         *
         * @param skill   the skill to use
         * @param targets what to aim it at
         */
        public void decide(Skill skill, List<? extends CanHit> targets) {
            this.pending = Decision.of(skill, List.copyOf(targets), "chosen by the player");
        }

        /**
         * Whether a decision is waiting.
         *
         * @return {@code true} when a turn can be taken
         */
        public boolean hasDecision() {
            return pending != null;
        }

        /**
         * Throws away any waiting decision, for when the turn it was made for is gone.
         */
        public void forget() {
            pending = null;
        }

        @Override
        public Decision choose(Battle battle, CanHit actor) {
            Decision decision = pending;
            pending = null;                     // spent: the next turn needs its own decision
            return decision != null ? decision : fallback.choose(battle, actor);
        }
    }
}
