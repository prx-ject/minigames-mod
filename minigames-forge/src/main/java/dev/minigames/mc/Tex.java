package dev.minigames.mc;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.renderer.texture.DynamicTexture;

/** A texture the mod builds at runtime (emoji atlas, GIF frames, scratch-off foil). */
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

	/** Changes one pixel of the texture's own image; call {@link #upload()} after a batch of them. */
	public void setPixel(int x, int y, int argb) {
		NativeImage pixels = texture.getPixels();
		if (pixels != null) setPixelARGB(pixels, x, y, argb);
	}

	/** Sends the changed image to the GPU (render thread). */
	public void upload() {
		texture.upload();
	}

	public void close() {
		texture.close();
	}
}
