package com.laosun.core;

import com.laosun.aluminium.entity.Summon;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * Our summons are first-class members of our camp on screen: listed by the session, on the action axis,
 * and marked as ours. A battle without a summon still reports an empty list.
 */
public class BattleSummonsTest {

    @Test
    public void ourSummonIsExposedAndColouredAsOursOnTheAxis() {
        BattleSession session = new BattleSession();
        session.resetWith(List.of(new BattleSession.Slot(1204, 80)), Set.of());

        List<Summon> summons = session.summons();
        Assertions.assertEquals(1, summons.size(), "Jing Yuan's Lightning Lord is on our side of the field");
        Summon lord = summons.getFirst();
        Assertions.assertFalse(session.party().contains(lord), "the party list stays characters only");

        BattleSession.ActionSlot place = session.actionAxis().stream()
                .filter(slot -> slot.signal().getCanHit() == lord)
                .findFirst()
                .orElseThrow(() -> new AssertionError("the summon acts on the axis but was not listed there"));
        Assertions.assertTrue(place.ours(), "a friendly summon must use our side's colour, not the enemy's");
    }

    @Test
    public void aBattleWithoutSummonsReportsNone() {
        BattleSession session = new BattleSession();
        Assertions.assertTrue(session.summons().isEmpty());
    }
}
