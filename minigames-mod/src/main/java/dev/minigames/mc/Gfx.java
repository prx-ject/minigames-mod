package dev.minigames.mc;

import java.util.List;

import org.joml.Matrix3x2fStack;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The mod's drawing surface. Shared code draws through this, and each Minecraft version supplies
 * its own: this one (26.3) passes straight through to {@link GuiGraphicsExtractor}.
 */
public final class Gfx {
	private final GuiGraphicsExtractor g;
	private final Pose pose;

	private Gfx(GuiGraphicsExtractor g) {
		this.g = g;
		this.pose = new Pose(g.pose());
	}

	public static Gfx of(GuiGraphicsExtractor g) {
		return new Gfx(g);
	}

	public GuiGraphicsExtractor raw() {
		return g;
	}

	public Pose pose() {
		return pose;
	}

	public int guiWidth() {
		return g.guiWidth();
	}

	public int guiHeight() {
		return g.guiHeight();
	}

	public void fill(int x0, int y0, int x1, int y1, int color) {
		g.fill(x0, y0, x1, y1, color);
	}

	public void fillGradient(int x0, int y0, int x1, int y1, int top, int bottom) {
		g.fillGradient(x0, y0, x1, y1, top, bottom);
	}

	public void text(Font font, String s, int x, int y, int color, boolean shadow) {
		g.text(font, s, x, y, color, shadow);
	}

	/** Clips drawing to a rectangle (in the current pose's coordinates). */
	public void enableScissor(int x0, int y0, int x1, int y1) {
		g.enableScissor(x0, y0, x1, y1);
	}

	public void disableScissor() {
		g.disableScissor();
	}

	public void item(ItemStack stack, int x, int y) {
		g.item(stack, x, y);
	}

	public void setComponentTooltipForNextFrame(Font font, List<Component> lines, int x, int y) {
		g.setComponentTooltipForNextFrame(font, lines, x, y);
	}

	/** Everything drawn after this goes on top of everything drawn before (26.3 sorts GUI elements). */
	public void nextStratum() {
		g.nextStratum();
	}

	/** Draws part of a texture: u and v are 0..1. */
	public void blit(Tex tex, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1) {
		g.blit(tex.raw().getTextureView(), tex.raw().getSampler(), x0, y0, x1, y1, u0, u1, v0, v1);
	}

	/** The 2D transform stack. */
	public static final class Pose {
		private final Matrix3x2fStack m;

		Pose(Matrix3x2fStack m) {
			this.m = m;
		}

		public Matrix3x2fStack raw() {
			return m;
		}

		public void pushMatrix() {
			m.pushMatrix();
		}

		public void popMatrix() {
			m.popMatrix();
		}

		public void translate(float x, float y) {
			m.translate(x, y);
		}

		public void scale(float x, float y) {
			m.scale(x, y);
		}

		/** Turns everything drawn after it clockwise by this many radians around the current origin. */
		public void rotate(float radians) {
			m.rotate(radians);
		}
	}
}
