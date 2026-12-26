package com.laosun.core;

import com.laosun.aluminium.content.GameData;
import com.laosun.aluminium.data.Memosprites;
import com.laosun.aluminium.entity.Character;
import com.laosun.aluminium.enums.SkillType;
import com.laosun.aluminium.model.MemospriteSpec;

import java.util.EnumMap;
import java.util.Map;

/**
 * The two player-editable memosprite levels: its active skills and its talents. They are aggregate levels
 * for a servant's data rows, not character {@code SkillType} slots; the engine installs each actual servant
 * row at its spec level and resolves later raises by data slot.
 */
public final class MemospriteLevels {

    private MemospriteLevels() {
    }

    /** Whether a character skill-level key names one of the two aggregate memosprite levels. */
    public static boolean isAggregate(SkillType type) {
        return type == SkillType.SUMMON_SKILL || type == SkillType.SUMMON_TALENT;
    }

    /**
     * The levels the engine's memosprite specs state for each aggregate category. Empty for a character with
     * no memosprite.
     */
    public static Map<SkillType, Integer> baseLevels(int cid) {
        MemospriteSpec spec = Memosprites.of(cid);
        Map<SkillType, Integer> out = new EnumMap<>(SkillType.class);
        if (spec == null || spec.skills() == null) {
            return Map.copyOf(out);
        }
        for (MemospriteSpec.SkillRow row : spec.skills()) {
            if (row == null || row.slot() == null) {
                continue;
            }
            out.putIfAbsent(category(row.slot()), row.level() == null ? 1 : row.level());
        }
        return Map.copyOf(out);
    }

    /**
     * The largest level each aggregate category can express in its servant data rows. A category takes the
     * narrowest row so one chosen aggregate value stays valid for every skill of that category.
     */
    public static Map<SkillType, Integer> maxLevels(int cid) {
        MemospriteSpec spec = Memosprites.of(cid);
        Map<SkillType, Integer> out = new EnumMap<>(SkillType.class);
        if (spec == null || spec.skills() == null) {
            return Map.copyOf(out);
        }
        int servantCid = spec.servantId() == null ? cid : spec.servantId();
        Map<Integer, com.laosun.aluminium.model.Skill> rows =
                GameData.DEFAULT.skills().get(servantCid);
        for (MemospriteSpec.SkillRow row : spec.skills()) {
            if (row == null || row.slot() == null) {
                continue;
            }
            com.laosun.aluminium.model.Skill data = rows == null ? null : rows.get(row.slot());
            int top = data == null || data.paramList() == null ? 0 : data.paramList().size();
            SkillType kind = category(row.slot());
            Integer previous = out.get(kind);
            out.put(kind, previous == null ? top : Math.min(previous, top));
        }
        return Map.copyOf(out);
    }

    /**
     * Installs the requested aggregate levels on a built character as memosprite data-slot raises. The
     * engine's spec levels are the base, so the raise is the requested level minus that base. Existing
     * trace/Eidolon raises remain on the character and add to it.
     *
     * @param hero   the built character, possibly already summoned its memosprite
     * @param levels the character's requested slot levels, possibly containing the aggregate keys
     * @throws IllegalArgumentException when a key names a character without that memosprite category, or
     *                                  a level the servant data cannot express
     */
    public static void apply(Character hero, Map<SkillType, Integer> levels) {
        if (levels == null || levels.isEmpty()) {
            return;
        }
        Integer requestedSkill = levels.get(SkillType.SUMMON_SKILL);
        Integer requestedTalent = levels.get(SkillType.SUMMON_TALENT);
        if (requestedSkill == null && requestedTalent == null) {
            return;
        }
        MemospriteSpec spec = Memosprites.of(hero.getCid());
        Map<SkillType, Integer> bases = baseLevels(hero.getCid());
        Map<SkillType, Integer> maximums = maxLevels(hero.getCid());
        for (SkillType kind : new SkillType[]{SkillType.SUMMON_SKILL, SkillType.SUMMON_TALENT}) {
            Integer requested = kind == SkillType.SUMMON_SKILL ? requestedSkill : requestedTalent;
            if (!levels.containsKey(kind)) {
                continue;
            }
            if (spec == null || !bases.containsKey(kind)) {
                throw new IllegalArgumentException("character " + hero.getCid() + " has no memosprite to set "
                        + kind);
            }
            int top = maximums.getOrDefault(kind, 0);
            if (top < 1) {
                throw new IllegalArgumentException("character " + hero.getCid() + " has no readable memosprite "
                        + kind + " rows");
            }
            if (requested == null || requested < 1 || requested > top) {
                throw new IllegalArgumentException(kind + " level must be 1-" + top + ", not " + requested);
            }
            for (MemospriteSpec.SkillRow row : spec.skills()) {
                if (row == null || row.slot() == null || category(row.slot()) != kind) {
                    continue;
                }
                hero.raiseMemospriteSkillLevel(row.slot(), requested - (row.level() == null ? 1 : row.level()));
            }
        }
    }

    /**
     * The engine's servant tables use slots 3, 5 and 6 for ServantPassive (memosprite talents); their other
     * listed rows are Servant (memosprite active skills). The generated engine rows keep only data slots,
     * so this standard slot split is where that category is reconstructed.
     */
    private static SkillType category(int dataSlot) {
        return dataSlot == 3 || dataSlot == 5 || dataSlot == 6
                ? SkillType.SUMMON_TALENT : SkillType.SUMMON_SKILL;
    }
}
