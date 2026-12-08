package dev.minigames.ui;

import java.util.Arrays;

import org.joml.Matrix4f;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;

import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;

/**
 * Collects solid rectangles (the rows that make up rounded panels, dots and pieces) and draws them
 * all in one go. On 1.20.1 that's a single vertex buffer per flush instead of one draw per fill.
 */
public final class Shapes {
	private int[] quads = new int[5 * 64];
	private int len;

	public boolean isEmpty() {
		return len == 0;
	}

	public void clear() {
		len = 0;
	}

	public void quad(int x0, int y0, int x1, int y1, int color) {
		if (x0 >= x1 || y0 >= y1 || (color >>> 24) == 0) return;
		if (len + 5 > quads.length) quads = Arrays.copyOf(quads, quads.length * 2);
		quads[len++] = x0;
		quads[len++] = y0;
		quads[len++] = x1;
		quads[len++] = y1;
		quads[len++] = color;
	}

	public void flush(Gfx gfx) {
		if (len == 0) return;
		GuiGraphics g = gfx.raw();
		g.flush();
		RenderSystem.setShader(GameRenderer::getPositionColorShader);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		Matrix4f m = g.pose().last().pose();
		BufferBuilder bb = Tesselator.getInstance().getBuilder();
		bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
		for (int i = 0; i < len; i += 5) {
			float x0 = quads[i], y0 = quads[i + 1], x1 = quads[i + 2], y1 = quads[i + 3];
			int c = quads[i + 4];
			int a = c >>> 24, r = (c >> 16) & 0xFF, gr = (c >> 8) & 0xFF, b = c & 0xFF;
			bb.vertex(m, x0, y0, 0).color(r, gr, b, a).endVertex();
			bb.vertex(m, x0, y1, 0).color(r, gr, b, a).endVertex();
			bb.vertex(m, x1, y1, 0).color(r, gr, b, a).endVertex();
			bb.vertex(m, x1, y0, 0).color(r, gr, b, a).endVertex();
		}
		BufferUploader.drawWithShader(bb.end());
		RenderSystem.disableBlend();
		len = 0;
	}
}
