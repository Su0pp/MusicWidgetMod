package dev.musicwidget;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Reads the current track from any MPRIS player by polling {@code playerctl}
 * on a background thread. Deliberately free of Minecraft classes so it can be
 * tested on its own.
 */
public final class MediaPoller {
	/** ASCII unit separator: will not show up in track titles. */
	static final String SEP = "\u001f";

	static final String FORMAT = String.join(SEP,
			"{{status}}",
			"{{title}}",
			"{{artist}}",
			"{{mpris:artUrl}}",
			"{{mpris:length}}",
			"{{position}}");

	private final String playerctl;
	private final String player;
	private final long pollMillis;
	private final Consumer<String> log;

	private volatile MediaState state;
	private volatile boolean running;
	private Thread thread;

	public MediaPoller(String playerctl, String player, long pollMillis, Consumer<String> log) {
		this.playerctl = playerctl;
		this.player = player == null ? "" : player;
		this.pollMillis = Math.max(250, pollMillis);
		this.log = log;
	}

	/** Latest known state, or null when nothing is playing or playerctl is unavailable. */
	public MediaState state() {
		return state;
	}

	public synchronized void start() {
		if (thread != null) {
			return;
		}
		running = true;
		thread = new Thread(this::loop, "musicwidget-poller");
		thread.setDaemon(true);
		thread.start();
	}

	public synchronized void stop() {
		running = false;
		if (thread != null) {
			thread.interrupt();
			thread = null;
		}
	}

	private void loop() {
		boolean warned = false;
		while (running) {
			long sleep = pollMillis;
			try {
				state = query();
				warned = false;
			} catch (IOException e) {
				state = null;
				if (!warned) {
					log.accept("Could not run '" + playerctl + "': " + e.getMessage()
							+ " (is playerctl installed and on the PATH Minecraft was launched with?)");
					warned = true;
				}
				sleep = 10_000;
			} catch (InterruptedException e) {
				return;
			}
			try {
				Thread.sleep(sleep);
			} catch (InterruptedException e) {
				return;
			}
		}
	}

	private List<String> baseCommand() {
		List<String> cmd = new ArrayList<>();
		cmd.add(playerctl);
		if (!player.isBlank()) {
			cmd.add("--player=" + player);
		}
		return cmd;
	}

	/** Sends a transport command to the player: "play-pause", "next" or "previous". Runs in the background. */
	public void send(String command) {
		if (!command.equals("play-pause") && !command.equals("next") && !command.equals("previous")) {
			return;
		}
		List<String> cmd = baseCommand();
		cmd.add(command);
		Thread t = new Thread(() -> {
			try {
				Process process = new ProcessBuilder(cmd)
						.redirectError(ProcessBuilder.Redirect.DISCARD)
						.redirectOutput(ProcessBuilder.Redirect.DISCARD)
						.start();
				process.getOutputStream().close();
				if (!process.waitFor(3, TimeUnit.SECONDS)) {
					process.destroyForcibly();
				}
			} catch (IOException e) {
				log.accept("Could not run '" + playerctl + " " + command + "': " + e.getMessage());
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}, "musicwidget-command");
		t.setDaemon(true);
		t.start();
	}

	/** Flips the cached playing flag right away so the UI reacts before the next poll confirms it. */
	public void toggleLocalPlaying() {
		MediaState s = state;
		if (s == null) {
			return;
		}
		long now = System.currentTimeMillis();
		state = new MediaState(s.title(), s.artist(), s.artUrl(),
				s.currentPositionMicros(now), s.lengthMicros(), !s.playing(), now);
	}

	MediaState query() throws IOException, InterruptedException {
		List<String> cmd = baseCommand();
		cmd.add("metadata");
		cmd.add("--format");
		cmd.add(FORMAT);

		Process process = new ProcessBuilder(cmd)
				.redirectError(ProcessBuilder.Redirect.DISCARD)
				.start();
		process.getOutputStream().close();
		String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		if (!process.waitFor(3, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			return null;
		}
		if (process.exitValue() != 0) {
			// playerctl exits non-zero when no player is running.
			return null;
		}
		return parse(out, System.currentTimeMillis());
	}

	static MediaState parse(String raw, long nowMillis) {
		// Only trim the line ending: Java counts U+001F as whitespace, so strip()
		// would eat trailing empty fields (e.g. a stream with no length/position).
		String line = raw.replaceAll("[\\r\\n]+$", "");
		String[] f = line.split(SEP, -1);
		if (f.length < 6) {
			return null;
		}
		String status = f[0].strip();
		if (status.isEmpty() || status.equalsIgnoreCase("Stopped")) {
			return null;
		}
		String title = f[1].strip();
		String artist = f[2].strip();
		if (title.isEmpty() && artist.isEmpty()) {
			return null;
		}
		return new MediaState(
				title,
				artist,
				f[3].strip(),
				parseLong(f[5]),
				parseLong(f[4]),
				status.equalsIgnoreCase("Playing"),
				nowMillis);
	}

	private static long parseLong(String s) {
		try {
			return Long.parseLong(s.strip());
		} catch (NumberFormatException e) {
			return 0L;
		}
	}
}
