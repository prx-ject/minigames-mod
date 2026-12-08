package dev.minigames.mc;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base of the mod's screens on 26.3. It turns Minecraft's drawing and input calls into the
 * version-neutral ones the shared screens override ({@link Gfx}, {@link KeyEvent},
 * {@link MouseButtonEvent}), and back again for anything they pass on with super.
 */
public abstract class McScreen extends Screen {
	protected McScreen(String title) {
		super(Component.literal(title));
	}

	// ----- drawing -----

	@Override
	public final void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		extractRenderState(Gfx.of(g), mouseX, mouseY, partialTick);
	}

	public void extractRenderState(Gfx g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g.raw(), mouseX, mouseY, partialTick);
	}

	@Override
	public final void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		extractBackground(Gfx.of(g), mouseX, mouseY, partialTick);
	}

	public void extractBackground(Gfx g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g.raw(), mouseX, mouseY, partialTick);
	}

	// ----- input -----

	@Override
	public final boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		return keyPressed(new KeyEvent(event));
	}

	public boolean keyPressed(KeyEvent event) {
		return super.keyPressed(event.raw());
	}

	@Override
	public final boolean keyReleased(net.minecraft.client.input.KeyEvent event) {
		return keyReleased(new KeyEvent(event));
	}

	public boolean keyReleased(KeyEvent event) {
		return super.keyReleased(event.raw());
	}

	@Override
	public final boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		return mouseClicked(new MouseButtonEvent(event), doubleClick);
	}

	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		return super.mouseClicked(event.raw(), doubleClick);
	}

	@Override
	public final boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
		return mouseReleased(new MouseButtonEvent(event));
	}

	public boolean mouseReleased(MouseButtonEvent event) {
		return super.mouseReleased(event.raw());
	}

	@Override
	public final boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
		return mouseDragged(new MouseButtonEvent(event), dx, dy);
	}

	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		return super.mouseDragged(event.raw(), dx, dy);
	}
}
