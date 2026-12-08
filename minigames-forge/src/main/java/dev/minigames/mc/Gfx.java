package dev.minigames.mc;

import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The mod's drawing surface. Shared code draws through this, and each Minecraft version supplies
 * its own: this one (1.20.1) maps the 26.3-style calls onto {@link GuiGraphics}.
 */
public final class Gfx {
	private final GuiGraphics g;
	private final Pose pose;
	private Font tipFont;
	private List<Component> tipLines;
	private int tipX, tipY;

	private Gfx(GuiGraphics g) {
		this.g = g;
		this.pose = new Pose(g.pose());
	}

	public static Gfx of(GuiGraphics g) {
		return new Gfx(g);
	}

	public GuiGraphics raw() {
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
		g.drawString(font, s, x, y, color, shadow);
	}

	/**
	 * Clips drawing to a rectangle given in the current pose's coordinates. 1.20.1's own scissor
	 * ignores the pose, so the corners are transformed here first (26.3 does that itself).
	 */
	public void enableScissor(int x0, int y0, int x1, int y1) {
		Matrix4f m = g.pose().last().pose();
		Vector3f a = m.transformPosition(x0, y0, 0, new Vector3f());
		Vector3f b = m.transformPosition(x1, y1, 0, new Vector3f());
		g.enableScissor((int) Math.floor(Math.min(a.x, b.x)), (int) Math.floor(Math.min(a.y, b.y)),
				(int) Math.ceil(Math.max(a.x, b.x)), (int) Math.ceil(Math.max(a.y, b.y)));
	}

	public void disableScissor() {
		g.disableScissor();
	}

	public void item(ItemStack stack, int x, int y) {
		g.renderItem(stack, x, y);
	}

	/** A tooltip at a screen position, drawn once the screen is done (outside any pose). */
	public void setComponentTooltipForNextFrame(Font font, List<Component> lines, int x, int y) {
		tipFont = font;
		tipLines = lines;
		tipX = x;
		tipY = y;
	}

	/** Draws the tooltip asked for during this frame, if any. */
	void flushTooltip() {
		if (tipLines == null) return;
		g.renderComponentTooltip(tipFont, tipLines, tipX, tipY);
		tipLines = null;
	}

	/** 26.3 sorts GUI elements into strata; 1.20.1 draws in call order, so there's nothing to do. */
	public void nextStratum() {
	}

	/** Draws part of a texture: u and v are 0..1. */
	public void blit(Tex tex, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1) {
		g.flush();
		RenderSystem.setShaderTexture(0, tex.id());
		RenderSystem.setShader(GameRenderer::getPositionTexShader);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		Matrix4f m = g.pose().last().pose();
		BufferBuilder bb = Tesselator.getInstance().getBuilder();
		bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
		bb.vertex(m, x0, y0, 0).uv(u0, v0).endVertex();
		bb.vertex(m, x0, y1, 0).uv(u0, v1).endVertex();
		bb.vertex(m, x1, y1, 0).uv(u1, v1).endVertex();
		bb.vertex(m, x1, y0, 0).uv(u1, v0).endVertex();
		BufferUploader.drawWithShader(bb.end());
		RenderSystem.disableBlend();
	}

	/** The 2D transform stack (a PoseStack underneath). */
	public static final class Pose {
		private final PoseStack m;

		Pose(PoseStack m) {
			this.m = m;
		}

		public PoseStack raw() {
			return m;
		}

		public void pushMatrix() {
			m.pushPose();
		}

		public void popMatrix() {
			m.popPose();
		}

		public void translate(float x, float y) {
			m.translate(x, y, 0);
		}

		public void scale(float x, float y) {
			m.scale(x, y, 1);
		}
	}
}
