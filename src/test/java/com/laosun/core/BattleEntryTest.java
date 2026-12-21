package com.laosun.core;

import com.laosun.aluminium.battle.EntryMethod;
import com.laosun.aluminium.entity.Character;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * The session carries the overworld entrance into the engine: who entered, and how.
 *
 * <p>A technique is released by one teammate while another can be the active character who enters by
 * technique or map basic attack. These tests drive the public session API, not a hand-built battle.
 */
public class BattleEntryTest {
    private static final int DAN_HENG_PT = 1414;
    private static final int CERYDRA = 1412;
    private static final int PEARL = 1503;
    private static final int ALLY = 1002;
    private static final int LEVEL = 80;
    private static final String COMRADE = "char:1414/comrade";
    private static final String MERIT = "char:1412/merit";

    @Test
    public void aTechniqueReleaserDoesNotHaveToBeTheTeammateWhoEnters() {
        BattleSession session = new BattleSession();
        session.resetWith(List.of(new BattleSession.Slot(CERYDRA, LEVEL), new BattleSession.Slot(ALLY, LEVEL)),
                Set.of(CERYDRA, ALLY), new BattleSession.Entry(ALLY, EntryMethod.TECHNIQUE));

        Character cerydra = session.party().get(0);
        Character entrant = session.party().get(1);
        Assertions.assertEquals(new BattleSession.Entry(ALLY, EntryMethod.TECHNIQUE), session.entry(),
                "the active entrance is reported back");
        Assertions.assertAll("1412's technique follows the session's declared entrant",
                () -> Assertions.assertTrue(entrant.getBuffManager().hasState(MERIT),
                        "the entering teammate holds 【军功】"),
                () -> Assertions.assertFalse(cerydra.getBuffManager().hasState(MERIT),
                        "the technique's caster does not hold it merely because she released it"),
                () -> Assertions.assertEquals(1, cerydra.getResources().value("char:1412/charge"),
                        "her automatic Skill cast on the entering holder"));
    }

    @Test
    public void aMapAttackEntranceMarksThatAttackerAndNotTheTechniqueReleaser() {
        BattleSession session = new BattleSession();
        session.resetWith(List.of(new BattleSession.Slot(ALLY, LEVEL), new BattleSession.Slot(DAN_HENG_PT, LEVEL)),
                Set.of(DAN_HENG_PT), new BattleSession.Entry(ALLY, EntryMethod.MAP_ATTACK));

        Character entrant = session.party().get(0);
        Character danHeng = session.party().get(1);
        Assertions.assertEquals(new BattleSession.Entry(ALLY, EntryMethod.MAP_ATTACK), session.entry(),
                "the map-attack entrance is the active entry");
        Assertions.assertAll("1414's technique follows the session's declared map-attack entrant",
                () -> Assertions.assertTrue(entrant.getBuffManager().hasState(COMRADE),
                        "the teammate who entered by map basic attack holds 【同袍】"),
                () -> Assertions.assertFalse(danHeng.getBuffManager().hasState(COMRADE),
                        "the technique's caster is not the holder"),
                () -> Assertions.assertTrue(entrant.getShield() > 0,
                        "Dan Heng's automatic Skill fired on that holder"));
    }

    @Test
    public void pearlsTechniqueHolderIsFilledFromTheSameDeclaredEntrance() {
        BattleSession session = new BattleSession();
        session.resetWith(List.of(new BattleSession.Slot(PEARL, LEVEL), new BattleSession.Slot(ALLY, LEVEL)),
                Set.of(PEARL), new BattleSession.Entry(ALLY, EntryMethod.MAP_ATTACK));

        Character pearl = session.party().get(0);
        Character entrant = session.party().get(1);
        Assertions.assertAll("Pearl's archetype holder is no longer a one-off missing from core",
                () -> Assertions.assertTrue(entrant.getBuffManager().hasState("char:1503/aesthetic_original"),
                        "the entering teammate holds 【美学底本】"),
                () -> Assertions.assertFalse(pearl.getBuffManager().hasState("char:1503/aesthetic_original"),
                        "the caster is not assumed to be the holder"),
                () -> Assertions.assertTrue(entrant.getBuffManager().hasState("char:1503/deep_learning"),
                        "her technique rule deep-studies the holder"));
    }
}
