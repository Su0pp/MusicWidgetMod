package dev.musicwidget;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

public final class MusicWidgetClient implements ClientModInitializer {
	public static final String MOD_ID = "musicwidget";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Pixel sizes for one widget size. */
	private record Layout(int width, int art, int pad, int barHeight) {}

	private static final Layout[] LAYOUTS = {
			new Layout(190, 40, 4, 3), // small
			new Layout(240, 52, 7, 4), // medium
			new Layout(290, 64, 8, 4), // large
	};

	/**
	 * Where everything sits for the current config and screen size. Shared by the HUD
	 * drawing and the controls screen so the buttons line up with what is drawn.
	 */
	public record Geometry(int x, int y, int width, int height, int artSize, int pad,
			int textX, int textW, int titleY, int artistY, int lyricY, int timeY, int barY, int barHeight) {}

	private static final int COLOR_PANEL = 0xB0101018;
	private static final int COLOR_TITLE = 0xFFFFFFFF;
	private static final int COLOR_ARTIST = 0xFFB0B0C0;
	private static final int COLOR_LYRIC = 0xFFC0CAF5;
	private static final int COLOR_LYRIC_UPCOMING = 0xFF6B7089;
	private static final int COLOR_TIME = 0xFF808090;
	private static final int COLOR_BAR_BG = 0xFF3A3A4A;
	private static final int COLOR_BAR_FG = 0xFF7AA2F7;
	private static final int COLOR_BAR_PAUSED = 0xFF8A8A9A;

	/** Size and spacing of the on-widget control buttons. */
	public static final int CONTROL_WIDTH = 22;
	public static final int CONTROL_HEIGHT = 13;
	public static final int CONTROL_GAP = 2;

	private static final int COLOR_CONTROL_FILL = 0xF0202030;
	private static final int COLOR_CONTROL_HOVER = 0xF04A5A8A;
	private static final int COLOR_CONTROL_BORDER = 0xFF7AA2F7;

	private static MusicWidgetClient instance;

	/** Set by the controls screen while it is open; the HUD then draws the buttons. */
	private static volatile boolean controlsVisible;
	private static volatile int cursorX = -1;
	private static volatile int cursorY = -1;

	public static void setControlsVisible(boolean visible) {
		controlsVisible = visible;
	}

	public static void setCursor(int x, int y) {
		cursorX = x;
		cursorY = y;
	}

	/** Left edges of the previous, play/pause and next buttons, right-aligned on the time row. */
	public static int[] controlXs(Geometry g) {
		int next = g.textX() + g.textW() - CONTROL_WIDTH;
		int play = next - CONTROL_GAP - CONTROL_WIDTH;
		int prev = play - CONTROL_GAP - CONTROL_WIDTH;
		return new int[] {prev, play, next};
	}

	/** Top edge of the control buttons: on the time row, clear of the progress bar. */
	public static int controlY(Geometry g) {
		return g.timeY() - 2;
	}

	private Config config;
	private MediaPoller poller;
	private final ArtTexture art = new ArtTexture();
	private KaikuPoller kaiku;

	// Evenly running clocks for the progress bar and the lyric highlight.
	private final Smoothing.PositionClock barClock = new Smoothing.PositionClock();
	private final Smoothing.PositionClock lyricClock = new Smoothing.PositionClock();

	// Scroll state of the lyric line currently shown.
	private String lyricId = "";
	private float lyricOffset;
	private long lyricShownAt;
	private long lyricFrameAt;

	private long configStamp;
	private long nextConfigCheck;

	private KeyMapping settingsKey;
	private KeyMapping controlsKey;
	private KeyMapping previousKey;
	private KeyMapping playPauseKey;
	private KeyMapping nextKey;

	/** Current settings; always fetch fresh because the file can be reloaded. */
	public static Config config() {
		return instance.config;
	}

	/** Saves the current settings without triggering a reload of our own write. */
	public static void saveConfig() {
		instance.config.save(LOGGER);
		instance.configStamp = configModified();
	}

	/** Latest track info, or null when nothing is playing. */
	public static MediaState media() {
		return instance.poller.state();
	}

	/** The key that shows/hides the on-widget controls, so the controls screen can close on it. */
	public static KeyMapping controlsKey() {
		return instance.controlsKey;
	}

	public static void previous() {
		instance.poller.send("previous");
	}

	public static void next() {
		instance.poller.send("next");
	}

	public static void playPause() {
		instance.poller.toggleLocalPlaying();
		instance.poller.send("play-pause");
	}

	@Override
	public void onInitializeClient() {
		instance = this;
		config = Config.load(LOGGER);
		config.save(LOGGER);
		configStamp = configModified();

		poller = new MediaPoller(config.playerctlPath, config.player, config.pollMillis, LOGGER::warn);
		poller.start();

		// Lyrics come from Kaiku and are only shown on the large size, so only ask for them then.
		// `watch status` pushes a status on every line change. The poll catches what it does not
		// (pause, seek, drift), so about once a second is plenty now that lines and words are
		// worked out locally from the lyrics.
		kaiku = new KaikuPoller(config.kaikuPath, 1000,
				() -> this.config.showLyrics && this.config.sizeIndex() == 2, LOGGER::warn);
		kaiku.start();

		HudElementRegistry.attachElementBefore(
				VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "widget"),
				this::render);

		KeyMapping.Category category = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		settingsKey = key("open_settings", InputConstants.KEY_K, category);
		controlsKey = key("open_controls", InputConstants.KEY_J, category);
		previousKey = key("previous", InputConstants.KEY_F7, category);
		playPauseKey = key("play_pause", InputConstants.KEY_F8, category);
		nextKey = key("next", InputConstants.KEY_F9, category);

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (settingsKey.consumeClick()) {
				client.gui.setScreen(new SettingsScreen(client.gui.screen()));
			}
			while (controlsKey.consumeClick()) {
				client.gui.setScreen(new ControlsScreen(client.gui.screen()));
			}
			while (previousKey.consumeClick()) {
				previous();
			}
			while (playPauseKey.consumeClick()) {
				playPause();
			}
			while (nextKey.consumeClick()) {
				next();
			}
		});
	}

	private static KeyMapping key(String name, int keyCode, KeyMapping.Category category) {
		return KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key." + MOD_ID + "." + name,
				InputConstants.Type.KEYBOARD,
				keyCode,
				category));
	}

	private static long configModified() {
		try {
			return Files.getLastModifiedTime(Config.path()).toMillis();
		} catch (IOException e) {
			return 0L;
		}
	}

	/** Re-reads the config file when it changed on disk, checked at most once a second. */
	private void reloadConfigIfChanged() {
		long now = System.currentTimeMillis();
		if (now < nextConfigCheck) {
			return;
		}
		nextConfigCheck = now + 1000;
		long stamp = configModified();
		if (stamp != configStamp) {
			configStamp = stamp;
			config = Config.load(LOGGER);
		}
	}

	/** Layout for the current config on a screen of the given GUI size. */
	public static Geometry geometry(int screenW, int screenH) {
		Config config = instance.config;
		Layout l = LAYOUTS[config.sizeIndex()];

		int height = l.pad() * 2 + l.art();
		int x = config.anchorRight() ? screenW - l.width() - config.offsetX : config.offsetX;
		int y = config.anchorBottom() ? screenH - height - config.offsetY : config.offsetY;

		int top = y + l.pad();
		int textX = x + l.pad();
		if (config.showArt) {
			textX += l.art() + l.pad() + 2;
		}
		int textW = x + l.width() - l.pad() - textX;

		// Rows are spread over the height of the art: title at the top, bar at the bottom,
		// time just above the bar and the artist halfway in between.
		int barY = top + l.art() - l.barHeight();
		int timeY = barY - 13;
		int titleY = top + 2;
		int artistY;
		int lyricY = -1;
		// On the large size, with Kaiku running, the artist moves up under the title and the
		// current lyric line sits in the gap that frees up above the time.
		boolean lyrics = config.showLyrics && config.sizeIndex() == 2
				&& instance.kaiku != null && instance.kaiku.state() != null;
		if (lyrics) {
			artistY = titleY + 12;
			int artistEnd = artistY + 9;
			lyricY = artistEnd + (timeY - artistEnd - 9) / 2;
		} else {
			artistY = (titleY + timeY) / 2;
		}

		return new Geometry(x, y, l.width(), height, l.art(), l.pad(),
				textX, textW, titleY, artistY, lyricY, timeY, barY, l.barHeight());
	}

	private void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		reloadConfigIfChanged();
		if (!config.enabled) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();

		MediaState media = poller.state();
		if (media == null) {
			art.update("", 0);
			return;
		}

		Font font = mc.font;
		long now = System.currentTimeMillis();
		Geometry g = geometry(graphics.guiWidth(), graphics.guiHeight());

		boolean showArt = config.showArt;
		// Ask for the art at its real on-screen pixel size so it is never stretched.
		int artPixels = (int) Math.round(g.artSize() * mc.getWindow().getGuiScale());
		art.update(showArt ? media.artUrl() : "", artPixels);
		boolean drawArt = showArt && art.isReady();

		graphics.fill(g.x(), g.y(), g.x() + g.width(), g.y() + g.height(), COLOR_PANEL);

		if (showArt) {
			int artX = g.x() + g.pad();
			int artY = g.y() + g.pad();
			if (drawArt) {
				graphics.blit(RenderPipelines.GUI_TEXTURED, art.id(), artX, artY,
						0f, 0f, g.artSize(), g.artSize(), art.size(), art.size(), art.size(), art.size());
			} else {
				graphics.fill(artX, artY, artX + g.artSize(), artY + g.artSize(), COLOR_BAR_BG);
			}
		}

		String title = media.title().isEmpty() ? "Unknown title" : media.title();
		String artist = media.artist().isEmpty() ? "Unknown artist" : media.artist();

		graphics.text(font, boldTitle(font, title, g.textW()), g.textX(), g.titleY(), COLOR_TITLE, false);
		graphics.text(font, clip(font, artist, g.textW()), g.textX(), g.artistY(), COLOR_ARTIST, false);

		if (g.lyricY() >= 0) {
			KaikuPoller.State k = kaiku.state();
			// Only show it when Kaiku is on the same track the widget is showing.
			if (k != null && KaikuPoller.sameTrack(k.title(), media.title())) {
				drawLyric(graphics, font, g, k, now);
			}
		}

		// A clock that follows the (once-a-second) readings gently, so the bar moves evenly.
		double smoothMs = barClock.update(media.currentPositionMicros(now) / 1000.0, media.playing(), now);
		long pos = Math.round(smoothMs * 1000.0);
		String time = format(pos) + (media.lengthMicros() > 0 ? " / " + format(media.lengthMicros()) : "");
		graphics.text(font, time, g.textX(), g.timeY(), COLOR_TIME, false);

		graphics.fill(g.textX(), g.barY(), g.textX() + g.textW(), g.barY() + g.barHeight(), COLOR_BAR_BG);
		float progress = media.lengthMicros() > 0
				? (float) Math.max(0.0, Math.min(1.0, (double) pos / (double) media.lengthMicros()))
				: 0f;
		// Fractions of a pixel: whole columns in full colour plus one column blended with the
		// track colour, so the bar grows smoothly instead of jumping a pixel at a time.
		float exact = g.textW() * progress;
		int whole = (int) exact;
		float fraction = exact - whole;
		int barColor = media.playing() ? COLOR_BAR_FG : COLOR_BAR_PAUSED;
		if (whole > 0) {
			graphics.fill(g.textX(), g.barY(), g.textX() + whole, g.barY() + g.barHeight(), barColor);
		}
		if (fraction > 0.02f && whole < g.textW()) {
			graphics.fill(g.textX() + whole, g.barY(), g.textX() + whole + 1, g.barY() + g.barHeight(),
					Smoothing.blend(COLOR_BAR_BG, barColor, fraction));
		}

		if (controlsVisible) {
			drawControls(graphics, font, g, media);
		}
	}

	/**
	 * The lyric line. With word timings it is karaoke-style: sung words in the accent colour,
	 * upcoming words dimmed, and the current word filling from white to the accent colour as it
	 * is sung. Without them it is one plain colour.
	 */
	private void drawLyric(GuiGraphicsExtractor graphics, Font font, Geometry g, KaikuPoller.State k, long now) {
		KaikuPoller.Lyrics lyrics = kaiku.lyrics();
		// Only trust the lyrics (text, line and word times) if they were fetched for this very track.
		if (lyrics != null && !lyrics.key().equals(k.key())) {
			lyrics = null;
		}
		// The song position, advanced evenly every frame.
		double lyricMs = k.positionNow(now);
		if (k.positionMs() >= 0) {
			lyricMs = lyricClock.update(lyricMs, k.playing(), now);
		}

		// Which line is being sung. `kaiku --ctl watch status` only prints when the line changes and
		// the poll only reads about once a second, so a quick line (or word) can go by unreported and
		// would be skipped. So work it out from the line start times and the clock above -- but only
		// while that agrees with the line Kaiku itself reported (if it does not, say because of a
		// lyrics offset, trust Kaiku).
		int lineIndex = k.lyricIndex();
		String lineText = k.lyric();
		if (lyrics != null && k.positionMs() >= 0 && lyrics.lineAgrees(k.lyricIndex(), k.positionMs(), 500)) {
			int fromTimes = lyrics.lineAt(lyricMs);
			if (fromTimes >= 0) {
				lineIndex = fromTimes;
				// Kaiku's own text for the line it reported, the lyrics' text for any other.
				if (fromTimes != k.lyricIndex() || lineText.isEmpty()) {
					lineText = lyrics.textOf(fromTimes);
				}
			}
		}
		if (lineText.isEmpty()) {
			return; // an instrumental gap
		}
		List<String> words = lyrics == null ? null : lyrics.wordsOf(lineIndex);

		// Same for the word: from the word start times and the clock.
		int wordIndex = lineIndex == k.lyricIndex() ? k.lyricWord() : -1;
		if (lyrics != null && words != null && k.positionMs() >= 0) {
			// A line taken from the times was already checked against Kaiku above; Kaiku's own line
			// needs its reported word to agree with the word times.
			boolean trusted = lineIndex != k.lyricIndex()
					|| (wordIndex >= 0 && wordIndex < words.size()
							&& lyrics.agrees(lineIndex, wordIndex, k.positionMs(), 400));
			if (trusted) {
				int fromTimes = lyrics.wordAt(lineIndex, lyricMs);
				if (fromTimes != -2) {
					wordIndex = fromTimes;
				}
			}
		}
		List<LyricLine.Segment> segments = LyricLine.segments(lineText, words, wordIndex);
		String full = LyricLine.text(segments);

		// Width of every character and which colour it gets. Surrogate pairs count once.
		int n = full.length();
		int[] cum = new int[n + 1];
		int[] color = new int[n];
		int at = 0;
		for (LyricLine.Segment segment : segments) {
			int c = lyricColor(segment.state());
			for (int j = 0; j < segment.text().length(); j++) {
				color[at++] = c;
			}
		}
		for (int i = 0; i < n; ) {
			int codePoint = full.codePointAt(i);
			int len = Character.charCount(codePoint);
			int w = font.width(new String(Character.toChars(codePoint)));
			for (int j = 0; j < len; j++) {
				cum[i + j + 1] = cum[i + j] + (j == 0 ? w : 0);
			}
			i += len;
		}

		// The word being sung fills left to right, letter by letter, from white to the accent
		// colour. `swept` is how many pixels of it are done (-1 when there are no word times).
		int currentStart = -1;
		int currentEnd = -1;
		int charPos = 0;
		for (LyricLine.Segment segment : segments) {
			if (segment.state() == LyricLine.State.CURRENT) {
				currentStart = charPos;
				currentEnd = charPos + segment.text().length();
				break;
			}
			charPos += segment.text().length();
		}
		float swept = -1f;
		if (k.positionMs() >= 0) {
			if (currentStart >= 0 && lyrics != null) {
				long wordStart = lyrics.wordStart(lineIndex, wordIndex);
				long wordEnd = lyrics.wordEnd(lineIndex, wordIndex);
				if (LyricScroll.hasTiming(wordStart, wordEnd)) {
					int trimmed = currentEnd;
					while (trimmed > currentStart && full.charAt(trimmed - 1) == ' ') {
						trimmed--; // the space after a word is not part of the sweep
					}
					int wordWidth = cum[trimmed] - cum[currentStart];
					swept = Smoothing.progress(lyricMs, wordStart, wordEnd) * wordWidth;
					for (int i = currentStart; i < currentEnd; i++) {
						float covered = Smoothing.coverage(
								cum[i] - cum[currentStart], cum[i + 1] - cum[currentStart], swept);
						color[i] = Smoothing.blend(COLOR_TITLE, COLOR_BAR_FG, covered);
					}
				}
			}
		}

		int textW = g.textW();
		int maxOffset = Math.max(0, cum[n] - textW);

		// A new line (or new track) starts from the left again.
		String id = k.key() + "#" + lineIndex + "#" + lineText;
		if (!id.equals(lyricId)) {
			lyricId = id;
			lyricOffset = 0f;
			lyricShownAt = now;
			lyricFrameAt = now;
		}

		if (maxOffset == 0) {
			lyricOffset = 0f;
		} else if (segments.get(0).state() != LyricLine.State.PLAIN) {
			// Word-synced: follow the singing. With word times the target is the leading edge of
			// the highlight, so the line glides; without them it is the end of the current word.
			float target;
			if (currentStart >= 0) {
				float edge = swept >= 0 ? cum[currentStart] + swept : cum[currentEnd];
				target = LyricScroll.followOffset(Math.round(edge), textW, maxOffset);
			} else if (segments.get(segments.size() - 1).state() == LyricLine.State.SUNG) {
				target = maxOffset; // the line is finished: show its end
			} else {
				target = 0f; // not started: show its beginning
			}
			lyricOffset = LyricScroll.smooth(lyricOffset, target, now - lyricFrameAt, 140f);
		} else {
			// Line-timed only: sweep across the line over its own time slot.
			long start = lyrics == null ? -1 : lyrics.startOf(lineIndex);
			long next = lyrics == null ? -1 : lyrics.endOf(lineIndex);
			long end = next >= 0 ? next : start + 4000; // last line: assume a few seconds
			if (LyricScroll.hasTiming(start, end)) {
				lyricOffset = LyricScroll.timedOffset(Math.round(lyricMs), start, end, maxOffset);
			} else {
				lyricOffset = LyricScroll.marqueeOffset(now - lyricShownAt, maxOffset);
			}
		}
		lyricFrameAt = now;

		// Draw only the characters that fully fit inside the widget at this offset.
		int offset = Math.round(lyricOffset);
		int[] range = LyricScroll.visibleRange(full, cum, offset, textW);
		int first = range[0];
		int last = range[1];
		int runStart = first;
		for (int i = first + 1; i <= last; i++) {
			if (i == last || color[i] != color[runStart]) {
				graphics.text(font, full.substring(runStart, i), g.textX() + cum[runStart] - offset,
						g.lyricY(), color[runStart], false);
				runStart = i;
			}
		}
	}

	private static int lyricColor(LyricLine.State state) {
		return switch (state) {
			case PLAIN -> COLOR_LYRIC;
			case SUNG -> COLOR_BAR_FG;
			case CURRENT -> COLOR_TITLE;
			case UPCOMING -> COLOR_LYRIC_UPCOMING;
		};
	}

	/** Previous / play-pause / next, drawn in the same pass as the widget so they are part of it. */
	private static void drawControls(GuiGraphicsExtractor graphics, Font font, Geometry g, MediaState media) {
		int[] xs = controlXs(g);
		int y = controlY(g);
		String[] labels = {"|<", media.playing() ? "||" : ">", ">|"};
		for (int i = 0; i < 3; i++) {
			int x = xs[i];
			boolean hover = cursorX >= x && cursorX < x + CONTROL_WIDTH
					&& cursorY >= y && cursorY < y + CONTROL_HEIGHT;
			graphics.fill(x, y, x + CONTROL_WIDTH, y + CONTROL_HEIGHT, COLOR_CONTROL_BORDER);
			graphics.fill(x + 1, y + 1, x + CONTROL_WIDTH - 1, y + CONTROL_HEIGHT - 1,
					hover ? COLOR_CONTROL_HOVER : COLOR_CONTROL_FILL);
			int labelX = x + (CONTROL_WIDTH - font.width(labels[i])) / 2;
			int labelY = y + (CONTROL_HEIGHT - 8) / 2;
			graphics.text(font, labels[i], labelX, labelY, COLOR_TITLE, false);
		}
	}

	/** The title in bold, shortened with "..." if the bold text would not fit. */
	private static Component boldTitle(Font font, String text, int maxWidth) {
		Component full = Component.literal(text).withStyle(ChatFormatting.BOLD);
		if (font.width(full) <= maxWidth) {
			return full;
		}
		int limit = maxWidth - font.width(Component.literal("...").withStyle(ChatFormatting.BOLD));
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			Component next = Component.literal(sb.toString() + text.charAt(i)).withStyle(ChatFormatting.BOLD);
			if (font.width(next) > limit) {
				break;
			}
			sb.append(text.charAt(i));
		}
		return Component.literal(sb + "...").withStyle(ChatFormatting.BOLD);
	}

	private static String clip(Font font, String text, int maxWidth) {
		if (font.width(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "...";
		int limit = maxWidth - font.width(ellipsis);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			if (font.width(sb.toString() + text.charAt(i)) > limit) {
				break;
			}
			sb.append(text.charAt(i));
		}
		return sb + ellipsis;
	}

	private static String format(long micros) {
		long totalSeconds = Math.max(0, micros / 1_000_000L);
		return (totalSeconds / 60) + ":" + String.format("%02d", totalSeconds % 60);
	}
}
