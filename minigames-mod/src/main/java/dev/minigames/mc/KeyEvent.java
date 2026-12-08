package dev.minigames.mc;

/** A key press as the shared screens see it. key() uses this Minecraft version's InputConstants codes. */
public final class KeyEvent {
	private final net.minecraft.client.input.KeyEvent raw;

	KeyEvent(net.minecraft.client.input.KeyEvent raw) {
		this.raw = raw;
	}

	public net.minecraft.client.input.KeyEvent raw() {
		return raw;
	}

	public int key() {
		return raw.key();
	}
}
