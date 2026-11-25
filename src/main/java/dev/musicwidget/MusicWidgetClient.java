package dev.musicwidget;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;

public final class MusicWidgetClient implements ClientModInitializer {
	public static final String MOD_ID = "musicwidget";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final int PANEL_WIDTH = 190;
	private static final int PAD = 4;
	private static final int ART = 40;
	private static final int BAR_HEIGHT = 3;

	private static final int COLOR_PANEL = 0xB0101018;
	private static final int COLOR_TITLE = 0xFFFFFFFF;
	private static final int COLOR_ARTIST = 0xFFB0B0C0;
	private static final int COLOR_TIME = 0xFF808090;
	private static final int COLOR_BAR_BG = 0xFF3A3A4A;
	private static final int COLOR_BAR_FG = 0xFF7AA2F7;
	private static final int COLOR_BAR_PAUSED = 0xFF8A8A9A;

	private Config config;
	private MediaPoller poller;
	private final ArtTexture art = new ArtTexture();
	private long configStamp;
	private long nextConfigCheck;

	@Override
	public void onInitializeClient() {
		config = Config.load(LOGGER);
		config.save(LOGGER);
		configStamp = configModified();
		if (!config.enabled) {
			// Still register below so setting enabled=true later takes effect live.
			LOGGER.info("Music widget is disabled in the config");
		}

		poller = new MediaPoller(config.playerctlPath, config.player, config.pollMillis, LOGGER::warn);
		poller.start();

		HudElementRegistry.attachElementBefore(
				VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "widget"),
				this::render);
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

	private void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		reloadConfigIfChanged();
		if (!config.enabled) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();

		MediaState media = poller.state();
		if (media == null) {
			art.update("");
			return;
		}

		Font font = mc.font;
		long now = System.currentTimeMillis();
		int screenW = graphics.guiWidth();
		int screenH = graphics.guiHeight();

		boolean showArt = config.showArt;
		art.update(showArt ? media.artUrl() : "");
		boolean drawArt = showArt && art.isReady();

		int height = PAD * 2 + ART;
		int x = config.anchorRight() ? screenW - PANEL_WIDTH - config.offsetX : config.offsetX;
		int y = config.anchorBottom() ? screenH - height - config.offsetY : config.offsetY;

		graphics.fill(x, y, x + PANEL_WIDTH, y + height, COLOR_PANEL);

		int textX = x + PAD;
		if (showArt) {
			int artX = x + PAD;
			int artY = y + PAD;
			if (drawArt) {
				graphics.blit(RenderPipelines.GUI_TEXTURED, art.id(), artX, artY,
						0f, 0f, ART, ART, ArtTexture.SIZE, ArtTexture.SIZE, ArtTexture.SIZE, ArtTexture.SIZE);
			} else {
				graphics.fill(artX, artY, artX + ART, artY + ART, COLOR_BAR_BG);
			}
			textX = artX + ART + PAD + 2;
		}
		int textW = x + PANEL_WIDTH - PAD - textX;

		String title = media.title().isEmpty() ? "Unknown title" : media.title();
		String artist = media.artist().isEmpty() ? "Unknown artist" : media.artist();

		graphics.text(font, clip(font, title, textW), textX, y + PAD + 2, COLOR_TITLE, false);
		graphics.text(font, clip(font, artist, textW), textX, y + PAD + 13, COLOR_ARTIST, false);

		long pos = media.currentPositionMicros(now);
		String time = format(pos) + (media.lengthMicros() > 0 ? " / " + format(media.lengthMicros()) : "");
		graphics.text(font, time, textX, y + PAD + 24, COLOR_TIME, false);

		int barY = y + PAD + ART - BAR_HEIGHT - 2;
		graphics.fill(textX, barY, textX + textW, barY + BAR_HEIGHT, COLOR_BAR_BG);
		int filled = Math.round(textW * media.progress(now));
		if (filled > 0) {
			graphics.fill(textX, barY, textX + filled, barY + BAR_HEIGHT,
					media.playing() ? COLOR_BAR_FG : COLOR_BAR_PAUSED);
		}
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
