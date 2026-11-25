package dev.musicwidget;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits one lyric line into pieces tagged sung / current / upcoming for karaoke-style
 * highlighting. Pure logic, no Minecraft classes.
 */
public final class LyricLine {
	public enum State { PLAIN, SUNG, CURRENT, UPCOMING }

	public record Segment(String text, State state) {}

	private LyricLine() {}

	/**
	 * @param lyric the line as Kaiku reports it in status
	 * @param words the line's words from {@code kaiku --ctl lyrics}, or null when not known
	 * @param current index of the word being sung (0-based); -1 before the first word,
	 *                a value past the end once the line is finished
	 * @return segments whose texts concatenate to the line; a single PLAIN segment when the
	 *         words cannot be lined up with the text reliably
	 */
	public static List<Segment> segments(String lyric, List<String> words, int current) {
		List<Segment> plain = List.of(new Segment(lyric, State.PLAIN));
		if (words == null || words.isEmpty()) {
			return plain;
		}

		// Words might carry their own spacing ("hold ") or be bare ("hold"); work out which by
		// checking which way of gluing them together gives back the line.
		String target = normalize(lyric);
		String separator;
		if (normalize(String.join("", words)).equals(target)) {
			separator = "";
		} else if (normalize(String.join(" ", words)).equals(target)) {
			separator = " ";
		} else {
			return plain;
		}

		List<Segment> out = new ArrayList<>(words.size());
		for (int i = 0; i < words.size(); i++) {
			String text = words.get(i) + (i < words.size() - 1 ? separator : "");
			State state = i < current ? State.SUNG : (i == current ? State.CURRENT : State.UPCOMING);
			out.add(new Segment(text, state));
		}
		return out;
	}

	/** The full text of the segments, in order. */
	public static String text(List<Segment> segments) {
		StringBuilder sb = new StringBuilder();
		for (Segment s : segments) {
			sb.append(s.text());
		}
		return sb.toString();
	}

	private static String normalize(String s) {
		return s == null ? "" : s.strip().replaceAll("\\s+", " ");
	}
}
