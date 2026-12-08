package dev.minigames.mc;

/** A mouse click as the shared screens see it. button() uses this Minecraft version's InputConstants codes. */
public final class MouseButtonEvent {
	private final double x, y;
	private final int button;

	MouseButtonEvent(double x, double y, int button) {
		this.x = x;
		this.y = y;
		this.button = button;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}

	public int button() {
		return button;
	}

	/** The same click at another position. */
	public MouseButtonEvent at(double x, double y) {
		return new MouseButtonEvent(x, y, button);
	}
}
