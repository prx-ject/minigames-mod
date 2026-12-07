package dev.minigames.ui;

import com.mojang.blaze3d.platform.NativeImage;

import dev.minigames.MinigamesClient;
import dev.minigames.chat.Emojis;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;

/**
 * All emoji sprites packed into one small texture, built from {@link Emojis}' pixel data the first
 * time one is drawn. Between {@link #begin} and {@link #end} every emoji drawn goes into one GUI
 * element (see {@link TexBatch}); outside a batch each one is drawn on its own.
 */
public final class EmojiAtlas {
	private static final int COLS = 8;
	/** Cell size: the sprite plus a 1 px transparent gutter so neighbours never bleed in. */
	private static final int CELL = Emojis.SIZE + 1;
	private static final TexBatch BATCH = new TexBatch();
	private static DynamicTexture texture;
	private static boolean failed, batching;
	private static int texW, texH;

	private EmojiAtlas() {
	}

	private static boolean ensure() {
		if (texture != null) return true;
		if (failed) return false;
		try {
			int n = Emojis.count();
			int rows = (n + COLS - 1) / COLS;
			texW = COLS * CELL;
			texH = rows * CELL;
			NativeImage img = new NativeImage(texW, texH, true);
			for (int i = 0; i < n; i++) {
				int[] px = Emojis.pixels(i);
				int ox = (i % COLS) * CELL, oy = (i / COLS) * CELL;
				for (int y = 0; y < Emojis.SIZE; y++) {
					for (int x = 0; x < Emojis.SIZE; x++) img.setPixel(ox + x, oy + y, px[y * Emojis.SIZE + x]);
				}
			}
			texture = new DynamicTexture(() -> "minigames emoji", img);
			return true;
		} catch (Throwable t) {
			failed = true;
			MinigamesClient.LOGGER.warn("Minigames: couldn't build the emoji atlas", t);
			return false;
		}
	}

	public static void begin() {
		batching = true;
		BATCH.clear();
	}

	public static void end(GuiGraphicsExtractor g) {
		batching = false;
		if (!BATCH.isEmpty() && ensure()) BATCH.flush(g, texture.getTextureView(), texture.getSampler());
		BATCH.clear();
	}

	/** Draws emoji `index` with its top left at (x, y), size x size GUI units. */
	public static void draw(GuiGraphicsExtractor g, int index, float x, float y, float size) {
		if (index < 0 || index >= Emojis.count() || !ensure()) return;
		float u0 = (index % COLS) * CELL / (float) texW, v0 = (index / COLS) * CELL / (float) texH;
		float u1 = u0 + Emojis.SIZE / (float) texW, v1 = v0 + Emojis.SIZE / (float) texH;
		BATCH.quad(x, y, x + size, y + size, u0, u1, v0, v1);
		if (!batching) {
			BATCH.flush(g, texture.getTextureView(), texture.getSampler());
		}
	}
}
