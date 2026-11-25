package dev.musicwidget;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * An input-only screen. While it is open the HUD widget draws the previous / play-pause /
 * next buttons itself (see MusicWidgetClient), so they are part of the widget. This screen
 * draws nothing: it frees the mouse cursor, tells the HUD where the cursor is for hover
 * highlighting, and owns invisible buttons that receive the clicks.
 * Press the controls key again (or Escape) to hide them.
 */
public final class ControlsScreen extends Screen {
	private final Screen parent;

	public ControlsScreen(Screen parent) {
		super(Component.literal("Music Widget Controls"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		MusicWidgetClient.Geometry g = MusicWidgetClient.geometry(this.width, this.height);
		int[] xs = MusicWidgetClient.controlXs(g);
		int y = MusicWidgetClient.controlY(g);

		click(xs[0], y, b -> MusicWidgetClient.previous());
		click(xs[1], y, b -> MusicWidgetClient.playPause());
		click(xs[2], y, b -> MusicWidgetClient.next());

		MusicWidgetClient.setControlsVisible(true);
		MusicWidgetClient.LOGGER.info("Controls shown at y={} x={}, {}, {} (screen {}x{})",
				y, xs[0], xs[1], xs[2], this.width, this.height);
	}

	/** An invisible real button: it only exists so the game delivers clicks to us. */
	private void click(int x, int y, Button.OnPress action) {
		this.addRenderableWidget(Button.builder(Component.empty(), action)
				.bounds(x, y, MusicWidgetClient.CONTROL_WIDTH, MusicWidgetClient.CONTROL_HEIGHT)
				.build());
	}

	/** No dimming and no blur: the base class draws the menu background here, so draw nothing. */
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
	}

	/** Keep the game running (in singleplayer, screens pause it by default). */
	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		// Draw nothing here; just report the cursor so the HUD can highlight a hovered button.
		MusicWidgetClient.setCursor(mouseX, mouseY);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (MusicWidgetClient.controlsKey().matches(event)) {
			this.onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void removed() {
		MusicWidgetClient.setControlsVisible(false);
		MusicWidgetClient.setCursor(-1, -1);
		super.removed();
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(parent);
	}
}
