package com.laosun.core;

import com.laosun.aluminium.enums.SkillType;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Enemy;
import com.laosun.aluminium.skill.Skill;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The words the battle log is built from.
 *
 * <h2>Why this was split out of {@link BattleSession}</h2>
 * <p>These are the turns of phrase that turn engine events into sentences: which rule fired, what a unit did, how much
 * landed and on whom. None of them reads any state -- they are pure functions of their arguments -- yet they were living in
 * a 1675-line session class between the driver plumbing and the accessors, which made "where does 'resisted a debuff' come
 * from" a search through the whole file.
 *
 * <p>⚠ They are also where the fiddly logic is, and that is the real argument for the move: {@link #ruleLabel} is a 25-case
 * switch with an unknown-op fallback that a test asserts on, {@link #describeDamage} groups by target with a stable order and
 * a cap, and {@link #actionLabel} distinguishes a broken unit from one that was merely held. Mixing that in with the battle
 * plumbing is how a change to one gets read as a change to the other.
 *
 * <p>⚠ The recorders that CALL these ({@code flushUnownedDamage}, {@code writeAlienDamage}, and the rest) were deliberately
 * left in the session: they read and rewrite {@code turnsTaken}, the current actor and the two pending line lists, so they
 * need a much wider interface than a text builder does. Moving them is a separate job with a bigger surface -- see the note
 * on {@code BattleSession}'s recording cluster.
 */
final class BattleLogText {

    /** How many targets a damage summary names before it gives up and writes {@code ", ..."}. */
    private static final int DAMAGE_TARGETS_SHOWN = 2;

    private BattleLogText() {
    }

    /**
     * The label for an op, exposed for the test that asserts the fallback.
     *
     * <p>⚠ Package-private and named for its purpose rather than made public API: the labelling is a screen concern.
     *
     * @param op the operation
     * @return its label, or the raw op in brackets when unknown
     */
    static String ruleLabelForTest(String op) {
        return ruleLabel(op);
    }

    /**
     * What an engine rule call did, in words.
     *
     * <p>⚠ The fallback is deliberately LOUD rather than empty: an op nobody has classified shows up as
     * {@code [brand new op]} in the log instead of being silently dropped, which is how a missing case gets noticed.
     *
     * @param op the operation name
     * @return the phrase
     */
    static String ruleLabel(String op) {
        if (op == null || op.isBlank()) {
            return "[fired]";
        }
        return switch (op) {
            case "DAMAGE", "ADD_DAMAGE", "DELEGATE_DAMAGE" -> "dealt damage";
            case "BOOST_DAMAGE" -> "boosted damage";
            case "MODIFY_DAMAGE_TAKEN" -> "changed damage taken";
            case "HEAL", "REGISTER_HEAL_BONUS" -> "healed";
            case "SHIELD", "ABSORB_DAMAGE" -> "shielded";
            case "APPLY_BUFF", "ADD_STACK" -> "applied a buff";
            case "REMOVE_BUFF", "REMOVE_STACK", "REMOVE_STATE" -> "removed a state";
            case "APPLY_DOT" -> "applied damage over time";
            case "APPLY_CONTROL" -> "applied a control";
            case "DISPEL" -> "dispelled";
            case "RESIST_DEBUFF" -> "resisted a debuff";
            case "MODIFY_ATTR" -> "changed an attribute";
            case "RAISE_SKILL_LEVEL" -> "raised a skill level";
            case "REPLACE_SKILL" -> "replaced a skill";
            case "RAISE_SKILL_HITS" -> "raised skill hits";
            case "GAIN_ENERGY", "RAISE_ENERGY_TO" -> "gained energy";
            case "GAIN_RESOURCE", "RAISE_RESOURCE_CAP", "RESET_RESOURCE_CAP", "SPEND_RESOURCE" ->
                    "changed a resource";
            case "GAIN_SKILL_POINT", "RAISE_SKILL_POINT_CAP" -> "changed skill points";
            case "EXTEND_BUFF" -> "extended a buff";
            case "MODIFY_RULE" -> "modified a rule";
            case "EXTRA_TURN" -> "took an extra turn";
            case "INSERT_ACTION" -> "inserted an action";
            case "ADVANCE" -> "advanced the action bar";
            case "CAST_SKILL" -> "cast a skill";
            case "COMMAND_SUMMON", "SUMMON", "SUMMON_SERVANT" -> "summoned";
            case "CONSUME_HP" -> "spent health";
            case "BOOST_TOUGHNESS" -> "boosted toughness";
            case "ADD_ELEMENTAL_WEAKNESS" -> "added a weakness";
            case "RESET_TRIGGER_LIMIT" -> "reset a trigger limit";
            case "RESET_RULE_CHANCE" -> "reset a rule chance";
            default -> "[" + op.toLowerCase().replace('_', ' ') + "]";
        };
    }

    /**
     * A unit's name as the log writes it.
     *
     * @param unit the unit, possibly null
     * @return its name, or {@code "?"}
     */
    static String partner(CanHit unit) {
        return unit == null ? "?" : unit.getName();
    }

    /**
     * What a unit did this turn, from the skill it was given.
     *
     * <p>⚠ A null skill is three different facts, and separating them is the point: a unit still flagged broken did not act
     * because the turn WAS the stun, one that cannot act was held, and anything else simply did nothing. Reporting all three
     * as "did nothing" would hide a control that worked.
     *
     * @param actor the acting unit, possibly null
     * @param skill the skill it was given, or null when it never acted
     * @return the phrase
     */
    static String actionLabel(CanHit actor, Skill skill) {
        if (skill == null) {
            // Still broken at the end of the turn means the turn WAS the stun: the contract is that a broken unit does
            // not act, and the turn that ends the break clears the flag before the turn finishes -- that one acts, so it
            // never reaches here.
            if (actor instanceof Enemy broken && broken.isBroken()) {
                return "broken -- skips its turn";
            }
            if (actor != null && !actor.getBuffManager().canAct()) {
                // Frozen, imprisoned and the like: it wanted to act and was not allowed to.
                return "held -- cannot act";
            }
            return "did nothing";
        }
        if (actor != null) {
            for (SkillType type : SkillType.values()) {
                if (actor.getSkills().get(type) == skill) {
                    return "used " + type;
                }
            }
        }
        return "acted";             // a skill the unit's map does not hold, e.g. a summoned or granted action
    }

    /**
     * A summary of damage grouped by target: {@code "1744 to 冰锋, 2531 to 次元扑满"}.
     *
     * <p>Grouped rather than listed per instance, because one action can settle several instances on the same target and
     * a reader wants what the target lost, not how the engine happened to split it. Capped, because a log line has a
     * width.
     *
     * @param lines the instances
     * @return the text
     */
    static String describeDamage(List<BattleSession.DamageLine> lines) {
        Map<String, Double> byTarget = new LinkedHashMap<>();
        // Marks are tracked per target rather than per line, because the numbers are grouped: a target hit by both the
        // action and a follow-up would otherwise lose the fact that one of them was the follow-up. Keying the ORDER
        // guarantees a stable "action, then extra" reading instead of whichever settled first.
        Map<String, Boolean> targetHasExtra = new LinkedHashMap<>();
        double shields = 0;
        for (BattleSession.DamageLine line : lines) {
            byTarget.merge(line.target(), line.applied(), Double::sum);
            targetHasExtra.merge(line.target(), line.extra(), Boolean::logicalOr);
            shields += line.shieldAbsorbed();
        }
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Double> entry : byTarget.entrySet()) {
            if (shown == DAMAGE_TARGETS_SHOWN) {
                out.append(", ...");
                break;
            }
            if (shown > 0) {
                out.append(", ");
            }
            out.append(shortNumber(entry.getValue())).append(" to ").append(entry.getKey());
            if (Boolean.TRUE.equals(targetHasExtra.get(entry.getKey()))) {
                out.append(" [extra]");
            }
            shown++;
        }
        if (shields > 0) {
            out.append("  (").append(shortNumber(shields)).append(" absorbed)");
        }
        return out.toString();
    }

    /**
     * A number short enough for a log line.
     *
     * <p>⚠ Thousands become {@code 1.7k} rather than a full number, because a damage summary names several of them on one
     * line and the exact unit is not what the reader is after.
     *
     * @param value the value
     * @return the text
     */
    static String shortNumber(double value) {
        if (value >= 10_000) {
            return String.format("%.1fk", value / 1000);
        }
        return String.valueOf(Math.round(value));
    }
}
