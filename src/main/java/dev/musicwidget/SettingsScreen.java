package dev.musicwidget;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * In-game settings: where the widget sits, how big it is, and what it shows.
 * Every click is applied and saved immediately, so the widget updates behind the menu.
 */
public final class SettingsScreen extends Screen {
	private static final int COLUMN_WIDTH = 200;
	private static final int HALF = 98;
	private static final int STEP = 2;
	private static final int MAX_OFFSET = 400;

	private final Screen parent;

	private Button topLeft;
	private Button topRight;
	private Button bottomLeft;
	private Button bottomRight;
	private Button xLabel;
	private Button yLabel;
	private Button sizeButton;
	private Button artButton;
	private Button enabledButton;
	private Button lyricsButton;

	private int titleY;

	public SettingsScreen(Screen parent) {
		super(Component.literal("Music Widget"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int left = this.width / 2 - COLUMN_WIDTH / 2;
		int right = left + COLUMN_WIDTH - HALF;
		int top = Math.max(26, this.height / 2 - 100);
		titleY = top - 16;

		// Position: the four corners.
		topLeft = add(left, top, HALF, b -> setCorner(false, false));
		topRight = add(right, top, HALF, b -> setCorner(false, true));
		bottomLeft = add(left, top + 24, HALF, b -> setCorner(true, false));
		bottomRight = add(right, top + 24, HALF, b -> setCorner(true, true));

		// Distance from the screen edges.
		add(left, top + 52, 20, "-", b -> changeOffsetX(-STEP));
		xLabel = add(left + 22, top + 52, COLUMN_WIDTH - 44, b -> { });
		xLabel.active = false;
		add(left + COLUMN_WIDTH - 20, top + 52, 20, "+", b -> changeOffsetX(STEP));

		add(left, top + 76, 20, "-", b -> changeOffsetY(-STEP));
		yLabel = add(left + 22, top + 76, COLUMN_WIDTH - 44, b -> { });
		yLabel.active = false;
		add(left + COLUMN_WIDTH - 20, top + 76, 20, "+", b -> changeOffsetY(STEP));

		// Look and visibility.
		sizeButton = add(left, top + 104, COLUMN_WIDTH, b -> {
			Config c = MusicWidgetClient.config();
			c.setSizeIndex(c.sizeIndex() + 1);
			changed();
		});
		artButton = add(left, top + 128, HALF, b -> {
			Config c = MusicWidgetClient.config();
			c.showArt = !c.showArt;
			changed();
		});
		enabledButton = add(right, top + 128, HALF, b -> {
			Config c = MusicWidgetClient.config();
			c.enabled = !c.enabled;
			changed();
		});

		lyricsButton = add(left, top + 152, COLUMN_WIDTH, b -> {
			Config c = MusicWidgetClient.config();
			c.showLyrics = !c.showLyrics;
			changed();
		});

		add(left, top + 180, COLUMN_WIDTH, "Done", b -> this.onClose());

		refresh();
	}

	private Button add(int x, int y, int w, Button.OnPress action) {
		return add(x, y, w, "", action);
	}

	private Button add(int x, int y, int w, String label, Button.OnPress action) {
		Button button = Button.builder(Component.literal(label), action).bounds(x, y, w, 20).build();
		this.addRenderableWidget(button);
		return button;
	}

	private void setCorner(boolean bottom, boolean right) {
		MusicWidgetClient.config().setAnchor(bottom, right);
		changed();
	}

	private void changeOffsetX(int delta) {
		Config c = MusicWidgetClient.config();
		c.offsetX = Math.max(0, Math.min(MAX_OFFSET, c.offsetX + delta));
		changed();
	}

	private void changeOffsetY(int delta) {
		Config c = MusicWidgetClient.config();
		c.offsetY = Math.max(0, Math.min(MAX_OFFSET, c.offsetY + delta));
		changed();
	}

	private void changed() {
		MusicWidgetClient.saveConfig();
		refresh();
	}

	private void refresh() {
		Config c = MusicWidgetClient.config();
		boolean right = c.anchorRight();
		boolean bottom = c.anchorBottom();

		topLeft.setMessage(corner("Top Left", !bottom && !right));
		topRight.setMessage(corner("Top Right", !bottom && right));
		bottomLeft.setMessage(corner("Bottom Left", bottom && !right));
		bottomRight.setMessage(corner("Bottom Right", bottom && right));

		xLabel.setMessage(Component.literal("Gap from " + (right ? "right" : "left") + " edge: " + c.offsetX));
		yLabel.setMessage(Component.literal("Gap from " + (bottom ? "bottom" : "top") + " edge: " + c.offsetY));

		String size = Config.SIZES[c.sizeIndex()];
		sizeButton.setMessage(Component.literal("Size: " + Character.toUpperCase(size.charAt(0)) + size.substring(1)));
		artButton.setMessage(Component.literal("Album art: " + (c.showArt ? "On" : "Off")));
		enabledButton.setMessage(Component.literal("Widget: " + (c.enabled ? "On" : "Off")));
		lyricsButton.setMessage(Component.literal("Lyrics (Kaiku, large size): " + (c.showLyrics ? "On" : "Off")));
	}

	private static Component corner(String name, boolean selected) {
		Component text = Component.literal(name);
		return selected ? Component.literal(name).withStyle(ChatFormatting.GREEN) : text;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		String title = "Music Widget";
		graphics.text(this.font, title, this.width / 2 - this.font.width(title) / 2, titleY, 0xFFFFFFFF, true);
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(parent);
	}
}
