package dev.musicwidget;

/**
 * How far to shift a lyric line left (in pixels) when it is wider than the widget.
 * Pure maths, no Minecraft classes.
 */
public final class LyricScroll {
	/** Share of a line's time slot spent waiting at the start / at the end before and after the sweep. */
	private static final double HOLD_START = 0.15;
	private static final double HOLD_END = 0.15;

	/** Where on the visible width the current word is kept while following (0 = left, 1 = right). */
	private static final double FOLLOW_AT = 0.75;

	private LyricScroll() {}

	/** Whether the line's time slot is usable. */
	public static boolean hasTiming(long startMs, long endMs) {
		return startMs >= 0 && endMs > startMs;
	}

	/**
	 * For lines that only have a start time: sweep from the beginning to the end of the line over
	 * the line's own time slot, with a short wait before and after.
	 */
	public static float timedOffset(long positionMs, long startMs, long endMs, int maxOffset) {
		if (maxOffset <= 0) {
			return 0f;
		}
		double progress = (double) (positionMs - startMs) / (double) (endMs - startMs);
		double sweep = (progress - HOLD_START) / (1.0 - HOLD_START - HOLD_END);
		return (float) (clamp01(sweep) * maxOffset);
	}

	/** Fallback when timing is unknown: wait a moment, then scroll at a steady pace. */
	public static float marqueeOffset(long sinceShownMs, int maxOffset) {
		if (maxOffset <= 0) {
			return 0f;
		}
		double pixels = (sinceShownMs - 800) / 1000.0 * 28.0;
		return (float) Math.max(0.0, Math.min(maxOffset, pixels));
	}

	/**
	 * For word-synced lines: keep the end of the current word at about three quarters of the
	 * visible width, so the line stays still while its start is sung and then follows the singing.
	 */
	public static float followOffset(int currentWordEndPx, int visibleWidth, int maxOffset) {
		if (maxOffset <= 0) {
			return 0f;
		}
		double target = currentWordEndPx - visibleWidth * FOLLOW_AT;
		return (float) Math.max(0.0, Math.min(maxOffset, target));
	}

	/** Moves {@code current} toward {@code target}; {@code tauMs} is how quickly (smaller is faster). */
	public static float smooth(float current, float target, long dtMs, float tauMs) {
		if (dtMs <= 0) {
			return current;
		}
		float amount = 1f - (float) Math.exp(-dtMs / (double) tauMs);
		return current + (target - current) * amount;
	}

	/**
	 * Which characters of {@code text} to draw: the ones that fit completely inside a window of
	 * {@code visibleWidth} pixels once the line is shifted left by {@code offset}.
	 *
	 * @param cum cum[i] is the pixel width of the first i chars (so cum.length == text.length() + 1);
	 *            the second half of a surrogate pair adds no width
	 * @return {first, last}: draw chars first (inclusive) up to last (exclusive)
	 */
	public static int[] visibleRange(String text, int[] cum, int offset, int visibleWidth) {
		int n = text.length();
		int first = 0;
		while (first < n && cum[first] - offset < 0) {
			first++;
		}
		if (first < n && Character.isLowSurrogate(text.charAt(first))) {
			first++;
		}
		int last = first;
		while (last < n && cum[last + 1] - offset <= visibleWidth) {
			last++;
		}
		return new int[] {first, last};
	}

	private static double clamp01(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}
}
