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
		return new Tex(new DynamicTexture(() -> name, image));
	}

	public static void setPixelARGB(NativeImage image, int x, int y, int argb) {
		image.setPixel(x, y, argb);
	}

	public DynamicTexture raw() {
		return texture;
	}

	public void close() {
		texture.close();
	}
}
