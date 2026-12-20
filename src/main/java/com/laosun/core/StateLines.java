package com.laosun.core;

import com.laosun.aluminium.buff.AbsorbBuff;
import com.laosun.aluminium.buff.AbstractBuff;
import com.laosun.aluminium.buff.ClassResistBuff;
import com.laosun.aluminium.buff.ControlBuff;
import com.laosun.aluminium.buff.DotBuff;
import com.laosun.aluminium.buff.RegenBuff;
import com.laosun.aluminium.buff.ShieldBuff;
import com.laosun.aluminium.buff.SkillSwapBuff;
import com.laosun.aluminium.buff.StackBuff;
import com.laosun.aluminium.buff.StateBuff;
import com.laosun.aluminium.buff.StatModifierBuff;
import com.laosun.aluminium.buff.ToughnessBoostBuff;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The states on a unit, as rows: one per distinct state, identical ones collapsed with a count.
 *
 * <p>Moved out of the TUI's detail overlay, where this lived as {@code DetailView.groupStates} / {@code buffLine}. Nothing
 * here draws -- it reads the engine's buffs and produces rows -- so any front end can use it. The wording is unchanged.
 *
 * <p>\u26a0 <b>Why collapse.</b> This engine keeps ONE INSTANCE PER LAYER, so six layers of one counter are six
 * {@link AbstractBuff}s and used to be six nearly identical rows. A reader also had to COUNT the rows to learn the layer
 * count, which is the one number the row does not print.
 *
 * <p>\u26a0 <b>Why the grouping key is the RENDERED line, not the buff name.</b> {@code BuffManager.stacksOf(name)} counts by name
 * across every duration, so it would fold "2 turns left" and "3 turns left" into one number -- and those are different facts: the
 * next turn ends one and not the other. Grouping on the line keeps everything that differs on screen apart and merges only rows
 * that were literally indistinguishable. A layer with a different amount ({@code StackBuff}'s own value) is likewise its own row.
 *
 * <p>\u26a0 Order is first appearance, so a unit's rows do not reshuffle between frames as instances come and go.
 */
final class StateLines {

    private StateLines() {
    }

    /**
     * The states on a unit, with identical lines collapsed to a count.
     *
     * @param buffs what is on the unit, in the engine's own order
     * @return one line per distinct state, with its count
     */
    static List<StateLine> groupStates(List<AbstractBuff> buffs) {
        Map<String, StateLine> lines = new LinkedHashMap<>();
        for (AbstractBuff buff : buffs) {
            String text = buffLine(buff);
            StateLine seen = lines.get(text);
            lines.put(text, seen == null
                    ? new StateLine(text, 1, buff.isDebuff())
                    : new StateLine(text, seen.count() + 1, seen.debuff()));
        }
        return List.copyOf(lines.values());
    }

    /**
     * One row of a unit's states: the line, how many instances it stands for, and whether they are debuffs.
     *
     * <p>\u26a0 The count is appended where the row is DRAWN, not stored, so the count and the text cannot disagree and a test can
     * ask for the count directly.
     *
     * @param text   the rendered line, already carrying the duration and any amount
     * @param count  how many identical instances there were
     * @param debuff whether they are debuffs
     */
    record StateLine(String text, int count, boolean debuff) {

        /**
         * The line as drawn.
         *
         * @return the text, with a count when it stands for more than one instance
         */
        String drawn() {
            return count > 1 ? text + "  \u00d7" + count : text;
        }
    }

    private static String buffLine(AbstractBuff buff) {
        StringBuilder out = new StringBuilder(buffLabel(buff));
        // \u26a0 EVERY state that carries an amount prints it. The first version printed names and durations only, which is the
        // same defect as a damage line with no number: measured, a class resistance showed as `class resist  1t` while meaning
        // "70% chance to resist control". Each amount below comes from the engine's own getter.
        if (buff instanceof ShieldBuff shield) {
            out.append("  ").append(whole(shield.getAmount()));
        } else if (buff instanceof ClassResistBuff resist) {
            out.append("  ").append(resist.getKind().value()).append(' ').append(percentOf(resist.getPercent()));
        } else if (buff instanceof StatModifierBuff modifier) {
            // which attribute it moves, and by how much -- a bare number says nothing about what changed
            out.append("  ").append(modifier.getAttribute()).append(' ')
                    .append(modifier.getModifierType())
                    .append(' ').append(whole(modifier.getValue()));
        } else if (buff instanceof DotBuff dot) {
            out.append("  ").append(dot.getElement()).append(' ').append(whole(dot.getBaseDamage()))
                    .append("  max ").append(dot.getMaxStacks());
        } else if (buff instanceof AbsorbBuff absorb) {
            out.append("  ").append(absorb.getResource()).append(' ').append(percentOf(absorb.getPercent()))
                    .append("  ").append(whole(absorb.getUnitAmount()));
        } else if (buff instanceof RegenBuff regen) {
            out.append("  ").append(whole(regen.getBaseHeal()));
        } else if (buff instanceof ToughnessBoostBuff toughness) {
            out.append("  ").append(percentOf(toughness.getPercent()));
        } else if (buff instanceof SkillSwapBuff swap) {
            out.append("  ").append(swap.getSlot());
        } else if (buff instanceof StackBuff stack) {
            // \u26a0 The NAME, because this is the engine's layer bank and the name is the key rules read back ("*_stacks:<name>").
            // Without it every bank on a unit rendered as the same "stack", so two different counters were indistinguishable -- and
            // grouping identical lines (see `groupStates`) would then have merged them into one row with a count that summed
            // two unrelated things.
            out.append("  ").append(stack.getBuffName());
        } else if (buff instanceof StateBuff state) {
            out.append("  ").append(readable(state.getState()));
        }
        out.append("  ").append(buff.duration()).append("t");
        if (buff.isStackable()) {
            out.append("  max ").append(buff.maxStacks());
        }
        if (buff.isDebuff()) {
            out.append("  debuff");
        }
        return out.toString();
    }

    /**
     * A state's identity, as a reader can use it.
     *
     * <p>\u26a0 The engine is migrating state names to ASCII keys and declares them in {@code game/state_names.json} as {@code (owner, key)}:
     * {@code sys:technique} is the technique state every unit with a released technique carries. The key is the identity and is what code
     * reads, but it is still BOOKKEEPING -- the row used to print the Chinese word and would now print {@code sys:technique} on every
     * party member.
     *
     * <p>\u26a0 So the {@code sys:} prefix is dropped where it is DRAWN, and only the prefix: the rest of the key is the best word this
     * front end has (the engine exposes no display word for these), and a rule that guessed at translations would be inventing names.
     *
     * @param identity the state's identity
     * @return the word to draw
     */
    private static String readable(String identity) {
        return identity != null && identity.startsWith("sys:") ? identity.substring("sys:".length()) : identity;
    }

    /**
     * A readable label for a state.
     *
     * <p>\u26a0 Most buff classes carry no display name of their own, so the common ones are named here and anything else falls
     * back to its class name rather than being hidden. The engine already names controls, and that name is preferred when there is one.
     *
     * @param buff the state
     * @return a label
     */
    private static String buffLabel(AbstractBuff buff) {
        if (buff instanceof ControlBuff control) {
            return control.getName();
        }
        String simple = buff.getClass().getSimpleName();
        return switch (simple) {
            case "ShieldBuff" -> "shield";
            case "DebuffShieldBuff" -> "debuff shield";
            case "StatModifierBuff" -> "stat";
            case "SpeedBoostBuff" -> "speed boost";
            case "BoostDamageBuff" -> "damage boost";
            case "VulnerabilityBuff" -> "vulnerability";
            case "ReductionBuff" -> "damage reduction";
            case "RegenBuff" -> "regen";
            case "AbsorbBuff" -> "absorb";
            case "ToughnessBoostBuff" -> "toughness";
            case "ClassResistBuff" -> "resist";
            case "TauntBuff" -> "taunt";
            case "StunBuff" -> "stun";
            case "SuperBreakBuff" -> "super break";
            case "DotBuff" -> "dot";
            case "DeferredDeathBuff" -> "deferred death";
            case "SkillSwapBuff" -> "skill swap";
            case "StackBuff" -> "stack";
            case "StackableStateBuff", "StateBuff" -> "state";
            default -> simple.replace("Buff", "").toLowerCase();
        };
    }

    /**
     * A whole number, rounded.
     *
     * @param value the value
     * @return it as a whole number
     */
    private static String whole(double value) {
        return String.valueOf(Numbers.rounded(value));
    }

    /**
     * A ratio as a percentage.
     *
     * @param ratio the ratio
     * @return it as a whole percentage
     */
    private static String percentOf(double ratio) {
        return Numbers.percentText(ratio);
    }
}
