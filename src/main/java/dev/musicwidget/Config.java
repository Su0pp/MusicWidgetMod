package dev.musicwidget;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Settings stored in config/musicwidget.json. Most options apply live: save the
 * file while the game is running and the widget updates within a second.
 * (player, playerctlPath and pollMillis need a restart.)
 */
public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public boolean enabled = true;
	public boolean showArt = true;

	/** One of: top_left, top_right, bottom_left, bottom_right. */
	public String anchor = "bottom_right";

	/** Gap in GUI pixels between the widget and the screen edges named by the anchor. */
	public int offsetX = 6;
	public int offsetY = 6;

	/** Path to the playerctl binary. */
	public String playerctlPath = "playerctl";

	/** Optional player name (e.g. "spotify"); empty uses playerctl's default choice. */
	public String player = "";

	public long pollMillis = 1000;

	public boolean anchorRight() {
		return normalizedAnchor().endsWith("right");
	}

	public boolean anchorBottom() {
		return normalizedAnchor().startsWith("bottom");
	}

	private String normalizedAnchor() {
		String a = anchor == null ? "" : anchor.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
		return switch (a) {
			case "top_left", "top_right", "bottom_left", "bottom_right" -> a;
			default -> "bottom_right";
		};
	}

	public static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("musicwidget.json");
	}

	public static Config load(Logger log) {
		Path path = path();
		Config config = new Config();
		if (Files.exists(path)) {
			try {
				Config read = GSON.fromJson(Files.readString(path), Config.class);
				if (read != null) {
					config = read;
				}
			} catch (IOException | RuntimeException e) {
				log.warn("Could not read {}, using defaults", path, e);
			}
		}
		return config;
	}

	/** Writes the file so newly added options show up in existing configs. */
	public void save(Logger log) {
		try {
			Files.writeString(path(), GSON.toJson(this));
		} catch (IOException e) {
			log.warn("Could not write {}", path(), e);
		}
	}
}
