package dev.minigames.ui;

import java.util.List;
import java.util.Set;

import dev.minigames.ChipWallet;
import dev.minigames.Mines;
import dev.minigames.MinigamesClient;
import dev.minigames.mc.Gfx;
import dev.minigames.net.RelayConnection;

/**
 * Mines: pick a bet and how many mines hide in the 5x5 grid, then uncover tiles. Every gem raises the
 * payout; cash out any time, or hit a mine and lose the bet. The relay runs the game and keeps the chips
 * (see {@link Mines}); this screen only draws it and sends clicks.
 */
public final class MinesScreen extends UiScreen {
	public static final int ACCENT = 0xFF5CE0B8;
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};
	private static final int[] MINE_CHOICES = {1, 3, 5, 10, 24};
	private static final int TILE = 0xFF262B36, TILE_HOVER = 0xFF323949, TILE_EDGE = 0xFF3A4152;
	private static final int OPEN = 0xFF141821, OPEN_EDGE = 0xFF20402F;
	private static final int GEM = 0xFF5CE0B8, GEM_DARK = 0xFF2E9C7E, GEM_LIGHT = 0xFFC8FFF0;
	private static final int MINE = 0xFF5A6170, MINE_CORE = 0xFFFF5C5C, BOOM = 0xFF5A1E24;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	/** Remembered between visits. */
	private static int pendingBet = 50;
	/** Mines in the grid, 1 to 24: a preset or a typed number. */
	private static int mineCount = 3;

	private int px, py, pw, ph;

	public MinesScreen() {
		super("Mines");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, "Space", "start", "cash", "again");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_C, "C", "cash");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_X, "X", "clear");
	}

	private static Mines mines() {
		return MinigamesClient.state().mines();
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

		Theme.textScaled(g, font, "Mines", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  chips are saved", px + 16 + Math.round(font.width("Mines") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Mines needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		int side = Math.max(130, Math.min(160, Math.round(pw * 0.36f)));
		int availW = pw - 28 - side - 14, availH = ph - 35 - 24;
		int grid = Math.max(60, Math.min(availW, availH));
		int gx = px + 14 + (availW - grid) / 2, gy = py + 35 + 12 + (availH - grid) / 2;
		drawGrid(g, gx, gy, grid);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	// ----- the grid -----

	private void drawGrid(Gfx g, int gx, int gy, int size) {
		Mines m = mines();
		int gap = Math.max(2, size / 60);
		int cell = (size - gap * (Mines.SIZE - 1)) / Mines.SIZE;
		boolean playing = m.playing();
		boolean over = m.state() == Mines.State.LOST || m.state() == Mines.State.CASHED;
		List<Integer> picked = m.picked();
		Set<Integer> mineSet = m.mines();
		long since = MinigamesClient.now() - m.changedAt();
		int pending = m.pendingTile();

		Theme.beginBatch();
		for (int i = 0; i < Mines.TILES; i++) {
			int tx = gx + (i % Mines.SIZE) * (cell + gap), ty = gy + (i / Mines.SIZE) * (cell + gap);
			boolean gem = picked.contains(i);
			boolean mine = over && mineSet.contains(i);
			boolean shown = gem || over;
			if (!shown) {
				boolean can = playing && !m.busy();
				float hv = hoverAnim("tile" + i, can && isHovered(tx, ty, cell, cell));
				int lift = Math.round(hv * 2);
				int fill = i == pending ? Theme.lerp(TILE, ACCENT, 0.25f) : Theme.lerp(TILE, TILE_HOVER, hv);
				Theme.roundRect(g, tx, ty + 2, cell, cell, 5, 0xFF0D0F14);
				Theme.card(g, tx, ty - lift, cell, cell, 5, fill, Theme.lerp(TILE_EDGE, ACCENT, hv * 0.6f));
				continue;
			}
			boolean hitTile = i == m.hit();
			int fill = hitTile ? BOOM : OPEN;
			Theme.card(g, tx, ty, cell, cell, 5, fill, hitTile ? MINE_CORE : gem ? OPEN_EDGE : TILE_EDGE);
			int cx = tx + cell / 2, cy = ty + cell / 2;
			float pop = gem && picked.indexOf(i) == picked.size() - 1 && !over ? Theme.easeOutBack(Theme.clamp(since / 220f)) : 1f;
			float s = cell * 0.56f * pop;
			if (mine) {
				drawMine(g, cx, cy, Math.max(4, Math.round(cell * 0.22f)), !hitTile);
			} else {
				// gems you found are bright; the ones you didn't reach are shown dim at the end
				drawGem(g, cx, cy, s, gem ? 1f : 0.2f);
			}
		}
		Theme.endBatch(g);
		for (int i = 0; i < Mines.TILES; i++) {
			int tx = gx + (i % Mines.SIZE) * (cell + gap), ty = gy + (i / Mines.SIZE) * (cell + gap);
			if (playing && !m.busy() && !picked.contains(i)) {
				final int tile = i;
				clickable(tx, ty, cell, cell, () -> m.pick(tile));
			}
		}
	}

	/** A cut gem: a flat crown widening to the girdle, then a point. Inside a batch. */
	static void drawGem(Gfx g, int cx, int cy, float s, float bright) {
		if (s < 3) return;
		float[] widths = {0.55f, 0.85f, 1f, 0.72f, 0.46f, 0.2f};
		int rows = widths.length;
		float rh = s / rows;
		int top = Math.round(cy - s / 2f);
		for (int k = 0; k < rows; k++) {
			int w = Math.max(1, Math.round(s * widths[k]));
			int y0 = top + Math.round(k * rh), y1 = top + Math.round((k + 1) * rh);
			int col = k < 2 ? GEM : k == 2 ? Theme.lerp(GEM, GEM_DARK, 0.3f) : GEM_DARK;
			Theme.roundRect(g, cx - w / 2, y0, w, Math.max(1, y1 - y0), 0, Theme.lerp(OPEN, col, bright));
		}
		// a glint on the crown
		int gw = Math.max(1, Math.round(s * 0.18f));
		Theme.roundRect(g, cx - Math.round(s * 0.22f), top + Math.max(1, Math.round(rh * 0.4f)), gw, Math.max(1, Math.round(rh)), 0,
				Theme.lerp(OPEN, GEM_LIGHT, bright));
	}

	/** A round mine with four spikes; dim for the ones you didn't hit. Inside a batch. */
	static void drawMine(Gfx g, int cx, int cy, int r, boolean dim) {
		int body = dim ? Theme.lerp(MINE, OPEN, 0.25f) : MINE;
		int spike = Math.max(1, r / 3);
		Theme.roundRect(g, cx - r - spike, cy - spike / 2, (r + spike) * 2, spike, 0, body);
		Theme.roundRect(g, cx - spike / 2, cy - r - spike, spike, (r + spike) * 2, 0, body);
		Theme.dot(g, cx, cy, r, body);
		Theme.dot(g, cx, cy, Math.max(1, r / 2), dim ? Theme.lerp(MINE_CORE, OPEN, 0.5f) : MINE_CORE);
		Theme.dot(g, cx - r / 3, cy - r / 3, Math.max(1, r / 5), 0x66FFFFFF);
	}

	/** The menu tile's icon: a gem next to a mine. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		Theme.beginBatch();
		drawGem(g, cx - size / 4, cy, size * 0.62f, 1f);
		drawMine(g, cx + size / 3, cy + size / 6, Math.max(2, size / 6), false);
		Theme.endBatch(g);
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Mines m = mines();
		int chips = preview ? 1000 : wallet().chips();
		y += chipsHeader(g, x, y, chips);

		switch (m.state()) {
			case PLAYING -> {
				Theme.text(g, font, Theme.fit(font, "Bet " + m.bet() + "  ·  " + m.count() + (m.count() == 1 ? " mine" : " mines"), w), x, y, Theme.TEXT_DIM);
				y += 16;
				Theme.text(g, font, "NOW", x, y, Theme.TEXT_FAINT);
				Theme.text(g, font, mult(m.mult()) + "  =  " + m.cashValue(), x + 34, y, m.picked().isEmpty() ? Theme.TEXT_DIM : Theme.GREEN);
				y += 12;
				if (m.next() > 0) {
					Theme.text(g, font, "NEXT", x, y, Theme.TEXT_FAINT);
					Theme.text(g, font, mult(m.next()) + "  =  " + (int) Math.floor(m.bet() * m.next() + 1e-9), x + 34, y, Theme.TEXT_DIM);
				}
				y += 20;
				boolean can = !m.picked().isEmpty() && !m.busy();
				String label = m.picked().isEmpty() ? "Pick a tile" : "Cash out " + m.cashValue();
				button(g, "cash", label, x, y, w, 22, UiScreen.Style.SUCCESS, can, m::cashOut);
			}
			case LOST, CASHED -> {
				boolean won = m.state() == Mines.State.CASHED;
				String head = won ? "Cashed out " + m.payout() : "Boom! Lost " + m.bet();
				Theme.textScaled(g, font, Theme.fit(font, head, Math.round(w / 1.15f)), x, y, 1.15f, won ? Theme.GREEN : Theme.RED);
				y += 16;
				String sub = won ? mult(m.mult()) + " on a bet of " + m.bet() : "Found " + m.picked().size() + (m.picked().size() == 1 ? " gem" : " gems") + " first";
				Theme.text(g, font, Theme.fit(font, sub, w), x, y, Theme.TEXT_DIM);
				y += 22;
				button(g, "again", "Play again", x, y, w, 22, UiScreen.Style.PRIMARY, true, m::clear);
			}
			default -> drawBetPicker(g, x, y, w, chips);
		}

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private void drawBetPicker(Gfx g, int x, int y, int w, int chips) {
		Mines m = mines();
		pendingBet = Math.max(0, Math.min(pendingBet, chips));
		Theme.text(g, font, "BET", x, y, Theme.TEXT_FAINT);
		// the bet: click it to type any amount
		int fw = Math.max(44, font.width(String.valueOf(pendingBet)) + 12);
		amountField(g, "bet", x + w - fw, y - 2, fw, 12, pendingBet, Math.min(chips, MAX_TABLE_BET), true, v -> pendingBet = v);
		allInPill(g, "mines", x + font.width("BET") + 6, y, chips >= 10 && !m.busy(), () -> {
			pendingBet = chips;
			m.start(chips, mineCount);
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
			String v = String.valueOf(CHIP_VALUES[i]);
			Theme.textCentered(g, font, v, ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = CHIP_VALUES[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> pendingBet += add);
		}
		button(g, "clear", "Clear", x + w - 40, y + 1, 40, 16, UiScreen.Style.GHOST, pendingBet > 0, () -> pendingBet = 0);
		y += r * 2 + 10;

		Theme.text(g, font, "MINES", x, y, Theme.TEXT_FAINT);
		y += 11;
		int n = MINE_CHOICES.length, h = 16;
		int fieldW = 34, segW = w - fieldW - 4;
		int seg = (segW - 4) / n;
		Theme.beginBatch();
		Theme.card(g, x, y, segW, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < n; i++) {
			int sx = x + 2 + i * seg;
			float hv = hoverAnim("mines" + i, isHovered(sx, y, seg, h));
			if (MINE_CHOICES[i] == mineCount) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(ACCENT, 0xFF000000, 0.35f));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < n; i++) {
			int sx = x + 2 + i * seg;
			Theme.textCentered(g, font, String.valueOf(MINE_CHOICES[i]), sx + seg / 2, y + (h - 8) / 2, MINE_CHOICES[i] == mineCount ? Theme.ON_ACCENT : Theme.TEXT_DIM);
			final int pick = MINE_CHOICES[i];
			clickable(sx, y, seg, h, () -> mineCount = pick);
		}
		// any number from 1 to 24: click and type
		amountField(g, "minecount", x + w - fieldW, y, fieldW, h, mineCount, 24, !m.busy(), v -> mineCount = Math.max(1, Math.min(24, v)));
		y += h + 6;
		int count = mineCount;
		Theme.text(g, font, Theme.fit(font, "First gem pays " + mult(Mines.firstMult(count)), w), x, y, Theme.TEXT_DIM);
		y += 16;

		boolean ok = pendingBet >= 10 && pendingBet <= chips && !m.busy();
		String label = pendingBet < 10 ? "Min bet 10" : "Bet " + pendingBet;
		button(g, "start", label, x, y, w, 22, UiScreen.Style.SUCCESS, ok, () -> m.start(pendingBet, count));
	}

	private static String mult(double m) {
		return String.format(java.util.Locale.ROOT, "%.2fx", m);
	}
}
