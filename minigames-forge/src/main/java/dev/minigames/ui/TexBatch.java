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
import dev.minigames.mc.Tex;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;

/** Collects textured quads from one texture (the emoji atlas) and draws them in one go. */
final class TexBatch {
	private float[] quads = new float[8 * 32];
	private int len;

	boolean isEmpty() {
		return len == 0;
	}

	void quad(float x0, float y0, float x1, float y1, float u0, float u1, float v0, float v1) {
		if (len + 8 > quads.length) quads = Arrays.copyOf(quads, quads.length * 2);
		quads[len++] = x0;
		quads[len++] = y0;
		quads[len++] = x1;
		quads[len++] = y1;
		quads[len++] = u0;
		quads[len++] = u1;
		quads[len++] = v0;
		quads[len++] = v1;
	}

	void clear() {
		len = 0;
	}

	void flush(Gfx gfx, Tex tex) {
		if (len == 0) return;
		GuiGraphics g = gfx.raw();
		g.flush();
		RenderSystem.setShaderTexture(0, tex.id());
		RenderSystem.setShader(GameRenderer::getPositionTexShader);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		Matrix4f m = g.pose().last().pose();
		BufferBuilder bb = Tesselator.getInstance().getBuilder();
		bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
		for (int i = 0; i < len; i += 8) {
			float x0 = quads[i], y0 = quads[i + 1], x1 = quads[i + 2], y1 = quads[i + 3];
			float u0 = quads[i + 4], u1 = quads[i + 5], v0 = quads[i + 6], v1 = quads[i + 7];
			bb.vertex(m, x0, y0, 0).uv(u0, v0).endVertex();
			bb.vertex(m, x0, y1, 0).uv(u0, v1).endVertex();
			bb.vertex(m, x1, y1, 0).uv(u1, v1).endVertex();
			bb.vertex(m, x1, y0, 0).uv(u1, v0).endVertex();
		}
		BufferUploader.drawWithShader(bb.end());
		RenderSystem.disableBlend();
		len = 0;
	}
}
