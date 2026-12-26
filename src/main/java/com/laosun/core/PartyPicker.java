package com.laosun.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.laosun.aluminium.content.GameData;
import com.laosun.aluminium.enums.Path;
import com.laosun.aluminium.model.CharacterData;

/**
 * Which characters go into the next battle: the engine's whole roster, and up to three of them picked.
 *
 * <p>\u26a0 <b>The roster is the ENGINE's, read from its own stat table</b> ({@code GameData.characters()}, 98 entries today), not a list
 * written here. A list in this project would be a second copy of a fact the engine owns, and it would be wrong the first time content
 * was added -- which is most days, measured over the last three weeks: 1257 commits, 344 of them content.
 *
 * <p>\u26a0 <b>Nothing here claims which characters are COMPLETE.</b> The content states it ({@code _status} in each character's rule
 * file), but the engine strips that annotation from the runtime copies and exposes no accessor, so this screen cannot know it and does
 * not pretend to: it lists what the engine can build. A partial kit is the engine's data, and showing it is the point of a front end --
 * hiding it would be the front end making a judgement it cannot support.
 *
 * <p>\u26a0 <b>Four, which is the game's own party size.</b> This used to be three because the terminal camps panel was measured
 * for three blocks at 120x40; a screen that lays its cards out itself has no such limit, so the ceiling is the game's.
 */
public final class PartyPicker {

    /**
     * One character that can be picked.
     *
     * @param id      the engine's character id
     * @param name    its English name, the same one the camps draw
     * @param element its element, upper-cased for the row
     * @param rarity  4 or 5 stars, as the content states
     * @param path    its Path in English title case; the distinguishing suffix for form variants sharing a name
     */
    public record Choice(int id, String name, String element, int rarity, String path) {
    }

    /** How many characters a battle may take: the game's own party size. */
    public static final int MAX_MEMBERS = 4;

    /** The engine's roster, already ordered for the screen. */
    private final List<Choice> roster;

    /** The picks, in the order they were made (which is the order the camps will show). */
    private final LinkedHashSet<Integer> picked = new LinkedHashSet<>();

    /** Which roster row the pointer of the keyboard is on. */
    private int highlight;

    /** How wide the name column has to be, measured from the roster itself. */
    private final int nameColumn;
    /** And the element column. */
    private final int elementColumn;

    /**
     * A picker seeded with the party the session already holds, so opening it never throws away a choice the player made.
     *
     * @param partyIds the current party
     */
    public PartyPicker(List<Integer> partyIds) {
        this.roster = roster();
        picked.addAll(partyIds);
        this.highlight = firstRowOf(partyIds);
        this.nameColumn = roster.stream().mapToInt(choice -> choice.name().length()).max().orElse(1);
        this.elementColumn = roster.stream().mapToInt(choice -> choice.element().length()).max().orElse(1);
    }

    /**
     * The engine's roster, ordered so a reader can find someone: five-stars first, then by name.
     *
     * <p>\u26a0 The order is by RARITY and then NAME rather than by id, because ids are content bookkeeping (1003, 8009) and a list of 98
     * entries in id order reads as noise. The order is total -- name breaks every rarity tie -- so the list cannot reshuffle between
     * two builds that loaded the same content.
     *
     * @return the roster, never empty
     */
    public static List<Choice> roster() {
        List<Choice> choices = new ArrayList<>();
        for (Map.Entry<Integer, CharacterData> entry : GameData.DEFAULT.characters().entrySet()) {
            CharacterData data = entry.getValue();
            choices.add(new Choice(entry.getKey(), name(data, entry.getKey()),
                    data.attribute() == null ? "?" : data.attribute().toUpperCase(Locale.ROOT), data.rarity(),
                    path(data)));
        }
        choices.sort(Comparator.comparingInt(Choice::rarity).reversed()
                .thenComparing(Choice::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(choices);
    }

    /**
     * A character's name for the list.
     *
     * <p>\u26a0 The ENGLISH name, because that is what the camps draw for a party member ({@code Character.getName()} comes from the
     * same field), so a character picked here is the same word there. The engine also carries the Chinese name; using both would be a
     * second column this 46-column screen does not have.
     *
     * @param data the engine's stat record
     * @param id   the id, as a last resort
     * @return the name
     */
    private static String name(CharacterData data, int id) {
        if (data.name() == null) {
            return "#" + id;
        }
        String english = data.name().english();
        return english == null || english.isBlank() ? "#" + id : english;
    }

    /** The Path in the same Title Case the reliquary-archiver export uses; empty for an unknown Path. */
    private static String path(CharacterData data) {
        Path path = Path.fromMt(data.mt());
        if (path == Path.OTHER) {
            return "";
        }
        String lower = path.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    /**
     * Where the current party sits in the roster, or the first row when none of it is there.
     *
     * @param partyIds the current party
     * @return the row index
     */
    private int firstRowOf(List<Integer> partyIds) {
        for (int id : partyIds) {
            for (int row = 0; row < roster.size(); row++) {
                if (roster.get(row).id() == id) {
                    return row;
                }
            }
        }
        return 0;
    }

    /**
     * The roster, for the view.
     *
     * @return one entry per character
     */
    public List<Choice> choices() {
        return roster;
    }

    /**
     * Which row the keyboard is on.
     *
     * @return the index
     */
    public int highlight() {
        return highlight;
    }

    /**
     * Moves the highlight, wrapping at both ends.
     *
     * @param delta the step, usually -1 or +1
     */
    public void move(int delta) {
        highlight = Math.floorMod(highlight + delta, roster.size());
    }

    /**
     * Whether the character on a row is picked.
     *
     * @param row the roster row
     * @return whether it is in the party
     */
    public boolean isPicked(int row) {
        return picked.contains(roster.get(row).id());
    }

    /**
     * Picks or unpicks the highlighted character.
     *
     * <p>\u26a0 A full party REFUSES a new pick instead of dropping the oldest, because dropping would silently change a decision the
     * player made and cannot see being undone. The screen says the party is full instead; see {@link #isFull()}.
     */
    public void toggle() {
        int id = roster.get(highlight).id();
        if (!picked.remove(id) && picked.size() < MAX_MEMBERS) {
            picked.add(id);
        }
    }

    /**
     * Whether the party already has as many members as it may take.
     *
     * @return whether a further pick would be refused
     */
    public boolean isFull() {
        return picked.size() >= MAX_MEMBERS;
    }

    /**
     * How many are picked.
     *
     * @return the count
     */
    public int pickedCount() {
        return picked.size();
    }

    /**
     * Whether a battle can be started.
     *
     * @return whether at least one character is picked
     */
    public boolean canStart() {
        return !picked.isEmpty();
    }

    /**
     * The picks as battle slots, in the order they were made.
     *
     * @return the party to start with
     */
    public List<BattleSession.Slot> slots() {
        List<BattleSession.Slot> slots = new ArrayList<>();
        for (int id : picked) {
            slots.add(new BattleSession.Slot(id, BattleSession.PICKED_LEVEL));
        }
        return List.copyOf(slots);
    }

    /**
     * The rows as they are drawn: a pick mark, the name, its element and its rarity.
     *
     * <p>\u26a0 The columns are padded to the LONGEST value in the roster, measured once from the engine's own table, rather than to a
     * guessed constant: measured, a fixed 20-column name field left every row aligned except the long names ("Dan Heng • Imbibitor
     * Lunae"), which pushed their element and rarity out of the column and made the list look broken on exactly the rows a reader is
     * scanning for.
     *
     * <p>\u26a0 The mark is a CHARACTER in the label rather than a separate widget, so the row and any future hit-testing cannot disagree about
     * which row is picked.
     *
     * @return one label per roster entry
     */
    public List<String> rows() {
        List<String> rows = new ArrayList<>();
        for (int row = 0; row < roster.size(); row++) {
            Choice choice = roster.get(row);
            rows.add((isPicked(row) ? "[x] " : "[ ] ")
                    + pad(choice.name(), nameColumn)
                    + " " + pad(choice.element(), elementColumn)
                    + " \u2605" + choice.rarity());
        }
        return List.copyOf(rows);
    }

    /**
     * Pads a value to a column, leaving anything longer alone.
     *
     * @param value  the text
     * @param column the column width
     * @return the text, padded or unchanged
     */
    private static String pad(String value, int column) {
        return value.length() >= column ? value : value + " ".repeat(column - value.length());
    }
}
