package dev.minigames.ui;

import java.util.HashSet;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.Slots;
import dev.minigames.Slots.Line;
import dev.minigames.Slots.Spin;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.net.RelayConnection;
import net.minecraft.sounds.SoundEvents;

/**
 * Slots: three reels, five lines, our own symbols, and a jackpot shared by everyone on the relay. The relay
 * picks the stops and pays out (see {@link Slots}); this screen spins the reels to the stops it sent and
 * holds back the shown balance until they land. Space spins too.
 */
public final class SlotsScreen extends UiScreen {
	public static final int ACCENT = 0xFFE05CC8;
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};
	private static final int[] LINE_COLORS = {0xFFFFD166, 0xFF5CE0B8, 0xFF4FC3F7, 0xFFFF7A6B, 0xFFB388FF};
	private static final int FRAME = 0xFF2A1F33, FRAME_EDGE = 0xFF5A3D6B, WINDOW = 0xFFF2EEE6, WINDOW_EDGE = 0xFFB9B2A6;
	private static final int GOLD = 0xFFFFC145, GOLD_DARK = 0xFFB4741E;
	/** Reel k stops this long after the spin arrives. */
	private static final long FIRST_STOP_MS = 650, STOP_GAP_MS = 320;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int pendingBet = 10;

	private int px, py, pw, ph;
	/** Sounds already played for the current spin: reel stops (0-2) and the win (3). */
	private final Set<Integer> heard = new HashSet<>();
	private Spin heardFor;

	public SlotsScreen() {
		super("Slots");
	}

	@Override
	protected void init() {
		slots().requestInfo();
	}

	private static Slots slots() {
		return MinigamesClient.state().slots();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	private static long stopAt(Spin s, int reel) {
		return s.at() + FIRST_STOP_MS + STOP_GAP_MS * reel;
	}

	private static boolean settled(Spin s, long now) {
		return s == null || now >= stopAt(s, 2);
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(460, width - 20);
		ph = Math.min(270, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		Theme.textScaled(g, font, "Slots", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  Space spins", px + 16 + Math.round(font.width("Slots") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Slots needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		int side = Math.max(130, Math.min(160, Math.round(pw * 0.36f)));
		int bw = pw - 28 - side - 14;
		drawMachine(g, px + 14, py + 44, bw, ph - 44 - 12);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
		sounds();
	}

	// ----- the machine -----

	private void drawMachine(Gfx g, int x, int y, int w, int h) {
		long now = MinigamesClient.now();
		Spin s = slots().last();
		int cell = Math.max(16, Math.min((w - 40) / 3, (h - 70) / 3));
		int gap = Math.max(3, cell / 8);
		int mw = cell * 3 + gap * 2 + 24, mh = cell * 3 + 24;
		int mx = x + (w - mw) / 2, my = y + 4;
		int rx = mx + 12, ry = my + 12;

		// the jackpot sign over the reels
		Theme.card(g, mx, my, mw, mh, 10, FRAME, FRAME_EDGE);
		for (int k = 0; k < 3; k++) {
			int wx = rx + k * (cell + gap);
			Theme.card(g, wx - 1, ry - 1, cell + 2, cell * 3 + 2, 5, WINDOW, WINDOW_EDGE);
			g.enableScissor(wx, ry, wx + cell, ry + cell * 3);
			Theme.beginBatch();
			float pos = reelPos(s, k, now);
			int first = (int) Math.floor(pos);
			for (int r = 0; r <= 3; r++) {
				int idx = Math.floorMod(first + r, Slots.REEL.length);
				float cy = ry + (first + r - pos) * cell + cell / 2f;
				drawSymbol(g, Slots.REEL[idx], wx + cell / 2, Math.round(cy), cell * 0.78f);
			}
			// soft shading at the top and bottom of the window
			Theme.roundRect(g, wx, ry, cell, Math.max(2, cell / 6), 0, 0x22000000);
			Theme.roundRect(g, wx, ry + cell * 3 - Math.max(2, cell / 6), cell, Math.max(2, cell / 6), 0, 0x22000000);
			Theme.endBatch(g);
			g.disableScissor();
		}

		// winning lines, once every reel has stopped
		boolean done = s != null && settled(s, now);
		if (done) {
			float blink = 0.6f + 0.4f * (float) Math.sin((now - stopAt(s, 2)) / 140.0);
			for (Line l : s.lines()) {
				int[] rows = Slots.LINES[l.line()];
				int n = l.count();
				float x1 = rx + cell / 2f, y1 = ry + rows[0] * cell + cell / 2f;
				float x2 = rx + (n - 1) * (cell + gap) + cell / 2f, y2 = ry + rows[n - 1] * cell + cell / 2f;
				Theme.line(g, x1, y1, x2, y2, 1f, 2.2f, Theme.alpha(LINE_COLORS[l.line()], blink));
			}
		}

		// the result under the machine
		int ty = my + mh + 8;
		String result;
		int color;
		if (s == null) {
			result = slots().waiting() ? "Spinning..." : "Pick a bet and spin";
			color = Theme.TEXT_DIM;
		} else if (!done) {
			result = "Spinning...";
			color = Theme.TEXT_DIM;
		} else if (s.jackpotWon() > 0) {
			result = "JACKPOT! +" + s.jackpotWon();
			color = GOLD;
		} else if (s.payout() > 0) {
			result = "Win " + s.payout() + (s.payout() > s.bet() ? "  ·  " + String.format(java.util.Locale.ROOT, "%.1fx", s.payout() / (double) s.bet()) : "");
			color = Theme.GREEN;
		} else {
			result = "No win";
			color = Theme.TEXT_DIM;
		}
		Theme.textCentered(g, font, Theme.fit(font, result, w), x + w / 2, ty, color);
		Theme.textCentered(g, font, Theme.fit(font, "5 lines: 3 rows and 2 diagonals", w), x + w / 2, ty + 12, Theme.TEXT_FAINT);
	}

	/** The reel's top row as a float index into the strip: it spins down and eases onto its stop. */
	private static float reelPos(Spin s, int k, long now) {
		if (s == null) return k * 8;
		long t = now - s.at();
		long total = FIRST_STOP_MS + STOP_GAP_MS * k;
		if (t >= total) return s.stops()[k];
		float f = t / (float) total;
		float ease = 1 - (float) Math.pow(1 - f, 3);
		float travel = Slots.REEL.length * 2 + 6 * k;
		return s.stops()[k] + travel * (1 - ease);
	}

	private void sounds() {
		Spin s = slots().last();
		if (s == null) return;
		if (heardFor != s) {
			heardFor = s;
			heard.clear();
		}
		long now = MinigamesClient.now();
		for (int k = 0; k < 3; k++) {
			if (now >= stopAt(s, k) && heard.add(k)) dev.minigames.Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 1.4f + k * 0.1f, 0.25f);
		}
		if (settled(s, now) && heard.add(3)) {
			if (s.jackpotWon() > 0) dev.minigames.Sounds.sting(1);
			else if (s.payout() > 0) dev.minigames.Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 0.45f);
		}
	}

	// ----- symbols (inside a batch) -----

	static void drawSymbol(Gfx g, int symbol, int cx, int cy, float s) {
		switch (symbol) {
			case 0 -> berry(g, cx, cy, s);
			case 1 -> bell(g, cx, cy, s);
			case 2 -> coin(g, cx, cy, s);
			case 3 -> MinesScreen.drawGem(g, cx, cy, s * 0.72f, 1f);
			case 4 -> star(g, cx, cy, s);
			default -> crown(g, cx, cy, s);
		}
	}

	private static int r(float v) {
		return Math.round(v);
	}

	private static void berry(Gfx g, int cx, int cy, float s) {
		int rr = Math.max(2, r(s * 0.19f));
		Theme.roundRect(g, cx - 1, r(cy - s * 0.36f), 2, r(s * 0.22f), 1, 0xFF3E7D3A);
		Theme.roundRect(g, cx, r(cy - s * 0.36f), r(s * 0.2f), r(s * 0.08f) + 1, 1, 0xFF5DBB4C);
		Theme.dot(g, r(cx - s * 0.16f), r(cy + s * 0.06f), rr, 0xFFB0202E);
		Theme.dot(g, r(cx + s * 0.16f), r(cy + s * 0.12f), rr, 0xFFD8323F);
		Theme.dot(g, r(cx - s * 0.2f), r(cy + s * 0.01f), Math.max(1, rr / 3), 0xAAFFFFFF);
		Theme.dot(g, r(cx + s * 0.12f), r(cy + s * 0.07f), Math.max(1, rr / 3), 0xAAFFFFFF);
	}

	private static void bell(Gfx g, int cx, int cy, float s) {
		int c = 0xFFF2B233, d = GOLD_DARK;
		Theme.roundRect(g, r(cx - s * 0.2f), r(cy - s * 0.34f), r(s * 0.4f), r(s * 0.36f), r(s * 0.16f), c);
		Theme.roundRect(g, r(cx - s * 0.3f), r(cy - s * 0.08f), r(s * 0.6f), r(s * 0.3f), r(s * 0.08f), c);
		Theme.roundRect(g, r(cx - s * 0.36f), r(cy + s * 0.18f), r(s * 0.72f), Math.max(2, r(s * 0.08f)), 1, d);
		Theme.dot(g, cx, r(cy + s * 0.3f), Math.max(1, r(s * 0.07f)), d);
		Theme.roundRect(g, r(cx - s * 0.12f), r(cy - s * 0.26f), Math.max(1, r(s * 0.07f)), r(s * 0.32f), 1, 0x88FFFFFF);
	}

	private static void coin(Gfx g, int cx, int cy, float s) {
		int rr = Math.max(3, r(s * 0.36f));
		Theme.dot(g, cx, cy, rr, GOLD_DARK);
		Theme.dot(g, cx, cy, rr - Math.max(1, rr / 6), GOLD);
		Theme.dot(g, cx, cy, Math.max(1, r(rr * 0.55f)), 0xFFE6A532);
		Theme.dot(g, cx, cy, Math.max(1, r(rr * 0.42f)), GOLD);
		Theme.roundRect(g, cx - Math.max(1, rr / 8), cy - r(rr * 0.3f), Math.max(2, rr / 4), r(rr * 0.6f), 1, GOLD_DARK);
	}

	/** A diamond made of rows: w wide and h tall, centred on (cx, cy). */
	private static void diamond(Gfx g, int cx, int cy, float w, float h, int color) {
		int rows = Math.max(3, r(h));
		for (int i = 0; i < rows; i++) {
			float t = (i + 0.5f) / rows * 2 - 1;
			int rw = Math.max(1, r(w * (1 - Math.abs(t))));
			Theme.roundRect(g, cx - rw / 2, r(cy - h / 2 + i * h / rows), rw, Math.max(1, r(h / rows + 0.5f)), 0, color);
		}
	}

	private static void star(Gfx g, int cx, int cy, float s) {
		int c = 0xFFFFE066;
		diamond(g, cx, cy, s * 0.3f, s * 0.82f, c);
		diamond(g, cx, cy, s * 0.82f, s * 0.3f, c);
		diamond(g, cx, cy, s * 0.16f, s * 0.4f, 0xFFFFFFFF);
	}

	private static void crown(Gfx g, int cx, int cy, float s) {
		int c = GOLD, d = GOLD_DARK;
		int bw = r(s * 0.66f), bh = Math.max(3, r(s * 0.2f));
		int bx = cx - bw / 2, by = r(cy + s * 0.06f);
		int sw = Math.max(2, r(s * 0.14f));
		// three points
		Theme.roundRect(g, bx, r(cy - s * 0.24f), sw, by - r(cy - s * 0.24f) + 1, 1, c);
		Theme.roundRect(g, cx - sw / 2, r(cy - s * 0.34f), sw, by - r(cy - s * 0.34f) + 1, 1, c);
		Theme.roundRect(g, bx + bw - sw, r(cy - s * 0.24f), sw, by - r(cy - s * 0.24f) + 1, 1, c);
		Theme.roundRect(g, bx, r(cy - s * 0.08f), bw, by - r(cy - s * 0.08f) + 1, 1, c);
		Theme.roundRect(g, bx, by, bw, bh, 2, d);
		int jr = Math.max(1, r(s * 0.06f));
		Theme.dot(g, bx + sw / 2, r(cy - s * 0.26f), jr, 0xFFE0525C);
		Theme.dot(g, cx, r(cy - s * 0.36f), jr, 0xFF5CE0B8);
		Theme.dot(g, bx + bw - sw / 2, r(cy - s * 0.26f), jr, 0xFFE0525C);
		Theme.dot(g, cx, by + bh / 2, jr, 0xFF8E5CE0);
	}

	/** The menu tile's icon: a little reel window with a crown. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		Theme.beginBatch();
		Theme.card(g, cx - size / 2, cy - size / 2, size, size, 3, WINDOW, WINDOW_EDGE);
		crown(g, cx, cy + 1, size * 0.85f);
		Theme.endBatch(g);
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Slots sl = slots();
		Spin s = sl.last();
		long now = MinigamesClient.now();
		int chips = preview ? 1000 : wallet().chips();
		int shown = Math.max(0, chips - (s != null && !settled(s, now) ? s.payout() : 0));
		Theme.text(g, font, "YOUR CHIPS", x, y, Theme.TEXT_FAINT);
		Theme.textScaled(g, font, String.valueOf(shown), x, y + 11, 1.5f, Theme.AMBER);
		String jl = "JACKPOT";
		Theme.text(g, font, jl, x + w - font.width(jl), y, Theme.TEXT_FAINT);
		String jv = sl.jackpot() >= 0 ? String.valueOf(sl.jackpot()) : "...";
		Theme.textScaled(g, font, jv, x + w - font.width(jv) * 1.5f, y + 11, 1.5f, GOLD);
		y += 32;

		pendingBet = Math.max(0, Math.min(pendingBet, chips));
		Theme.text(g, font, "BET", x, y, Theme.TEXT_FAINT);
		// the bet: click it to type any amount
		int fw = Math.max(44, font.width(String.valueOf(pendingBet)) + 12);
		amountField(g, "bet", x + w - fw, y - 2, fw, 12, pendingBet, Math.min(chips, MAX_TABLE_BET), true, v -> pendingBet = v);
		int all = Math.min(chips, MAX_TABLE_BET);
		allInPill(g, "slots", x + font.width("BET") + 6, y, all >= 10 && !slots().waiting() && settled(slots().last(), MinigamesClient.now()), () -> {
			pendingBet = all;
			spin();
		});
		y += 11;
		int r = 9, gap = Math.max(3, (w - 44 - CHIP_VALUES.length * r * 2) / CHIP_VALUES.length);
		Theme.beginBatch();
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = pendingBet + CHIP_VALUES[i] <= chips;
			float hv = hoverAnim("chip" + i, can && isHovered(ccx - r, ccy - r, r * 2, r * 2));
			int col = can ? CHIP_COLORS[i] : Theme.lerp(CHIP_COLORS[i], Theme.PANEL, 0.7f);
			int lift = Math.round(hv * 2);
			Theme.dot(g, ccx, ccy - lift, r, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, r - 2, col);
		}
		Theme.endBatch(g);
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = pendingBet + CHIP_VALUES[i] <= chips;
			Theme.textCentered(g, font, String.valueOf(CHIP_VALUES[i]), ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = CHIP_VALUES[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> pendingBet += add);
		}
		button(g, "clear", "Clear", x + w - 40, y + 1, 40, 16, UiScreen.Style.GHOST, pendingBet > 0, () -> pendingBet = 0);
		y += r * 2 + 8;

		boolean ok = canSpin(chips);
		String label = pendingBet < 10 ? "Min bet 10" : "Spin  ·  " + pendingBet;
		button(g, "spin", label, x, y, w, 22, UiScreen.Style.SUCCESS, ok, this::spin);
		y += 30;

		// pay table: three on a line, as a multiple of the whole bet
		Theme.text(g, font, "PAYS (3 ON A LINE)", x, y, Theme.TEXT_FAINT);
		y += 11;
		int rowH = Math.max(10, Math.min(12, (bottom - 12 - y) / 4));
		int colW = w / 2;
		Theme.beginBatch();
		for (int sym = 5; sym >= 0; sym--) {
			int i = 5 - sym;
			int ix = x + (i % 2) * colW + 5, iy = y + (i / 2) * rowH + rowH / 2;
			drawSymbol(g, sym, ix, iy, rowH * 0.95f);
		}
		Theme.endBatch(g);
		for (int sym = 5; sym >= 0; sym--) {
			int i = 5 - sym;
			int tx = x + (i % 2) * colW + 13, ty = y + (i / 2) * rowH + (rowH - 8) / 2;
			String pay = sym == Slots.CROWN ? "Jackpot" : String.format(java.util.Locale.ROOT, "%.1fx", Slots.PAY3[sym] / 5.0);
			Theme.text(g, font, pay, tx, ty, sym == Slots.CROWN ? GOLD : Theme.TEXT_DIM);
		}
		y += rowH * 3 + 2;
		Theme.text(g, font, Theme.fit(font, "2 berries from the left: 0.4x", w), x, y, Theme.TEXT_FAINT);

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private boolean canSpin(int chips) {
		Spin s = slots().last();
		return pendingBet >= 10 && pendingBet <= chips && !slots().waiting() && settled(s, MinigamesClient.now());
	}

	private void spin() {
		if (canSpin(wallet().chips())) slots().spin(pendingBet);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		if (event.key() == InputConstants.KEY_SPACE) {
			spin();
			return true;
		}
		return super.keyPressed(event);
	}
}
