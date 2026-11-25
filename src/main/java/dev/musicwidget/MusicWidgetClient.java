package dev.musicwidget;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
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

	/** Pixel sizes for one widget size. */
	private record Layout(int width, int art, int pad, int barHeight) {}

	private static final Layout[] LAYOUTS = {
			new Layout(190, 40, 4, 3), // small
			new Layout(240, 52, 7, 4), // medium
			new Layout(290, 64, 8, 4), // large
	};

	private static final int COLOR_PANEL = 0xB0101018;
	private static final int COLOR_TITLE = 0xFFFFFFFF;
	private static final int COLOR_ARTIST = 0xFFB0B0C0;
	private static final int COLOR_TIME = 0xFF808090;
	private static final int COLOR_BAR_BG = 0xFF3A3A4A;
	private static final int COLOR_BAR_FG = 0xFF7AA2F7;
	private static final int COLOR_BAR_PAUSED = 0xFF8A8A9A;

	private static MusicWidgetClient instance;

	private Config config;
	private MediaPoller poller;
	private final ArtTexture art = new ArtTexture();
	private long configStamp;
	private long nextConfigCheck;
	private KeyMapping openSettingsKey;

	/** Current settings; always fetch fresh because the file can be reloaded. */
	public static Config config() {
		return instance.config;
	}

	/** Saves the current settings without triggering a reload of our own write. */
	public static void saveConfig() {
		instance.config.save(LOGGER);
		instance.configStamp = configModified();
	}

	@Override
	public void onInitializeClient() {
		instance = this;
		config = Config.load(LOGGER);
		config.save(LOGGER);
		configStamp = configModified();

		poller = new MediaPoller(config.playerctlPath, config.player, config.pollMillis, LOGGER::warn);
		poller.start();

		HudElementRegistry.attachElementBefore(
				VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "widget"),
				this::render);

		KeyMapping.Category category = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		openSettingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key." + MOD_ID + ".open_settings",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_K,
				category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openSettingsKey.consumeClick()) {
				client.gui.setScreen(new SettingsScreen(client.gui.screen()));
			}
		});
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
			art.update("", 0);
			return;
		}

		Font font = mc.font;
		long now = System.currentTimeMillis();
		int screenW = graphics.guiWidth();
		int screenH = graphics.guiHeight();

		Layout l = LAYOUTS[config.sizeIndex()];
		boolean showArt = config.showArt;
		// Ask for the art at its real on-screen pixel size so it is never stretched.
		int artPixels = (int) Math.round(l.art() * mc.getWindow().getGuiScale());
		art.update(showArt ? media.artUrl() : "", artPixels);
		boolean drawArt = showArt && art.isReady();

		int height = l.pad() * 2 + l.art();
		int x = config.anchorRight() ? screenW - l.width() - config.offsetX : config.offsetX;
		int y = config.anchorBottom() ? screenH - height - config.offsetY : config.offsetY;

		graphics.fill(x, y, x + l.width(), y + height, COLOR_PANEL);

		int top = y + l.pad();
		int textX = x + l.pad();
		if (showArt) {
			int artX = x + l.pad();
			if (drawArt) {
				graphics.blit(RenderPipelines.GUI_TEXTURED, art.id(), artX, top,
						0f, 0f, l.art(), l.art(), art.size(), art.size(), art.size(), art.size());
			} else {
				graphics.fill(artX, top, artX + l.art(), top + l.art(), COLOR_BAR_BG);
			}
			textX = artX + l.art() + l.pad() + 2;
		}
		int textW = x + l.width() - l.pad() - textX;

		String title = media.title().isEmpty() ? "Unknown title" : media.title();
		String artist = media.artist().isEmpty() ? "Unknown artist" : media.artist();

		// Rows are spread over the height of the art: title at the top, bar at the bottom,
		// time just above the bar and the artist halfway in between.
		int barY = top + l.art() - l.barHeight();
		int timeY = barY - 13;
		int titleY = top + 2;
		int artistY = (titleY + timeY) / 2;

		graphics.text(font, clip(font, title, textW), textX, titleY, COLOR_TITLE, false);
		graphics.text(font, clip(font, artist, textW), textX, artistY, COLOR_ARTIST, false);

		long pos = media.currentPositionMicros(now);
		String time = format(pos) + (media.lengthMicros() > 0 ? " / " + format(media.lengthMicros()) : "");
		graphics.text(font, time, textX, timeY, COLOR_TIME, false);

		graphics.fill(textX, barY, textX + textW, barY + l.barHeight(), COLOR_BAR_BG);
		int filled = Math.round(textW * media.progress(now));
		if (filled > 0) {
			graphics.fill(textX, barY, textX + filled, barY + l.barHeight(),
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
