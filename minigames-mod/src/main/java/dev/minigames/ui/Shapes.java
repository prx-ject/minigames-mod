package dev.minigames.ui;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

import org.joml.Matrix3x2f;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;

import dev.minigames.MinigamesClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

/**
 * Collects many solid rectangles and hands them to the GUI renderer as ONE element.
 *
 * <p>Why: Minecraft 26.3's {@code GuiRenderState} places every new element by scanning the
 * elements already submitted for overlaps, so the cost of a frame grows with the square of the
 * element count. Rounded corners made of 1-pixel rows turned one card into ~60 elements and a
 * Wordweave frame into ~10,000, which is what dropped the frame rate. One element per shape (or per
 * batch of shapes) draws exactly the same pixels with a few hundred elements.
 */
public final class Shapes {
	/** x0, y0, x1, y1, color per quad. */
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

	/** Submits everything collected so far as one element using the current pose and scissor, then clears. */
	public void flush(dev.minigames.mc.Gfx gfx) {
		if (len == 0) return;
		GuiGraphicsExtractor g = gfx.raw();
		GuiRenderState state = renderState(g);
		if (state == null) {
			// fallback: plain fills (slow but correct)
			for (int i = 0; i < len; i += 5) g.fill(quads[i], quads[i + 1], quads[i + 2], quads[i + 3], quads[i + 4]);
			len = 0;
			return;
		}
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
		for (int i = 0; i < len; i += 5) {
			minX = Math.min(minX, quads[i]);
			minY = Math.min(minY, quads[i + 1]);
			maxX = Math.max(maxX, quads[i + 2]);
			maxY = Math.max(maxY, quads[i + 3]);
		}
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = scissor(g);
		ScreenRectangle bounds = new ScreenRectangle(minX, minY, maxX - minX, maxY - minY).transformMaxBounds(pose);
		if (scissor != null) bounds = scissor.intersection(bounds);
		if (bounds != null) state.addGuiElement(new Element(pose, Arrays.copyOf(quads, len), scissor, bounds));
		len = 0;
	}

	private record Element(Matrix3x2f pose, int[] quads, ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer vc) {
			for (int i = 0; i < quads.length; i += 5) {
				float x0 = quads[i], y0 = quads[i + 1], x1 = quads[i + 2], y1 = quads[i + 3];
				int c = quads[i + 4];
				vc.addVertexWith2DPose(pose, x0, y0).setColor(c);
				vc.addVertexWith2DPose(pose, x0, y1).setColor(c);
				vc.addVertexWith2DPose(pose, x1, y1).setColor(c);
				vc.addVertexWith2DPose(pose, x1, y0).setColor(c);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI;
		}

		@Override
		public TextureSetup textureSetup() {
			return TextureSetup.noTexture();
		}
	}

	// ----- access to the extractor's private render state and scissor stack -----

	private static final MethodHandle RENDER_STATE, SCISSOR_STACK, SCISSOR_PEEK;

	static {
		MethodHandle rs = null, ss = null, peek = null;
		try {
			MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(GuiGraphicsExtractor.class, MethodHandles.lookup());
			Field f = GuiGraphicsExtractor.class.getDeclaredField("guiRenderState");
			rs = lookup.unreflectGetter(f);
			Field s = GuiGraphicsExtractor.class.getDeclaredField("scissorStack");
			ss = lookup.unreflectGetter(s);
			Method m = s.getType().getDeclaredMethod("peek");
			m.setAccessible(true);
			peek = MethodHandles.privateLookupIn(s.getType(), MethodHandles.lookup()).unreflect(m);
		} catch (Throwable t) {
			MinigamesClient.LOGGER.warn("Minigames: fast shape drawing unavailable, using plain fills", t);
			rs = ss = peek = null;
		}
		RENDER_STATE = rs;
		SCISSOR_STACK = ss;
		SCISSOR_PEEK = peek;
	}

	static GuiRenderState renderState(GuiGraphicsExtractor g) {
		if (RENDER_STATE == null) return null;
		try {
			return (GuiRenderState) RENDER_STATE.invoke(g);
		} catch (Throwable t) {
			return null;
		}
	}

	static ScreenRectangle scissor(GuiGraphicsExtractor g) {
		try {
			return (ScreenRectangle) SCISSOR_PEEK.invoke(SCISSOR_STACK.invoke(g));
		} catch (Throwable t) {
			return null;
		}
	}
}
