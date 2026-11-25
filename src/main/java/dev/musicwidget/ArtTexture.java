package dev.musicwidget;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Loads album art from an MPRIS art URL (file:// or http(s)://) and exposes it
 * as a GUI texture. The original image is kept in memory and rescaled to the exact
 * number of screen pixels it is drawn at, so it stays sharp at any widget size or
 * GUI scale. Decoding and scaling happen off-thread; the GPU upload happens on the
 * render thread.
 */
public final class ArtTexture {
	private static final int MIN_SIZE = 16;
	private static final int MAX_SIZE = 1024;

	private static final Identifier ID = Identifier.fromNamespaceAndPath("musicwidget", "album_art");
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private String requestedUrl = "";
	/** Bumped whenever the URL changes so late background results can be discarded. */
	private volatile int generation;
	/** Decoded original image, or null while loading. */
	private volatile BufferedImage source;
	/** Scaled image waiting for upload on the render thread. */
	private volatile BufferedImage pending;

	private DynamicTexture texture;
	private boolean ready;
	private int builtSize = -1;
	private int buildingSize = -1;

	/**
	 * Call every frame from the render thread.
	 *
	 * @param url        art URL, or empty for none
	 * @param targetSize the on-screen size in real pixels (GUI size times GUI scale)
	 */
	public void update(String url, int targetSize) {
		if (url == null) {
			url = "";
		}
		targetSize = Math.max(MIN_SIZE, Math.min(MAX_SIZE, targetSize));

		if (!url.equals(requestedUrl)) {
			requestedUrl = url;
			generation++;
			source = null;
			pending = null;
			ready = false;
			builtSize = -1;
			buildingSize = -1;
			if (!url.isEmpty()) {
				startLoad(url, generation);
			}
		}

		BufferedImage src = source;
		if (src != null && targetSize != builtSize && targetSize != buildingSize) {
			buildingSize = targetSize;
			startScale(src, targetSize, generation);
		}

		BufferedImage scaled = pending;
		if (scaled != null) {
			pending = null;
			upload(scaled);
		}
	}

	public boolean isReady() {
		return ready;
	}

	/** Width and height of the uploaded texture in pixels. */
	public int size() {
		return builtSize;
	}

	public Identifier id() {
		return ID;
	}

	private void startLoad(String url, int gen) {
		Thread t = new Thread(() -> {
			try {
				byte[] bytes = fetch(url);
				if (bytes == null) {
					return;
				}
				BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
				if (image != null && gen == generation) {
					source = image;
				}
			} catch (Exception e) {
				MusicWidgetClient.LOGGER.debug("Could not load album art {}", url, e);
			}
		}, "musicwidget-art-load");
		t.setDaemon(true);
		t.start();
	}

	private void startScale(BufferedImage src, int size, int gen) {
		Thread t = new Thread(() -> {
			try {
				BufferedImage scaled = scale(src, size);
				if (gen == generation) {
					pending = scaled;
				}
			} catch (Exception e) {
				MusicWidgetClient.LOGGER.debug("Could not scale album art", e);
			}
		}, "musicwidget-art-scale");
		t.setDaemon(true);
		t.start();
	}

	/** Center-crops to a square, then halves repeatedly before the last step so big covers do not alias. */
	static BufferedImage scale(BufferedImage src, int size) {
		int side = Math.min(src.getWidth(), src.getHeight());
		int sx = (src.getWidth() - side) / 2;
		int sy = (src.getHeight() - side) / 2;

		BufferedImage current = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = current.createGraphics();
		g.drawImage(src, 0, 0, side, side, sx, sy, sx + side, sy + side, null);
		g.dispose();

		while (current.getWidth() >= size * 2) {
			current = resize(current, current.getWidth() / 2);
		}
		if (current.getWidth() != size) {
			current = resize(current, size);
		}
		return current;
	}

	private static BufferedImage resize(BufferedImage in, int size) {
		BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(in, 0, 0, size, size, null);
		g.dispose();
		return out;
	}

	private static byte[] fetch(String url) throws Exception {
		URI uri = URI.create(url);
		String scheme = uri.getScheme();
		if ("file".equalsIgnoreCase(scheme)) {
			return Files.readAllBytes(Path.of(uri));
		}
		if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
			HttpResponse<InputStream> res = HTTP.send(
					HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
					HttpResponse.BodyHandlers.ofInputStream());
			if (res.statusCode() / 100 != 2) {
				return null;
			}
			try (InputStream in = res.body()) {
				// Cap at 16 MiB so a bad URL cannot eat memory.
				return in.readNBytes(16 * 1024 * 1024);
			}
		}
		return null;
	}

	private void upload(BufferedImage image) {
		try {
			// NativeImage only reads PNG, so go through PNG bytes.
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			ImageIO.write(image, "png", png);
			NativeImage native_ = NativeImage.read(new ByteArrayInputStream(png.toByteArray()));

			Minecraft mc = Minecraft.getInstance();
			if (texture != null) {
				mc.getTextureManager().release(ID);
			}
			texture = new DynamicTexture(() -> "musicwidget album art", native_);
			mc.getTextureManager().register(ID, texture);
			builtSize = image.getWidth();
			ready = true;
		} catch (Exception e) {
			MusicWidgetClient.LOGGER.warn("Could not upload album art", e);
			ready = false;
		}
	}
}
