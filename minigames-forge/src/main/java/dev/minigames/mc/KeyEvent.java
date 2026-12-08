package dev.minigames.mc;

/** A key press as the shared screens see it. key() uses this Minecraft version's InputConstants codes. */
public final class KeyEvent {
	private final int key, scancode, modifiers;

	KeyEvent(int key, int scancode, int modifiers) {
		this.key = key;
		this.scancode = scancode;
		this.modifiers = modifiers;
	}

	public int key() {
		return key;
	}

	public int scancode() {
		return scancode;
	}

	public int modifiers() {
		return modifiers;
	}
}
