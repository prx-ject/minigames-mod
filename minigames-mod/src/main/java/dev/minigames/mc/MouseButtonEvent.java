package dev.minigames.mc;

/** A mouse click as the shared screens see it. button() uses this Minecraft version's InputConstants codes. */
public final class MouseButtonEvent {
	private final net.minecraft.client.input.MouseButtonEvent raw;

	MouseButtonEvent(net.minecraft.client.input.MouseButtonEvent raw) {
		this.raw = raw;
	}

	public net.minecraft.client.input.MouseButtonEvent raw() {
		return raw;
	}

	public double x() {
		return raw.x();
	}

	public double y() {
		return raw.y();
	}

	public int button() {
		return raw.button();
	}

	/** The same click at another position. */
	public MouseButtonEvent at(double x, double y) {
		return new MouseButtonEvent(new net.minecraft.client.input.MouseButtonEvent(x, y, raw.buttonInfo()));
	}
}
