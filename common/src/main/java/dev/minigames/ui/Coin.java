package dev.minigames.ui;

import dev.minigames.game.CoinflipSession;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.Font;

/** The coin both Coinflip screens draw: gold heads, silver tails, and a spin that lands on a given face. */
public final class Coin {
	private static final int GOLD = 0xFFFFC94A, GOLD_EDGE = 0xFFB98516, GOLD_DARK = 0xFFE0A52A;
	private static final int SILVER = 0xFFDCE2EC, SILVER_EDGE = 0xFF8A93A3, SILVER_DARK = 0xFFB9C1CE;
	/** Half-turns a toss makes before it lands (fast all the way, so the face can't be read early). */
	private static final int HALF_TURNS = 26;

	private Coin() {
	}

	/** A coin lying still, showing a face (0 heads, 1 tails). */
	public static void draw(Gfx g, Font font, float cx, float cy, int r, int face) {
		draw(g, font, cx, cy, r, face, 1f);
	}

	/** A coin squashed vertically (squash 1 = flat towards you, 0 = edge on). */
	public static void draw(Gfx g, Font font, float cx, float cy, int r, int face, float squash) {
		boolean heads = face != CoinflipSession.TAILS;
		g.pose().pushMatrix();
		g.pose().translate(cx, cy);
		g.pose().scale(1f, Math.max(0.06f, squash));
		g.pose().translate(-cx, -cy);
		int x = Math.round(cx), y = Math.round(cy);
		Theme.beginBatch();
		Theme.dot(g, x, y, r, heads ? GOLD_EDGE : SILVER_EDGE);
		Theme.dot(g, x, y, r - 2, heads ? GOLD : SILVER);
		Theme.dot(g, x, y, Math.max(2, r - 5), heads ? GOLD_DARK : SILVER_DARK);
		Theme.dot(g, x, y, Math.max(2, r - 6), heads ? GOLD : SILVER);
		Theme.endBatch(g);
		String letter = heads ? "H" : "T";
		float s = Math.max(1f, r / 7f);
		Theme.textScaled(g, font, letter, cx - font.width(letter) * s / 2f + 0.5f, cy - 3.5f * s, s, heads ? GOLD_EDGE : SILVER_EDGE);
		g.pose().popMatrix();
	}

	/**
	 * A toss in the air, t ms after it started (ends at {@link CoinflipSession#FLIP_MS}, showing {@code face}).
	 * Returns how high above cy it was drawn, for a shadow.
	 */
	public static float drawToss(Gfx g, Font font, float cx, float cy, int r, int face, long t, float hopHeight) {
		float p = Theme.clamp(t / (float) CoinflipSession.FLIP_MS);
		// full speed for 80% of the toss, then a short slow-down into the landing (slope matches at 0.8)
		float eased = p <= 0.8f ? p / 0.9f : 0.8f / 0.9f + (p - 0.8f) / 0.9f - (p - 0.8f) * (p - 0.8f) / 0.36f;
		// end on an even number of half-turns for heads (it starts heads up), odd for tails
		int turns = HALF_TURNS + (face == CoinflipSession.TAILS ? 1 : 0);
		double angle = eased * turns * Math.PI;
		double c = Math.cos(angle);
		int shown = c >= 0 ? CoinflipSession.HEADS : CoinflipSession.TAILS;
		float lift = (float) Math.sin(Math.PI * p) * hopHeight;
		draw(g, font, cx, cy - lift, r, shown, (float) Math.abs(c));
		return lift;
	}

	/** A coin spinning in place while the result is on its way. */
	public static void drawSpinning(Gfx g, Font font, float cx, float cy, int r, long now) {
		double angle = now / 90.0;
		double c = Math.cos(angle);
		draw(g, font, cx, cy, r, c >= 0 ? CoinflipSession.HEADS : CoinflipSession.TAILS, (float) Math.abs(c));
	}

	/** The menu tile's icon. */
	public static void drawIcon(Gfx g, Font font, int cx, int cy, int size) {
		int r = Math.max(4, size / 2);
		Theme.beginBatch();
		Theme.dot(g, cx + r / 3, cy + r / 4, r, SILVER_EDGE);
		Theme.dot(g, cx + r / 3, cy + r / 4, r - 2, SILVER);
		Theme.dot(g, cx - r / 4, cy - r / 5, r, GOLD_EDGE);
		Theme.dot(g, cx - r / 4, cy - r / 5, r - 2, GOLD);
		Theme.endBatch(g);
	}
}
