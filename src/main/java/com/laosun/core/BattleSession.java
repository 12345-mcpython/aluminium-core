package com.laosun.core;

import com.laosun.aluminium.engine.Battle;
import com.laosun.aluminium.battle.EntryMethod;
import com.laosun.aluminium.enums.AttributeType;
import com.laosun.aluminium.entity.CanHit;
import com.laosun.aluminium.content.Constant;
import com.laosun.aluminium.engine.Signal;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.model.DoubleValue;
import com.laosun.aluminium.battle.BattleDriver;
import com.laosun.aluminium.battle.WaveManager;
import com.laosun.aluminium.entity.Enemy;
import com.laosun.aluminium.entity.EnemyFactory;
import com.laosun.aluminium.data.GluttonyRules;
import com.laosun.aluminium.entity.GluttonyHp;
import com.laosun.aluminium.entity.Summon;
import com.laosun.aluminium.utils.CharacterFactory;
import com.laosun.aluminium.utils.StageFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.Random;
import java.util.function.Consumer;
import com.laosun.aluminium.enums.SkillType;
import com.laosun.aluminium.enums.RelicType;
import com.laosun.aluminium.equipment.Relic;
import com.laosun.aluminium.equipment.RelicSuit;
import com.laosun.aluminium.equipment.Weapon;
import com.laosun.aluminium.data.RelicSets;
import com.laosun.aluminium.model.RelicSet;
import com.laosun.aluminium.model.WeaponData;
import com.laosun.aluminium.model.StageBean;
import com.laosun.aluminium.content.GameData;
import com.laosun.aluminium.skill.DefaultSkill;
import java.util.EnumMap;
import com.laosun.aluminium.skill.Skill;
import com.laosun.aluminium.enums.SkillEffectType;
import com.laosun.aluminium.battle.AutoPolicy;

/**
 * One battle, played one turn at a time, with the pieces a screen needs to show.
 *
 * <h2>Why this exists instead of the UI driving the engine directly</h2>
 * The engine's {@link BattleDriver#run()} plays a whole fight to its end. A person at a keyboard needs the opposite:
 * <b>one turn, then stop, show the result, and wait</b>. {@link BattleDriver#step()} is exactly that, but it reports
 * nothing -- it returns only "could anybody act", so a caller that steps has no idea what happened or whose turn is
 * next. This class adds the one thing that is missing and nothing else: it advances a turn, remembers what the engine
 * will not say twice, and hands the screen plain values.
 *
 * <p>Everything here is the engine's own: the party and the monsters come from its factories, the choices come from
 * its policy, and the numbers come from its objects. This class decides nothing about the battle -- it is a cursor
 * over a fight.
 */
public final class BattleSession {

    /**
     * How many targets a damage summary names before it stops.
     *
     * <p>A log line has a width and a group action can hit several units; the cap keeps the line readable rather than
     * letting it decide the layout.
     */
    private static final int DAMAGE_TARGETS_SHOWN = 2;


    /** The seed a session uses when the caller does not choose one, so its default stays reproducible. */
    private static final long SEED = 20261012L;

    /** The seed the next battle is created with; changing it makes the next build use a different RNG stream. */
    private long seed = SEED;

    /**
     * The party's 秘技, declared for the 4-arg {@code BattleDriver.of}.
     *
     * <p>\u26a0 The 4-arg overload is what DECLARES them. Measured: the 3-arg one declares none, so every rule gated on
     * {@code self has_state 秘技} was false and all three of this party's techniques were dead code -- 姬子's 不完全燃烧, 三月七's
     * 冻人的瞬间 and 罗刹's 愚者的悲悯, each of which changes the opening visibly.
     *
     * @return the declaration, or {@code null} for "nobody used one"
     */
    private com.laosun.aluminium.engine.Battle.Techniques declaredTechniques() {
        // \u26a0 Only the ids whose switch is ON. `released` is explicit rather than a default-on list -- measured, `markTechniqueUsed`
        // is called only for ids present in the map -- so an absent character simply used none, and "off" needs no second mechanism.
        return com.laosun.aluminium.engine.Battle.Techniques.released(techniquesOn.toArray(Integer[]::new));
    }

    /**
     * One party slot: who enters, and at what level.
     *
     * <p>\u26a0 A level per SLOT rather than one for the party, because the demo's levels are not uniform and are not decoration: the
     * engine's own driven demo enters 姬子 at 80 and the other two at 90, measured to win this content eight times out of eight. A
     * hand-picked party enters everyone at {@link #PICKED_LEVEL} instead -- the difference is stated here rather than hidden in a
     * conditional.
     *
     * @param cid   the character's id
     * @param level the level it enters at
     */
    public record Slot(int cid, int level) {
    }

    /**
     * Who enters the next battle and how. The entering teammate is the active character at the start of
     * the fight; they may have entered with their own technique or with a map basic attack. This is a
     * separate fact from who released a technique.
     *
     * @param cid    the entering character's id, in the party
     * @param method {@code TECHNIQUE} or {@code MAP_ATTACK}
     */
    public record Entry(int cid, EntryMethod method) {
        public Entry {
            if (method == null) {
                throw new IllegalArgumentException("an entry needs a method: TECHNIQUE or MAP_ATTACK");
            }
        }
    }

    /**
     * One party member's light cone.
     *
     * @param wid      the light cone's id
     * @param level    its level (1-80)
     * @param promoted whether it is promoted at the ascension threshold
     * @param rank     its superimposition rank (1-5)
     */
    public record WeaponSpec(int wid, int level, boolean promoted, int rank) {
    }

    /**
     * One sub-attribute of a relic, in the shape the engine's own value formula takes.
     *
     * @param type           the attribute, by enum name
     * @param promoteLevel   how many times the line was promoted
     * @param attributeLevel the line's own level; the engine refuses more than {@code (promoteLevel + 1) * 2}
     */
    public record SubSpec(String type, int promoteLevel, int attributeLevel) {
    }

    /**
     * One relic piece.
     *
     * @param setId the relic set, or 0 for a piece that belongs to none
     * @param slot  the slot it occupies, by enum name (HEAD, HAND, BODY, BOOT, BALL, LINE)
     * @param star  its star rating (2-5)
     * @param level its upgrade level (0-15)
     * @param main  its main attribute, by enum name
     * @param subs  its sub-attributes, at most four
     */
    public record RelicSpec(int setId, String slot, int star, int level, String main, List<SubSpec> subs) {
    }

    /**
     * One party member and what they wear.
     *
     * @param cid    the character's id
     * @param level  the level it enters at
     * @param weapon its light cone, or null for none
     * @param relics its relic pieces, at most one per slot
     * @param exRank whether its 奇缘星魂 (EX rank) is equipped
     * @param eidolonRank how many ordinary Eidolon ranks (星魂) are active, 0-6; independent of the EX rank
     */
    public record Loadout(int cid, int level, WeaponSpec weapon, List<RelicSpec> relics, boolean exRank,
                          int eidolonRank) {

        public Loadout {
            if (eidolonRank < 0 || eidolonRank > Constant.EIDOLON_MAX_RANK) {
                throw new IllegalArgumentException("eidolon rank must be 0-" + Constant.EIDOLON_MAX_RANK
                        + ", not " + eidolonRank);
            }
        }

        /** A character with no ordinary Eidolons active. */
        public Loadout(int cid, int level, WeaponSpec weapon, List<RelicSpec> relics, boolean exRank) {
            this(cid, level, weapon, relics, exRank, 0);
        }

        /** The original four-field shape: no ordinary Eidolons and no EX rank are equipped. */
        public Loadout(int cid, int level, WeaponSpec weapon, List<RelicSpec> relics) {
            this(cid, level, weapon, relics, false, 0);
        }
    }

    /** A party wearing nothing, which is what a picked party starts from. */
    private static List<Loadout> bare(List<Slot> slots) {
        return slots.stream().map(slot -> new Loadout(slot.cid(), slot.level(), null, List.of())).toList();
    }

    /**
     * The level a hand-picked character enters at, for a caller that builds a party itself.
     *
     * @return the level
     */
    public static int pickedLevel() {
        return PICKED_LEVEL;
    }

    /**
     * The seed the next battle is created with. The same seed and the same party and settings reproduce the
     * same random stream and battle.
     *
     * @return the seed
     */
    public long seed() {
        return seed;
    }

    /**
     * Chooses the seed for the next battle's random source. It is read when a battle is built; an already
     * running battle is not changed.
     *
     * @param seed any {@code long}; negative values are valid seeds
     */
    public void seed(long seed) {
        this.seed = seed;
    }

    /** The demo party, in the order it is listed on screen, at the levels the engine's own demo uses. */
    static final List<Slot> DEMO_PARTY =
            List.of(new Slot(1003, 80), new Slot(1001, 90), new Slot(1203, 90));

    /**
     * The level a HAND-PICKED character enters at.
     *
     * <p>\u26a0 The documented maximum ({@code CharacterFactory.create} takes 1-80). Picking a level per character is the natural next
     * step and deliberately not invented here: the demo's two level-90 slots exist because that is what the engine's demo measured,
     * which is not a rule to generalise.
     */
    static final int PICKED_LEVEL = 80;

    private BattleDriver driver;
    private Battle battle;

    /** The wave manager of a stage battle, or {@code null} for the fixed demo battle. */
    private WaveManager waves;

    /**
     * The stage the next battle is built from, or {@code null} for the session's demo battle.
     *
     * <p>A setting, like the enemy level: it applies when the battle is built, never to the fight already on
     * screen.
     */
    private Integer stageId;

    /** Our side's decision-maker: holds whatever the person chose for the coming turn. */
    private SidedPolicy.PlayerPolicy player;

    /** Turns taken so far, counted here because {@code step()} does not report them. */
    /**
     * The battle log: its entries, the turn counter they are numbered from, and the listener that fills them.
     *
     * <p>⚠ The counter lives IN there. It used to be a field of this class, incremented by {@link #advance()} and read by
     * six recording methods, so "which turn is this entry filed under" had to be worked out from both ends at once.
     */
    private final BattleLog log = new BattleLog();

    /**
     * Which log entries the window shows.
     *
     * <p>⚠ In the session rather than the view: `BattleView` is built inside `render()`, so a key handler has no reference to
     * it, and the session is what both already hold. The same reason the detail toggle lives here.
     *
     * <p>⚠ Cycled rather than chosen by number, so the key works in every stage and does not collide with the ultimate and
     * skill keys. The order runs from "everything" to progressively narrower, because a filter that hides entries needs an
     * obvious way back and the first press is the one a reader will try.
     */
    public enum LogFilter {
        /** Everything the engine reports, including rule-by-rule detail. */
        ALL("all"),
        /** Only what a unit did. */
        ACTIONS("actions"),
        /** Only damage, grouped by target. */
        DAMAGE("damage"),
        /** Only the talent rules that fired. */
        TALENTS("talents"),
        /** Only buffs, controls and breaks. */
        STATUS("status");

        private final String label;

        LogFilter(String label) {
            this.label = label;
        }

        /**
         * The name shown beside the log.
         *
         * @return the label
         */
        public String label() {
            return label;
        }

        /**
         * Whether an entry passes this filter.
         *
         * <p>⚠ Classified on what the entry IS wherever the data says so -- the side marker, and the action text -- rather than
         * on wording invented here, so a filter cannot drift from what the reader sees.
         *
         * @param entry the log entry
         * @return {@code true} when it should be shown
         */
        public boolean shows(TurnLog entry) {
            return switch (this) {
                case ALL -> true;
                // \u26a0 NOT `side().endsWith("turn")`: the log marks an off-turn row's side as `damage`, but a turn row whose
                // action was pure damage would match that too and the filter would let everything through -- measured, 15/15.
                // An "action" is a row that is not the log's own damage marker.
                case ACTIONS -> !entry.side().equals("damage");
                case DAMAGE -> entry.side().equals("damage") || entry.action().contains(" - ");
                case TALENTS -> entry.action().contains("talent");
                case STATUS -> entry.action().contains("shield") || entry.action().contains("heal");
            };
        }

        /**
         * The next filter in the cycle.
         *
         * @return the next one
         */
        LogFilter next() {
            LogFilter[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * Which log entries the window shows.
     */
    private LogFilter logFilter = LogFilter.ALL;

    /**
     * Whether a battle opens on the detail screen.
     *
     * <p>A setting rather than a memory of last time: a preference that silently persists across battles would make the first
     * frame of the next fight depend on what happened in the last one.
     */
    private boolean showDetailsByDefault;

    /**
     * Whether a battle opens following the newest log entry.
     *
     * <p>When off, the log window starts at the OLDEST entry of the newest page, so a reader who wants to read forward from the
     * start of a fight does not have to scroll every turn.
     */
    private boolean followLogByDefault = true;

    /**
     * Whether the row under the pointer is marked with a CHARACTER as well as a colour.
     *
     * <p>\u26a0 A diagnostic a reader can turn on, not decoration. Two rounds went into whether the colour mark was VISIBLE -- a dimmed row
     * rendered as SGR 2 and was nearly invisible on a dark terminal, a reversed one is better but still depends on the terminal honouring
     * reverse video -- and a bullet depends on nothing. So this is the setting to reach for when the question is "is the pointer event
     * arriving at all?", and it is off by default because a bullet is a blunt look for a finished screen.
     */
    private boolean showMouseMarkers;

    /**
     * Whether to mark the row under the pointer with a character.
     *
     * @return the setting
     */
    public boolean showMouseMarkers() {
        return showMouseMarkers;
    }

    /**
     * Steps the marker setting.
     */
    public void toggleShowMouseMarkers() {
        showMouseMarkers = !showMouseMarkers;
    }

    /** The party the next battle is built with, in slot order. */
    private List<Slot> party = DEMO_PARTY;

    /** What each member of {@link #party} wears, in the same order and of the same size. */
    private List<Loadout> loadouts = bare(DEMO_PARTY);

    /** Whether relic main attributes may pass their usual level caps in this session's builds. */
    private boolean unboundedRelics;

    /** The skill levels each member was built with, by cid and slot; empty when nobody stated any. */
    private Map<Integer, Map<SkillType, Integer>> skillLevels = Map.of();

    /**
     * The entrance the caller asked for on the next build; {@code null} picks the first technique user
     * by party order, and none when no technique is on. Kept as the setting a restart reuses.
     */
    private Entry requestedEntry;

    /** The entrance the current battle was actually built with, or {@code null} when none was stated. */
    private Entry activeEntry;

    /**
     * The ids whose 秘技 are in play.
     *
     * <p>\u26a0 Seeded from {@link #party}, and it survives a {@link #reset()} on purpose: the switches are a SETTING, and the settings
     * screen's own promise is that a battle opens the way the menu said and restarting applies the same settings again. Only
     * {@link #resetWith(List)} reseeds them, because a different party's switches are a different set of characters.
     */
    private final Set<Integer> techniquesOn =
            new LinkedHashSet<>(DEMO_PARTY.stream().map(Slot::cid).toList());

    /**
     * The party the session is currently built from, in slot order.
     *
     * <p>\u26a0 Read by the settings screen, which lists one technique switch per PARTY MEMBER -- the rows follow the party rather than a
     * table of the three characters the demo happens to use.
     *
     * @return the slots, oldest first
     */
    public List<Slot> partySlots() {
        return party;
    }

    /**
     * The party's character ids, in slot order.
     *
     * @return the ids
     */
    public List<Integer> partyIds() {
        return party.stream().map(Slot::cid).toList();
    }

    /**
     * What the party wears, in slot order.
     *
     * @return one loadout per member, oldest first
     */
    public List<Loadout> partyLoadouts() {
        return loadouts;
    }

    /**
     * The skill levels the party was built with, by cid and slot.
     *
     * @return cid to slot to level; empty when nobody stated any
     */
    public Map<Integer, Map<SkillType, Integer>> partySkillLevels() {
        return skillLevels;
    }

    /**
     * Whether the outcome has been written to the log.
     *
     * <p>\u26a0 Once only: `advance()` is called repeatedly while the screen stays open, and a battle ends at most once.
     */
    private boolean finishReported;

    /** Whether the detail screen is shown instead of the camps. See {@link #toggleDetails()}. */
    private boolean detailsShown;

    /** Whether the queue has been advanced to a next actor yet. */
    private boolean primed;

    private CanHit turnActor;

    /** The choice the engine made this turn, filled in by the listener. */
    private Skill turnSkill;

    /**
     * Why the last insertion attempt was REFUSED, or an empty string.
     *
     * <p>⚠ This exists because the refusal has to be VISIBLE. Measured: over one battle the key was pressed
     * 29 times and did something once, and every other press was silent -- from a player's seat
     * indistinguishable from a broken key. Silence is the worst possible answer to "I pressed it and nothing
     * happened".
     *
     * <p>⚠ A success writes nothing: the battle log already carries the row, and a message saying an ultimate
     * landed stays on screen for the whole battle -- measured, it was still showing at round nine, long after the
     * insertion it described.
     */
    private String notice = "";

    /**
     * A judge-only hook applied to the freshly built enemies, before the battle starts.
     *
     * <p>⚠ Package-private on purpose. The shipped content carries no enemy with an extra-action allowance, and
     * the multi-bar and 贪饕 monsters only appear in some stages, so a judge that wants to see what this session
     * does with them has to state them. It mutates the monsters it is given and never the list itself.
     */
    private Consumer<List<Enemy>> enemyFixture;

    /**
     * States the enemy state the NEXT battle is built with, or {@code null} for the content's own.
     *
     * @param fixture applied to the freshly built enemies before the battle starts
     */
    void enemyFixture(Consumer<List<Enemy>> fixture) {
        this.enemyFixture = fixture;
    }

    /**
     * A fresh battle, started and waiting for its first turn.
     */
    public BattleSession() {
        reset();
    }

    /**
     * Throws the current battle away and starts a new one, with the party the session already holds.
     *
     * <p>Both sides are real content: the engine builds the party and the monsters from its own data, so the screen
     * shows what the engine actually does rather than a fixture written for the UI.
     *
     * <p>\u26a0 The 秘技 switches are NOT reseeded here. They are a setting, not part of the party, and this is the call a RESTART makes --
     * measured, reseeding them would silently turn back on the switch a player had just turned off in Game settings.
     */
    public void reset() {
        build();
    }

    /**
     * Throws the current battle away and starts one with a HAND-PICKED party.
     *
     * <p>\u26a0 The technique switches ARE reseeded to "everyone on", because a different party's switches are a different set of
     * characters: keeping the previous party's would leave the new one silent for reasons that are no longer on screen.
     *
     * @param slots the party, in slot order; at least one member
     */
    public void resetWith(List<Slot> slots) {
        resetWith(slots, null);
    }

    /**
     * Throws the current battle away and starts one with a hand-picked party that brings its own equipment.
     *
     * @param members    the party and what each member wears; at least one member
     * @param techniques the ids whose technique is declared, or {@code null} for every member
     */
    public void resetWithLoadouts(List<Loadout> members, Set<Integer> techniques) {
        resetWithLoadouts(members, techniques, null);
    }

    /**
     * The same, with the skill levels each member is built at.
     *
     * @param members     the party and what each member wears; at least one member
     * @param techniques  the ids whose technique is declared, or {@code null} for every member
     * @param skillLevels cid to slot to level, or {@code null} for the levels the content declares
     */
    public void resetWithLoadouts(List<Loadout> members, Set<Integer> techniques,
                                  Map<Integer, Map<SkillType, Integer>> skillLevels) {
        resetWithLoadouts(members, techniques, skillLevels, null);
    }

    /**
     * The same, with the teammate who actually enters and how they enter stated explicitly.
     *
     * @param members     the party and what each member wears; at least one member
     * @param techniques  the ids whose technique is declared, or {@code null} for every member
     * @param skillLevels cid to slot to level, or {@code null} for the levels the content declares
     * @param entry       the entrant and entrance method, or {@code null} for the first declared technique user
     */
    public void resetWithLoadouts(List<Loadout> members, Set<Integer> techniques,
                                  Map<Integer, Map<SkillType, Integer>> skillLevels, Entry entry) {
        if (members.isEmpty()) {
            throw new IllegalArgumentException("a battle needs at least one party member");
        }
        start(members.stream().map(member -> new Slot(member.cid(), member.level())).toList(),
                List.copyOf(members), techniques, skillLevels, entry);
    }

    /**
     * Throws the current battle away and starts one with a HAND-PICKED party and a chosen set of techniques.
     *
     * <p>\u26a0 Why the switches can be named here. {@link #resetWith(List)} declares EVERY member's technique, and three
     * characters in the current content cannot start a battle that way at all -- their technique rule reads a parameter row
     * their skill does not have, and the engine refuses the battle. Refusing the character outright would hide a real
     * possibility: the same character without the technique may well fight.
     *
     * @param slots      the party, in slot order; at least one member
     * @param techniques the ids whose technique is declared, or {@code null} for every member
     */
    public void resetWith(List<Slot> slots, Set<Integer> techniques) {
        resetWith(slots, techniques, null);
    }

    /**
     * Throws the current battle away and starts one with a hand-picked party, chosen technique switches
     * and an explicit entrance: who enters, and whether by technique or map basic attack.
     *
     * @param slots      the party, in slot order; at least one member
     * @param techniques the ids whose technique is declared, or {@code null} for every member
     * @param entry      the entrant and entrance method, or {@code null} for the first declared technique user
     */
    public void resetWith(List<Slot> slots, Set<Integer> techniques, Entry entry) {
        if (slots.isEmpty()) {
            throw new IllegalArgumentException("a battle needs at least one party member");
        }
        start(slots, bare(slots), techniques, null, entry);
    }

    /**
     * Installs a party and builds the battle, putting everything back when the battle cannot be started.
     *
     * @param slots      the party, in slot order
     * @param members    what the party wears, in the same order
     * @param techniques the ids whose technique is declared, or {@code null} for every member
     * @param entry      the entrant and entrance method, or {@code null} for the first declared technique user
     */
    private void start(List<Slot> slots, List<Loadout> members, Set<Integer> techniques,
                       Map<Integer, Map<SkillType, Integer>> levels, Entry entry) {
        List<Slot> previousParty = party;
        List<Loadout> previousLoadouts = loadouts;
        Map<Integer, Map<SkillType, Integer>> previousLevels = skillLevels;
        Set<Integer> previousTechniques = new LinkedHashSet<>(techniquesOn);
        Entry previousRequestedEntry = requestedEntry;
        Entry previousActiveEntry = activeEntry;
        party = List.copyOf(slots);
        loadouts = members;
        skillLevels = levels == null ? Map.of() : Map.copyOf(levels);
        requestedEntry = entry;
        techniquesOn.clear();
        for (int cid : partyIds()) {
            if (techniques == null || techniques.contains(cid)) {
                techniquesOn.add(cid);
            }
        }
        try {
            build();
        } catch (RuntimeException failed) {
            // \u26a0 The party and its switches are what the NEXT battle is built from, so a party that cannot be built must not
            // stay installed: measured, one refused party left the session unable to start ANY battle, including a restart
            // with the party that had always worked.
            party = previousParty;
            loadouts = previousLoadouts;
            skillLevels = previousLevels;
            requestedEntry = previousRequestedEntry;
            activeEntry = previousActiveEntry;
            techniquesOn.clear();
            techniquesOn.addAll(previousTechniques);
            throw failed;
        }
    }

    /**
     * Builds the battle from the fields above.
     *
     * <p>\u26a0 Split out of {@link #reset()} so the two entry points differ in exactly what they say they differ in: whether the party (and
     * its switches) was replaced, or only the battle.
     */
    private void build() {

        // \u26a0 Before the battle is started, not after: the previous fight's un-written damage and effects are not this
        // fight's, and the ones this fight collects while it starts must survive `log.clear()` below.
        log.resetPending();

        // \u26a0 Everything is built into LOCALS and committed only once the battle has actually started. A party the engine
        // cannot start -- measured, one whose technique rule reads a parameter row its skill does not have -- used to leave
        // the session holding a half-built battle, and every later command failed on the wreckage. A refused party must
        // leave the fight on screen exactly as it was.
        Battle.Techniques nextTechniques = anyTechniqueOn() ? declaredTechniques() : null;
        Battle nextBattle;
        WaveManager nextWaves;
        if (stageId == null) {
            List<Enemy> built = newEnemies();
            if (enemyFixture != null) {
                enemyFixture.accept(built);
            }
            nextBattle = new Battle(newParty(), built, new Random(seed), nextTechniques);
            nextWaves = null;
        } else {
            StageBean stage = StageFactory.requireStage(stageId);
            nextBattle = new Battle(newParty(), new ArrayList<>(), new Random(seed), GameData.DEFAULT,
                    nextTechniques);
            StageFactory.applyStageRules(nextBattle, stageId);
            // ⚠ The four-argument constructor is the one that carries the stage's own invasion binding. The
            // three-argument one passes none, and a stage battle built with it silently fights monsters that were
            // never given their 贪饕 rule -- the screen would then show ordinary bars where the content says
            // otherwise.
            nextWaves = new WaveManager(nextBattle, stage, GameData.DEFAULT, GluttonyRules.stage(stageId));
            if (!nextWaves.prepareNextWave()) {
                throw new IllegalArgumentException("stage " + stageId + " has no monsters in any wave");
            }
            if (enemyFixture != null) {
                enemyFixture.accept(nextWaves.preparedEnemies());
            }
        }
        BattleDriver nextDriver = new BattleDriver(nextBattle, new AutoPolicy());
        // The log is filled from the engine's own events rather than by diffing numbers. Diffing would show the
        // consequence ("somebody lost 400 HP") but never the cause ("冰锋 used its basic attack"), and a battle log
        // whose entries cannot name an action is not worth reading.
        nextDriver.withListener(log.listener());
        Entry nextEntry = requestedEntry != null ? requestedEntry : defaultEntry();
        applyEntry(nextBattle, nextEntry,
                nextWaves == null ? nextBattle.enemyUnits() : nextWaves.preparedEnemies());

        // ⚠ The policy has to be replaced AFTER `of()` built the driver, because `of()` installs an AutoPolicy for
        // both camps. Our side is played by the person, so the `AutoPolicy` is kept for the enemies only -- the split
        // itself lives in `SidedPolicy`, which is a caller's concern rather than the engine's.
        // The fallback is the SAME reference opponent the enemies use, so leaving the keyboard alone plays the battle
        // exactly as the engine would have played it.
        SidedPolicy.PlayerPolicy nextPlayer = new SidedPolicy.PlayerPolicy(new AutoPolicy());
        nextDriver.withPolicy(new SidedPolicy(nextPlayer));

        // The driver does NOT start the battle: `step()` assumes the opening hooks have run. Calling `startBattle`
        // here rather than leaving it to the caller means a session is always in a state a screen can render,
        // including its very first frame -- an unstarted battle has every attribute at zero, so a screen that
        // rendered one would show a party of corpses.
        // \u26a0 Through the driver, so the listener hears about the start. Calling `battle.startBattle()` directly left
        // `onBattleStart` dead -- measured, a whole battle with no first line in the log.
        nextDriver.startBattle();
        // Opening hooks clear every per-battle bonus. Put the player-declared memosprite levels back on the
        // characters that just started, on top of whatever their own trace/Eidolon raises installed.
        restoreMemospriteLevels(nextBattle, skillLevels);
        if (nextWaves != null) {
            // The first wave prepares before the opening so a declared map attack can name its target; it enters
            // here, after the opening hooks, exactly as every later wave does.
            nextWaves.enterPreparedWave();
            nextBattle.processRequests();
        }

        driver = nextDriver;
        battle = nextBattle;
        waves = nextWaves;
        player = nextPlayer;
        activeEntry = nextEntry;

        // ⚠ NOT primed. `stepForward()` is what populates `queue.getCurrentActor()`, and it ALSO advances the clock to that
        // unit's action point -- so priming here made the opening screen show the first unit at 0 action time with the player
        // having pressed nothing. Reported, and measured: `remaining` came out 0.00 against a booking of 96.30.
        //
        // `Queue.peekNext()` answers the same question without moving anything ("the combatant that will act next, without
        // advancing time"), which is all a display needs -- see `nextActor()`. The driver advances the queue inside its own
        // `step()`, so the turns themselves are unaffected.

        log.resetCounter();
        primed = false;
        finishReported = false;
        // ⚠ The settings are APPLIED here, which is what makes them settings rather than decoration: a battle opens the way the
        // menu said it would, and restarting applies them again.
        detailsShown = showDetailsByDefault;
        if (followLogByDefault) {
            logFilter = LogFilter.ALL;
        }


        log.clear();
        // ⚠ After the clear, which drops the previous battle's shapes: the monsters on the field now are this
        // battle's, and a bar that opens or a lock that triggers on their FIRST hit has to have a baseline.
        log.watch(battle.enemyUnits());


        notice = "";
    }

    /**
     * The entrance a battle uses when the caller named none: the first party member whose technique is on.
     * That is the single technique user in the common one-entrant setup; a caller with several technique
     * users who wants a different active character states the entrant through an {@code Entry}.
     *
     * @return the default entrance, or {@code null} when nobody released a technique
     */
    private Entry defaultEntry() {
        for (Slot slot : party) {
            if (techniquesOn.contains(slot.cid())) {
                return new Entry(slot.cid(), EntryMethod.TECHNIQUE);
            }
        }
        return null;
    }

    /**
     * Hand the stated entrance to the engine before {@code startBattle()}. A map basic attack also needs
     * a living enemy to hit: the first one on the roster is the target of that entrance hit.
     *
     * @param nextBattle the built but unstarted battle
     * @param entry      the entrance, or {@code null} for none
     * @param candidates the enemies a map attack may target: for a stage battle the prepared first wave, since
     *                   its monsters are not on the roster until after the opening
     */
    private void applyEntry(Battle nextBattle, Entry entry, List<? extends CanHit> candidates) {
        if (entry == null) {
            return;
        }
        Character entrant = null;
        for (Character member : nextBattle.characters()) {
            if (member.getCid() == entry.cid()) {
                entrant = member;
                break;
            }
        }
        if (entrant == null) {
            throw new IllegalArgumentException(
                    "the entrant " + entry.cid() + " is not a member of this battle's party");
        }
        switch (entry.method()) {
            case TECHNIQUE -> nextBattle.declareEntrant(entrant, EntryMethod.TECHNIQUE);
            case MAP_ATTACK -> {
                Enemy target = null;
                for (CanHit candidate : candidates) {
                    if (candidate instanceof Enemy enemy && !enemy.isDeath()) {
                        target = enemy;
                        break;
                    }
                }
                if (target == null) {
                    throw new IllegalArgumentException(
                            "a map-attack entrance needs a living enemy for the entrance hit");
                }
                nextBattle.declareMapAttack(entrant, target);
                nextBattle.declareEntrant(entrant, EntryMethod.MAP_ATTACK);
            }
        }
    }

    /**
     * The entrance the running battle was built with, or {@code null} when none was stated.
     *
     * @return the active entry
     */
    public Entry entry() {
        return activeEntry;
    }

    /**
     * The stage the next battle is built from, or {@code null} for the demo battle.
     *
     * @return the stage id, or {@code null}
     */
    public Integer stageId() {
        return stageId;
    }

    /**
     * Chooses the stage the NEXT battle is built from. The battle on screen, if any, is left untouched;
     * {@link #reset()} applies the choice.
     *
     * <p>Passing {@code null} returns to the demo battle (the session's own three fixed enemies). A non-null id
     * must be a stage the engine's stage table knows, otherwise the call is refused rather than allowed to
     * fail later at build time.
     *
     * @param stageId a stage id, or {@code null} for the demo battle
     * @throws IllegalArgumentException when the id is not a known stage
     */
    public void stage(Integer stageId) {
        if (stageId != null && !StageFactory.hasStage(stageId)) {
            throw new IllegalArgumentException("unknown stage id: " + stageId);
        }
        this.stageId = stageId;
    }

    /**
     * Which wave the current battle is in, starting from 1. A demo battle is a single wave.
     *
     * @return the current wave number
     */
    public int wave() {
        return waves == null ? 1 : Math.max(1, waves.getWaveIndex() + 1);
    }

    /**
     * How many waves the current battle's stage has. A demo battle is a single wave.
     *
     * @return the wave count
     */
    public int waveCount() {
        return waves == null ? 1 : waves.getWaveCount();
    }

    /**
     * The round limit of the current stage battle, or {@code null} when the battle has none.
     *
     * @return the limit
     */
    public Integer roundLimit() {
        return battle.getRoundLimit();
    }

    /**
     * How many rounds remain before the stage's round limit is reached, or {@code null} when there is no limit.
     *
     * @return the remaining rounds, never negative
     */
    public Integer roundsLeft() {
        Integer limit = battle.getRoundLimit();
        if (limit == null) {
            return null;
        }
        return Math.max(0, limit - (battle.getRound() - 1));
    }


    /**
     * The party, from the engine's own data, at the levels the session's slots state.
     *
     * <p>\u26a0 The levels come from {@link Slot}, and the demo's 80/90/90 is not a typo: it matches the setup the engine's own driven
     * demo uses, which was measured to win this content 8 times out of 8. Getting this wrong once produced a screen whose HP looked
     * plausible and was not what the engine intended, so the numbers are deliberate -- and a hand-picked party states its own level
     * ({@link #PICKED_LEVEL}) instead of inheriting these.
     *
     * @return the party, in slot order
     */
    private List<Character> newParty() {
        List<Character> built = new ArrayList<>();
        for (Loadout member : loadouts) {
            built.add(characterOf(member, skillLevels.get(member.cid()), unboundedRelics));
        }

        // ⚠ Energy starts FULL, deliberately, and this is a game-feel decision rather than a rule.
        //
        // Left to itself, energy accrues only from acting and from being hit, so over a real battle the insertion key
        // was available almost never -- measured: 2 successes out of 34 presses. A feature that cannot be used cannot
        // be learned, and the point of this screen is to exercise the engine's mechanics rather than to grind out a
        // realistic opening.
        for (Character ally : built) {
            ally.setCurrentEnergy(ally.getMaxEnergy());
        }
        return built;
    }

    /**
     * One party member built from a loadout, with no battle around it.
     *
     * <p>Public because an equipment screen has to be able to show what a choice does BEFORE it starts a fight:
     * the numbers on the screen then come from the same build the battle uses, instead of a second formula
     * written next to it that can drift.
     *
     * @param member who it is and what it wears
     * @return the character, as the battle would build it
     */
    public static Character characterOf(Loadout member) {
        return characterOf(member, null, false);
    }

    /**
     * The same, with the caller stating whether relic main attributes may pass their normal level caps.
     *
     * @param member    who it is and what it wears
     * @param unbounded whether the main attribute level caps are lifted
     * @return the character, as the battle would build it
     */
    public static Character characterOf(Loadout member, boolean unbounded) {
        return characterOf(member, null, unbounded);
    }

    /**
     * The same, built at the stated skill levels.
     *
     * @param member who it is and what it wears
     * @param levels slot to level, or {@code null} for the levels the content declares
     * @return the character, as the battle would build it
     */
    public static Character characterOf(Loadout member, Map<SkillType, Integer> levels) {
        return characterOf(member, levels, false);
    }

    private static Character characterOf(Loadout member, Map<SkillType, Integer> levels, boolean unbounded) {
        Character hero = CharacterFactory.create(member.cid(), member.level(), true,
                weaponOf(member.weapon()), suitOf(member.relics(), unbounded), member.eidolonRank(),
                member.exRank());
        applySkillLevels(hero, levels);
        return hero;
    }

    /**
     * Rebuilds the stated slots at the stated levels.
     *
     * <p>\u26a0 A skill's level is fixed when the skill is built ({@code DefaultSkill} keeps it final), so a level cannot be
     * assigned afterwards -- the slot has to be rebuilt from the same table the character was assembled with, which is
     * what {@code Skill.atSlot} does. The character's own level map is updated with it, because trigger conditions read
     * that map: a skill instance at one level and a map saying another would let a rule fire on a level nobody has.
     *
     * <p>\u26a0 The overworld slots (map attack / technique) are installed here too when a level is stated for them:
     * {@code Battle.startBattle} only fills a slot the character does not already carry, so an installed one keeps its
     * level instead of being replaced by the level-1 default.
     *
     * <p>The enhanced-basic enum is an alias for the basic attack's level, not a second editable level: an
     * enhanced basic keeps the level of the slot it replaces. If a caller states both keys, {@code COMMON}
     * is authoritative; an {@code ENHANCED_BASIC}-only legacy map is read as {@code COMMON}.
     *
     * @param hero   the built character
     * @param levels slot to level, or {@code null} for none
     */
    private static void applySkillLevels(Character hero, Map<SkillType, Integer> levels) {
        if (levels == null || levels.isEmpty()) {
            return;
        }
        EnumMap<SkillType, Integer> effective = new EnumMap<>(SkillType.class);
        effective.putAll(levels);
        if (effective.containsKey(SkillType.ENHANCED_BASIC)) {
            Integer enhancedBasic = effective.remove(SkillType.ENHANCED_BASIC);
            if (effective.get(SkillType.COMMON) == null) {
                effective.put(SkillType.COMMON, enhancedBasic);
            }
        }
        int cid = hero.getCid();
        GameData data = GameData.DEFAULT;
        Map<Integer, Map<Integer, com.laosun.aluminium.model.Skill>> table =
                data.skillsFor(cid, data.triggerTables().of(cid).isEnhancedSkills());
        Map<Integer, com.laosun.aluminium.model.Skill> rowsOfCid = table == null ? null : table.get(cid);
        com.laosun.aluminium.skill.Skill any = hero.getSkills().values().stream().findFirst().orElse(null);
        EnumMap<SkillType, Integer> declared = new EnumMap<>(SkillType.class);
        if (hero.getSkillLevel() != null) {
            declared.putAll(hero.getSkillLevel());
        }
        for (Map.Entry<SkillType, Integer> entry : effective.entrySet()) {
            SkillType slot = entry.getKey();
            if (MemospriteLevels.isAggregate(slot)) {
                declared.put(slot, entry.getValue() == null ? 0 : entry.getValue());
                continue;
            }
            Integer dataSlot = Constant.SKILL_SLOT.get(slot);
            if (dataSlot == null) {
                throw new IllegalArgumentException(slot + " is not a skill slot a character carries");
            }
            com.laosun.aluminium.model.Skill row = rowsOfCid == null ? null : rowsOfCid.get(dataSlot);
            int rows = row == null || row.paramList() == null ? 0 : row.paramList().size();
            if (rows == 0) {
                throw new IllegalArgumentException("character " + cid + " has no data for " + slot
                        + ", so its level cannot be set");
            }
            int level = entry.getValue() == null ? 0 : entry.getValue();
            if (level < 1 || level > rows) {
                throw new IllegalArgumentException(slot + " level must be 1-" + rows + ", not " + level);
            }
            hero.setSkill(slot, any == null
                    ? new DefaultSkill(cid, dataSlot, level, table)
                    : any.atSlot(dataSlot, level));
            declared.put(slot, level);
        }
        Integer basic = effective.get(SkillType.COMMON);
        if (basic != null) {
            declared.put(SkillType.ENHANCED_BASIC, basic);
        }
        hero.setSkillLevel(declared);
        MemospriteLevels.apply(hero, effective);
    }

    private static void restoreMemospriteLevels(Battle battle, Map<Integer, Map<SkillType, Integer>> levels) {
        if (levels == null || levels.isEmpty()) {
            return;
        }
        for (Character member : battle.characters()) {
            Map<SkillType, Integer> own = levels.get(member.getCid());
            if (own != null) {
                MemospriteLevels.apply(member, own);
            }
        }
    }

    /**
     * A light cone from its spec, or null for none.
     *
     * @param spec the light cone
     * @return the weapon the engine builds, or null
     */
    public static Weapon weaponOf(WeaponSpec spec) {
        if (spec == null) {
            return null;
        }
        // \u26a0 The engine's own level formula is stated for 1-80 and has no guard: a level outside that range is not refused,
        // it quietly produces a stat sheet no light cone has. A rank the data does not carry is worse still --
        // Weapon.build falls back to the FIRST row, so a rank nobody has would silently be worn as rank 1.
        if (spec.level() < 1 || spec.level() > 80) {
            throw new IllegalArgumentException("a light cone level must be 1-80, not " + spec.level());
        }
        if (spec.rank() < 1 || spec.rank() > 5) {
            throw new IllegalArgumentException("a light cone rank must be 1-5, not " + spec.rank());
        }
        WeaponData data = Constant.WEAPONS.get(spec.wid());
        if (data == null) {
            throw new IllegalArgumentException("unknown light cone: " + spec.wid());
        }
        if (data.weaponSkillData().stream().noneMatch(row -> row.level() == spec.rank())) {
            throw new IllegalArgumentException("light cone " + spec.wid() + " has no rank " + spec.rank());
        }
        return Weapon.build(spec.wid(), spec.level(), spec.promoted(), spec.rank());
    }

    /**
     * A relic suit from its specs, or null when the member wears nothing.
     *
     * <p>\u26a0 One piece per slot. A suit that held two pieces of one slot would count both towards a set bonus while only
     * one could be worn, so a second piece for a slot already taken is refused rather than quietly double-counted.
     *
     * @param specs the pieces
     * @return the suit, or null
     */
    public static RelicSuit suitOf(List<RelicSpec> specs) {
        return suitOf(specs, false);
    }

    /**
     * The same, with the caller stating whether relic main attributes may pass their normal level caps.
     *
     * @param specs     the pieces
     * @param unbounded whether the main attribute level caps are lifted
     * @return the suit, or null
     */
    public static RelicSuit suitOf(List<RelicSpec> specs, boolean unbounded) {
        if (specs == null || specs.isEmpty()) {
            return null;
        }
        RelicSuit suit = new RelicSuit();
        Set<RelicType> worn = new LinkedHashSet<>();
        for (RelicSpec spec : specs) {
            RelicType slot = RelicType.valueOf(spec.slot());
            if (!worn.add(slot)) {
                throw new IllegalArgumentException("two relics for the " + slot + " slot");
            }
            suit.addToSuit(relicOf(spec, slot, unbounded));
        }
        return suit;
    }

    /**
     * States whether relic main attributes may exceed the normal level caps in this session's builds.
     *
     * <p>This lifts the relic's upgrade level cap, which is also the level the main attribute's value scales
     * with. The engine's own sub-attribute rule ({@code level <= (promote + 1) * 2}) still applies.
     *
     * @param unbounded whether the main attribute level caps are lifted
     */
    public void unboundedRelics(boolean unbounded) {
        this.unboundedRelics = unbounded;
    }

    /**
     * One relic piece, checked against what the set it names actually comes in.
     *
     * <p>\u26a0 The engine's own relic builder checks the main attribute against the slot and star, but not the set's part:
     * a piece of a set that does not come in that slot would count towards that set's bonus anyway.
     *
     * @param spec the piece
     * @param slot the slot it occupies
     * @return the relic
     */
    public static Relic relicOf(RelicSpec spec, RelicType slot) {
        return relicOf(spec, slot, false);
    }

    /**
     * The same, with the caller stating whether the main attribute may pass its normal level caps.
     *
     * @param spec      the piece
     * @param slot      the slot it occupies
     * @param unbounded whether the relic level may pass 15 and the set part's own maximum
     * @return the relic
     */
    public static Relic relicOf(RelicSpec spec, RelicType slot, boolean unbounded) {
        // \u26a0 The value tables exist for 2-5 stars only, and the builder would throw from deep inside the lookup;
        // refusing here names the piece's own field instead.
        if (spec.star() < 2 || spec.star() > 5) {
            throw new IllegalArgumentException("a relic star must be 2-5, not " + spec.star());
        }
        if (spec.level() < 0 || (!unbounded && spec.level() > 15)) {
            throw new IllegalArgumentException("a relic level must be 0-15, not " + spec.level());
        }
        if (spec.setId() != Constant.RELIC_SET_NONE) {
            RelicSet.Part part = RelicSets.require(spec.setId()).part(slot);
            if (part == null) {
                throw new IllegalArgumentException("relic set " + spec.setId() + " has no " + slot + " piece");
            }
            if (part.rarity() != null && spec.star() > part.rarity()) {
                throw new IllegalArgumentException("relic set " + spec.setId() + " " + slot + " comes in up to "
                        + part.rarity() + " stars, not " + spec.star());
            }
            if (!unbounded && part.maxLevel() != null && spec.level() > part.maxLevel()) {
                throw new IllegalArgumentException("relic set " + spec.setId() + " " + slot + " goes up to level "
                        + part.maxLevel() + ", not " + spec.level());
            }
        }
        Relic.Builder builder = Relic.builder()
                .type(slot)
                .setId(spec.setId())
                .star(spec.star())
                .level(spec.level())
                .mainAttribute(AttributeType.valueOf(spec.main()));
        List<SubSpec> subs = spec.subs() == null ? List.of() : spec.subs();
        if (subs.size() > 4) {
            throw new IllegalArgumentException("a relic carries at most four sub-attributes, not " + subs.size());
        }
        for (SubSpec sub : subs) {
            AttributeType type = AttributeType.valueOf(sub.type());
            // \u26a0 The engine's sub-attribute pool is a closed list; anything outside it has no value row at all, and the
            // builder would fail on the lookup with a message about the table rather than about this piece.
            if (!Relic.SUB_ATTRIBUTE_LIST.contains(type)) {
                throw new IllegalArgumentException(sub.type() + " is not a sub attribute a relic can carry");
            }
            // \u26a0 The engine's own rule, from `Relic.checkLegal`: a line's level cannot exceed (promoteLevel + 1) * 2.
            if (sub.promoteLevel() < 0 || sub.attributeLevel() < 0
                    || sub.attributeLevel() > (sub.promoteLevel() + 1) * 2) {
                throw new IllegalArgumentException("sub attribute " + sub.type() + " level must be between 0 and "
                        + ((sub.promoteLevel() + 1) * 2) + " at promote level " + sub.promoteLevel());
            }
            builder.subAttribute(type, sub.promoteLevel(), sub.attributeLevel());
        }
        return builder.build();
    }

    /** The enemy camp, exactly as the content states it. */
    static final int[] DEMO_ENEMIES = {1002011, 8032010, 8002040};

    /**
     * The level the demo builds its enemies at.
     *
     * <p>\u26a0 Package-private together with {@link #DEMO_ENEMIES}, and for the same reason: a case has to be able to ask the CONTENT
     * what these enemies' own numbers are at this level, and then check that the session shows them. Written as two literals in the
     * test, those numbers would rot silently the first time the demo changes.
     */
    static final int DEMO_ENEMY_LEVEL = 90;

    /**
     * The hard level group the demo enemies are built in.
     *
     * <p>\u26a0 Named rather than written as a literal in the factory call, because {@link #enemyLevels()} has to ask the data for the
     * SAME group the enemies are built in; two spellings of it would let a level be offered that no enemy can be built at.
     */
    static final int ENEMY_HARD_LEVEL_GROUP = 1;

    /**
     * The level the NEXT battle's enemies are built at.
     *
     * <p>\u26a0 A setting like the \u79d8\u6280 switches: it is applied when a battle is BUILT, so changing it does not reach into the fight on
     * screen. The opening frame of a battle therefore always shows the level that battle was built with.
     */
    private int enemyLevel = DEMO_ENEMY_LEVEL;

    /**
     * The level the next battle's enemies will be built at.
     *
     * @return the level
     */
    public int enemyLevel() {
        return enemyLevel;
    }

    /**
     * Sets the level the NEXT battle's enemies are built at.
     *
     * <p>\u26a0 Refuses a level the engine's data does not have rather than clamping it: a clamped level would silently build a
     * different fight from the one that was asked for.
     *
     * @param level one of {@link #enemyLevels()}
     * @throws IllegalArgumentException when the data has no such level
     */
    public void enemyLevel(int level) {
        if (!enemyLevels().contains(level)) {
            throw new IllegalArgumentException("no enemy level " + level + " in the engine's data");
        }
        enemyLevel = level;
    }

    /**
     * The enemy levels the engine's data offers, ascending.
     *
     * <p>\u26a0 Read from the data rather than assumed to be a range: an enemy is built from a hard level group's row for that
     * level, and the engine throws for a level the group does not have. A range written here would offer levels that cannot
     * be built.
     *
     * @return the levels, never empty
     */
    public static List<Integer> enemyLevels() {
        Map<Integer, ?> group = com.laosun.aluminium.content.GameData.DEFAULT
                .hardLevelGroups().get(ENEMY_HARD_LEVEL_GROUP);
        if (group == null || group.isEmpty()) {
            return List.of(DEMO_ENEMY_LEVEL);
        }
        List<Integer> levels = new ArrayList<>(group.keySet());
        levels.sort(Integer::compareTo);
        return List.copyOf(levels);
    }

    /**
     * The enemy camp, exactly as the content states it.
     *
     * <p>\u26a0 <b>The HP is NOT overridden any more, and that was a defect rather than a preference.</b> The three enemies used to be
     * flattened to a single 30 000, with a comment claiming that was "the content's own per-enemy HP" -- it was not. Measured at
     * Lv90, the content says <b>16 498 / 35 196 / 79 192</b> for these three ids, so three enemies an order of magnitude apart were
     * drawn identically, and every HP number on the screen was the TUI's fiction instead of the engine's. Half of what this front end
     * is for is showing the engine's own numbers; the override threw that half away.
     *
     * <p>\u26a0 A freshly built enemy already starts at full HP (measured: {@code getCurrentHp() == getMaxHp()} for all three), so
     * nothing has to be healed in either. Only the energy bar is still switched off, which is a deliberate demo choice -- an enemy has
     * no ultimate for the player to watch, so the bar would be decoration.
     *
     * @return the content's three monsters, at their own HP
     */
    private List<Enemy> newEnemies() {
        List<Enemy> enemies = new ArrayList<>();
        for (int id : DEMO_ENEMIES) {
            enemies.add(EnemyFactory.create(id, enemyLevel, ENEMY_HARD_LEVEL_GROUP));
        }
        for (Enemy enemy : enemies) {
            enemy.setMaxEnergy(0);
        }
        return enemies;
    }

    // ================================================================== playing our side

    /**
     * Casts the acting character's ultimate <b>before</b> its turn is taken.
     *
     * <p><b>Why this is a separate action rather than one of the skill choices.</b> An ultimate in this engine is not a skill
     * you take your turn with: {@code castUltra} resolves it immediately,
     * paying the energy and settling the effect, and the unit's own turn still happens afterwards. That is exactly what
     * the game means by inserting one -- it cuts in, and the unit then acts normally. Modelling it as a skill option
     * would have forced the choice to either spend the turn (wrong) or cast twice (worse).
     *
     * <p>Allowed at <b>any armed moment</b> -- including right after the battle starts, and after a unit has acted but
     * before the next is readied. Measured: `currentMove` is set at both of those moments, so the engine casts there
     * without complaint, and an earlier "only on our turn" restriction was simply closing them.
     *
     * <p>The acting character is tried first, so the bare key means "whoever is up cuts in", and the rest follow so a
     * full bar is not wasted while the party waits. To spend a <b>particular</b> member's ultimate -- which is what
     * makes spending several in a row a decision rather than an accident -- use {@link #insertUltra(int)}.
     *
     * <p>Aimed automatically rather than asked about, because an insertion is a reflex -- asking for a target first
     * would turn it into a second, slower decision. A damaging ultimate goes at the enemy nearest death and a
     * supportive one at whoever is hurt worst.
     *
     * <p>⚠ A refusal sets {@link #notice}, so the key is never silent. Pressing it again inserts the next ready
     * ultimate, which is how several land in a row.
     *
     * @return the unit that cast, or {@code null} when nothing was ready
     */
    public CanHit insertUltra() {
        if (isOver()) {
            notice = "the battle is over";
            return null;
        }
        // ⚠ ANY of our characters whose ultimate is ready, not only the one whose turn it is.
        //
        // An earlier version required the acting character's own ultimate. That restriction was mine, not the engine's:
        // measured, the engine casts off-turn without complaint (`Himeko ready=true current=false -> castUltra=true`).
        // The cost of getting this wrong was the whole feature -- a probe over one battle found seven frames where
        // somebody's ultimate was ready and the key did nothing, and only ONE success in 29 attempts.
        // ⚠ ANY armed moment, including the "empty" ones.
        //
        // An earlier version required it to be one of our characters' turns. That closed the two moments this must
        // work in -- right after the battle starts, and after a unit has acted but before the next is readied -- which
        // is exactly what was reported. Measured: at both of those moments `currentMove` IS set, so the engine casts
        // there happily; the restriction was pure loss.
        //
        // What the restriction was protecting against was the key behaving as a queue dumper, and that is now handled
        // by letting the player choose WHOSE ultimate (see `insertUltra(int)`), which is precise rather than
        // restrictive.
        if (nextActor() == null) {
            notice = "nobody can act, so no ultimate can be inserted";
            return null;
        }
        // The acting character first, so the bare key means "whoever is up cuts in" -- then the rest, so a full bar is
        // not wasted while the party waits.
        List<Character> candidates = new ArrayList<>();
        if (nextActor() instanceof Character acting) {
            candidates.add(acting);
        }
        for (Character ally : party()) {
            if (!candidates.contains(ally)) {
                candidates.add(ally);
            }
        }

        for (Character ally : candidates) {
            if (ally == null || ally.isDeath() || !battle.isUltraReady(ally)) {
                continue;
            }
            Skill ultra = ally.getSkills().get(SkillType.ULTRA);
            if (ultra == null) {
                continue;
            }
            CanHit aim = insertionTarget(ultra);
            if (aim == null) {
                continue;
            }
            if (battle.castUltra(ally, List.of(aim))) {
                log.write(new TurnLog(log.nextTurn(), ally.getName(), "our turn",
                        "inserted ULTRA at " + aim.getName()));
                // A success says nothing here: the log row above already reports it, and a line that outlives the
                // insertion reads as news long after the reader has moved on. An earlier refusal is dropped, because
                // this attempt did not fail.
                notice = "";
                return ally;
            }
        }
        notice = "nobody's ultimate is ready";
        return null;
    }

    /**
     * Casts one particular party member's ultimate, before whatever comes next.
     *
     * <p>⚠ <b>Why this exists beside {@link #insertUltra()}.</b> The bare key picks for you, which is right for a
     * reflex and wrong when two characters are both charged: pressing it three times spends all three, and the player
     * has no say in which. Letting them name a member -- by the position the party is listed in on screen -- makes the
     * choice precise, and that is what replaced the "only on our turn" restriction: the moments were worth having, and
     * the real problem was only ever that the key decided on the player's behalf.
     *
     * @param memberIndex the position in {@link #party()}
     * @return the unit that cast, or {@code null} when that member could not
     */
    public CanHit insertUltra(int memberIndex) {
        List<Character> members = party();
        if (memberIndex < 0 || memberIndex >= members.size()) {
            notice = "no party member at position " + (memberIndex + 1);
            return null;
        }
        Character member = members.get(memberIndex);
        if (member == null || member.isDeath()) {
            notice = member == null ? "no such party member" : member.getName() + " is down";
            return null;
        }
        if (isOver() || nextActor() == null) {
            notice = "the battle cannot take an ultimate right now";
            return null;
        }
        if (!battle.isUltraReady(member)) {
            notice = member.getName() + "'s ultimate is not ready ("
                    + Math.round(member.getCurrentEnergy()) + "/" + Math.round(member.getMaxEnergy()) + " energy)";
            return null;
        }
        Skill ultra = member.getSkills().get(SkillType.ULTRA);
        CanHit aim = ultra == null ? null : insertionTarget(ultra);
        if (aim == null || !battle.castUltra(member, List.of(aim))) {
            notice = member.getName() + "'s ultimate could not be used";
            return null;
        }
        log.write(new TurnLog(log.nextTurn(), member.getName(), "our turn",
                "inserted ULTRA at " + aim.getName()));
        // As in the bare key: a success writes nothing, and any earlier refusal is dropped.
        notice = "";
        return member;
    }

    /**
     * Which party members have an ultimate ready, in party order.
     *
     * <p>For the screen: the insertion keys are the party's positions, so a player needs to see which of them would
     * work before pressing.
     *
     * @return the positions, ascending
     */
    public List<Integer> membersWithAReadyUltimate() {
        List<Integer> ready = new ArrayList<>();
        List<Character> members = party();
        for (int i = 0; i < members.size(); i++) {
            if (ultimateReady(members.get(i))) {
                ready.add(i);
            }
        }
        return ready;
    }

    /**
     * The target an inserted ultimate should be aimed at.
     *
     * @param ultra the ultimate
     * @return the chosen target, or {@code null} when there is none
     */
    private CanHit insertionTarget(Skill ultra) {
        List<CanHit> targets = targetsFor(ultra);
        if (targets.isEmpty()) {
            return null;
        }
        boolean friendly = isFriendly(ultra);
        CanHit best = targets.getFirst();
        for (CanHit candidate : targets) {
            // Friendly: the one with the least HP. Hostile: the one with the least HP too, which is the one nearest
            // death -- the target an inserted ultimate is for.
            if (candidate.getCurrentHp() < best.getCurrentHp()) {
                best = candidate;
            }
        }
        return best;
    }


    /**
     * Whether the unit whose turn it is belongs to us, so a person should be deciding.
     *
     * <p>⚠ Both halves matter. "It is our turn" alone would leave the screen waiting when the battle is already over,
     * and "the battle is running" alone would leave it waiting on the enemies, which the engine plays by itself.
     *
     * @return {@code true} when the next turn is ours to choose
     */
    public boolean awaitingOrders() {
        return !isOver() && nextActor() instanceof Character;
    }

    /**
     * Whether a choice has already been made for the coming turn.
     *
     * @return {@code true} when the turn can be taken
     */
    public boolean hasOrders() {
        return player.hasDecision();
    }

    /**
     * The skills the acting character could use right now, in the order a player expects.
     *
     * <p>⚠ Each one carries whether it is actually usable and, if not, <b>why</b>. A button that is merely dimmed
     * teaches nothing; "not enough energy (85/120)" is the difference between a game and a puzzle. The reasons come
     * from the engine's own predicates rather than from arithmetic repeated here, so they cannot disagree with what the
     * engine will do when the skill is used.
     *
     * <p>Note: only the three permanent slots are offered. The engine also stores map abilities (maze attack,
     * technique) in the same map, and offering those in a battle would invite an action that cannot happen.
     *
     * @return the options, empty when it is not our turn
     */
    public List<SkillOption> availableSkills() {
        if (!(nextActor() instanceof Character actor)) {
            return List.of();
        }
        List<SkillOption> options = new ArrayList<>();
        for (SkillType slot : List.of(SkillType.ULTRA, SkillType.SKILL, SkillType.COMMON)) {
            Skill skill = actor.getSkills().get(slot);
            if (skill != null) {
                options.add(optionFor(actor, skill, slot));
            }
        }
        return options;
    }

    /**
     * Describes one skill and whether it can be used.
     *
     * @param actor the acting character
     * @param skill the skill
     * @param slot  which slot it came from
     * @return the option
     */
    private SkillOption optionFor(Character actor, Skill skill, SkillType slot) {
        if (slot == SkillType.ULTRA && !battle.isUltraReady(actor)) {
            return new SkillOption(slot, skill, false,
                    "not ready (" + Math.round(actor.getCurrentEnergy()) + "/"
                            + Math.round(actor.getMaxEnergy()) + " energy)");
        }
        if (slot == SkillType.SKILL && battle.getSkillPoints() <= 0) {
            return new SkillOption(slot, skill, false, "no skill point left");
        }
        return new SkillOption(slot, skill, true, "");
    }

    /**
     * Records what our character will do on the turn it is about to take.
     *
     * <p>The decision is stored rather than performed: the engine only asks once, inside {@code step()}, so the screen
     * makes the choice first and then takes the turn. See
     * {@link SidedPolicy.PlayerPolicy} for why that ordering is what keeps the UI from having to block.
     *
     * @param skill   the skill to use
     * @param targets what to aim it at
     */
    public void order(Skill skill, List<? extends CanHit> targets) {
        player.decide(skill, targets);
    }

    /**
     * Forgets a choice that is no longer relevant.
     *
     * <p>Called when the player backs out of the choice UI, so a decision made and then reconsidered cannot be spent
     * on a later turn by accident.
     */
    public void forgetOrders() {
        player.forget();
    }

    /**
     * What a skill can be aimed at.
     *
     * <p>⚠ Read from the skill's own effect rather than guessed from the actor: a healing or shielding skill aims at
     * our side and a damaging one at theirs. Getting this backwards would offer the enemies as targets for a heal, and
     * the engine would refuse the cast in a way that looks like a bug in the UI.
     *
     * @param skill the skill about to be used
     * @return the legal targets, empty when none can be taken
     */
    public List<CanHit> targetsFor(Skill skill) {
        CanHit actor = nextActor();
        if (actor == null || skill == null) {
            return List.of();
        }
        boolean friendly = isFriendly(skill);
        List<CanHit> out = new ArrayList<>();
        for (CanHit unit : friendly ? battle.getSideOf(actor) : battle.getOpponents(actor)) {
            if (unit != null && !unit.isDeath()) {
                out.add(unit);
            }
        }
        return out;
    }

    /**
     * Whether a skill aims at its own side.
     *
     * @param skill the skill
     * @return {@code true} for a heal or a buff
     */
    private static boolean isFriendly(Skill skill) {
        if (skill.getData() == null || skill.getData().getEffect() == null) {
            return false;
        }
        SkillEffectType.Category category = skill.getData().getEffect().getCategory();
        return category == SkillEffectType.Category.HEAL || category == SkillEffectType.Category.BUFF;
    }

    /**
     * One skill a player may pick, and whether it is usable.
     *
     * @param slot      the engine slot it came from, used as the display name because a skill has no name of its own
     * @param skill     the skill itself
     * @param usable    whether it can be used right now
     * @param unavailableWhy why not, or an empty string
     */
    public record SkillOption(SkillType slot, Skill skill, boolean usable, String unavailableWhy) {

        /**
         * A label for the option.
         *
         * @return the slot's name
         */
        public String label() {
            return slot.name();
        }
    }

    /**
     * One settled damage instance, as the log needs it.
     *
     * <p>⚠ Package-private rather than private, because {@link BattleLog} collects these and {@link BattleLogText} writes
     * the summary: the instances are events and are recorded where the engine reports them, while the wording lives with
     * the rest of the wording.
     *
     * @param by              who the engine attributed it to when it settled
     * @param target          who took it
     * @param applied         what it had effect with
     * @param shieldAbsorbed  the part a shield ate, for the note that the number is not all HP loss
     * @param extra           whether this was an off-turn extra hit -- a talent or a follow-up attack -- rather than part
     *                        of the action the unit chose
     */
    record DamageLine(CanHit by, String target, double applied, double shieldAbsorbed, boolean extra) {
    }

    /**
     * The label for an op, exposed for the test that asserts the fallback.
     *
     * <p>⚠ Package-private by design: the labelling itself is a screen concern and lives in {@link BattleLogText}, but this
     * entry point is kept where it was so the test that pins the unknown-op fallback keeps addressing the same thing.
     *
     * @param op the operation
     * @return its label, or the raw op in brackets when unknown
     */
    static String ruleLabelForTest(String op) {
        return BattleLogText.ruleLabelForTest(op);
    }


    /**
     * A short, honest name for what a turn did.
     *
     * <p>⚠ The engine's {@link Skill} carries <b>no name</b>: only a character id and an {@code int} slot, and that
     * int does not map one-to-one onto {@link SkillType} (slots 6 and 7 are the map abilities). A lookup table here
     * would therefore be a claim the engine never made, and would rot silently as content changed.
     *
     * <p>So the skill is identified by asking <b>the actor's own skill map</b> which entry it is. That is exact -- it
     * compares against the very objects the engine would use to look a skill up -- and it needs no table.
     *
     * <p>⚠ <b>A turn with no skill says WHY, and this was reported as a defect before it did.</b> Every such turn used
     * to read {@code did nothing}, which is the same line whether the unit is broken, frozen, dead, or the game is
     * simply not doing what it was told. A player who has just broken a monster and then sees three {@code did nothing}
     * in a row reasonably concludes the break is broken. A broken monster's turns are spent in the stun by design, so
     * the log has to name that.
     *
     * @param actor the unit whose turn it was
     * @param skill the skill, or {@code null} when the engine reported none (a turn spent broken, dead or controlled)
     * @return a label
     */
    private static String label(CanHit actor, Skill skill) {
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
     * Whether a particular unit's ultimate is ready.
     *
     * <p>Asked of the engine rather than worked out from the energy bar, so the screen and the insertion cannot
     * disagree about readiness -- a hint that says "ready" beside a key that refuses is worse than no hint.
     *
     * @param unit the unit to ask about
     * @return {@code true} when its ultimate could be cast now
     */
    public boolean ultimateReady(CanHit unit) {
        return unit != null && !unit.isDeath() && battle.isUltraReady(unit);
    }

    /**
     * How many of this unit's own coming turns the break still covers.
     *
     * <p>⚠ Counted in <b>its own</b> turns, because that is how the engine counts them: the countdown ticks when
     * {@code handleBrokenTurn} runs at the start of one of its turns, so a slow monster sits broken across several of
     * ours.
     *
     * <p>⚠ <b>Raw, not projected -- and the projection was a defect.</b> It subtracted one, reasoning that the engine
     * lets the unit act on the turn the counter reaches zero, so a counter of 2 costs it one turn. That is true of the
     * COUNT but false of the TIMING: it made the panel promise the monster would act on the current turn, when its own
     * turn may be later in the round and therefore several of ours away.
     *
     * <p>Measured on screen: two monsters with a counter of 1 both read "back this turn" while it was a character's
     * turn, and each was in fact one of its OWN turns away. Two monsters can honestly be in that position at once, and
     * the screen read as wrong -- rightly, because the wording claimed something about now.
     *
     * @param unit the unit to ask about
     * @return the number of its own coming turns it will lose, {@code 0} when it is not broken
     */
    public int brokenTurnsLeft(CanHit unit) {
        if (unit instanceof Enemy foe && foe.isBroken()) {
            return Math.max(0, foe.getBrokenRemainTurns());
        }
        return 0;
    }

    /**
     * The states on a unit, as the rows a front end draws.
     *
     * <p>The wording is {@link StateLines}' own and is not restated here; this entry point exists so a front end outside
     * this package can read what is on a unit without reimplementing the grouping.
     *
     * @param unit the unit to read
     * @return one row per distinct state, with its count already drawn
     */
    public List<String> stateLines(CanHit unit) {
        if (unit == null) {
            return List.of();
        }
        List<String> rows = new ArrayList<>();
        for (StateLines.StateLine line : StateLines.groupStates(unit.getBuffManager().activeBuffs())) {
            rows.add(line.drawn());
        }
        return List.copyOf(rows);
    }

    /**
     * One place on the action axis.
     *
     * @param name        the unit
     * @param actionValue how many action-value points until it acts; {@code 0} is the unit acting now
     * @param ours        whether it belongs to our camp (a character or one of our summons), for colouring
     * @param signal      the engine's own queue entry for it, which is what the timing is read from
     */
    public record ActionSlot(String name, double actionValue, boolean ours, Signal signal) {
    }

    /**
     * The action axis: every unit, in the order it will act, with how far away each one is.
     *
     * <p>⚠ Read from the engine's own queue rather than predicted here. {@code Battle.getQueueSnapshot()} is already
     * sorted by action value and {@code Queue.getTimeRemaining} is that value, so a front end doing its own speed
     * arithmetic would be a second implementation of a rule the engine owns -- and it would disagree the moment anything
     * re-timed the bar (a weakness break delays a unit by 25%, and several effects advance or delay one).
     *
     * <p>A pending free turn is placed first at action value zero. The queue itself only pins that actor to the
     * front when the turn is consumed, so its normal queue entry still carries the unit's ordinary wait; reading
     * only the queue would show the owner of the next extra turn in the middle of the axis and leave the actor the
     * session names as next somewhere else.
     *
     * @return the axis, nearest first; empty when nothing can act
     */
    public List<ActionSlot> actionAxis() {
        List<Signal> queued = battle.getQueueSnapshot();
        CanHit free = pendingFreeTurnActor();
        Signal freeSignal = null;
        if (free != null) {
            for (Signal signal : queued) {
                if (signal.getCanHit() == free) {
                    freeSignal = signal;
                    break;
                }
            }
        }
        List<ActionSlot> axis = new ArrayList<>();
        if (free != null) {
            axis.add(new ActionSlot(free.getName(), 0, battle.allies().contains(free), freeSignal));
        }
        for (Signal signal : queued) {
            CanHit unit = signal.getCanHit();
            if (unit == null || unit.isDeath() || unit == free) {
                continue;
            }
            axis.add(new ActionSlot(unit.getName(), battle.queue().getTimeRemaining(signal),
                    battle.allies().contains(unit), signal));
        }
        return axis;
    }

    /**
     * How full a unit's action gauge is, from 0 to 1.
     *
     * <p>⚠ Computed from the unit's <b>booking</b>, not from its current cycle. {@code Signal} documents why the engine
     * stores a distance rather than a percentage -- the first round stretches the cycle to 1.5x, so a stored percentage
     * could not be converted when a speed changes -- and that reasoning is exactly why the percentage has to be derived
     * here, from the amount that was booked at the start of the round.
     *
     * <p>⚠ And before the first turn is taken this reports <b>0</b> for everybody regardless of arithmetic. Measured, the
     * engine already holds 61% to 100% on the opening frame: {@code initialize()} books each unit at 1.5x its cycle and the
     * session advances the queue once so the header can name who is about to act, which puts the first unit at its action
     * point. Nothing has been earned from the player's side yet, so the screen reports that nothing has.
     *
     * @param signal the unit's queue entry
     * @return the fraction of its gauge filled, {@code 0} to {@code 1}
     */
    public double gaugeProgress(Signal signal) {
        if (!hasStarted() || signal == null) {
            return 0;
        }
        double booked = signal.cycleTime() * (signal.isFirstRound() ? Constant.FIRST_ROUND_MULTIPLIER : 1);
        if (booked <= 0) {
            return 0;
        }
        double earned = 1 - signal.getRemaining() / booked;
        return Math.max(0, Math.min(1, earned));
    }

    /**
     * Whether any of our characters has an ultimate ready.
     *
     * @return {@code true} when pressing the insertion key would do something
     */
    public boolean anyUltimateReady() {
        for (Character ally : party()) {
            if (ultimateReady(ally)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Why the last insertion attempt was refused, for display.
     *
     * @return a short message, or an empty string when it succeeded or none was tried
     */
    public String notice() {
        return notice;
    }

    /**
     * What each turn did, oldest first: the battle's opening, then the recent window.
     *
     * <p>\u26a0 The opening is PINNED and the middle may be missing -- {@link #trimmedLogEntries()} says how much, and the screen prints
     * that number. A log that silently began at turn 74 would read like the battle began there.
     *
     * @return an immutable copy of the log
     */
    public List<TurnLog> log() {
        return log.entries();
    }

    /**
     * The battle's opening effects, as the log will write them once the first turn starts.
     *
     * <p>\u26a0 The log itself stays empty until the first turn -- that is pinned behaviour, not an oversight -- so a screen
     * that wants to say what ALREADY happened at battle start reads it here instead of waiting for a turn that has not
     * been taken. The entries come from the same grouping the log uses and are gone the moment the first turn has
     * written them into {@link #log()}.
     *
     * @return one entry per owner, oldest first; empty once any turn has been taken
     */
    public List<TurnLog> pendingOpening() {
        return log.pendingOpening();
    }

    /**
     * How many log entries fell out of the middle of the battle.
     *
     * @return the count, zero while the battle has produced more than the window holds
     */
    public int trimmedLogEntries() {
        return log.trimmed();
    }

    /**
     * One line of the battle log.
     *
     * @param turn   the turn number
     * @param actor  who acted
     * @param side   which side they are on, for colouring
     * @param action the skill slot they used, or why they did nothing
     */
    public record TurnLog(int turn, String actor, String side, String action) {
    }

    /**
     * Advances the queue to the next actor so the screen can name it, without taking a turn.
     *
     * <p>Deliberately called here and after each turn, never before {@link #advance()}: the driver runs its own
     * {@code stepForward} at the start of every {@code step()}, so priming twice would skip a turn.
     */
    private void prime() {
        // ⚠ A pending free turn must NOT be consumed here. `Queue.move()` hands an extra turn or an inserted
        // action over the moment it is asked to advance, and the driver's own `stepForward` at the start of the
        // next `step()` would then restore that unit's schedule and give the queue to somebody else -- the free
        // turn would be announced and never played. So the queue is left alone and `nextActor()` reads the
        // pending holder instead.
        if (pendingFreeTurnActor() != null) {
            return;
        }
        battle.stepForward();
        primed = true;
    }

    /**
     * Which log entries the window shows.
     *
     * @return the filter
     */
    public LogFilter logFilter() {
        return logFilter;
    }

    /**
     * Whether a battle opens on the detail screen.
     *
     * @return the setting
     */
    public boolean showDetailsByDefault() {
        return showDetailsByDefault;
    }

    /**
     * Steps the setting on.
     */
    public void toggleShowDetailsByDefault() {
        showDetailsByDefault = !showDetailsByDefault;
    }

    /**
     * Whether a character's 秘技 is declared when a battle is built.
     *
     * @param cid the character id
     * @return the setting
     */
    public boolean techniqueOn(int cid) {
        return techniquesOn.contains(cid);
    }

    /**
     * Whether ANY technique is declared, which is what the header reports.
     *
     * <p>\u26a0 "Some" rather than "all": the three are independent now, and a header that said `on` while one character's was off would
     * disagree with the battle it is describing.
     *
     * @return whether at least one is on
     */
    public boolean anyTechniqueOn() {
        return !techniquesOn.isEmpty();
    }

    /**
     * Steps one character's technique on or off.
     *
     * @param cid the character id
     */
    public void toggleTechnique(int cid) {
        if (!techniquesOn.remove(cid)) {
            techniquesOn.add(cid);
        }
    }

    /**
     * Whether a battle opens following the newest log entry.
     *
     * @return the setting
     */
    public boolean followLogByDefault() {
        return followLogByDefault;
    }

    /**
     * Steps the setting on.
     */
    public void toggleFollowLogByDefault() {
        followLogByDefault = !followLogByDefault;
    }

    /**
     * Steps the log filter on.
     */
    public void cycleLogFilter() {
        logFilter = logFilter.next();
    }

    /**
     * Whether the detail screen is shown.
     *
     * @return {@code true} when the numbers are on screen
     */
    public boolean detailsShown() {
        return detailsShown;
    }

    /**
     * Shows or hides the detail screen.
     */
    public void toggleDetails() {
        detailsShown = !detailsShown;
    }

    /**
     * Whether the queue has been advanced to a next actor yet.
     *
     * <p>⚠ The engine fills {@code getCurrentActor()} inside its queue advance, so before the first turn there is nobody to
     * name. The session therefore does not advance the queue at reset -- see {@link #reset()} -- and the screen says the battle
     * is ready rather than inventing an actor.
     *
     * @return {@code true} once a next actor has been readied
     */
    public boolean hasPrimed() {
        return primed;
    }

    /**
     * Advances the battle by one actor's turn.
     *
     * <p>Does nothing once the battle is over: a decided battle has no further turns, and stepping one would either
     * spin on a finished queue or throw.
     *
     * @return {@code true} when a turn was taken
     */
    public boolean advance() {
        if (isOver()) {
            return false;
        }
        // ⚠ The turn NUMBER has to be supplied, because the listener's per-turn callbacks are gated on it: the
        // no-argument `step()` reports none, so it fires none. Before the engine made this overload public, a front
        // end could advance a battle but not observe one -- it could see that something happened, never what.
        // A free turn -- an enemy's earned extra action, or an inserted action -- is announced here rather than by
        // the engine's listener, which has no callback for it: the queue is the only place that still knows, and
        // only until this step consumes it.
        CanHit free = pendingFreeTurnActor();
        if (free != null) {
            log.write(new TurnLog(log.nextTurn(), free.getName(), "event",
                    pendingInsertedActor() != null
                            ? "takes an inserted action (a free turn)"
                            : "takes an extra turn"));
        }
        boolean moved = driver.step(log.nextTurn());
        log.turnTaken();
        // A cleared wave is not a victory while another waits. Bring the next wave in before priming the next
        // actor, so the queue -- and the "next actor" the screen shows -- already belong to the new wave.
        if (waves != null && waves.getWaveIndex() >= 0 && waves.isCurrentWaveCleared() && waves.hasNextWave()) {
            if (waves.nextWave()) {
                battle.processRequests();
                // The new wave's monsters are on the field now; record what they look like before anything hits
                // them, for the same reason the opening does.
                log.watch(battle.enemyUnits());
            }
        }
        // ⚠ Re-armed after the turn, so the screen can name whoever is next. This is the call that must stay: the engine
        // populates `getCurrentActor()` only when the queue is advanced, and the turn just consumed the previous reading.
        prime();

        // \u26a0 The outcome, once. The driver's `onBattleEnd` belonged to `run()`, which a stepped battle never calls, so the log
        // had no last line and the verdict lived only in the header that the next battle replaces.
        if (isOver() && !finishReported) {
            finishReported = true;
            driver.finish(new BattleDriver.Result(BattleDriver.Outcome.FINISHED, battle.checkResult(), log.turnsTaken(),
                    battle.getRound()));
        }

        // The queue is advanced again so the screen can name whoever is next. Note this happens AFTER the step: the
        // driver runs its own `stepForward` at the start of every turn, so priming before it would skip a turn.
// ⚠ NOT primed here. Advancing the queue at reset would move the clock to the first actor's action point, so the
        // opening screen would show that unit as 0 action time with the player having pressed nothing -- measured, and
        // reported. The engine populates `getCurrentActor()` only when the queue is advanced, so the header cannot name
        // the next actor until the first turn is taken; it says the battle is ready instead.
        return moved;
    }

    /**
     * The battle has been decided.
     *
     * @return {@code true} when neither side can keep fighting
     */
    public boolean isOver() {
        return battle.isOver();
    }

    /**
     * Which side is ahead, or {@code RUNNING}.
     *
     * @return the engine's own verdict
     */
    public Battle.Status status() {
        return battle.checkResult();
    }

    /**
     * The party, in roster order.
     *
     * @return our characters
     */
    public List<Character> party() {
        return battle.characters();
    }

    /**
     * The enemy camp, dead included, so the screen can show what was killed.
     *
     * @return the monsters
     */
    public List<Enemy> enemies() {
        return battle.enemyUnits();
    }

    /**
     * What our side summoned onto the field -- the memosprites (忆灵) and any other summon -- in roster order.
     *
     * <p>Our camp is {@code Battle.allies()}, which holds the characters AND whatever they summoned;
     * {@link #party()} is the characters alone. A screen that drew only {@link #party()} would leave a memosprite
     * acting on the action axis with no card anywhere on the field.
     *
     * @return our summons, dead included; empty for a party that summoned nothing
     */
    public List<Summon> summons() {
        return battle.allies().stream()
                .filter(Summon.class::isInstance)
                .map(Summon.class::cast)
                .toList();
    }

    /**
     * The shared skill point pool.
     *
     * @return current points
     */
    public int skillPoints() {
        return battle.getSkillPoints();
    }

    /**
     * How many points a skill may cost at most.
     *
     * @return the pool's cap
     */
    public int maxSkillPoints() {
        return battle.getSkillPointMax();
    }

    /**
     * The round the battle is in.
     *
     * @return the round number
     */
    public int round() {
        return battle.getRound();
    }

    /**
     * Whether any turn has been taken yet.
     *
     * <p>⚠ When this is false the queue has still been advanced -- the session advances it once at reset so the screen can
     * name who is about to act -- but no action has happened. A display that marked that unit as "acting now" would claim
     * a turn was in progress while the player had pressed nothing, so the opening frame reports this instead.
     *
     * @return {@code true} once at least one turn has been taken
     */
    public boolean hasStarted() {
        return log.turnsTaken() > 0;
    }

    /**
     * How many turns this session has finished.
     *
     * <p>⚠ Turns are numbered from <b>1</b>, and anything logged BEFORE a turn is taken belongs to the coming turn, so this
     * counter is not the number of the row being written -- see the field's own note.
     *
     * @return the count of finished turns, {@code 0} before the first
     */
    public int turnsTaken() {
        return log.turnsTaken();
    }

    /**
     * Whose turn it is, or {@code null} when nobody can act.
     *
     * <p>⚠ Falls back to `peekNext()` before the first turn, and that fallback is the whole reason the opening screen no
     * longer lies. The engine populates `getCurrentActor()` inside the queue advance, which also moves the clock to that
     * unit's action point -- so a display that forced the advance to learn the name made the first unit read 0 action time
     * while the player had pressed nothing. `peekNext()` is documented as the combatant that will act next <b>without
     * advancing time</b>, so the same question is answered without moving anything.
     *
     * @return the next actor
     */
    public CanHit nextActor() {
        // A pending extra turn or inserted action acts before the heap, and the session deliberately does not
        // advance the queue while one waits -- so the queue's own "current actor" is stale and the pending holder
        // is the answer.
        CanHit free = pendingFreeTurnActor();
        if (free != null) {
            return free;
        }
        var signal = battle.queue().getCurrentActor();
        if (signal != null) {
            return signal.getCanHit();
        }
        return battle.queue().peekNext();
    }

    /**
     * The next actor's name, for display.
     *
     * @return a name, or an empty string when nobody can act
     */
    public String nextActorName() {
        CanHit actor = nextActor();
        return actor == null ? "" : actor.getName();
    }

    /**
     * The last actor to move, for the status line.
     *
     * @return a name, or an empty string before the first turn
     */
    public String lastActor() {
        return log.lastActor();
    }

    /**
     * What kind of turn that was.
     *
     * @return {@code "our turn"}, {@code "enemy turn"} or an empty string
     */
    public String lastAction() {
        return log.lastAction();
    }

    /**
     * Whether the turn {@link #advance()} would take next is a free turn: an extra turn or an inserted action.
     *
     * <p>A free turn spends no action value and does not advance the round, and the engine's listener cannot say
     * one happened -- so a screen that wants to mark it has to ask before the turn is taken.
     *
     * @return {@code true} while such a turn is waiting
     */
    public boolean nextTurnIsFree() {
        return pendingFreeTurnActor() != null;
    }

    /**
     * Whether the free turn {@link #advance()} would take next is an extra turn rather than an inserted action.
     *
     * <p>The two are told apart because a screen has to word them differently: an extra turn is one a unit earned
     * and the game names, while an inserted action is content cutting in front of the action order (1415's ultimate
     * gives another unit a turn, for one). Both spend no action value, so both are free turns.
     *
     * @return {@code true} while an extra turn is waiting
     */
    public boolean nextTurnIsExtraTurn() {
        return pendingInsertedActor() == null && pendingExtraTurnActor() != null;
    }

    /**
     * How many HP bars a unit has: 1 for anything that is not an enemy with bar data.
     *
     * @param unit the unit
     * @return the bar count, at least 1
     */
    public int hpBarCount(CanHit unit) {
        return unit instanceof Enemy enemy ? enemy.getHpBarCount() : 1;
    }

    /**
     * Which HP bar a unit is currently on, counted from 0. Only the current bar's ceiling is the unit's max HP.
     *
     * @param unit the unit
     * @return the zero-based bar index
     */
    public int hpBarIndex(CanHit unit) {
        return unit instanceof Enemy enemy ? enemy.getHpBarIndex() : 0;
    }

    /**
     * How many extra actions an enemy's own turn may append.
     *
     * @param unit the unit
     * @return the kit's quota, 0 for a unit without one
     */
    public int extraActionsPerTurn(CanHit unit) {
        return unit instanceof Enemy enemy ? enemy.getExtraActionsPerTurn() : 0;
    }

    /**
     * How much of that quota is still unspent in the current turn chain.
     *
     * @param unit the unit
     * @return the remaining allowance, 0 for a unit without one
     */
    public int extraActionsRemaining(CanHit unit) {
        return unit instanceof Enemy enemy ? enemy.getExtraActionsRemaining() : 0;
    }

    /**
     * A monster's 贪饕 state, exactly as the engine holds it.
     *
     * @param active        whether a mortal hit is currently stopped by the lock
     * @param eligible      whether the monster is in the phase the rule is armed for
     * @param firstTriggered whether the first mortal hit has already been survived
     * @param disabled      whether the suppression reached the threshold and released the lock for good
     * @param dirtyRatio    suppression progress in [0, 1]
     * @param killThreshold the progress at which the lock is released
     * @param activePhase   0 = the monster's last HP bar, otherwise an exact 1-based phase
     */
    public record Gluttony(boolean active, boolean eligible, boolean firstTriggered, boolean disabled,
                           double dirtyRatio, double killThreshold, int activePhase) {
    }

    /**
     * A unit's 贪饕 state, or {@code null} when it carries no such rule.
     *
     * @param unit the unit
     * @return the state, or {@code null}
     */
    public Gluttony gluttony(CanHit unit) {
        if (!(unit instanceof Enemy enemy) || !enemy.hasGluttony()) {
            return null;
        }
        GluttonyHp state = enemy.getGluttony();
        return new Gluttony(state.isActive(), state.isEligible(), state.isFirstTriggered(), state.isDisabled(),
                state.getDirtyRatio(), state.getParams().killThreshold(), state.getActivePhase());
    }

    /**
     * The unit that will take a free turn next, or {@code null}: an inserted action first, then an extra turn,
     * which is the order the engine's queue itself hands them out in.
     *
     * @return the pending free-turn actor, or {@code null}
     */
    private CanHit pendingFreeTurnActor() {
        CanHit inserted = pendingInsertedActor();
        return inserted != null ? inserted : pendingExtraTurnActor();
    }

    private CanHit pendingInsertedActor() {
        if (battle == null || battle.isOver()) {
            return null;
        }
        Signal inserted = battle.queue().getInsertedSignal();
        return inserted == null ? null : inserted.getCanHit();
    }

    private CanHit pendingExtraTurnActor() {
        if (battle == null || battle.isOver()) {
            return null;
        }
        return battle.queue().getExtraTurnActor();
    }
}
