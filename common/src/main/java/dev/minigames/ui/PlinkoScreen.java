package dev.minigames.ui;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.Plinko;
import dev.minigames.Plinko.Ball;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.net.RelayConnection;
import net.minecraft.sounds.SoundEvents;

/**
 * Plinko: drop balls through 12 rows of pegs into payout slots. The relay picks every bounce and pays out
 * at once (see {@link Plinko}); this screen animates the path it sent, and the shown balance waits for each
 * ball to land. Space drops a ball too; the BALLS slider drops up to 12 at once.
 */
public final class PlinkoScreen extends UiScreen {
	public static final int ACCENT = 0xFFFF9F43;
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};
	private static final String[] RISK_NAMES = {"Low", "Medium", "High"};
	private static final int PEG = 0xFFD9DEE8, BALL = 0xFFFFC145, BALL_EDGE = 0xFFB4741E;
	private static final int HOT = 0xFFFF4D5E, WARM = 0xFFFF9F43, COOL = 0xFFFFD166, COLD = 0xFF4A5163;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int pendingBet = 10;
	private static int risk = 1;
	/** Balls per drop, 1 to 12. */
	private static int balls = 1;
	public static final int MAX_BALLS = 12;

	private int px, py, pw, ph;
	private final Set<Integer> heardLanding = new HashSet<>();

	public PlinkoScreen() {
		super("Plinko");
	}

	private static Plinko plinko() {
		return MinigamesClient.state().plinko();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(460, width - 20);
		ph = Math.min(270, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		Theme.textScaled(g, font, "Plinko", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  Space drops a ball", px + 16 + Math.round(font.width("Plinko") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Plinko needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		int side = Math.max(130, Math.min(160, Math.round(pw * 0.36f)));
		int bw = pw - 28 - side - 14;
		drawBoard(g, px + 14, py + 44, bw, ph - 44 - 12);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	// ----- the board -----

	private void drawBoard(Gfx g, int x, int y, int w, int h) {
		long now = MinigamesClient.now();
		Plinko p = plinko();
		List<Ball> balls = p.balls();
		int slotH = 14;
		float sx = Math.min(w / (Plinko.SLOTS + 1.5f), (h - slotH - 12) / (Plinko.ROWS + 0.6f) * 1.25f);
		float sy = Math.min((h - slotH - 14) / (float) (Plinko.ROWS + 0.4f), sx * 0.95f);
		float cx = x + w / 2f;
		float top = y + sy * 0.7f;
		int pegR = Math.max(1, Math.round(sx * 0.1f));
		int ballR = Math.max(2, Math.round(sx * 0.2f));
		float slotsY = top + (Plinko.ROWS - 1) * sy + sy * 0.75f;

		Theme.beginBatch();
		// pegs: row r has r + 3
		for (int r = 0; r < Plinko.ROWS; r++) {
			int n = r + 3;
			float py0 = top + r * sy;
			for (int j = 0; j < n; j++) {
				float pxx = cx + (j - (n - 1) / 2f) * sx;
				Theme.dot(g, Math.round(pxx), Math.round(py0), pegR, PEG);
			}
		}
		// slots, hot at the edges; a slot flashes when a ball lands in it
		for (int k = 0; k < Plinko.SLOTS; k++) {
			float scx = cx + (k - (Plinko.SLOTS - 1) / 2f) * sx;
			int sw = Math.max(4, Math.round(sx) - 2);
			float flash = 0;
			for (Ball b : balls) {
				if (b.slot() == k && b.landed(now)) flash = Math.max(flash, 1 - (now - b.startAt() - Plinko.DROP_MS) / 600f);
			}
			int col = slotColor(Plinko.tenths(risk, k));
			int bounce = Math.round(Theme.clamp(flash) * 3);
			Theme.roundRect(g, Math.round(scx - sw / 2f), Math.round(slotsY) + bounce, sw, slotH, 3,
					Theme.lerp(col, 0xFFFFFFFF, Theme.clamp(flash) * 0.45f));
		}
		// balls in the air
		for (Ball b : balls) {
			if (b.landed(now)) continue;
			float[] pos = ballAt(b, now - b.startAt(), cx, top, sx, sy, ballR);
			Theme.dot(g, Math.round(pos[0]), Math.round(pos[1]), ballR, BALL_EDGE);
			Theme.dot(g, Math.round(pos[0]), Math.round(pos[1]), Math.max(1, ballR - 1), BALL);
		}
		Theme.endBatch(g);

		// slot labels
		for (int k = 0; k < Plinko.SLOTS; k++) {
			float scx = cx + (k - (Plinko.SLOTS - 1) / 2f) * sx;
			String label = label(Plinko.tenths(risk, k));
			float scale = Math.min(0.75f, (sx - 2) / Math.max(1, font.width(label)));
			Theme.textScaled(g, font, label, scx - font.width(label) * scale / 2f, slotsY + (slotH - 8 * scale) / 2f, scale, 0xFF15171C);
		}

		// a sound as each ball lands
		for (Ball b : balls) {
			if (b.landed(now) && heardLanding.add(b.seq())) {
				if (b.mult() >= 2) dev.minigames.Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f + Math.min(1f, (float) b.mult() / 20f), 0.45f);
				else dev.minigames.Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.2f);
			}
		}
	}

	/** Where a ball is, ms after its drop: it hops from peg to peg along the relay's path. */
	private static float[] ballAt(Ball b, long t, float cx, float top, float sx, float sy, int ballR) {
		int seg = (int) Math.min(Plinko.ROWS, t / Plinko.ROW_MS);
		float f = Math.min(1f, (t - seg * Plinko.ROW_MS) / (float) Plinko.ROW_MS);
		// waypoint i: resting on the peg it hits in row i (i = ROWS: in the slot); -1: above the board
		float[] from = waypoint(b, seg - 1, cx, top, sx, sy, ballR);
		float[] to = waypoint(b, seg, cx, top, sx, sy, ballR);
		float x = from[0] + (to[0] - from[0]) * f;
		float hop = seg == 0 ? 0 : sy * 0.35f * 4 * f * (1 - f);
		float y = from[1] + (to[1] - from[1]) * f * f - hop;
		return new float[] {x, y};
	}

	private static float[] waypoint(Plinko.Ball b, int i, float cx, float top, float sx, float sy, int ballR) {
		if (i < 0) return new float[] {cx, top - sy * 1.1f};
		int rights = 0;
		for (int k = 0; k < Math.min(i, Plinko.ROWS); k++) rights += b.path()[k];
		float x = cx + (rights - i / 2f) * sx;
		float y = i >= Plinko.ROWS ? top + (Plinko.ROWS - 1) * sy + sy * 0.75f - ballR : top + i * sy - ballR - 1;
		return new float[] {x, y};
	}

	private static int slotColor(int tenths) {
		if (tenths >= 100) return HOT;
		if (tenths >= 30) return WARM;
		if (tenths >= 10) return COOL;
		return Theme.lerp(COLD, COOL, 0.25f);
	}

	private static String label(int tenths) {
		return tenths % 10 == 0 ? String.valueOf(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Plinko p = plinko();
		int chips = preview ? 1000 : wallet().chips();
		int shown = Math.max(0, chips - p.inAirPayout());
		Theme.text(g, font, "YOUR CHIPS", x, y, Theme.TEXT_FAINT);
		Theme.textScaled(g, font, String.valueOf(shown), x, y + 11, 1.5f, Theme.AMBER);
		y += 32;

		pendingBet = Math.max(0, Math.min(pendingBet, chips));
		Theme.text(g, font, "BET", x, y, Theme.TEXT_FAINT);
		// the bet: click it to type any amount
		int fw = Math.max(44, font.width(String.valueOf(pendingBet)) + 12);
		amountField(g, "bet", x + w - fw, y - 2, fw, 12, pendingBet, Math.min(shown / balls, MAX_TABLE_BET), true, v -> pendingBet = v);
		// all in: everything not already riding on a ball in the air, split across the balls
		int all = Math.min(shown / balls, MAX_TABLE_BET);
		allInPill(g, "plinko", x + font.width("BET") + 6, y, all >= 10 && p.canDrop() && !p.busy(), () -> {
			pendingBet = all;
			drop();
		});
		y += 11;
		int r = 9, gap = Math.max(3, (w - 44 - CHIP_VALUES.length * r * 2) / CHIP_VALUES.length);
		Theme.beginBatch();
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = (pendingBet + CHIP_VALUES[i]) * balls <= chips;
			float hv = hoverAnim("chip" + i, can && isHovered(ccx - r, ccy - r, r * 2, r * 2));
			int col = can ? CHIP_COLORS[i] : Theme.lerp(CHIP_COLORS[i], Theme.PANEL, 0.7f);
			int lift = Math.round(hv * 2);
			Theme.dot(g, ccx, ccy - lift, r, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, r - 2, col);
		}
		Theme.endBatch(g);
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = (pendingBet + CHIP_VALUES[i]) * balls <= chips;
			Theme.textCentered(g, font, String.valueOf(CHIP_VALUES[i]), ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = CHIP_VALUES[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> pendingBet += add);
		}
		button(g, "clear", "Clear", x + w - 40, y + 1, 40, 16, UiScreen.Style.GHOST, pendingBet > 0, () -> pendingBet = 0);
		y += r * 2 + 10;

		Theme.text(g, font, "RISK", x, y, Theme.TEXT_FAINT);
		String top = label(Plinko.tenths(risk, 0)) + "x max";
		Theme.text(g, font, top, x + w - font.width(top), y, Theme.TEXT_FAINT);
		y += 11;
		int n = RISK_NAMES.length, h = 16;
		int seg = (w - 4) / n;
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < n; i++) {
			int sxx = x + 2 + i * seg;
			float hv = hoverAnim("risk" + i, isHovered(sxx, y, seg, h));
			if (i == risk) Theme.roundRect(g, sxx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(ACCENT, 0xFF000000, 0.35f));
			else if (hv > 0.01f) Theme.roundRect(g, sxx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < n; i++) {
			int sxx = x + 2 + i * seg;
			Theme.textCentered(g, font, Theme.fit(font, RISK_NAMES[i], seg - 4), sxx + seg / 2, y + (h - 8) / 2, i == risk ? Theme.ON_ACCENT : Theme.TEXT_DIM);
			final int idx = i;
			clickable(sxx, y, seg, h, () -> risk = idx);
		}
		y += h + 10;

		// balls per drop: label, slider, count on one row
		Theme.text(g, font, "BALLS", x, y, Theme.TEXT_FAINT);
		String count = String.valueOf(balls);
		Theme.text(g, font, count, x + w - font.width("12") / 2 - font.width(count) / 2, y, Theme.TEXT);
		int slX = x + font.width("BALLS") + 10, slW = w - font.width("BALLS") - 10 - font.width("12") - 10;
		slider(g, "balls", slX, y + 1, slW, (balls - 1) / (float) (MAX_BALLS - 1), null, !p.busy(),
				v -> balls = 1 + (int) Math.round(v * (MAX_BALLS - 1)), null);
		y += 16;

		boolean ok = canDrop(chips);
		String label;
		if (p.busy()) label = "Dropping  ·  " + p.queued() + " left";
		else if (pendingBet < 10) label = "Min bet 10";
		else if (pendingBet * balls > chips) label = "Need " + pendingBet * balls + " chips";
		else label = balls == 1 ? "Drop  ·  " + pendingBet : "Drop " + balls + "  ·  " + pendingBet * balls;
		button(g, "drop", label, x, y, w, 22, UiScreen.Style.SUCCESS, ok, this::drop);
		y += 30;

		// the last few results, newest on the right
		List<Ball> recent = p.recent();
		if (!recent.isEmpty()) {
			int pillW = Math.max(18, (w - 3 * 7) / 8), pillH = 12;
			Theme.beginBatch();
			for (int i = 0; i < recent.size(); i++) {
				Ball b = recent.get(recent.size() - 1 - i);
				int bx = x + w - pillW - i * (pillW + 3);
				if (bx < x) break;
				Theme.roundRect(g, bx, y, pillW, pillH, 4, slotColor(Plinko.tenths(b.risk(), b.slot())));
			}
			Theme.endBatch(g);
			for (int i = 0; i < recent.size(); i++) {
				Ball b = recent.get(recent.size() - 1 - i);
				int bx = x + w - pillW - i * (pillW + 3);
				if (bx < x) break;
				String l = label(Plinko.tenths(b.risk(), b.slot()));
				float scale = Math.min(0.75f, (pillW - 2) / (float) Math.max(1, font.width(l)));
				Theme.textScaled(g, font, l, bx + pillW / 2f - font.width(l) * scale / 2f, y + (pillH - 8 * scale) / 2f, scale, 0xFF15171C);
			}
		}

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private boolean canDrop(int chips) {
		return pendingBet >= 10 && (long) pendingBet * balls <= chips && !plinko().busy() && plinko().canDrop();
	}

	private void drop() {
		int chips = preview ? 1000 : wallet().chips();
		if (!canDrop(chips)) return;
		if (balls == 1) plinko().drop(pendingBet, risk);
		else plinko().dropMany(pendingBet, risk, balls);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		if (event.key() == InputConstants.KEY_SPACE) {
			drop();
			return true;
		}
		return super.keyPressed(event);
	}

	/** The menu tile's icon: a few pegs and a ball. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int s = Math.max(3, size / 4);
		Theme.beginBatch();
		for (int r = 0; r < 3; r++) {
			for (int j = 0; j <= r; j++) {
				Theme.dot(g, cx + Math.round((j - r / 2f) * s * 1.2f), cy - s + r * s, 1, PEG);
			}
		}
		Theme.dot(g, cx + s / 2, cy - s * 2 + 1, Math.max(1, s / 2), BALL);
		Theme.roundRect(g, cx - s * 2, cy + s * 2 - 1, s * 4, Math.max(2, s / 2 + 1), 1, WARM);
		Theme.endBatch(g);
	}
}
