package com.laosun.core;

/**
 * Formatting numbers for the screen.
 *
 * <h2>Why this exists</h2>
 * <p>Both views round numbers for display, and they were each doing it with their own private helper -- the same
 * {@code Math.round} under two different names, with two different return types, and with one of them silently
 * appending a percent sign. The operation is one thing, so it lives in one place; what went wrong was the pair of
 * names, not the arithmetic:
 *
 * <ul>
 *   <li>{@code BattleView.whole(double)} returned a {@code long};</li>
 *   <li>{@code DetailView.whole(double)} returned a {@code String};</li>
 *   <li>{@code BattleView.percent(double)} returned an {@code int};</li>
 *   <li>{@code DetailView.percentOf(double)} returned a {@code String} with a {@code %} already on it.</li>
 * </ul>
 *
 * <p>Two of those returning a bare number and two returning text is the dangerous part: a caller that moves between
 * the views gets a compile error for the arithmetic, which is fine, but a caller that reads {@code percentOf} expecting
 * a number gets a string with a suffix and a caller that reads {@code percent} expecting {@code "50%"} gets
 * {@code 50}. Here {@link #rounded} and {@link #percent} always return a number, and {@link #percentText} is the only
 * one that adds a sign -- so the sign appears when the name says it does.
 */
public final class Numbers {

    private Numbers() {
    }

    /**
     * The nearest whole number, for a display column.
     *
     * <p>⚠ {@code Math.round} on a double rounds half UP, which is what the screens were already doing; this is not a
     * new choice, it is the old one written once. (A value that is not finite would round to 0 or to the extreme, but
     * nothing on a stat sheet is, and the engine's own stats are finite by construction.)
     *
     * @param value the value
     * @return the nearest whole number
     */
    public static long rounded(double value) {
        return Math.round(value);
    }

    /**
     * A ratio as a whole percentage, without the sign.
     *
     * @param ratio the ratio, where 1.0 is 100%
     * @return the percentage as a number
     */
    public static int percent(double ratio) {
        return (int) Math.round(ratio * 100);
    }

    /**
     * A ratio as a whole percentage, with the {@code %} on it.
     *
     * <p>⚠ The sign is part of the name on purpose: see the class comment for why this is not folded into
     * {@link #percent}.
     *
     * @param ratio the ratio, where 1.0 is 100%
     * @return the percentage, suffixed
     */
    public static String percentText(double ratio) {
        return percent(ratio) + "%";
    }
}
