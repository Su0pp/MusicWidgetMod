package dev.musicwidget;

/**
 * Snapshot of what the media player was doing at {@code sampledAtMillis}.
 * Positions are in microseconds, matching MPRIS.
 */
public record MediaState(
		String title,
		String artist,
		String artUrl,
		long positionMicros,
		long lengthMicros,
		boolean playing,
		long sampledAtMillis) {

	/** Position now, extrapolated from the last sample while the track is playing. */
	public long currentPositionMicros(long nowMillis) {
		long pos = positionMicros;
		if (playing) {
			pos += Math.max(0, nowMillis - sampledAtMillis) * 1000L;
		}
		if (lengthMicros > 0) {
			pos = Math.min(pos, lengthMicros);
		}
		return Math.max(0, pos);
	}

	/** Progress from 0 to 1, or 0 when the length is unknown (e.g. streams). */
	public float progress(long nowMillis) {
		if (lengthMicros <= 0) {
			return 0f;
		}
		return (float) ((double) currentPositionMicros(nowMillis) / (double) lengthMicros);
	}
}
