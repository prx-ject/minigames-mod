package dev.minigames.mc;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.renderer.texture.DynamicTexture;

/** A texture the mod builds at runtime (emoji atlas, GIF frames). */
public final class Tex {
	private final DynamicTexture texture;

	private Tex(DynamicTexture texture) {
		this.texture = texture;
	}

	/** Uploads an image; the texture owns it from then on. */
	public static Tex of(String name, NativeImage image) {
		return new Tex(new DynamicTexture(image));
	}

	public static void setPixelARGB(NativeImage image, int x, int y, int argb) {
		// 1.20.1's setPixelRGBA takes ABGR
		image.setPixelRGBA(x, y, (argb & 0xFF00FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16));
	}

	public int id() {
		return texture.getId();
	}

	public void close() {
		texture.close();
	}
}
