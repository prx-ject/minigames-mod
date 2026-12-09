package dev.minigames.ui;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import dev.minigames.game.BattleshipSession;
import dev.minigames.game.BattleshipSession.Phase;
import dev.minigames.game.BattleshipSession.Ship;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.mc.MouseButtonEvent;

/** Battleship: ship placement, then two grids for the battle. */
public final class BattleshipScreen extends GameScreenBase {
	private static final int N = BattleshipSession.N;
	private static final int WATER = 0xFF1B2232;
	private static final int WATER_EDGE = 0xFF263044;
	private static final int STEEL = 0xFF8A93A6;
	private static final int MISS_COLOR = 0xFF6B7A99;
	private static final int HIT_COLOR = 0xFFFF5C5C;

	private final BattleshipSession game;
	private int px, py, pw, ph;
	/** Index of the ship following the mouse during placement, or -1. */
	private int carrying = -1;
	private boolean carryHorizontal = true;

	public BattleshipScreen(BattleshipSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(480, width - 24);
		ph = Math.min(340, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		compact = ph < 300;
	}

	/** Short windows (small screen or big GUI scale): tighter rows and footer so nothing spills off the panel. */
	private boolean compact;

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 14);
		header(g, "Battleship", px, py, pw);
		drawPlayers(g);
		if (game.phase() == Phase.PLACING && !spectating()) drawPlacement(g, now);
		else drawBattle(g, now);
	}

	private void drawPlayers(Gfx g) {
		int y = py + 38;
		int chipW = Math.min(150, (pw - 32 - 60) / 2);
		int leftX = px + 16, rightX = px + pw - 16 - chipW;
		chip(g, leftX, y, chipW, you());
		chip(g, rightX, y, chipW, game.opponent());
		Theme.dot(g, leftX + 12, y + 11, 4, Theme.X_COLOR);
		Theme.dot(g, rightX + 12, y + 11, 4, Theme.O_COLOR);
		Theme.textCentered(g, font, game.myWins() + "  -  " + game.theirWins(), px + pw / 2, y + 7, Theme.TEXT_DIM);
	}

	// ----- shared grid drawing -----

	private void drawWater(Gfx g, int gx, int gy, int cell) {
		Theme.card(g, gx - 3, gy - 3, cell * N + 6, cell * N + 6, 6, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int y = 0; y < N; y++) {
			for (int x = 0; x < N; x++) {
				Theme.roundRect(g, gx + x * cell + 1, gy + y * cell + 1, cell - 2, cell - 2, Math.min(3, cell / 4), WATER);
			}
		}
	}

	private void drawShip(Gfx g, int gx, int gy, int cell, int index, int x, int y, boolean h, int color) {
		int size = BattleshipSession.SHIP_SIZES[index];
		int w = h ? size * cell : cell, hh = h ? cell : size * cell;
		int inset = Math.max(2, cell / 6);
		int bx = gx + x * cell + inset, by = gy + y * cell + inset;
		int bw = w - inset * 2, bh = hh - inset * 2;
		int r = Math.min(bw, bh) / 2;
		Theme.roundRect(g, bx, by, bw, bh, r, Theme.lerp(color, 0xFF000000, 0.25f));
		Theme.roundRect(g, bx + 1, by + 1, bw - 2, bh - 2, Math.max(0, r - 1), color);
		// a light stripe along the deck
		int t = Math.max(1, Math.min(bw, bh) / 5);
		if (h) Theme.roundRect(g, bx + r, by + bh / 2 - t / 2, Math.max(0, bw - 2 * r), t, 0, Theme.lerp(color, 0xFFFFFFFF, 0.25f));
		else Theme.roundRect(g, bx + bw / 2 - t / 2, by + r, t, Math.max(0, bh - 2 * r), 0, Theme.lerp(color, 0xFFFFFFFF, 0.25f));
	}

	/** Splash for a miss, red burst for a hit; both settle to a marker. */
	private void drawShot(Gfx g, int cx, int cy, int cell, int kind, long age) {
		if (kind == BattleshipSession.MISS) {
			float p = Theme.clamp(age / 450f);
			if (p < 1) Theme.ring(g, cx, cy, cell * (0.12f + 0.32f * Theme.easeOut(p)), 1, 1.2f, Theme.alpha(0xFFB5C7EE, 1 - p));
			Theme.dot(g, cx, cy, Math.max(1, Math.round(cell * 0.14f * Theme.easeOut(age / 200f))), MISS_COLOR);
		} else if (kind == BattleshipSession.HIT) {
			float p = Theme.clamp(age / 380f);
			if (p < 1) Theme.dot(g, cx, cy, Math.max(1, Math.round(cell * 0.55f * Theme.easeOut(p))), Theme.alpha(0xFFFFB547, 0.7f * (1 - p)));
			int r = Math.max(2, Math.round(cell * 0.3f * Theme.easeOutBack(age / 260f)));
			Theme.dot(g, cx, cy, r, HIT_COLOR);
			Theme.dot(g, cx, cy, Math.max(1, r / 2), 0xFFFFD0D0);
		}
	}

	private void outline(Gfx g, int x, int y, int w, int h, int color) {
		g.fill(x, y, x + w, y + 1, color);
		g.fill(x, y + h - 1, x + w, y + h, color);
		g.fill(x, y + 1, x + 1, y + h - 1, color);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
	}

	private int gridCell(int gx, int gy, int cell) {
		if (mouseX < gx || mouseY < gy || mouseX >= gx + cell * N || mouseY >= gy + cell * N) return -1;
		return ((mouseY - gy) / cell) * N + (mouseX - gx) / cell;
	}

	// ----- placement -----

	private void drawPlacement(Gfx g, long now) {
		int top = py + 72;
		int listBottom = compact ? py + ph - 30 : py + ph - 46;
		int availH = compact ? listBottom - top : ph - 72 - 50;
		int listW = 140;
		int rowH = compact ? 16 : 18, rowStep = compact ? 18 : 21;
		int cell = Math.max(8, Math.min(availH / N, (pw - 32 - listW - 16) / N));
		int gx = px + 16 + 3, gy = top + 3;
		boolean locked = game.iReady() || session.isEnded();
		if (locked) carrying = -1;

		Theme.text(g, font, "YOUR FLEET", gx - 3, top - 12, Theme.TEXT_FAINT);
		drawWater(g, gx, gy, cell);
		int hoverCell = gridCell(gx, gy, cell);

		for (int i = 0; i < BattleshipSession.SHIPS; i++) {
			Ship s = game.ship(i);
			if (!s.placed()) continue;
			boolean hov = !locked && carrying < 0 && hoverCell >= 0 && game.shipAt(hoverCell) == i;
			float hv = hoverAnim("ship" + i, hov);
			drawShip(g, gx, gy, cell, i, s.x, s.y, s.horizontal, Theme.lerp(STEEL, 0xFFB9C2D6, hv));
		}

		// the ship being moved: green where it fits, red where it doesn't
		if (carrying >= 0 && hoverCell >= 0) {
			int size = BattleshipSession.SHIP_SIZES[carrying];
			int hx = hoverCell % N, hy = hoverCell / N;
			int x = carryHorizontal ? hx - (size - 1) / 2 : hx, y = carryHorizontal ? hy : hy - (size - 1) / 2;
			boolean ok = game.canPlace(carrying, x, y, carryHorizontal);
			int color = ok ? Theme.GREEN : Theme.RED;
			for (int k = 0; k < size; k++) {
				int cx = carryHorizontal ? x + k : x, cy = carryHorizontal ? y : y + k;
				if (cx < 0 || cx >= N || cy < 0 || cy >= N) continue;
				Theme.roundRect(g, gx + cx * cell + 1, gy + cy * cell + 1, cell - 2, cell - 2, Math.min(3, cell / 4), Theme.alpha(color, 0.45f));
			}
			if (ok) drawShip(g, gx, gy, cell, carrying, x, y, carryHorizontal, Theme.alpha(STEEL, 0.6f));
			final int fx = x, fy = y;
			clickable(gx, gy, cell * N, cell * N, () -> {
				if (game.place(carrying, fx, fy, carryHorizontal)) carrying = -1;
			});
		} else if (!locked && carrying < 0) {
			clickable(gx, gy, cell * N, cell * N, () -> {
				int c = gridCell(gx, gy, cell);
				int idx = c >= 0 ? game.shipAt(c) : -1;
				if (idx >= 0) pickUp(idx);
			});
		}

		// fleet list and buttons
		int lx = gx + cell * N + 16, lw = px + pw - 16 - lx;
		int ly = top - 12;
		Theme.text(g, font, "SHIPS", lx, ly, Theme.TEXT_FAINT);
		ly += 12;
		for (int i = 0; i < BattleshipSession.SHIPS; i++) {
			boolean placed = game.ship(i).placed();
			boolean carried = carrying == i;
			boolean hov = !locked && isHovered(lx, ly, lw, rowH);
			float hv = hoverAnim("row" + i, hov);
			int edge = carried ? Theme.ACCENT : Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv);
			Theme.card(g, lx, ly, lw, rowH, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), edge);
			Theme.text(g, font, Theme.fit(font, BattleshipSession.SHIP_NAMES[i], lw - 50), lx + 8, ly + rowH / 2 - 4, placed ? Theme.TEXT : Theme.TEXT_DIM);
			int size = BattleshipSession.SHIP_SIZES[i];
			for (int k = 0; k < size; k++) {
				Theme.roundRect(g, lx + lw - 8 - (size - k) * 6, ly + rowH / 2 - 2, 5, 4, 1, placed ? Theme.GREEN : Theme.SURFACE_EDGE);
			}
			if (!locked) {
				final int idx = i;
				clickable(lx, ly, lw, rowH, () -> pickUp(idx));
			}
			ly += rowStep;
		}
		ly += compact ? 2 : 4;
		Runnable random = () -> {
			carrying = -1;
			game.randomize();
		};
		boolean canReady = !locked && carrying < 0 && game.allPlaced();
		if (compact) {
			// Rotate, Random and Ready share one row
			int bw = (lw - 8) / 3;
			button(g, "rotate", "Rotate", lx, ly, bw, 18, UiScreen.Style.SECONDARY, carrying >= 0 && !locked, this::rotate);
			button(g, "random", "Random", lx + bw + 4, ly, bw, 18, UiScreen.Style.SECONDARY, !locked, random);
			button(g, "ready", game.iReady() ? "Ready!" : "Ready", lx + 2 * (bw + 4), ly, lw - 2 * (bw + 4), 18, UiScreen.Style.SUCCESS, canReady, game::ready);
			ly += 22;
		} else {
			int bw = (lw - 6) / 2;
			button(g, "rotate", "Rotate", lx, ly, bw, 18, UiScreen.Style.SECONDARY, carrying >= 0 && !locked, this::rotate);
			button(g, "random", "Random", lx + bw + 6, ly, bw, 18, UiScreen.Style.SECONDARY, !locked, random);
			ly += 24;
			button(g, "ready", game.iReady() ? "Ready!" : "Ready", lx, ly, lw, 20, UiScreen.Style.SUCCESS, canReady, game::ready);
			ly += 28;
		}
		String dots = ".".repeat((int) ((now / 400) % 4));
		String hint = carrying >= 0 ? "R or right-click rotates" : (locked ? "" : "Click a ship to move it");
		if (!hint.isEmpty() && ly + 8 <= listBottom) Theme.text(g, font, Theme.fit(font, hint, lw), lx, ly, Theme.TEXT_FAINT);

		int sy = py + ph - 40;
		int cx = px + pw / 2;
		if (session.isEnded()) {
			Theme.textCentered(g, font, Theme.fit(font, session.endReason(), pw - 24), cx, compact ? py + ph - 38 : sy - 12, Theme.RED);
			backToMenuButton(g, cx, compact ? py + ph - 26 : py + ph - 30);
			return;
		}
		if (compact) {
			// one line: my side, then theirs
			String mine = game.iReady() ? "You're ready" : "Place your fleet, then press Ready";
			String theirs = game.theyAreReady() ? game.opponent() + " is ready" : game.opponent() + " is placing" + dots;
			Theme.textCentered(g, font, Theme.fit(font, mine + "  ·  " + theirs, pw - 24), cx, py + ph - 22,
					game.theyAreReady() ? Theme.GREEN : Theme.TEXT_DIM);
			return;
		}
		String mine = game.iReady() ? "Waiting for " + game.opponent() + dots : "Place your fleet, then press Ready";
		Theme.textCentered(g, font, Theme.fit(font, mine, pw - 24), cx, sy, game.iReady() ? Theme.TEXT_DIM : Theme.TEXT);
		String theirs = game.theyAreReady() ? game.opponent() + " is ready" : game.opponent() + " is placing ships" + dots;
		Theme.textCentered(g, font, Theme.fit(font, theirs, pw - 24), cx, sy + 13, game.theyAreReady() ? Theme.GREEN : Theme.TEXT_FAINT);
	}

	private void pickUp(int idx) {
		Ship s = game.ship(idx);
		if (s.placed()) carryHorizontal = s.horizontal;
		game.unplace(idx);
		carrying = idx;
	}

	private void rotate() {
		if (carrying >= 0) carryHorizontal = !carryHorizontal;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && carrying >= 0) {
			rotate();
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_R && carrying >= 0) {
			rotate();
			return true;
		}
		return super.keyPressed(event);
	}

	// ----- battle -----

	private void drawBattle(Gfx g, long now) {
		int top = compact ? py + 76 : py + 80;
		int footer = compact ? 44 : 62;
		int availH = py + ph - footer - top;
		int gap = 24;
		int cell = Math.min((pw - 32 - gap - 12) / (2 * N), availH / N);
		boolean stacked = cell < 9;
		int myX, myY, enX, enY;
		if (stacked) {
			cell = Math.max(6, Math.min((pw - 32) / N, (availH - 18) / (2 * N)));
			int gx = px + (pw - cell * N) / 2;
			enX = gx;
			enY = top;
			myX = gx;
			myY = top + cell * N + 18;
		} else {
			int total = cell * N * 2 + gap;
			myX = px + (pw - total) / 2;
			enX = myX + cell * N + gap;
			myY = enY = top;
		}
		float in = Theme.easeOut((now - game.battleStartedAt()) / 350f);
		int slide = Math.round((1 - in) * 8);

		boolean myShot = game.myShot();
		// labels; the grid whose turn it is gets the accent
		if (spectating()) {
			boolean aShoots = game.firstPlayerShoots();
			boolean battle = game.phase() == Phase.BATTLE;
			Theme.text(g, font, Theme.fit(font, (you() + "'s fleet").toUpperCase(), cell * N), myX - 3, myY - 13, battle && !aShoots ? Theme.O_COLOR : Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, (game.opponent() + "'s fleet").toUpperCase(), cell * N), enX - 3, enY - 13, battle && aShoots ? Theme.X_COLOR : Theme.TEXT_FAINT);
		} else {
			Theme.text(g, font, "YOUR FLEET", myX - 3, myY - 13, !myShot && game.phase() == Phase.BATTLE ? Theme.O_COLOR : Theme.TEXT_FAINT);
			Theme.text(g, font, myShot ? "ENEMY WATERS  ·  your shot" : "ENEMY WATERS", enX - 3, enY - 13, myShot ? Theme.X_COLOR : Theme.TEXT_FAINT);
		}

		// your fleet with their shots
		drawWater(g, myX - slide, myY, cell);
		for (int i = 0; i < BattleshipSession.SHIPS; i++) {
			Ship s = game.ship(i);
			if (!s.placed()) continue;
			int color = game.myShipSunk(i) ? Theme.lerp(STEEL, HIT_COLOR, 0.45f) : STEEL;
			drawShip(g, myX - slide, myY, cell, i, s.x, s.y, s.horizontal, color);
		}
		for (int c = 0; c < N * N; c++) {
			int k = game.theirShotAt(c);
			if (k != BattleshipSession.NONE) {
				drawShot(g, myX - slide + (c % N) * cell + cell / 2, myY + (c / N) * cell + cell / 2, cell, k, now - game.theirShotTime(c));
			}
		}

		// enemy waters with your shots
		drawWater(g, enX + slide, enY, cell);
		Ship[] revealed = game.theirShips();
		Ship[] watched = spectating() ? game.specShips() : null;
		if (watched != null && revealed == null) {
			// spectators see the whole fleet from the start
			for (int i = 0; i < BattleshipSession.SHIPS; i++) {
				int color = game.enemyShipSunk(i) ? Theme.lerp(STEEL, HIT_COLOR, 0.45f) : Theme.alpha(STEEL, 0.75f);
				drawShip(g, enX + slide, enY, cell, i, watched[i].x, watched[i].y, watched[i].horizontal, color);
			}
		} else if (revealed != null) {
			float fade = Theme.clamp((now - game.overAt()) / 600f);
			for (int i = 0; i < BattleshipSession.SHIPS; i++) {
				if (game.enemyShipSunk(i)) continue;
				drawShip(g, enX + slide, enY, cell, i, revealed[i].x, revealed[i].y, revealed[i].horizontal, Theme.alpha(STEEL, 0.5f * fade));
			}
		}
		int hoverCell = gridCell(enX + slide, enY, cell);
		boolean canAim = myShot && hoverCell >= 0 && game.myShotAt(hoverCell) == BattleshipSession.NONE;
		float aim = hoverAnim("aim", canAim);
		if (canAim) {
			int hx = hoverCell % N, hy = hoverCell / N;
			int lineColor = Theme.alpha(Theme.X_COLOR, 0.12f * aim);
			g.fill(enX + slide, enY + hy * cell, enX + slide + cell * N, enY + hy * cell + cell, lineColor);
			g.fill(enX + slide + hx * cell, enY, enX + slide + hx * cell + cell, enY + cell * N, lineColor);
			int cx = enX + slide + hx * cell, cy = enY + hy * cell;
			outline(g, cx, cy, cell, cell, Theme.alpha(Theme.X_COLOR, aim));
			int m = cell / 2;
			g.fill(cx + m, cy + 2, cx + m + 1, cy + cell - 2, Theme.alpha(Theme.X_COLOR, 0.6f * aim));
			g.fill(cx + 2, cy + m, cx + cell - 2, cy + m + 1, Theme.alpha(Theme.X_COLOR, 0.6f * aim));
		}
		for (int c = 0; c < N * N; c++) {
			int k = game.myShotAt(c);
			if (k != BattleshipSession.NONE) {
				drawShot(g, enX + slide + (c % N) * cell + cell / 2, enY + (c / N) * cell + cell / 2, cell, k, now - game.myShotTime(c));
			}
		}
		if (game.pendingShot() >= 0) {
			int c = game.pendingShot();
			float pulse = 0.5f + 0.5f * (float) Math.sin(now / 90.0);
			Theme.ring(g, enX + slide + (c % N) * cell + cell / 2f, enY + (c / N) * cell + cell / 2f, cell * 0.3f, 1, 1.2f,
					Theme.alpha(Theme.AMBER, 0.4f + 0.6f * pulse));
		}
		for (BattleshipSession.Sunk s : game.enemySunk()) {
			int minX = N, minY = N, maxX = -1, maxY = -1;
			for (int c : s.cells()) {
				if (c < 0 || c >= N * N) continue;
				minX = Math.min(minX, c % N);
				minY = Math.min(minY, c / N);
				maxX = Math.max(maxX, c % N);
				maxY = Math.max(maxY, c / N);
			}
			if (maxX < 0) continue;
			int ox = enX + slide + minX * cell + 1, oy = enY + minY * cell + 1;
			outline(g, ox, oy, (maxX - minX + 1) * cell - 2, (maxY - minY + 1) * cell - 2, Theme.alpha(HIT_COLOR, 0.9f));
		}
		if (myShot) {
			final int ex = enX + slide, ey = enY, fc = cell;
			clickable(ex, ey, cell * N, cell * N, () -> {
				int c = gridCell(ex, ey, fc);
				if (c >= 0) game.fire(c);
			});
		}

		drawBattleFooter(g, now);
	}

	private void drawBattleFooter(Gfx g, long now) {
		int cx = px + pw / 2;
		int by = compact ? py + ph - 26 : py + ph - 30;
		int sy = compact ? py + ph - 38 : by - 30;

		// enemy fleet, sunk ships struck through (on short windows only while the battle is on)
		int x = px + 16;
		int fy = sy + 13;
		if (!compact || game.phase() != Phase.OVER && !session.isEnded()) {
		String label = "Enemy ships: ";
		Theme.text(g, font, label, x, fy, Theme.TEXT_FAINT);
		x += font.width(label);
		for (int i = 0; i < BattleshipSession.SHIPS; i++) {
			String n = BattleshipSession.SHIP_NAMES[i];
			boolean sunk = game.enemyShipSunk(i);
			int w = font.width(n);
			if (x + w > px + pw - 16) break;
			Theme.text(g, font, n, x, fy, sunk ? Theme.TEXT_FAINT : Theme.TEXT);
			if (sunk) g.fill(x - 1, fy + 3, x + w + 1, fy + 4, HIT_COLOR);
			x += w + 8;
		}
		}

		if (session.isEnded()) {
			Theme.textCentered(g, font, Theme.fit(font, session.endReason(), pw - 24), cx, sy, Theme.RED);
			backToMenuButton(g, cx, by);
			return;
		}
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (spectating() && game.phase() != Phase.OVER) {
			String status;
			int color = Theme.TEXT_DIM;
			if (game.phase() == Phase.PLACING) {
				status = you() + (game.ship(0).placed() ? " is ready" : " is placing") + "  ·  " + game.opponent()
						+ (game.theyAreReady() ? " is ready" : " is placing") + dots;
			} else if (game.firstPlayerShoots()) {
				status = you() + " is aiming" + dots;
				color = Theme.X_COLOR;
			} else {
				status = game.opponent() + " is aiming" + dots;
				color = Theme.O_COLOR;
			}
			Theme.textCentered(g, font, Theme.fit(font, status, pw - 24), cx, sy, color);
			return;
		}
		if (game.phase() == Phase.OVER) {
			String text = game.iWon() ? (spectating() ? you() + " sank " + game.opponent() + "'s fleet" : "You sank their fleet!")
					: game.opponent() + " sank " + (spectating() ? you() + "'s" : "your") + " fleet";
			int color = game.iWon() ? Theme.GREEN : Theme.RED;
			if (Boolean.FALSE.equals(game.verified())) {
				text = "Opponent's board didn't verify (not counted)";
				color = Theme.RED;
			}
			if (compact && game.theyWantRematch() && !game.iWantRematch() && game.verified() != null) {
				text = game.opponent() + " wants a rematch"; // the button's own hint would land on this line
				color = Theme.TEXT_DIM;
			}
			statusText(g, text, color, !compact || color != Theme.TEXT_DIM, game.overAt(), cx, sy - 2, pw - 24);
			if (game.verified() == null) Theme.textCentered(g, font, "Checking boards" + dots, cx, by + 6, Theme.TEXT_FAINT);
			else rematchButton(g, cx, by, pw - 40, game.iWantRematch(), game.theyWantRematch(), game::requestRematch, !compact);
			return;
		}
		String status;
		int color;
		if (game.pendingShot() >= 0) {
			status = "Firing" + dots;
			color = Theme.AMBER;
		} else if (game.myShot()) {
			status = "Your shot: pick a cell in enemy waters";
			color = Theme.X_COLOR;
		} else {
			status = "Waiting for " + game.opponent() + dots;
			color = Theme.TEXT_DIM;
		}
		Theme.textCentered(g, font, Theme.fit(font, status, pw - 24), cx, sy, color);
	}
}
