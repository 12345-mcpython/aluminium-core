package com.laosun.core;

import com.laosun.aluminium.enums.SkillType;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.entity.Character;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Playing our side: what is offered, what the keys do, and that the engine really uses the choice.
 *
 * <h2>The failure these exist to catch</h2>
 * If the player's choice were silently dropped, the battle would still run, the bars would still move and every screen
 * assertion would still pass -- the input would simply be ignored. So the cases below check the <b>engine's own record
 * of what was used</b> against what was chosen, rather than checking that the screen looked plausible.
 *
 * <h2>⚠ Read the insertion cases before changing the insertion</h2>
 * That feature was reported as "not working" and took three rounds, each fixing a real defect that a plausible-looking
 * implementation had:
 *
 * <ol>
 *   <li><b>Only the acting character could insert.</b> The restriction was invented -- measured, the engine casts an
 *       ultimate off-turn without complaint -- and it cost the feature: a probe over one battle found seven frames where
 *       somebody's ultimate was ready while the key did nothing.</li>
 *   <li><b>The refusal was silent.</b> Over one battle the key was pressed 34 times and did something twice; every
 *       other press produced nothing at all, which from a player's seat is indistinguishable from a broken key.</li>
 *   <li><b>Unrestricted, it was a queue dumper.</b> The first three frames of a battle are the enemies' turns, so three
 *       presses spent all three of our ultimates before our party had acted -- and scanning the party from the front
 *       spent them in roster order rather than casting whoever the player was looking at.</li>
 * </ol>
 *
 * <p>The rules that survived all three: <b>on our turn only</b>, <b>acting character first</b>, <b>never silent</b>.
 */
public class PlayerChoiceTest {

    // ================================================================== who is asked

    /**
     * Our turn asks for orders; the engine's turn does not.
     *
     * <p>Both halves matter: a screen that asked on the enemies' turns would wait forever for input that cannot be
     * given, and one that never asked would be back to watching.
     */
    @Test
    public void ordersAreAskedForOnOurTurnsOnly() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);

        for (int i = 0; i < 12 && !session.isOver(); i++) {
            boolean ours = session.nextActor() instanceof Character;
            Assertions.assertEquals(ours, session.awaitingOrders(),
                    "turn " + i + ": awaitingOrders must agree with whose turn it is (" + session.nextActorName() + ")");
            Assertions.assertEquals(ours ? ChoiceFlow.Stage.ORDERS : ChoiceFlow.Stage.WATCHING, flow.stage(),
                    "turn " + i + ": wrong stage for " + session.nextActorName());
            session.advance();
            flow.clear();
        }
    }

    /**
     * Energy starts full, so an ultimate is available on the opening turn.
     *
     * <p>A game-feel decision rather than a rule, pinned because the insertion feature is unusable without it: left to
     * accrue naturally, the key produced 2 successes in 34 presses over a whole battle.
     */
    @Test
    public void thePartyStartsWithFullEnergy() {
        BattleSession session = new BattleSession();

        for (Character ally : session.party()) {
            Assertions.assertEquals(ally.getMaxEnergy(), ally.getCurrentEnergy(), 0.01,
                    ally.getName() + " must start with a full bar");
            Assertions.assertTrue(session.ultimateReady(ally),
                    ally.getName() + "'s ultimate must be ready on the opening turn");
        }
    }

    // ================================================================== what is offered

    /**
     * Only the three permanent slots are offered, never the map abilities.
     *
     * <p>The engine keeps the maze attack and the technique in the same skill map. Offering them in a battle would
     * invite an action that cannot happen.
     */
    @Test
    public void onlyThePermanentSlotsAreOffered() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        List<BattleSession.SkillOption> options = flow.skills();
        Assertions.assertFalse(options.isEmpty(), "our turn must offer something");
        for (BattleSession.SkillOption option : options) {
            Assertions.assertTrue(
                    option.slot() == SkillType.ULTRA
                            || option.slot() == SkillType.SKILL
                            || option.slot() == SkillType.COMMON,
                    "only permanent slots may be offered, got " + option.slot());
        }
    }

    /**
     * An unusable skill is offered rather than hidden, and says why.
     *
     * <p>Hiding it would be worse: a player who cannot see the ultimate has no way to learn what unlocks it. The reason
     * must be present for exactly the unusable ones.
     */
    @Test
    public void anUnusableSkillSaysWhy() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);

        for (int frame = 0; frame < 80 && !session.isOver(); frame++) {
            if (session.awaitingOrders()) {
                boolean sawAnUnusable = false;
                for (BattleSession.SkillOption option : flow.skills()) {
                    if (!option.usable()) {
                        sawAnUnusable = true;
                        Assertions.assertFalse(option.unavailableWhy().isBlank(),
                                option.label() + " is unusable but gives no reason");
                    } else {
                        Assertions.assertTrue(option.unavailableWhy().isBlank(),
                                option.label() + " is usable but carries a refusal reason: "
                                        + option.unavailableWhy());
                    }
                }
                if (sawAnUnusable) {
                    return;
                }
                spendASkillPoint(session, flow);
                continue;
            }
            session.advance();
            flow.clear();
        }
        Assertions.fail("over 80 frames no skill ever became unusable, so the refusal reason is untested");
    }

    /**
     * An unusable skill cannot be chosen.
     *
     * <p>Refused here rather than by the engine, because an engine refusal spends the turn doing nothing -- which from
     * the player's seat is indistinguishable from the key not working.
     */
    @Test
    public void anUnusableSkillCannotBeChosen() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);

        for (int frame = 0; frame < 80 && !session.isOver(); frame++) {
            if (session.awaitingOrders()) {
                for (int i = 0; i < flow.skills().size(); i++) {
                    if (!flow.skills().get(i).usable()) {
                        Assertions.assertFalse(flow.chooseSkill(i),
                                flow.skills().get(i).label() + " is unusable and must not be choosable");
                        Assertions.assertNull(flow.chosenSkill(), "nothing may be chosen after a refused pick");
                        return;
                    }
                }
                spendASkillPoint(session, flow);
                continue;
            }
            session.advance();
            flow.clear();
        }
        Assertions.fail("never saw an unusable option");
    }

    // ================================================================== the choice reaches the engine

    /**
     * ⭐ The engine uses the skill the player chose.
     *
     * <p>This is the case the whole feature rests on. It compares the slot the player asked for against the slot the
     * engine reports having used -- read from the battle log, which is filled from the engine's own {@code onAction}
     * event rather than from anything this project decided.
     */
    @Test
    public void theEngineUsesTheSkillThePlayerChose() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        // Pick COMMON deliberately: it is the last option, so it differs from what an automatic fallback would usually
        // pick. A case that chose the same thing the fallback would cannot tell the two apart.
        int common = indexOfSlot(flow.skills(), SkillType.COMMON);
        Assertions.assertTrue(common >= 0, "COMMON must always be available");

        Assertions.assertTrue(flow.chooseSkill(common), "COMMON is usable");
        Assertions.assertFalse(flow.targets().isEmpty(), "a basic attack needs a target");
        Assertions.assertTrue(flow.confirm(), "the choice is complete");
        Assertions.assertTrue(session.hasOrders(), "the session holds the order");

        session.advance();

        // startsWith, not equals: the line now also carries the damage the action dealt. What this case is about is
        // WHICH SKILL the engine used, so the comparison stops at that.
        Assertions.assertTrue(session.log().getLast().action().startsWith("used COMMON"),
                "the engine must report using what the player chose, not what it would have chosen; got: "
                        + session.log().getLast().action());
    }

    /**
     * Choosing differently produces a different battle.
     *
     * <p>Two runs of the same seed, one always using the skill slot and one always the basic attack. If the choice were
     * ignored the two logs would be identical.
     */
    @Test
    public void differentChoicesProduceDifferentBattles() {
        Assertions.assertNotEquals(playAlways(SkillType.SKILL), playAlways(SkillType.COMMON),
                "the recorded battle must differ when the player chooses differently");
    }

    /**
     * Backing out forgets the order, so a reconsidered decision is not spent later.
     */
    @Test
    public void goingBackForgetsTheOrder() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        Assertions.assertTrue(flow.chooseSkill(indexOfSlot(flow.skills(), SkillType.COMMON)));
        flow.confirm();
        Assertions.assertTrue(session.hasOrders(), "precondition: an order is placed");

        flow.back();

        Assertions.assertFalse(session.hasOrders(), "going back must discard the order");
        Assertions.assertEquals(ChoiceFlow.Stage.ORDERS, flow.stage(), "and return to the skill list");
    }

    /**
     * The skill-point refusal is offered too, not only the ultimate's.
     *
     * <p>Added because a negative control proved the earlier cases covered only one of the two refusals: removing the
     * skill-point check left the whole suite green, because every case until then looked at the ULTRA slot, which is
     * refused for energy. A refusal path with no test is a refusal path that can be deleted without anyone noticing.
     */
    @Test
    public void theSkillPointRefusalIsAlsoOffered() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);

        for (int frame = 0; frame < 80 && !session.isOver(); frame++) {
            if (session.awaitingOrders()) {
                int index = indexOfSlot(flow.skills(), SkillType.SKILL);
                if (index >= 0 && !flow.skills().get(index).usable()) {
                    Assertions.assertFalse(flow.skills().get(index).unavailableWhy().isBlank(),
                            "the skill-point refusal must say why");
                    Assertions.assertFalse(flow.chooseSkill(index),
                            "a skill with no point left must not be choosable");
                    return;
                }
                spendASkillPoint(session, flow);
                continue;
            }
            session.advance();
            flow.clear();
        }
        Assertions.fail("never saw a skill refused for want of a skill point, so that reason is untested");
    }

    // ================================================================== keyboard

    /**
     * The skill list can be walked with the keyboard, and the walk wraps.
     *
     * <p>Wrapping matters because the list is at most three long: without it, walking past the last entry does nothing
     * and reads as a broken key rather than as an end of list.
     */
    @Test
    public void theSkillListCanBeWalked() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        int size = flow.skills().size();
        Assertions.assertTrue(size > 1, "the case needs more than one option, got " + size);
        Assertions.assertEquals(0, flow.skillIndex(), "the walk starts at the top");

        flow.moveSkill(1);
        Assertions.assertEquals(1, flow.skillIndex(), "down moves the cursor");
        flow.moveSkill(-1);
        Assertions.assertEquals(0, flow.skillIndex(), "up moves it back");
        flow.moveSkill(-1);
        Assertions.assertEquals(size - 1, flow.skillIndex(), "up from the top wraps to the bottom");
        flow.moveSkill(1);
        Assertions.assertEquals(0, flow.skillIndex(), "and down from the bottom wraps to the top");
    }

    /**
     * Confirming takes whatever is highlighted, which is the keyboard path.
     */
    @Test
    public void confirmingTakesTheHighlightedSkill() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        for (int i = 0; i < flow.skills().size() && !flow.skills().get(flow.skillIndex()).usable(); i++) {
            flow.moveSkill(1);
        }
        Assertions.assertTrue(flow.skills().get(flow.skillIndex()).usable(),
                "at least one option must be usable on our turn");

        int highlighted = flow.skillIndex();
        SkillType expected = flow.skills().get(highlighted).slot();
        Assertions.assertTrue(flow.chooseHighlighted(), "confirming must take the highlighted skill");
        Assertions.assertEquals(expected, flow.chosenSlot(),
                "and the chosen slot is the highlighted one");
    }

    // ================================================================== the ultimate insertion

    /**
     * ⭐ On our turn the ACTING character inserts, and the turn survives it.
     *
     * <p>Three rules meet here, and each was learned by measuring a real defect -- see the class javadoc. This case pins
     * the two about <b>who</b>: only on our turn, and the acting character first.
     */
    @Test
    public void onOurTurnTheActingCharacterInserts() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        CanHit acting = session.nextActor();
        Assertions.assertNotNull(acting, "precondition: somebody is acting");

        CanHit caster = session.insertUltra();

        Assertions.assertEquals(acting, caster,
                "the acting character's own ultimate must be the one that cuts in");
        Assertions.assertTrue(session.awaitingOrders(),
                "and the turn it cut in front of must still be waiting");
        Assertions.assertTrue(session.log().getLast().action().contains("inserted ULTRA"),
                "and it must be recorded, got: " + session.log().getLast().action());
    }

    /**
     * ⭐ An insertion works at BOTH empty moments: before anyone has acted, and after a unit has acted.
     *
     * <p>Asked for directly, and the earlier "only on our turn" restriction was closing exactly these. Measured: at
     * both moments {@code currentMove} IS set -- the session arms the queue at reset and again after every turn -- so
     * the engine casts there happily.
     */
    @Test
    public void anInsertionWorksOnAnEmptyTurnToo() {
        // The first gap: the battle has started and nobody has acted.
        BattleSession fresh = new BattleSession();
        Assertions.assertFalse(fresh.awaitingOrders(), "precondition: an enemy is first, so it is not our turn");
        Assertions.assertTrue(fresh.anyUltimateReady(), "precondition: the party starts charged");

        CanHit beforeAnyoneActed = fresh.insertUltra();
        Assertions.assertNotNull(beforeAnyoneActed,
                "an ultimate must be insertable before any unit has acted");
        Assertions.assertTrue(fresh.log().getLast().action().contains("inserted ULTRA"),
                "and it must be recorded, got: " + fresh.log().getLast().action());

        // The second gap: a unit has just finished its action and the next has not been readied.
        BattleSession midBattle = new BattleSession();
        midBattle.insertUltra();               // spend one so the state is not the fresh one
        midBattle.advance();                   // a whole turn is now behind us
        Assertions.assertFalse(midBattle.awaitingOrders(), "precondition: the enemy is acting");

        boolean inserted = false;
        for (int i = 0; i < 3 && !inserted; i++) {
            inserted = midBattle.insertUltra() != null;
            if (!inserted) {
                midBattle.advance();
            }
        }
        Assertions.assertTrue(inserted,
                "an ultimate must be insertable after a unit has acted but before the next is readied");
    }

    /**
     * A named party member's ultimate is the one that is cast.
     *
     * <p>This is what makes spending several in a row a decision rather than an accident: the bare key picks for you,
     * and with a charged party that means three presses spend all three.
     */
    @Test
    public void aNamedPartyMemberInserts() {
        BattleSession session = new BattleSession();
        List<Character> members = session.party();
        Assertions.assertTrue(members.size() >= 2, "the case needs more than one member");

        // Pick the LAST member, so a "scan the party from the front" implementation would pick somebody else.
        int last = members.size() - 1;
        Character expected = members.get(last);
        Assertions.assertTrue(session.ultimateReady(expected), "precondition: the last member is charged");

        CanHit caster = session.insertUltra(last);

        Assertions.assertEquals(expected, caster,
                "the named member's ultimate must be the one that cuts in, not whoever the scan reaches first");
        Assertions.assertTrue(session.log().getLast().actor().equals(expected.getName()),
                "and the log must name that member, got: " + session.log().getLast());
    }

    /**
     * Naming a member who cannot insert is refused with the reason that fits.
     */
    @Test
    public void namingAMemberWhoCannotInsertSaysWhy() {
        BattleSession session = new BattleSession();

        // A position that does not exist.
        Assertions.assertNull(session.insertUltra(99), "there is no fourth member");
        Assertions.assertTrue(session.notice().contains("no party member"),
                "the refusal must name the problem, got: " + session.notice());

        // A member whose ultimate is spent.
        int last = session.party().size() - 1;
        session.insertUltra(last);
        Assertions.assertNull(session.insertUltra(last), "the same member cannot insert twice in a row");
        Assertions.assertTrue(session.notice().contains("not ready"),
                "the refusal must say the bar is the problem, got: " + session.notice());
    }

    /**
     * Once every ultimate is spent, an insertion is refused -- <b>and says so</b>.
     *
     * <p>⚠ This case is about silence, which is what "not working" meant: over one battle the key was pressed 34 times
     * and did something twice, and every other press produced nothing at all.
     */
    @Test
    public void anInsertionIsRefusedOnceEveryUltimateIsSpentAndSaysSo() {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        stepUntilOurTurn(session, flow);

        int spent = 0;
        while (session.insertUltra() != null) {
            spent++;
            Assertions.assertTrue(spent <= 10, "the loop is not terminating");
        }
        Assertions.assertEquals(3, spent, "the party has three members, so three ultimates were available");

        int before = session.log().size();
        Assertions.assertNull(session.insertUltra(), "nothing is ready now");
        Assertions.assertEquals(before, session.log().size(), "a refusal adds no log entry");
        Assertions.assertTrue(session.notice().contains("ultimate is ready"),
                "the refusal must say the reason is readiness and not the turn -- the two branches are otherwise "
                        + "indistinguishable from the outside, so asserting only 'a notice exists' would leave one of "
                        + "them free to be deleted; got: " + session.notice());
    }

    // ================================================================== helpers

    /**
     * Advances until our side has a turn to choose for.
     *
     * @param session the battle
     * @param flow    the choice state
     */
    private static void stepUntilOurTurn(BattleSession session, ChoiceFlow flow) {
        for (int i = 0; i < 20 && !session.isOver(); i++) {
            if (session.awaitingOrders()) {
                return;
            }
            session.advance();
            flow.clear();
        }
        Assertions.fail("our side never got a turn within twenty turns");
    }

    /**
     * Spends one skill point by using the skill slot, so the pool can be driven to exhaustion.
     *
     * @param session the battle
     * @param flow    the choice state
     */
    private static void spendASkillPoint(BattleSession session, ChoiceFlow flow) {
        int index = indexOfSlot(flow.skills(), SkillType.SKILL);
        if (index >= 0 && flow.chooseSkill(index) && !flow.targets().isEmpty() && flow.confirm()) {
            session.advance();
            flow.clear();
            return;
        }
        flow.back();
        session.advance();
        flow.clear();
    }

    /**
     * Plays a whole battle always choosing the given slot when it is usable.
     *
     * @param slot the slot to prefer
     * @return a signature of what the engine reported using, for comparison
     */
    private static String playAlways(SkillType slot) {
        BattleSession session = new BattleSession();
        ChoiceFlow flow = new ChoiceFlow(session);
        for (int i = 0; i < 200 && !session.isOver(); i++) {
            if (session.awaitingOrders()) {
                int index = indexOfSlot(flow.skills(), slot);
                if (index >= 0 && flow.skills().get(index).usable()
                        && flow.chooseSkill(index) && !flow.targets().isEmpty() && flow.confirm()) {
                    session.advance();
                    flow.clear();
                    continue;
                }
                flow.back();
            }
            session.advance();
            flow.clear();
        }
        StringBuilder signature = new StringBuilder();
        signature.append(session.status()).append('/').append(session.turnsTaken()).append(" | ");
        for (BattleSession.TurnLog entry : session.log()) {
            if (entry.side().equals("our turn")) {
                signature.append(entry.action()).append(',');
            }
        }
        return signature.toString();
    }

    /**
     * The position of a slot in an option list.
     *
     * @param options the options
     * @param slot    the slot to find
     * @return its index, or {@code -1}
     */
    private static int indexOfSlot(List<BattleSession.SkillOption> options, SkillType slot) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).slot() == slot) {
                return i;
            }
        }
        return -1;
    }

}
