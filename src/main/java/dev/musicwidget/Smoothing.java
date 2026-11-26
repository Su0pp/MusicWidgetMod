package dev.musicwidget;

/**
 * Helpers that make progress bars and highlights move in fractions of a pixel.
 * Pure maths, no Minecraft classes.
 */
public final class Smoothing {
	private Smoothing() {}

	/** Linear mix of two 0xAARRGGBB colours; {@code t} 0 gives {@code from}, 1 gives {@code to}. */
	public static int blend(int from, int to, float t) {
		float k = Math.max(0f, Math.min(1f, t));
		int a = mix((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, k);
		int r = mix((from >>> 16) & 0xFF, (to >>> 16) & 0xFF, k);
		int g = mix((from >>> 8) & 0xFF, (to >>> 8) & 0xFF, k);
		int b = mix(from & 0xFF, to & 0xFF, k);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	private static int mix(int a, int b, float k) {
		return Math.round(a + (b - a) * k);
	}

	/**
	 * How much of a character spanning [charStart, charEnd) pixels a sweep that has reached
	 * {@code swept} pixels has covered: 0 (not reached), 1 (fully passed), or in between.
	 */
	public static float coverage(int charStart, int charEnd, float swept) {
		if (charEnd <= charStart) {
			return swept >= charStart ? 1f : 0f;
		}
		return Math.max(0f, Math.min(1f, (swept - charStart) / (float) (charEnd - charStart)));
	}

	/** Progress 0..1 of {@code positionMs} through [startMs, endMs]. */
	public static float progress(double positionMs, long startMs, long endMs) {
		if (endMs <= startMs) {
			return 0f;
		}
		return (float) Math.max(0.0, Math.min(1.0, (positionMs - startMs) / (double) (endMs - startMs)));
	}

	/**
	 * A playback clock that runs on the real clock and only gently follows the (jumpy, delayed)
	 * position readings, so what is drawn advances evenly instead of stepping when a new reading arrives.
	 * Seeks and track changes (a difference over {@link #SNAP_MS}) are followed instantly.
	 */
	public static final class PositionClock {
		public static final double SNAP_MS = 1500;

		private double position;
		private long lastMillis;
		private boolean started;

		/**
		 * @param estimateMs the position the latest reading implies for now, in ms
		 * @param playing    whether playback is running (the clock only advances then)
		 * @return the smoothed position in ms
		 */
		public double update(double estimateMs, boolean playing, long nowMillis) {
			if (!started || Math.abs(estimateMs - position) > SNAP_MS) {
				started = true;
				position = estimateMs;
				lastMillis = nowMillis;
				return position;
			}
			// Cap one step so a stalled frame does not make the clock run away.
			long dt = Math.max(0, Math.min(nowMillis - lastMillis, 250));
			lastMillis = nowMillis;
			if (playing) {
				position += dt;
			}
			// Follow the reading, but give way slowly when it says we are ahead, so the display
			// never visibly steps backwards while playing.
			double error = estimateMs - position;
			double tau = (playing && error < 0) ? 1000.0 : 250.0;
			position += error * (1.0 - Math.exp(-dt / tau));
			return position;
		}
	}
}
