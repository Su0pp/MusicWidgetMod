package dev.musicwidget;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Reads the current lyric line (and word) from Kaiku. Two background threads:
 * <ul>
 *   <li>a watcher running {@code kaiku --ctl watch status}, which pushes a line at every change
 *       so word highlighting is instant;</li>
 *   <li>a slower poll of {@code kaiku --ctl status}, as a safety net and to notice when
 *       Kaiku is not running. It also fetches the full lyrics (for the words) once per track.</li>
 * </ul>
 * Kaiku decides which line and word is current, so no timing logic is needed here.
 * Free of Minecraft classes so it can be tested alone.
 */
public final class KaikuPoller {
	/** What Kaiku reported: the track, the lyric line being sung ("" when none) and the word in it. */
	public record State(String id, String title, String lyric, int lyricIndex, int lyricWord,
			boolean wordSynced, String source, long positionMs, boolean playing, long sampledAt) {
		/** Changes whenever different lyrics could have been loaded. */
		public String key() {
			return id + "|" + title + "|" + source + "|" + wordSynced;
		}

		/** Playback position now, in ms, extrapolated from when this status was read. */
		public long positionNow(long nowMillis) {
			return positionMs + (playing ? Math.max(0, nowMillis - sampledAt) : 0);
		}
	}

	/** The word texts and start times (ms) of every line of one track's lyrics. */
	public record Lyrics(String key, List<List<String>> words, List<Long> times, List<List<Long>> wordTimes) {
		/** Words of the given line, or null when unknown or empty. */
		public List<String> wordsOf(int line) {
			if (line < 0 || line >= words.size()) {
				return null;
			}
			List<String> w = words.get(line);
			return w.isEmpty() ? null : w;
		}

		/** Start time of the given line in ms, or -1 when unknown. */
		public long startOf(int line) {
			return line < 0 || line >= times.size() ? -1 : times.get(line);
		}

		/** Start time of the line after the given one in ms, or -1 when there is none. */
		public long endOf(int line) {
			return startOf(line + 1);
		}

		/** Start time of a word in ms, or -1 when unknown. */
		public long wordStart(int line, int word) {
			if (line < 0 || line >= wordTimes.size()) {
				return -1;
			}
			List<Long> t = wordTimes.get(line);
			return word < 0 || word >= t.size() ? -1 : t.get(word);
		}

		/**
		 * When a word ends, in ms: where the next word starts. For the last word of a line that is
		 * the next line's start, but never more than 1.5 s after the word began, so a long gap
		 * (an instrumental break) does not stretch it out. -1 when the word's start is unknown.
		 */
		public long wordEnd(int line, int word) {
			long start = wordStart(line, word);
			if (start < 0) {
				return -1;
			}
			long next = wordStart(line, word + 1);
			if (next > start) {
				return next;
			}
			long nextLine = endOf(line);
			if (nextLine > start) {
				return Math.min(nextLine, start + 1500);
			}
			return start + 600;
		}
	}

	private final String kaiku;
	private final long pollMillis;
	private final BooleanSupplier active;
	private final Consumer<String> log;

	private volatile State state;
	private volatile Lyrics lyrics;
	private volatile boolean running;
	private volatile Process watchProcess;
	private Thread pollThread;
	private Thread watchThread;

	/**
	 * @param active asked repeatedly; while false nothing is run (e.g. lyrics turned off)
	 */
	public KaikuPoller(String kaiku, long pollMillis, BooleanSupplier active, Consumer<String> log) {
		this.kaiku = kaiku;
		this.pollMillis = Math.max(200, pollMillis);
		this.active = active;
		this.log = log;
	}

	/** Latest status, or null when Kaiku is not running, not installed, or lyrics are off. */
	public State state() {
		return active.getAsBoolean() ? state : null;
	}

	/** Full lyrics of the current track, or null. Use only if its key equals the state's key. */
	public Lyrics lyrics() {
		return lyrics;
	}

	public synchronized void start() {
		if (pollThread != null) {
			return;
		}
		running = true;
		pollThread = new Thread(this::pollLoop, "musicwidget-kaiku-poll");
		pollThread.setDaemon(true);
		pollThread.start();
		watchThread = new Thread(this::watchLoop, "musicwidget-kaiku-watch");
		watchThread.setDaemon(true);
		watchThread.start();
	}

	public synchronized void stop() {
		running = false;
		Process p = watchProcess;
		if (p != null) {
			p.destroyForcibly();
		}
		if (pollThread != null) {
			pollThread.interrupt();
			pollThread = null;
		}
		if (watchThread != null) {
			watchThread.interrupt();
			watchThread = null;
		}
	}

	// ---- slow poll: safety net + lyrics fetch -------------------------------------------------

	private void pollLoop() {
		boolean warned = false;
		while (running) {
			long sleep = pollMillis;
			if (!active.getAsBoolean()) {
				state = null;
				lyrics = null;
				sleep = 1000;
			} else {
				try {
					String out = run("status");
					State s = out == null ? null : parse(out);
					state = s;
					warned = false;
					if (s == null) {
						lyrics = null;
						sleep = 3000; // Kaiku is not running: check again less often
					} else {
						refreshLyrics(s);
					}
				} catch (IOException e) {
					state = null;
					lyrics = null;
					if (!warned) {
						log.accept("Could not run '" + kaiku + " --ctl status': " + e.getMessage()
								+ " (lyrics need Kaiku; set kaikuPath in the config if it is not on the PATH)");
						warned = true;
					}
					sleep = 10_000;
				} catch (InterruptedException e) {
					return;
				}
			}
			try {
				Thread.sleep(sleep);
			} catch (InterruptedException e) {
				return;
			}
		}
	}

	/** Fetches the full lyrics when the track (or its lyrics) changed and they have word timings. */
	private void refreshLyrics(State s) throws IOException, InterruptedException {
		if (!s.wordSynced()) {
			lyrics = null;
			return;
		}
		Lyrics current = lyrics;
		if (current != null && current.key().equals(s.key())) {
			return;
		}
		String out = run("lyrics");
		lyrics = out == null ? null : parseLyrics(s.key(), out);
	}

	/** Runs {@code kaiku --ctl <command>} and returns stdout, or null if it failed or timed out. */
	private String run(String command) throws IOException, InterruptedException {
		Process process = new ProcessBuilder(kaiku, "--ctl", command)
				.redirectError(ProcessBuilder.Redirect.DISCARD)
				.start();
		process.getOutputStream().close();
		String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		if (!process.waitFor(5, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			return null;
		}
		return process.exitValue() == 0 ? out : null;
	}

	// ---- watcher: instant updates --------------------------------------------------------------

	private void watchLoop() {
		while (running) {
			if (!active.getAsBoolean()) {
				if (!sleep(1000)) {
					return;
				}
				continue;
			}
			Process p = null;
			try {
				p = new ProcessBuilder(kaiku, "--ctl", "watch", "status")
						.redirectError(ProcessBuilder.Redirect.DISCARD)
						.start();
				watchProcess = p;
				p.getOutputStream().close();
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
					String line;
					while (running && (line = reader.readLine()) != null) {
						if (!active.getAsBoolean()) {
							break;
						}
						// Lines that do not parse are ignored; the poll above keeps state correct.
						State s = parse(line);
						if (s != null) {
							state = s;
						}
					}
				}
			} catch (IOException ignored) {
				// The poll thread reports a missing binary; here we just retry later.
			} finally {
				watchProcess = null;
				if (p != null) {
					p.destroyForcibly();
				}
			}
			if (!sleep(3000)) {
				return;
			}
		}
	}

	private static boolean sleep(long millis) {
		try {
			Thread.sleep(millis);
			return true;
		} catch (InterruptedException e) {
			return false;
		}
	}

	// ---- parsing -------------------------------------------------------------------------------

	/** Parses the JSON line from {@code kaiku --ctl status}; null if it is not usable. */
	static State parse(String raw) {
		for (String line : raw.split("\\R")) {
			String trimmed = line.strip();
			if (!trimmed.startsWith("{")) {
				continue;
			}
			try {
				JsonObject o = JsonParser.parseString(trimmed).getAsJsonObject();
				return new State(
						string(o, "id"),
						string(o, "title"),
						string(o, "lyric"),
						integer(o, "lyricIndex"),
						integer(o, "lyricWord"),
						bool(o, "wordSynced"),
						string(o, "lyricsSource"),
						longValue(o, "position"),
						bool(o, "playing"),
						System.currentTimeMillis());
			} catch (RuntimeException e) {
				return null;
			}
		}
		return null;
	}

	/** Parses {@code kaiku --ctl lyrics}; null if it is not usable. */
	static Lyrics parseLyrics(String key, String raw) {
		try {
			JsonObject o = JsonParser.parseString(raw.strip()).getAsJsonObject();
			JsonElement linesElement = o.get("lines");
			if (linesElement == null || !linesElement.isJsonArray()) {
				return null;
			}
			List<List<String>> all = new ArrayList<>();
			List<Long> times = new ArrayList<>();
			List<List<Long>> wordTimes = new ArrayList<>();
			for (JsonElement lineElement : linesElement.getAsJsonArray()) {
				List<String> words = new ArrayList<>();
				List<Long> starts = new ArrayList<>();
				times.add(lineElement.isJsonObject() ? longValue(lineElement.getAsJsonObject(), "t") : -1L);
				if (lineElement.isJsonObject()) {
					JsonElement wordsElement = lineElement.getAsJsonObject().get("words");
					if (wordsElement != null && wordsElement.isJsonArray()) {
						JsonArray array = wordsElement.getAsJsonArray();
						for (JsonElement w : array) {
							if (w.isJsonObject()) {
								words.add(string(w.getAsJsonObject(), "text", false));
								starts.add(longValue(w.getAsJsonObject(), "t"));
							}
						}
					}
				}
				all.add(words);
				wordTimes.add(starts);
			}
			return new Lyrics(key, all, times, wordTimes);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String string(JsonObject o, String key) {
		return string(o, key, true);
	}

	/** @param strip whether to trim; word texts keep their own spacing */
	private static String string(JsonObject o, String key, boolean strip) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
			return "";
		}
		String s = e.getAsString();
		return strip ? s.strip() : s;
	}

	private static int integer(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
			return -1;
		}
		try {
			return e.getAsInt();
		} catch (RuntimeException ex) {
			return -1;
		}
	}

	private static long longValue(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
			return -1L;
		}
		try {
			return e.getAsLong();
		} catch (RuntimeException ex) {
			return -1L;
		}
	}

	private static boolean bool(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
			return false;
		}
		try {
			return e.getAsBoolean();
		} catch (RuntimeException ex) {
			return false;
		}
	}

	/**
	 * Whether Kaiku's status is about the track the widget is showing. Titles from different
	 * sources are formatted slightly differently, so this is lenient.
	 */
	public static boolean sameTrack(String kaikuTitle, String widgetTitle) {
		String a = kaikuTitle == null ? "" : kaikuTitle.strip().toLowerCase();
		String b = widgetTitle == null ? "" : widgetTitle.strip().toLowerCase();
		if (a.isEmpty() || b.isEmpty()) {
			return false;
		}
		return a.equals(b) || a.contains(b) || b.contains(a);
	}
}
