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
 * as a GUI texture. Decoding happens off-thread; the GPU upload happens on the
 * render thread.
 */
public final class ArtTexture {
	public static final int SIZE = 64;

	private static final Identifier ID = Identifier.fromNamespaceAndPath("musicwidget", "album_art");
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private String requestedUrl = "";
	private volatile BufferedImage pending;
	private volatile boolean pendingClear;
	private DynamicTexture texture;
	private boolean ready;

	/** Call every frame from the render thread with the current art URL. */
	public void update(String url) {
		if (url == null) {
			url = "";
		}
		if (!url.equals(requestedUrl)) {
			requestedUrl = url;
			pending = null;
			pendingClear = true;
			if (!url.isEmpty()) {
				final String wanted = url;
				Thread t = new Thread(() -> load(wanted), "musicwidget-art");
				t.setDaemon(true);
				t.start();
			}
		}

		if (pendingClear) {
			pendingClear = false;
			ready = false;
		}

		BufferedImage image = pending;
		if (image != null) {
			pending = null;
			upload(image);
		}
	}

	public boolean isReady() {
		return ready;
	}

	public Identifier id() {
		return ID;
	}

	private void load(String url) {
		try {
			byte[] bytes = fetch(url);
			if (bytes == null) {
				return;
			}
			BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
			if (src == null) {
				return;
			}
			BufferedImage scaled = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = scaled.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			// Center-crop to a square so non-square art is not stretched.
			int side = Math.min(src.getWidth(), src.getHeight());
			int sx = (src.getWidth() - side) / 2;
			int sy = (src.getHeight() - side) / 2;
			g.drawImage(src, 0, 0, SIZE, SIZE, sx, sy, sx + side, sy + side, null);
			g.dispose();
			// Only publish if this is still the art that was asked for.
			if (url.equals(requestedUrl)) {
				pending = scaled;
			}
		} catch (Exception e) {
			MusicWidgetClient.LOGGER.debug("Could not load album art {}", url, e);
		}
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
				// Cap at 8 MiB so a bad URL cannot eat memory.
				return in.readNBytes(8 * 1024 * 1024);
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
			ready = true;
		} catch (Exception e) {
			MusicWidgetClient.LOGGER.warn("Could not upload album art", e);
			ready = false;
		}
	}
}
