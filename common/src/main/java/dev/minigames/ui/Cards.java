package dev.minigames.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.minigames.game.BlackjackSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;

/**
 * Playing cards drawn at real pixel size: rounded white cards with suit shapes, or a patterned back.
 * Every card body of a frame goes into one GUI element (see {@link Shapes}); the rank letters are
 * drawn on top when the batch is flushed. Cards fan out to the right, so a later card never covers
 * an earlier card's corner.
 */
public final class Cards {
	static final int RED = 0xFFD63B45, BLACK = 0xFF1E2128;
	private static final int FACE = 0xFFF7F6F1, FACE_EDGE = 0xFFB9BEC8;
	private static final int BACK_EDGE = 0xFFE8E2D6;
	private static int BACK = 0xFF8E2B36, BACK_DARK = 0xFF6E1F29, BACK_SUIT = 0xFFB23A47;

	/** The card back from the chip shop: red (the default), blue, green, purple, black or gold. */
	public static void setBack(String id) {
		int[] c = switch (id == null ? "" : id) {
			case "blue" -> new int[] {0xFF2B4E8E, 0xFF1F3A6E, 0xFF3A63B2};
			case "green" -> new int[] {0xFF2B7A4B, 0xFF1F5C38, 0xFF3A9A60};
			case "purple" -> new int[] {0xFF5B2B8E, 0xFF431F6E, 0xFF7A3AB2};
			case "black" -> new int[] {0xFF2A2D35, 0xFF15171C, 0xFF4A4F5C};
			case "gold" -> new int[] {0xFFB8862B, 0xFF8C641C, 0xFFE8C058};
			default -> new int[] {0xFF8E2B36, 0xFF6E1F29, 0xFFB23A47};
		};
		BACK = c[0];
		BACK_DARK = c[1];
		BACK_SUIT = c[2];
	}

	/** A card back's main colour (for the shop's swatches). */
	public static int backColor(String id) {
		String was = currentBack;
		setBack(id);
		int c = BACK;
		setBack(was);
		return c;
	}

	private static String currentBack = "";

	public static void useBack(String id) {
		currentBack = id == null ? "" : id;
		setBack(currentBack);
	}

	private record Label(String text, int x, int y, int color) {
	}

	private static final Shapes BODIES = new Shapes();
	private static final List<Label> LABELS = new ArrayList<>();
	private static int[][] insets = new int[0][];
	private static float s = 1;

	private Cards() {
	}

	static void begin() {
		BODIES.clear();
		LABELS.clear();
		s = (float) Minecraft.getInstance().getWindow().getGuiScale();
	}

	/**
	 * Adds a card at (x, y) of size w by h (GUI units). {@code flip} narrows it around its centre
	 * (1 = flat on the table, 0 = edge on) for the turn-over animation.
	 */
	static void card(int card, boolean faceUp, float x, float y, float w, float h, float flip) {
		flip = Math.max(0.04f, Math.min(1f, flip));
		float cw = w * flip;
		int X = Math.round((x + (w - cw) / 2) * s), Y = Math.round(y * s);
		int W = Math.max(2, Math.round(cw * s)), H = Math.round(h * s);
		int r = Math.max(1, Math.round(2.5f * s));
		int edge = Math.max(1, Math.round(s * 0.5f));
		round(X + edge, Y + Math.max(1, Math.round(s)), W, H, r, 0x55000000);
		if (!faceUp) {
			round(X, Y, W, H, r, BACK_EDGE);
			int b = Math.max(1, Math.round(1.5f * s));
			round(X + b, Y + b, W - 2 * b, H - 2 * b, Math.max(0, r - b), BACK);
			int b2 = b + Math.max(1, Math.round(1.5f * s));
			round(X + b2, Y + b2, W - 2 * b2, H - 2 * b2, Math.max(0, r - b2), BACK_DARK);
			suit(2, X + W / 2f, Y + H / 2f, W * 0.42f, Math.min(W, H) * 0.5f, BACK_SUIT);
			return;
		}
		int color = color(card);
		round(X, Y, W, H, r, FACE_EDGE);
		round(X + edge, Y + edge, W - 2 * edge, H - 2 * edge, Math.max(0, r - edge), FACE);
		int suit = BlackjackSession.suit(card);
		boolean court = BlackjackSession.rank(card) >= 10;
		float big = Math.min(w, h) * 0.5f * s;
		float cx = X + W / 2f, cy = Y + H * 0.6f;
		if (court) {
			// a frame in the suit's colour marks the picture cards
			int fx = Math.round(X + W * 0.22f), fy = Math.round(Y + H * 0.34f), fw = Math.round(W * 0.56f), fh = Math.round(H * 0.54f);
			round(fx, fy, fw, fh, Math.max(1, Math.round(s)), Theme.lerp(FACE, color, 0.55f));
			round(fx + edge, fy + edge, fw - 2 * edge, fh - 2 * edge, 0, Theme.lerp(FACE, color, 0.08f));
			big *= 0.75f;
		}
		suit(suit, cx, cy, big * flip, big, color);
		if (flip > 0.7f) {
			float small = Math.max(3.5f, Math.min(w, h) * 0.22f) * s;
			suit(suit, X + 4.8f * s, Y + 14.5f * s, small, small, color);
			LABELS.add(new Label(BlackjackSession.rankLabel(card), Math.round(x + 2.5f), Math.round(y + 2.5f), color));
		}
	}

	/** Draws everything added since {@link #begin}. */
	static void flush(Gfx g, Font font) {
		if (!BODIES.isEmpty()) {
			g.pose().pushMatrix();
			g.pose().scale(1 / s, 1 / s);
			BODIES.flush(g);
			g.pose().popMatrix();
		}
		for (Label l : LABELS) g.text(font, l.text, l.x, l.y, l.color, false);
		LABELS.clear();
	}

	static int color(int card) {
		int suit = BlackjackSession.suit(card);
		return suit == 1 || suit == 2 ? RED : BLACK;
	}

	// ----- shapes in real pixels -----

	private static void suit(int suit, float cx, float cy, float sw, float sh, int color) {
		if (sw < 1 || sh < 1) return;
		int x0 = Math.round(cx - sw / 2), x1 = Math.round(cx + sw / 2);
		int y0 = Math.round(cy - sh / 2), y1 = Math.round(cy + sh / 2);
		float hw = sw / 2, hh = sh / 2;
		for (int py = y0; py < y1; py++) {
			float v = (py + 0.5f - cy) / hh;
			int start = -1;
			for (int px = x0; px <= x1; px++) {
				boolean in = px < x1 && inside(suit, (px + 0.5f - cx) / hw, v);
				if (in && start < 0) {
					start = px;
				} else if (!in && start >= 0) {
					BODIES.quad(start, py, px, py + 1, color);
					start = -1;
				}
			}
		}
	}

	/** Whether (u, v), both -1..1 with v pointing down, is inside the suit's shape. */
	private static boolean inside(int suit, float u, float v) {
		return switch (suit) {
			case 0 -> heart(u * 1.15f, (v + 0.3f) * 1.5f) || (v > 0.25f && Math.abs(u) < 0.06f + (v - 0.25f) * 0.5f);
			case 1 -> heart(u * 1.15f, -(v - 0.05f) * 1.4f);
			case 2 -> Math.abs(u) / 0.78f + Math.abs(v) <= 1f;
			default -> circle(u, v, 0f, -0.45f, 0.37f) || circle(u, v, -0.42f, 0.12f, 0.37f) || circle(u, v, 0.42f, 0.12f, 0.37f)
					|| circle(u, v, 0f, 0.02f, 0.25f) || (v > 0.1f && Math.abs(u) < 0.06f + (v - 0.1f) * 0.42f);
		};
	}

	private static boolean heart(float x, float y) {
		float a = x * x + y * y - 1;
		return a * a * a - x * x * y * y * y <= 0;
	}

	private static boolean circle(float u, float v, float cx, float cy, float r) {
		return (u - cx) * (u - cx) + (v - cy) * (v - cy) <= r * r;
	}

	private static void round(int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		if (r == 0) {
			BODIES.quad(x, y, x + w, y + h, color);
			return;
		}
		BODIES.quad(x + r, y, x + w - r, y + h, color);
		BODIES.quad(x, y + r, x + r, y + h - r, color);
		BODIES.quad(x + w - r, y + r, x + w, y + h - r, color);
		int[] in = insets(r);
		for (int i = 0; i < r; i++) {
			BODIES.quad(x + in[i], y + i, x + r, y + i + 1, color);
			BODIES.quad(x + w - r, y + i, x + w - in[i], y + i + 1, color);
			BODIES.quad(x + in[i], y + h - i - 1, x + r, y + h - i, color);
			BODIES.quad(x + w - r, y + h - i - 1, x + w - in[i], y + h - i, color);
		}
	}

	private static int[] insets(int r) {
		if (r >= insets.length) insets = Arrays.copyOf(insets, Math.max(r + 1, insets.length * 2));
		int[] in = insets[r];
		if (in == null) {
			in = new int[r];
			for (int i = 0; i < r; i++) {
				double dy = r - i - 0.5;
				in[i] = (int) Math.round(r - Math.sqrt(r * r - dy * dy));
			}
			insets[r] = in;
		}
		return in;
	}
}
