package dev.minigames.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Base for the mod's screens. Draws a dimmed backdrop, animates the panel in, and handles
 * buttons in an immediate-mode style: each frame, {@link #button} draws a button and remembers
 * where it is, and clicks are matched against those spots.
 */
public abstract class UiScreen extends Screen {
	public enum Style { PRIMARY, SECONDARY, GHOST, DANGER, SUCCESS }

	private record Hit(int x, int y, int w, int h, Runnable action) {
	}

	private final List<Hit> hits = new ArrayList<>();
	private final Map<String, Float> hover = new HashMap<>();
	private long openedAt = MinigamesClient.now();
	private long lastFrame = MinigamesClient.now();
	protected float dt;
	protected int mouseX, mouseY;

	protected UiScreen(String title) {
		super(Component.literal(title));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** 0 to 1 over the first moments after opening. */
	protected float openProgress() {
		return Theme.easeOut((MinigamesClient.now() - openedAt) / 220f);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		float a = Theme.clamp((MinigamesClient.now() - openedAt) / 180f);
		if (MinigamesClient.config().clearBackdrop && minecraft != null && minecraft.level != null) {
			// "See the world clearly": just a faint shade so the panel still stands out
			a *= 0.22f;
		}
		g.fillGradient(0, 0, width, height, Theme.alpha(Theme.BACKDROP_TOP, a), Theme.alpha(Theme.BACKDROP_BOTTOM, a));
	}

	// ----- the panel, for telling clicks on the game apart from clicks on the world -----

	private int panelX, panelY, panelW = -1, panelH;

	/** Records where this frame's main panel is (in screen coordinates before the open animation). */
	protected void panel(int x, int y, int w, int h) {
		panelX = x;
		panelY = y;
		panelW = w;
		panelH = h;
	}

	private boolean outsidePanel(double mx, double my) {
		return panelW > 0 && (mx < panelX || my < panelY || mx >= panelX + panelW || my >= panelY + panelH);
	}

	/** True while a text box has the keyboard, so movement keys typed into it don't move the player. */
	public boolean isTyping() {
		return getFocused() instanceof net.minecraft.client.gui.components.EditBox box && box.isFocused() && box.visible;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		long now = MinigamesClient.now();
		dt = Math.min(0.1f, (now - lastFrame) / 1000f);
		lastFrame = now;
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		hits.clear();

		float p = openProgress();
		float scale = 0.94f + 0.06f * p;
		g.pose().pushMatrix();
		g.pose().translate(width / 2f, height / 2f + (1 - p) * 10);
		g.pose().scale(scale, scale);
		g.pose().translate(-width / 2f, -height / 2f);
		drawContents(g);
		drawExtras(g);
		g.pose().popMatrix();

		super.extractRenderState(g, mouseX, mouseY, partialTick); // vanilla widgets such as text boxes
	}

	@Override
	public void added() {
		super.added();
		// a pinned game screen is reused when it's brought back, so replay the open animation
		openedAt = MinigamesClient.now();
	}

	/**
	 * Draws just the panel, scaled by {@code scale} with its top left corner at (x, y), for the
	 * pinned view. No backdrop and no hover: the mouse belongs to the game while pinned.
	 */
	void drawPinned(GuiGraphicsExtractor g, int guiW, int guiH, float x, float y, float scale) {
		if (width != guiW || height != guiH) resize(guiW, guiH);
		long now = MinigamesClient.now();
		dt = Math.min(0.1f, (now - lastFrame) / 1000f);
		lastFrame = now;
		mouseX = mouseY = -10000;
		hits.clear();
		if (panelW <= 0) panel(0, 0, width, height);
		int bx = panelX, by = panelY, bw = panelW, bh = panelH;
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.pose().translate(-bx, -by);
		g.enableScissor(bx - 8, by - 8, bx + bw + 8, by + bh + 10);
		drawContents(g);
		g.disableScissor();
		g.pose().popMatrix();
		hits.clear();
	}

	/** The panel's size as last drawn, {w, h}; w is 0 before the first frame. */
	int[] panelSize() {
		return new int[] {Math.max(0, panelW), panelH};
	}

	/** Draw the screen. Use {@link #button} for anything clickable. */
	protected abstract void drawContents(GuiGraphicsExtractor g);

	/** Drawn after the contents in the full-size view only (not when pinned). */
	protected void drawExtras(GuiGraphicsExtractor g) {
	}

	/** Where this frame's panel is: {x, y, w, h}. */
	protected int[] panelRect() {
		return new int[] {panelX, panelY, panelW, panelH};
	}

	/**
	 * True when clicks must not change anything (watching someone else's match). Only buttons with
	 * the keys "leave", "menu" or starting with "spec:" still work then.
	 */
	protected boolean blocksInput() {
		return false;
	}

	private boolean allowHit;

	protected boolean isHovered(int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	/** Animated 0..1 hover amount for an element with the given key. */
	protected float hoverAnim(String key, boolean hovered) {
		float v = hover.getOrDefault(key, 0f);
		v = Theme.approach(v, hovered ? 1f : 0f, dt, 18f);
		hover.put(key, v);
		return v;
	}

	/** Registers a clickable area for this frame. */
	protected void clickable(int x, int y, int w, int h, Runnable action) {
		if (blocksInput() && !allowHit) return;
		hits.add(new Hit(x, y, w, h, action));
	}

	/** Draws a rounded pill button and makes it clickable. */
	protected void button(GuiGraphicsExtractor g, String key, String label, int x, int y, int w, int h, Style style, boolean enabled, Runnable action) {
		boolean hovered = enabled && isHovered(x, y, w, h);
		float hv = hoverAnim(key, hovered);
		int fill, edge, textColor;
		switch (style) {
			case PRIMARY -> {
				fill = Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv);
				edge = Theme.lerp(0xFF6A4BF0, 0xFFA894FF, hv);
				textColor = 0xFFFFFFFF;
			}
			case SUCCESS -> {
				fill = Theme.lerp(0xFF1F6B4D, 0xFF268A62, hv);
				edge = Theme.lerp(0xFF2A8A63, Theme.GREEN, hv);
				textColor = 0xFFFFFFFF;
			}
			case DANGER -> {
				fill = Theme.lerp(Theme.SURFACE, 0xFF4A1F25, hv);
				edge = Theme.lerp(Theme.SURFACE_EDGE, Theme.RED, hv);
				textColor = Theme.lerp(0xFFFF8A8A, 0xFFFFFFFF, hv);
			}
			case GHOST -> {
				fill = Theme.lerp(Theme.PANEL, Theme.SURFACE_HOVER, hv);
				edge = Theme.lerp(Theme.PANEL, Theme.SURFACE_EDGE, hv);
				textColor = Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv);
			}
			default -> {
				fill = Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv);
				edge = Theme.lerp(Theme.SURFACE_EDGE, 0xFF3A4150, hv);
				textColor = Theme.TEXT;
			}
		}
		if (!enabled) {
			fill = Theme.SURFACE;
			edge = Theme.SURFACE_EDGE;
			textColor = Theme.TEXT_FAINT;
		}
		int lift = Math.round(hv);
		Theme.card(g, x, y - lift, w, h, h / 2, fill, edge);
		Theme.textCentered(g, font, label, x + w / 2, y - lift + (h - 8) / 2, textColor);
		if (enabled) {
			allowHit = key.equals("leave") || key.equals("menu") || key.startsWith("spec:");
			clickable(x, y, w, h, action);
			allowHit = false;
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) return true;
		double mx = event.x(), my = event.y();
		// "Attack and use outside the board": clicks on the world around the panel
		if (outsidePanel(mx, my) && dev.minigames.BackgroundInput.click(event.button())) return true;
		// 26.3 uses SDL button numbers: left is 1 (InputConstants.MOUSE_BUTTON_LEFT), not GLFW's 0.
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit h = hits.get(i);
			if (mx >= h.x && mx < h.x + h.w && my >= h.y && my < h.y + h.h) {
				MinigamesClient.click();
				h.action.run();
				return true;
			}
		}
		return false;
	}
}
