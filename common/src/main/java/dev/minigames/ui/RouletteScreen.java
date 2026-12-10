package dev.minigames.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.Roulette;
import dev.minigames.Roulette.Bet;
import dev.minigames.Roulette.Payout;
import dev.minigames.mc.Gfx;
import dev.minigames.net.RelayConnection;
import net.minecraft.sounds.SoundEvents;

/**
 * Roulette: one table shared by everyone who has it open. Pick a chip, click the board to bet during the
 * betting window, then the relay spins once for the whole table (see {@link Roulette}). The wheel is a
 * strip of numbers in wheel order that slides to the result; friends' bets show as small dots.
 */
public final class RouletteScreen extends UiScreen {
	public static final int ACCENT = 0xFF3DDC84;
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};
	private static final int RED = 0xFFC8303C, BLACK = 0xFF23262E, GREEN = 0xFF1F8A4C;
	private static final int FELT = 0xFF0F3B2C, FELT_EDGE = 0xFF1E6B4F;
	private static final int[] FRIEND_COLORS = {0xFF4FC3F7, 0xFFFFD166, 0xFFB388FF, 0xFFFF7A6B, 0xFF7BE08A, 0xFFFF9F43};
	/** How long the strip takes to slide to the result. */
	private static final long SPIN_ANIM_MS = 4200;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int chipIdx = 1;
	/** A typed chip amount; used when chipIdx is -1. */
	private static int customChip;
	/** After a confirmed "All in": the next spot clicked gets every chip. */
	private boolean allInMode;

	private int px, py, pw, ph;
	private int heardRound = -1;
	private final Map<String, Integer> friendColor = new LinkedHashMap<>();

	public RouletteScreen() {
		super("Roulette");
	}

	@Override
	protected void init() {
		if (!preview) roulette().join();
	}

	@Override
	public void removed() {
		super.removed();
		if (!preview) roulette().leave();
	}

	private static Roulette roulette() {
		return MinigamesClient.state().roulette();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	private static int colorOf(int n) {
		return n == 0 ? GREEN : Roulette.isRed(n) ? RED : BLACK;
	}

	private boolean landed(Roulette r) {
		return r.phase() == Roulette.Phase.SPIN && MinigamesClient.now() - r.spinAt() >= SPIN_ANIM_MS;
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(480, width - 20);
		ph = Math.min(280, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		Theme.textScaled(g, font, "Roulette", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  one table for everyone", px + 16 + Math.round(font.width("Roulette") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Roulette needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		Roulette r = roulette();
		int side = Math.max(120, Math.min(140, Math.round(pw * 0.3f)));
		int bw = pw - 28 - side - 12;
		int x = px + 14, y = py + 44;
		drawStrip(g, r, x, y, bw, 30);
		int boardH = drawBoard(g, r, x, y + 40, bw);
		drawStatus(g, r, x, y + 40 + boardH + 8, bw);
		drawSide(g, r, px + pw - 14 - side, py + 46, side, py + ph - 12);

		if (landed(r) && heardRound != r.round()) {
			heardRound = r.round();
			int mine = myPayout(r);
			if (mine > 0) dev.minigames.Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 0.5f);
			else dev.minigames.Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 0.8f, 0.3f);
		}
	}

	// ----- the wheel strip -----

	private void drawStrip(Gfx g, Roulette r, int x, int y, int w, int h) {
		int tw = 22;
		float pos = stripPos(r);
		int n = Roulette.WHEEL.length;
		Theme.card(g, x, y, w, h, 6, 0xFF101318, Theme.SURFACE_EDGE);
		g.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
		float center = x + w / 2f;
		int half = w / tw / 2 + 2;
		int base = (int) Math.floor(pos);
		Theme.beginBatch();
		for (int k = -half; k <= half; k++) {
			int idx = base + k;
			float tx = center + (idx - pos) * tw - tw / 2f;
			int num = Roulette.WHEEL[Math.floorMod(idx, n)];
			Theme.roundRect(g, Math.round(tx) + 1, y + 4, tw - 2, h - 8, 3, colorOf(num));
		}
		Theme.endBatch(g);
		for (int k = -half; k <= half; k++) {
			int idx = base + k;
			float tx = center + (idx - pos) * tw;
			int num = Roulette.WHEEL[Math.floorMod(idx, n)];
			Theme.textCentered(g, font, String.valueOf(num), Math.round(tx), y + h / 2 - 4, 0xFFFFFFFF);
		}
		g.disableScissor();
		// the marker
		Theme.beginBatch();
		Theme.roundRect(g, Math.round(center) - 1, y - 2, 3, 6, 1, Theme.AMBER);
		Theme.roundRect(g, Math.round(center) - 1, y + h - 4, 3, 6, 1, Theme.AMBER);
		Theme.endBatch(g);
	}

	/** Where the strip is (an index into the wheel, the marker's tile): it slides to the result and stops. */
	private float stripPos(Roulette r) {
		List<Integer> last = r.last();
		int shown = r.phase() == Roulette.Phase.SPIN ? r.number() : last.isEmpty() ? 0 : last.get(0);
		int target = indexOnWheel(shown);
		if (r.phase() != Roulette.Phase.SPIN) return target;
		long t = MinigamesClient.now() - r.spinAt();
		float f = Math.min(1f, t / (float) SPIN_ANIM_MS);
		float ease = 1 - (float) Math.pow(1 - f, 3);
		float travel = Roulette.WHEEL.length * 3;
		return target - travel * (1 - ease);
	}

	private static int indexOnWheel(int n) {
		for (int i = 0; i < Roulette.WHEEL.length; i++) if (Roulette.WHEEL[i] == n) return i;
		return 0;
	}

	// ----- the board -----

	private record Cell(String kind, int value, int x, int y, int w, int h, String label, int color) {
	}

	/** Lays out every betting spot: zero, 36 numbers, columns, dozens and the even-money bets. */
	private List<Cell> cells(int x, int y, int w) {
		List<Cell> out = new ArrayList<>();
		int cw = w / 14, rh = 16, gap = 1;
		int ox = x + (w - cw * 14) / 2;
		out.add(new Cell("number", 0, ox, y, cw - gap, rh * 3 - gap, "0", GREEN));
		for (int c = 0; c < 12; c++) {
			for (int row = 0; row < 3; row++) {
				int n = c * 3 + (3 - row);
				out.add(new Cell("number", n, ox + (c + 1) * cw, y + row * rh, cw - gap, rh - gap, String.valueOf(n), colorOf(n)));
			}
		}
		for (int row = 0; row < 3; row++) {
			out.add(new Cell("column", 2 - row, ox + 13 * cw, y + row * rh, cw - gap, rh - gap, "2:1", FELT));
		}
		int dy = y + rh * 3 + 2;
		String[] dozens = {"1st 12", "2nd 12", "3rd 12"};
		for (int d = 0; d < 3; d++) {
			out.add(new Cell("dozen", d, ox + (1 + d * 4) * cw, dy, cw * 4 - gap, 14 - gap, dozens[d], FELT));
		}
		int oy = dy + 14;
		String[][] outside = {{"low", "1-18"}, {"even", "Even"}, {"red", "Red"}, {"black", "Black"}, {"odd", "Odd"}, {"high", "19-36"}};
		for (int i = 0; i < outside.length; i++) {
			int col = outside[i][0].equals("red") ? RED : outside[i][0].equals("black") ? BLACK : FELT;
			out.add(new Cell(outside[i][0], -1, ox + (1 + i * 2) * cw, oy, cw * 2 - gap, 14 - gap, outside[i][1], col));
		}
		return out;
	}

	private static boolean wins(String kind, int value, int n) {
		boolean red = Roulette.isRed(n);
		return switch (kind) {
			case "number" -> n == value;
			case "red" -> n > 0 && red;
			case "black" -> n > 0 && !red;
			case "odd" -> n > 0 && n % 2 == 1;
			case "even" -> n > 0 && n % 2 == 0;
			case "low" -> n >= 1 && n <= 18;
			case "high" -> n >= 19;
			case "dozen" -> n > 0 && (n - 1) / 12 == value;
			case "column" -> n > 0 && (n - 1) % 3 == value;
			default -> false;
		};
	}

	/** Draws the board; returns its height. */
	private int drawBoard(Gfx g, Roulette r, int x, int y, int w) {
		List<Cell> cells = cells(x, y, w);
		boolean open = r.phase() == Roulette.Phase.BETTING;
		boolean showWin = landed(r);
		String me = MinigamesState.myName();
		int bottom = y;

		Theme.beginBatch();
		for (Cell c : cells) {
			float hv = hoverAnim("cell:" + c.kind() + c.value(), open && isHovered(c.x(), c.y(), c.w(), c.h()));
			int fill = Theme.lerp(c.color(), 0xFFFFFFFF, hv * 0.25f);
			boolean win = showWin && wins(c.kind(), c.value(), r.number());
			if (showWin && !win) fill = Theme.lerp(fill, 0xFF0B0D10, 0.45f);
			Theme.roundRect(g, c.x(), c.y(), c.w(), c.h(), 2, fill);
			if (win) Theme.card(g, c.x(), c.y(), c.w(), c.h(), 2, 0x00000000, Theme.AMBER);
			bottom = Math.max(bottom, c.y() + c.h());
		}
		// chips: mine as a chip, friends as small dots in the corner (over my chip)
		for (Cell c : cells) {
			int mine = 0;
			for (Bet b : r.bets()) {
				if (!b.kind().equals(c.kind()) || (b.value() != c.value() && c.value() >= 0)) continue;
				if (b.name().equalsIgnoreCase(me)) mine += b.amount();
			}
			if (mine > 0) {
				int cr = Math.max(4, Math.min(6, c.h() / 2 - 1));
				int col = CHIP_COLORS[chipFor(mine)];
				Theme.dot(g, c.x() + c.w() / 2, c.y() + c.h() / 2, cr, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
				Theme.dot(g, c.x() + c.w() / 2, c.y() + c.h() / 2, cr - 1, col);
			}
		}
		for (Cell c : cells) {
			int k = 0;
			for (Bet b : r.bets()) {
				if (!b.kind().equals(c.kind()) || (b.value() != c.value() && c.value() >= 0) || b.name().equalsIgnoreCase(me)) continue;
				Theme.dot(g, c.x() + c.w() - 4 - k * 5, c.y() + 4, 2, 0xFF0B0D10);
				Theme.dot(g, c.x() + c.w() - 4 - k * 5, c.y() + 4, 1, friendColor(b.name()));
				k++;
			}
		}
		Theme.endBatch(g);
		for (Cell c : cells) {
			int mine = 0;
			for (Bet b : r.bets()) {
				if (b.kind().equals(c.kind()) && (b.value() == c.value() || c.value() < 0) && b.name().equalsIgnoreCase(me)) mine += b.amount();
			}
			String label = mine > 0 ? shortAmount(mine) : c.label();
			float scale = Math.min(mine > 0 ? 0.6f : 0.75f, (c.w() - 2) / (float) Math.max(1, font.width(label)));
			Theme.textScaled(g, font, label, c.x() + c.w() / 2f - font.width(label) * scale / 2f, c.y() + (c.h() - 8 * scale) / 2f, scale, 0xFFFFFFFF);
			if (open) {
				final Cell cell = c;
				clickable(c.x(), c.y(), c.w(), c.h(), () -> placeBet(cell));
			}
		}
		return bottom - y;
	}

	private static String shortAmount(int n) {
		return n >= 10000 ? (n / 1000) + "k" : String.valueOf(n);
	}

	private static int chipFor(int amount) {
		for (int i = CHIP_VALUES.length - 1; i >= 0; i--) if (amount >= CHIP_VALUES[i]) return i;
		return 0;
	}

	private int friendColor(String name) {
		return FRIEND_COLORS[friendColor.computeIfAbsent(name.toLowerCase(), k -> friendColor.size()) % FRIEND_COLORS.length];
	}

	private void placeBet(Cell c) {
		int amount = allInMode ? Math.min(wallet().chips(), MAX_TABLE_BET) : chipIdx < 0 ? customChip : CHIP_VALUES[chipIdx];
		allInMode = false;
		if (amount < 10 || wallet().chips() < amount) return;
		roulette().bet(c.kind(), c.value(), amount);
		dev.minigames.Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 1.5f, 0.2f);
	}

	// ----- status under the board -----

	private void drawStatus(Gfx g, Roulette r, int x, int y, int w) {
		long now = MinigamesClient.now();
		switch (r.phase()) {
			case BETTING -> {
				long left = r.left();
				float f = Math.min(1f, left / 15000f);
				Theme.beginBatch();
				Theme.roundRect(g, x, y, w, 4, 2, Theme.SURFACE);
				Theme.roundRect(g, x, y, Math.max(2, Math.round(w * f)), 4, 2, left < 4000 ? Theme.RED : ACCENT);
				Theme.endBatch(g);
				String t = "Bets close in " + ((left + 999) / 1000) + "s  ·  click the board to bet";
				Theme.textCentered(g, font, Theme.fit(font, t, w), x + w / 2, y + 9, Theme.TEXT_DIM);
			}
			case SPIN -> {
				if (!landed(r)) {
					Theme.textCentered(g, font, "Spinning...", x + w / 2, y + 9, Theme.TEXT_DIM);
				} else {
					int n = r.number();
					String colour = n == 0 ? "Green" : Roulette.isRed(n) ? "Red" : "Black";
					int mine = myPayout(r);
					int bet = myBet(r);
					String t = n + " " + colour + (bet > 0 ? mine > 0 ? "  ·  you won " + mine : "  ·  no win this time" : "");
					Theme.textCentered(g, font, Theme.fit(font, t, w), x + w / 2, y + 9, mine > 0 ? Theme.GREEN : Theme.TEXT);
				}
			}
			default -> Theme.textCentered(g, font, MinigamesClient.connection().status() == RelayConnection.Status.ONLINE
					? "Joining the table..." : "Offline", x + w / 2, y + 9, Theme.TEXT_DIM);
		}
	}

	private static int myPayout(Roulette r) {
		for (Payout p : r.payouts()) if (p.name().equalsIgnoreCase(MinigamesState.myName())) return p.payout();
		return 0;
	}

	private static int myBet(Roulette r) {
		for (Payout p : r.payouts()) if (p.name().equalsIgnoreCase(MinigamesState.myName())) return p.bet();
		return 0;
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, Roulette r, int x, int y, int w, int bottom) {
		int chips = preview ? 1000 : wallet().chips();
		// during the spin, hold back the payout until the strip stops
		int shown = Math.max(0, chips - (r.phase() == Roulette.Phase.SPIN && !landed(r) ? myPayout(r) : 0));
		Theme.text(g, font, "YOUR CHIPS", x, y, Theme.TEXT_FAINT);
		Theme.textScaled(g, font, String.valueOf(shown), x, y + 11, 1.5f, Theme.AMBER);
		y += 32;

		Theme.text(g, font, "CHIP", x, y, Theme.TEXT_FAINT);
		int mine = r.myTotal();
		boolean betting = r.phase() == Roulette.Phase.BETTING;
		if (!betting) allInMode = false;
		int pillW = allInMode ? 0 : allInPill(g, "roulette", x + font.width("CHIP") + 6, y, betting && chips >= 10, () -> allInMode = true);
		if (allInMode) {
			Theme.text(g, font, Theme.fit(font, "ALL IN: click a spot", w - font.width("CHIP") - 6), x + font.width("CHIP") + 6, y, Theme.AMBER);
		} else if (mine > 0) {
			String on = "on the table " + mine;
			if (font.width(on) > w - font.width("CHIP") - 6 - pillW - 6) on = "bet " + mine;
			Theme.text(g, font, on, x + w - font.width(on), y, Theme.TEXT_DIM);
		}
		y += 11;
		int rr = 9, gap = Math.max(3, (w - CHIP_VALUES.length * rr * 2) / (CHIP_VALUES.length - 1));
		Theme.beginBatch();
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + rr + i * (rr * 2 + gap), ccy = y + rr + 1;
			boolean sel = i == chipIdx && !allInMode;
			float hv = hoverAnim("chip" + i, isHovered(ccx - rr, ccy - rr, rr * 2, rr * 2));
			int col = CHIP_COLORS[i];
			int lift = sel ? 2 : Math.round(hv * 2);
			if (sel) Theme.dot(g, ccx, ccy - lift, rr + 2, Theme.AMBER);
			Theme.dot(g, ccx, ccy - lift, rr, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, rr - 2, col);
		}
		Theme.endBatch(g);
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + rr + i * (rr * 2 + gap), ccy = y + rr + 1;
			Theme.textCentered(g, font, String.valueOf(CHIP_VALUES[i]), ccx + 1, ccy - 4 - (i == chipIdx && !allInMode ? 2 : 0), 0xFFFFFFFF);
			final int idx = i;
			clickable(ccx - rr, ccy - rr, rr * 2, rr * 2, () -> {
				chipIdx = idx;
				allInMode = false;
			});
		}
		y += rr * 2 + 6;
		// or any amount: typed, then each click on the board bets that much
		boolean customSel = chipIdx < 0 && !allInMode;
		Theme.text(g, font, customSel ? "TYPED CHIP" : "OR TYPE", x, y + 2, customSel ? Theme.AMBER : Theme.TEXT_FAINT);
		int fw = Math.max(48, font.width(String.valueOf(customChip)) + 12);
		amountField(g, "chip", x + w - fw, y, fw, 12, customChip, Math.min(chips, MAX_TABLE_BET), betting, v -> {
			customChip = v;
			if (v >= 10) {
				chipIdx = -1;
				allInMode = false;
			}
		});
		y += 18;
		button(g, "clear", "Take back my bets", x, y, w, 18, UiScreen.Style.SECONDARY, mine > 0 && r.phase() == Roulette.Phase.BETTING, r::clear);
		y += 26;

		// who's at the table and what they have on it
		boolean tableRoom = y + 21 <= bottom - 36;
		if (tableRoom) Theme.text(g, font, "AT THE TABLE", x, y, Theme.TEXT_FAINT);
		y += 11;
		Map<String, Integer> totals = new LinkedHashMap<>();
		for (String p : r.players()) totals.put(p, 0);
		for (Bet b : r.bets()) totals.merge(b.name(), b.amount(), Integer::sum);
		int shownRows = 0;
		for (Map.Entry<String, Integer> e : totals.entrySet()) {
			if (!tableRoom || y + 10 > bottom - 36 || shownRows >= 5) break;
			boolean isMe = e.getKey().equalsIgnoreCase(MinigamesState.myName());
			int dotCol = isMe ? Theme.AMBER : friendColor(e.getKey());
			Theme.dot(g, x + 3, y + 4, 2, dotCol);
			Theme.text(g, font, Theme.fit(font, isMe ? "You" : e.getKey(), w - 50), x + 9, y, isMe ? Theme.TEXT : Theme.TEXT_DIM);
			if (e.getValue() > 0) {
				String v = String.valueOf(e.getValue());
				Theme.text(g, font, v, x + w - font.width(v), y, Theme.TEXT_DIM);
			}
			y += 10;
			shownRows++;
		}

		// recent numbers, newest first
		List<Integer> last = r.last();
		int ly = bottom - 24;
		if (!last.isEmpty()) {
			Theme.text(g, font, "LAST", x, ly - 10, Theme.TEXT_FAINT);
			int pill = 15, n = Math.min(last.size(), Math.max(1, (w + 2) / (pill + 2)));
			int skip = r.phase() == Roulette.Phase.SPIN && !landed(r) ? 1 : 0; // don't spoil the spin
			Theme.beginBatch();
			for (int i = 0; i < n && i + skip < last.size(); i++) Theme.roundRect(g, x + i * (pill + 2), ly, pill, 11, 3, colorOf(last.get(i + skip)));
			Theme.endBatch(g);
			for (int i = 0; i < n && i + skip < last.size(); i++) {
				String s = String.valueOf(last.get(i + skip));
				float sc = 0.7f;
				Theme.textScaled(g, font, s, x + i * (pill + 2) + pill / 2f - font.width(s) * sc / 2f, ly + 2.5f, sc, 0xFFFFFFFF);
			}
		}

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 8, Theme.RED);
	}

	/** The menu tile's icon: a little red and black wheel. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int r = Math.max(4, size / 2);
		Theme.beginBatch();
		Theme.dot(g, cx, cy, r, 0xFF6B4A2B);
		Theme.dot(g, cx, cy, r - 1, RED);
		Theme.roundRect(g, cx - r + 1, cy - 1, r - 1, 2, 0, BLACK);
		Theme.roundRect(g, cx, cy - 1, r - 1, 2, 0, BLACK);
		Theme.roundRect(g, cx - 1, cy - r + 1, 2, r * 2 - 2, 0, BLACK);
		Theme.dot(g, cx, cy, Math.max(1, r / 3), GREEN);
		Theme.dot(g, cx + r / 2, cy - r / 2, 1, 0xFFFFFFFF);
		Theme.endBatch(g);
	}
}
