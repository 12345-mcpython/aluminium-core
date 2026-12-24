package com.laosun.core;

import com.laosun.aluminium.battle.EntryMethod;
import com.laosun.aluminium.content.Constant;
import com.laosun.aluminium.data.EndgameModes;
import com.laosun.aluminium.data.EliteGroups;
import com.laosun.aluminium.entity.Enemy;
import com.laosun.aluminium.model.StageBean;
import com.laosun.aluminium.utils.StageFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/**
 * Endgame stage selection: a session built with a stage fights that stage's own waves, and the normal and
 * Starward variants of one entry can be chosen freely, in both directions, without any clear state.
 */
public class EndgameStageTest {

    private static void assumeStageData() {
        Assumptions.assumeFalse(Constant.stages().isEmpty(),
                "missing stage.json (generator output), skipping the stage-backed session tests");
    }

    /** The session's enemies are exactly the named stage's first wave, built at that stage's level. */
    private static void assertFirstWave(BattleSession session, int stageId) {
        StageBean stage = StageFactory.requireStage(stageId);
        List<Integer> wave = stage.monsterIds(0);
        Assertions.assertEquals(wave.size(), session.enemies().size(),
                "stage " + stageId + " wave 1 has " + wave.size() + " monsters");
        for (int i = 0; i < wave.size(); i++) {
            Enemy enemy = session.enemies().get(i);
            Integer eliteId = stage.eliteGroupId(0);
            Enemy expected = com.laosun.aluminium.entity.EnemyFactory.create(
                    wave.get(i), stage.level(), stage.hardLevelGroup(),
                    eliteId == null ? EliteGroups.NONE : EliteGroups.of(eliteId));
            Assertions.assertAll("stage " + stageId + " wave 1 monster " + i,
                    () -> Assertions.assertEquals(expected.getName(), enemy.getName()),
                    () -> Assertions.assertEquals(stage.level(), enemy.getLevel()),
                    () -> Assertions.assertEquals(expected.getMaxHp(), enemy.getMaxHp(), 0.001));
        }
        Assertions.assertEquals(stage.waveCount(), session.waveCount(), "the stage's wave count is reported");
        Assertions.assertEquals(1, session.wave(), "the battle opens in wave 1");
    }

    @Test
    public void eachOfTheFourModesBuildsItsOwnStageBattle() {
        assumeStageData();
        for (String modeId : List.of("memory", "fiction", "apocalyptic", "arbitration")) {
            EndgameModes.Mode mode = EndgameModes.mode(modeId);
            EndgameModes.Season season = mode.seasons().get(mode.seasons().size() - 1);
            EndgameModes.Entry entry = season.entries().get(season.entries().size() - 1);
            int stageId = entry.nodes().get(0);

            BattleSession session = new BattleSession();
            session.stage(stageId);
            session.reset();

            Assertions.assertEquals(stageId, session.stageId(), modeId + ": the chosen stage is reported back");
            assertFirstWave(session, stageId);
            Assertions.assertFalse(session.hasStarted(), "building the stage battle takes no turn yet");
        }
    }

    @Test
    public void normalAndStarwardVariantsCanBeSwitchedFreely() {
        assumeStageData();
        EndgameModes.Mode memory = EndgameModes.mode("memory");
        EndgameModes.Entry entry = null;
        int seasonId = -1;
        for (EndgameModes.Season season : memory.seasons()) {
            for (EndgameModes.Entry candidate : season.entries()) {
                if (candidate.hasStarward()) {
                    entry = candidate;
                    seasonId = season.id();
                }
            }
        }
        Assertions.assertNotNull(entry, "Memory of Chaos has a Starward entry");
        int normal = EndgameModes.stageId("memory", seasonId, entry.id(), false, 0);
        int starward = EndgameModes.stageId("memory", seasonId, entry.id(), true, 0);

        BattleSession session = new BattleSession();
        session.stage(normal);
        session.reset();
        assertFirstWave(session, normal);

        session.stage(starward);
        session.reset();
        Assertions.assertEquals(starward, session.stageId());
        assertFirstWave(session, starward);

        session.stage(normal);
        session.reset();
        Assertions.assertEquals(normal, session.stageId(), "switching back to normal is always allowed");
        assertFirstWave(session, normal);
    }

    @Test
    public void clearingAWaveBringsInTheNextWavesMonsters() {
        assumeStageData();
        int stageId = 30123011;
        StageBean stage = StageFactory.requireStage(stageId);
        Assertions.assertTrue(stage.waveCount() >= 2, "the fixture stage has more than one wave");

        BattleSession session = new BattleSession();
        session.stage(stageId);
        session.reset();
        Assertions.assertEquals(1, session.wave());
        List<Integer> firstWave = stage.monsterIds(0);
        Assertions.assertEquals(firstWave.size(), session.enemies().size());

        for (int i = 0; i < 400 && !session.isOver() && session.wave() == 1; i++) {
            session.advance();
        }
        Assertions.assertEquals(2, session.wave(),
                "after clearing wave 1 the next advance brings wave 2 in");
        Assertions.assertFalse(session.isOver(), "a cleared wave is not the end while another waits");
        List<Enemy> alive = session.enemies().stream().filter(enemy -> !enemy.isDeath()).toList();
        Assertions.assertEquals(stage.monsterIds(1).size(), alive.size(),
                "the living enemies on screen are wave 2's");
        for (Enemy enemy : alive) {
            Assertions.assertEquals(stage.level(), enemy.getLevel());
        }
    }

    @Test
    public void aMapAttackEntranceCanTargetThePreparedFirstWave() {
        assumeStageData();
        int stageId = 30128121;
        BattleSession session = new BattleSession();
        session.resetWith(
                List.of(new BattleSession.Slot(1002, 80), new BattleSession.Slot(1001, 80)),
                Set.of(), new BattleSession.Entry(1002, EntryMethod.MAP_ATTACK));
        session.stage(stageId);
        session.reset();

        Assertions.assertEquals(stageId, session.stageId());
        Assertions.assertEquals(1002, session.entry().cid());
        Assertions.assertEquals(EntryMethod.MAP_ATTACK, session.entry().method());
        assertFirstWave(session, stageId);
    }

    @Test
    public void anUnknownStageIsRefusedAndNullRestoresTheDemoBattle() {
        assumeStageData();
        BattleSession session = new BattleSession();
        Assertions.assertThrows(IllegalArgumentException.class, () -> session.stage(99_999_999),
                "a stage the engine's table does not know is refused");
        session.stage(null);
        Assertions.assertNull(session.stageId());
        session.reset();
        Assertions.assertEquals(1, session.waveCount(), "the demo battle is a single wave of three monsters");
        Assertions.assertEquals(BattleSession.DEMO_ENEMIES.length, session.enemies().size());
    }

    @Test
    public void aMemoryStageCarriesItsRoundLimitAndStarwardLimit() {
        assumeStageData();
        EndgameModes.Mode memory = EndgameModes.mode("memory");
        EndgameModes.Entry entry = memory.seasons().get(memory.seasons().size() - 1)
                .entries().get(11);
        Assertions.assertTrue(entry.hasStarward());
        int normal = entry.nodes().get(0);
        int starward = entry.nodes(true).get(0);

        BattleSession session = new BattleSession();
        session.stage(normal);
        session.reset();
        Assertions.assertEquals(entry.rounds(), session.roundLimit());
        Assertions.assertEquals(entry.rounds(), session.roundsLeft(),
                "a battle starts with its whole round allowance");

        session.stage(starward);
        session.reset();
        Assertions.assertEquals(entry.rounds(true), session.roundLimit(),
                "the Starward variant carries the Starward round limit");
        Assertions.assertEquals(entry.rounds(true), session.roundsLeft());

        session.stage(null);
        session.reset();
        Assertions.assertNull(session.roundLimit(), "the demo battle has no round limit");
        Assertions.assertNull(session.roundsLeft());
    }
}
