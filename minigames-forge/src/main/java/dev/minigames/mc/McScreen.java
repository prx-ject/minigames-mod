package dev.minigames.mc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base of the mod's screens on 1.20.1. It turns Minecraft's drawing and input calls into the
 * version-neutral ones the shared screens override ({@link Gfx}, {@link KeyEvent},
 * {@link MouseButtonEvent}), and back again for anything they pass on with super.
 */
public abstract class McScreen extends Screen {
	protected McScreen(String title) {
		super(Component.literal(title));
	}

	// ----- drawing -----

	@Override
	public final void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		Gfx gfx = Gfx.of(g);
		// 1.20.1 screens draw their own background; 26.3 does it for them
		extractBackground(gfx, mouseX, mouseY, partialTick);
		extractRenderState(gfx, mouseX, mouseY, partialTick);
		gfx.flushTooltip();
	}

	/** The screen's contents. The default draws vanilla widgets such as text boxes. */
	public void extractRenderState(Gfx g, int mouseX, int mouseY, float partialTick) {
		super.render(g.raw(), mouseX, mouseY, partialTick);
	}

	public void extractBackground(Gfx g, int mouseX, int mouseY, float partialTick) {
		super.renderBackground(g.raw());
	}

	@Override
	public final void resize(Minecraft mc, int w, int h) {
		resize(w, h);
	}

	public void resize(int w, int h) {
		super.resize(Minecraft.getInstance(), w, h);
	}

	// ----- input -----

	@Override
	public final boolean keyPressed(int key, int scancode, int modifiers) {
		return keyPressed(new KeyEvent(key, scancode, modifiers));
	}

	public boolean keyPressed(KeyEvent event) {
		return super.keyPressed(event.key(), event.scancode(), event.modifiers());
	}

	@Override
	public final boolean keyReleased(int key, int scancode, int modifiers) {
		return keyReleased(new KeyEvent(key, scancode, modifiers));
	}

	public boolean keyReleased(KeyEvent event) {
		return super.keyReleased(event.key(), event.scancode(), event.modifiers());
	}

	@Override
	public final boolean mouseClicked(double x, double y, int button) {
		return mouseClicked(new MouseButtonEvent(x, y, button), false);
	}

	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		return super.mouseClicked(event.x(), event.y(), event.button());
	}

	@Override
	public final boolean mouseReleased(double x, double y, int button) {
		return mouseReleased(new MouseButtonEvent(x, y, button));
	}

	public boolean mouseReleased(MouseButtonEvent event) {
		return super.mouseReleased(event.x(), event.y(), event.button());
	}

	@Override
	public final boolean mouseDragged(double x, double y, int button, double dx, double dy) {
		return mouseDragged(new MouseButtonEvent(x, y, button), dx, dy);
	}

	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		return super.mouseDragged(event.x(), event.y(), event.button(), dx, dy);
	}

	@Override
	public final boolean mouseScrolled(double x, double y, double delta) {
		return mouseScrolled(x, y, 0, delta);
	}

	/** 26.3-style scroll with a horizontal and a vertical amount (1.20.1 only has vertical). */
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		return super.mouseScrolled(x, y, scrollY);
	}
}
