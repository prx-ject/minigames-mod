package dev.minigames.ui;

import java.util.Arrays;

import org.joml.Matrix3x2f;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

/**
 * Like {@link Shapes}, but for textured quads from one texture (the emoji atlas): many sprites
 * become ONE GUI element, so a chat full of emoji doesn't add hundreds of elements.
 */
final class TexBatch {
	/** x0, y0, x1, y1, u0, u1, v0, v1 per quad. */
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

	/** Submits the collected quads as one element with the current pose and scissor, then clears. */
	void flush(dev.minigames.mc.Gfx gfx, dev.minigames.mc.Tex tex) {
		if (len == 0) return;
		GuiGraphicsExtractor g = gfx.raw();
		GpuTextureView view = tex.raw().getTextureView();
		GpuSampler sampler = tex.raw().getSampler();
		GuiRenderState state = Shapes.renderState(g);
		if (state == null) {
			for (int i = 0; i < len; i += 8) {
				g.blit(view, sampler, Math.round(quads[i]), Math.round(quads[i + 1]), Math.round(quads[i + 2]), Math.round(quads[i + 3]),
						quads[i + 4], quads[i + 5], quads[i + 6], quads[i + 7]);
			}
			len = 0;
			return;
		}
		float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
		for (int i = 0; i < len; i += 8) {
			minX = Math.min(minX, quads[i]);
			minY = Math.min(minY, quads[i + 1]);
			maxX = Math.max(maxX, quads[i + 2]);
			maxY = Math.max(maxY, quads[i + 3]);
		}
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = Shapes.scissor(g);
		int bx = (int) Math.floor(minX), by = (int) Math.floor(minY);
		ScreenRectangle bounds = new ScreenRectangle(bx, by, (int) Math.ceil(maxX) - bx, (int) Math.ceil(maxY) - by).transformMaxBounds(pose);
		if (scissor != null) bounds = scissor.intersection(bounds);
		if (bounds != null) {
			state.addGuiElement(new Element(pose, Arrays.copyOf(quads, len), TextureSetup.singleTexture(view, sampler), scissor, bounds));
		}
		len = 0;
	}

	private record Element(Matrix3x2f pose, float[] quads, TextureSetup textureSetup, ScreenRectangle scissorArea, ScreenRectangle bounds)
			implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer vc) {
			for (int i = 0; i < quads.length; i += 8) {
				float x0 = quads[i], y0 = quads[i + 1], x1 = quads[i + 2], y1 = quads[i + 3];
				float u0 = quads[i + 4], u1 = quads[i + 5], v0 = quads[i + 6], v1 = quads[i + 7];
				vc.addVertexWith2DPose(pose, x0, y0).setUv(u0, v0).setColor(-1);
				vc.addVertexWith2DPose(pose, x0, y1).setUv(u0, v1).setColor(-1);
				vc.addVertexWith2DPose(pose, x1, y1).setUv(u1, v1).setColor(-1);
				vc.addVertexWith2DPose(pose, x1, y0).setUv(u1, v0).setColor(-1);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI_TEXTURED;
		}
	}
}
