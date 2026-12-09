package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import dev.minigames.game.BattleshipSession;
import dev.minigames.game.BattleshipSession.Ship;
import dev.minigames.game.BattleshipTeamSession;
import dev.minigames.game.BattleshipTeamSession.Member;
import dev.minigames.game.BattleshipTeamSession.Phase;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.mc.MouseButtonEvent;

/** 2v2 Battleship: team pick, placement on the shared team board, then the two team boards side by side. */
public final class BattleshipTeamScreen extends GameScreenBase {
	private static final int N = BattleshipTeamSession.N;
	private static final int WATER = 0xFF1B2232;
	private static final int STEEL = 0xFF8A93A6;
	private static final int MISS_COLOR = 0xFF6B7A99;
	private static final int HIT_COLOR = 0xFFFF5C5C;
	private static int[] teamColors() {
		return new int[] {Theme.X_COLOR, Theme.O_COLOR};
	}

	private final BattleshipTeamSession game;
	private int px, py, pw, ph;
	private int carrying = -1;
	private boolean carryHorizontal = true;
	/** Small tooltip drawn at the mouse this frame, or null. */
	private String hint;
	/** Animations that must go on top of a batched board (rings flush on their own). */
	private final List<float[]> rings = new ArrayList<>();

	public BattleshipTeamScreen(BattleshipTeamSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(560, width - 24);
		ph = Math.min(360, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		compact = ph < 300;
	}

	/** Short windows (small screen or big GUI scale): tighter ship list so it stays above the status line. */
	private boolean compact;

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 14);
		header(g, "Battleship 2v2", px, py, pw);
		if (game.phase() != Phase.TEAMS) drawScore(g);
		if (spectating()) {
			drawSpectator(g, now);
		} else switch (game.phase()) {
			case TEAMS -> drawTeams(g, now);
			case PLACING -> drawPlacement(g, now);
			default -> drawBattle(g, now);
		}
		if (hint != null) {
			int w = font.width(hint) + 12;
			int hx = Math.min(mouseX + 8, width - w - 4), hy = mouseY - 18;
			Theme.card(g, hx, hy, w, 14, 6, Theme.TOOLTIP, Theme.SURFACE_EDGE);
			Theme.text(g, font, hint, hx + 6, hy + 3, Theme.TEXT_DIM);
			hint = null;
		}
	}

	private void drawScore(Gfx g) {
		String a = "Team A " + game.teamWins(0), mid = "  -  ", b = game.teamWins(1) + " Team B";
		int w = font.width(a + mid + b);
		int x = px + pw / 2 - w / 2, y = py + 18;
		Theme.text(g, font, a, x, y, teamColors()[0]);
		Theme.text(g, font, mid, x + font.width(a), y, Theme.TEXT_FAINT);
		Theme.text(g, font, b, x + font.width(a + mid), y, teamColors()[1]);
	}

	// ----- spectating: both team boards with every fleet -----

	private void drawSpectator(Gfx g, long now) {
		int cx = px + pw / 2;
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (game.phase() == Phase.TEAMS) {
			Theme.textCentered(g, font, "Players are picking teams" + dots, cx, py + 50, Theme.TEXT_DIM);
			int y = py + 72;
			for (Member m : game.members()) {
				int t = game.pickedTeam(m);
				String line = m.name() + ": " + (t < 0 ? "picking" : BattleshipTeamSession.TEAM_NAMES[t]) + (game.isReady(m) ? "  (ready)" : "") + (m.active() ? "" : "  (left)");
				Theme.textCentered(g, font, Theme.fit(font, line, pw - 40), cx, y, t < 0 ? Theme.TEXT_FAINT : teamColors()[t]);
				y += 14;
			}
			if (session.isEnded()) ended(g);
			return;
		}
		// roster: Team A on the left, Team B on the right
		int ry = py + 38;
		int chipW = Math.min(118, (pw - 32 - 3 * 6 - 24) / 4);
		int x = px + 16;
		for (Member m : game.team(0)) {
			rosterChip(g, m, x, ry, chipW);
			x += chipW + 6;
		}
		x = px + pw - 16 - chipW;
		List<Member> right = game.team(1);
		for (int i = right.size() - 1; i >= 0; i--) {
			rosterChip(g, right.get(i), x, ry, chipW);
			x -= chipW + 6;
		}
		if (game.phase() == Phase.BATTLE) {
			Theme.textCentered(g, font, Theme.fit(font, turnBanner(), pw - 24), cx, py + 66, teamColors()[game.turnTeam()]);
		} else if (game.phase() == Phase.PLACING) {
			List<String> waiting = new ArrayList<>();
			for (Member m : game.members()) {
				if (m.active() && !m.committed()) waiting.add(m.name());
			}
			Theme.textCentered(g, font, Theme.fit(font, "Placing ships: " + String.join(", ", waiting) + dots, pw - 24), cx, py + 66, Theme.TEXT_DIM);
		}

		int top = py + 92;
		int availH = ph - 92 - 58;
		int gap = 22;
		int cell = Math.max(5, Math.min((pw - 32 - gap - 12) / (2 * N), availH / N));
		int total = cell * N * 2 + gap;
		int[] bx = {px + (pw - total) / 2, px + (pw - total) / 2 + cell * N + gap};
		int gy = top;
		for (int t = 0; t < 2; t++) {
			boolean turn = game.phase() == Phase.BATTLE && game.turnTeam() != t; // the board being shot at
			Theme.text(g, font, BattleshipTeamSession.TEAM_NAMES[t].toUpperCase() + (turn ? "  ·  under fire" : ""), bx[t] - 3, gy - 13, teamColors()[t]);
		}
		Theme.beginBatch();
		for (int t = 0; t < 2; t++) {
			int ox = bx[t];
			water(g, ox, gy, cell, Theme.lerp(Theme.SURFACE_EDGE, teamColors()[t], 0.35f));
			for (Member m : game.team(t)) {
				if (!m.active() && !m.committed()) continue;
				for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
					Ship s = m.ship(i);
					if (!s.placed()) continue;
					int base = Theme.lerp(STEEL, color(m), 0.35f);
					if (!m.committed()) base = Theme.alpha(base, 0.55f);
					ship(g, ox, gy, cell, i, s.x, s.y, s.horizontal, game.isSunk(m.name(), i) ? Theme.lerp(base, HIT_COLOR, 0.45f) : base);
				}
			}
			for (int c = 0; c < N * N; c++) {
				int k = game.cellState(t, c);
				if (k == BattleshipTeamSession.NONE) continue;
				Member by = member(game.cellShooter(t, c));
				shot(g, ox + (c % N) * cell + cell / 2, gy + (c / N) * cell + cell / 2, cell, k, now - game.cellTime(t, c), by == null ? Theme.TEXT_FAINT : color(by));
			}
			for (BattleshipTeamSession.Sunk s : game.sunk(t)) {
				int minX = N, minY = N, maxX = -1, maxY = -1;
				for (int c : s.cells()) {
					if (c < 0 || c >= N * N) continue;
					minX = Math.min(minX, c % N);
					minY = Math.min(minY, c / N);
					maxX = Math.max(maxX, c % N);
					maxY = Math.max(maxY, c / N);
				}
				if (maxX >= 0) outline(g, ox + minX * cell + 1, gy + minY * cell + 1, (maxX - minX + 1) * cell - 2, (maxY - minY + 1) * cell - 2, Theme.alpha(HIT_COLOR, 0.9f));
			}
		}
		Theme.endBatch(g);
		flushRings(g);
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 90.0);
		for (BattleshipTeamSession.Shot s : game.pendingShots()) {
			Member by = member(s.shooter());
			int pc = by == null ? Theme.TEXT_DIM : color(by);
			Theme.ring(g, bx[s.target()] + (s.cell() % N) * cell + cell / 2f, gy + (s.cell() / N) * cell + cell / 2f, cell * 0.3f, 1, 1.2f, Theme.alpha(pc, 0.4f + 0.6f * pulse));
		}
		for (int t = 0; t < 2; t++) {
			int hc = gridCell(bx[t], gy, cell);
			if (hc < 0) continue;
			Member owner = game.shipOwnerAt(t, hc);
			StringBuilder b = new StringBuilder();
			if (owner != null) b.append(owner.name()).append("'s ").append(BattleshipSession.SHIP_NAMES[game.shipIndexAt(owner, hc)]);
			int k = game.cellState(t, hc);
			if (k != BattleshipTeamSession.NONE) {
				if (b.length() > 0) b.append("  ·  ");
				b.append(k == BattleshipTeamSession.HIT ? "Hit" : "Miss").append(" by ").append(game.cellShooter(t, hc));
			}
			if (b.length() > 0) hint = b.toString();
		}

		int sy = py + ph - 46;
		if (session.isEnded()) {
			ended(g);
			return;
		}
		if (game.phase() == Phase.OVER) {
			String text = game.forfeit() ? BattleshipTeamSession.TEAM_NAMES[Math.max(0, game.winner())] + " wins: the other team left"
					: Boolean.FALSE.equals(game.verified()) ? "A board didn't verify"
					: BattleshipTeamSession.TEAM_NAMES[Math.max(0, game.winner())] + " sank the other fleet!";
			statusText(g, text, game.winner() >= 0 ? teamColors()[game.winner()] : Theme.TEXT, true, game.overAt(), cx, sy - 4, pw - 24);
		}
		drawNotice(g, cx, sy + 20);
	}

	/** Each player's color: their team's color, the second-seated teammate a lighter shade. */
	private int color(Member m) {
		int t = m.team() >= 0 ? m.team() : game.pickedTeam(m);
		if (t < 0) return Theme.TEXT_DIM;
		int base = teamColors()[t];
		for (Member o : game.members()) {
			int ot = o.team() >= 0 ? o.team() : game.pickedTeam(o);
			if (o == m) return base;
			if (ot == t) return Theme.lerp(base, 0xFFFFFFFF, 0.45f);
		}
		return base;
	}

	private Member member(String name) {
		if (name == null) return null;
		for (Member m : game.members()) {
			if (m.name().equalsIgnoreCase(name)) return m;
		}
		return null;
	}

	private String who(Member m) {
		return m == game.meMember() ? "you" : m.name();
	}

	private void ended(Gfx g) {
		int cx = px + pw / 2;
		Theme.textCentered(g, font, Theme.fit(font, session.endReason(), pw - 24), cx, py + ph - 44, Theme.RED);
		backToMenuButton(g, cx, py + ph - 30);
	}

	// ----- team pick -----

	private void drawTeams(Gfx g, long now) {
		int cx = px + pw / 2;
		Theme.textCentered(g, font, "Pick a team. Teams lock when all four press Ready.", cx, py + 44, Theme.TEXT_DIM);
		Member me = game.meMember();
		boolean locked = game.iReady() || session.isEnded();
		int cardW = (pw - 32 - 16) / 2, cardH = 92, cy = py + 62;
		for (int t = 0; t < 2; t++) {
			int x = px + 16 + t * (cardW + 16);
			int tc = teamColors()[t];
			boolean mine = game.pickedTeam(me) == t;
			int count = game.teamCount(t);
			boolean canJoin = !locked && !mine && count < 2;
			float hv = hoverAnim("team" + t, canJoin && isHovered(x, cy, cardW, cardH));
			float sel = hoverAnim("teamsel" + t, mine);
			int edge = Theme.lerp(Theme.lerp(Theme.SURFACE_EDGE, Theme.lerp(Theme.SURFACE_EDGE, tc, 0.6f), hv), tc, sel);
			int fill = Theme.lerp(Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE, tc, 0.12f), sel);
			Theme.beginBatch();
			Theme.card(g, x, cy - Math.round(hv), cardW, cardH, 10, fill, edge);
			for (int k = 0; k < 2; k++) Theme.roundRect(g, x + 8, cy + 26 + k * 24 - Math.round(hv), cardW - 16, 20, 6, Theme.alpha(0xFF000000, 0.22f));
			Theme.endBatch(g);
			int yy = cy - Math.round(hv);
			Theme.text(g, font, BattleshipTeamSession.TEAM_NAMES[t], x + 12, yy + 10, tc);
			String c = count + "/2";
			Theme.text(g, font, c, x + cardW - 12 - font.width(c), yy + 10, count == 2 ? Theme.GREEN : Theme.TEXT_FAINT);
			int k = 0;
			for (Member m : game.members()) {
				if (game.pickedTeam(m) != t || k >= 2) continue;
				int sy = yy + 26 + k * 24;
				Theme.dot(g, x + 18, sy + 10, 4, color(m));
				boolean ready = game.isReady(m);
				String rl = ready ? "ready" : "picking";
				int rw = font.width(rl);
				Theme.text(g, font, Theme.fit(font, m.name() + (m == me ? " (you)" : ""), cardW - 50 - rw), x + 28, sy + 6, Theme.TEXT);
				Theme.text(g, font, rl, x + cardW - 16 - rw, sy + 6, ready ? Theme.GREEN : Theme.TEXT_FAINT);
				k++;
			}
			for (; k < 2; k++) Theme.text(g, font, "Open slot", x + 28, yy + 26 + k * 24 + 6, Theme.TEXT_FAINT);
			String foot = mine ? (locked ? "Locked in" : "You're on this team") : canJoin ? "Click to join" : count >= 2 ? "Full" : "";
			Theme.text(g, font, foot, x + 12, yy + cardH - 14, mine ? tc : Theme.TEXT_FAINT);
			if (canJoin) {
				final int team = t;
				clickable(x, cy, cardW, cardH, () -> game.pickTeam(team));
			}
		}

		int y = cy + cardH + 10;
		List<String> unpicked = new ArrayList<>();
		for (Member m : game.members()) {
			if (game.pickedTeam(m) < 0) unpicked.add(m == me ? "you" : m.name());
		}
		if (!unpicked.isEmpty()) Theme.textCentered(g, font, Theme.fit(font, "Still picking: " + String.join(", ", unpicked), pw - 24), cx, y, Theme.TEXT_FAINT);
		y += 16;
		if (session.isEnded()) {
			ended(g);
			return;
		}
		int bw = 140;
		button(g, "teamready", game.iReady() ? "Ready!" : "Ready", cx - bw / 2, y, bw, 20, UiScreen.Style.SUCCESS,
				game.teamsFull() && !game.iReady(), game::readyTeams);
		y += 30;
		String dots = ".".repeat((int) ((now / 400) % 4));
		String status;
		if (!game.teamsFull()) {
			status = "Each team needs 2 players";
		} else {
			List<String> waiting = new ArrayList<>();
			for (Member m : game.members()) {
				if (!game.isReady(m)) waiting.add(m == me ? "you" : m.name());
			}
			status = waiting.isEmpty() ? "Starting" + dots : "Waiting for " + String.join(", ", waiting) + dots;
		}
		Theme.textCentered(g, font, Theme.fit(font, status, pw - 24), cx, y, Theme.TEXT_DIM);
		drawNotice(g, cx, y + 14);
	}

	private void drawNotice(Gfx g, int cx, int y) {
		String n = game.notice();
		if (!n.isEmpty()) Theme.textCentered(g, font, Theme.fit(font, n, pw - 24), cx, y, Theme.AMBER);
	}

	// ----- board drawing (call between beginBatch and endBatch) -----

	private void water(Gfx g, int gx, int gy, int cell, int edge) {
		Theme.card(g, gx - 3, gy - 3, cell * N + 6, cell * N + 6, 6, Theme.SURFACE, edge);
		int r = Math.min(3, cell / 4);
		for (int y = 0; y < N; y++) {
			for (int x = 0; x < N; x++) Theme.roundRect(g, gx + x * cell + 1, gy + y * cell + 1, cell - 2, cell - 2, r, WATER);
		}
	}

	private void ship(Gfx g, int gx, int gy, int cell, int index, int x, int y, boolean h, int color) {
		int size = BattleshipSession.SHIP_SIZES[index];
		int w = h ? size * cell : cell, hh = h ? cell : size * cell;
		int inset = Math.max(2, cell / 6);
		int bx = gx + x * cell + inset, by = gy + y * cell + inset;
		int bw = w - inset * 2, bh = hh - inset * 2;
		int r = Math.min(bw, bh) / 2;
		Theme.roundRect(g, bx, by, bw, bh, r, Theme.lerp(color, 0xFF000000, 0.25f));
		Theme.roundRect(g, bx + 1, by + 1, bw - 2, bh - 2, Math.max(0, r - 1), color);
		int t = Math.max(1, Math.min(bw, bh) / 5);
		int stripe = Theme.lerp(color, 0xFFFFFFFF, 0.25f);
		if (h) Theme.roundRect(g, bx + r, by + bh / 2 - t / 2, Math.max(0, bw - 2 * r), t, 0, stripe);
		else Theme.roundRect(g, bx + bw / 2 - t / 2, by + r, t, Math.max(0, bh - 2 * r), 0, stripe);
	}

	private void outline(Gfx g, int x, int y, int w, int h, int color) {
		Theme.roundRect(g, x, y, w, 1, 0, color);
		Theme.roundRect(g, x, y + h - 1, w, 1, 0, color);
		Theme.roundRect(g, x, y + 1, 1, h - 2, 0, color);
		Theme.roundRect(g, x + w - 1, y + 1, 1, h - 2, 0, color);
	}

	/** Shot marker; the expanding ring of a fresh miss is queued for after the batch. */
	private void shot(Gfx g, int cx, int cy, int cell, int kind, long age, int shooterColor) {
		if (kind == BattleshipTeamSession.MISS) {
			float p = Theme.clamp(age / 450f);
			if (p < 1) rings.add(new float[] {cx, cy, cell * (0.12f + 0.32f * Theme.easeOut(p)), Theme.alpha(0xFFB5C7EE, 1 - p)});
			Theme.dot(g, cx, cy, Math.max(1, Math.round(cell * 0.14f * Theme.easeOut(age / 200f))), MISS_COLOR);
		} else if (kind == BattleshipTeamSession.HIT) {
			float p = Theme.clamp(age / 380f);
			if (p < 1) Theme.dot(g, cx, cy, Math.max(1, Math.round(cell * 0.55f * Theme.easeOut(p))), Theme.alpha(0xFFFFB547, 0.7f * (1 - p)));
			int r = Math.max(2, Math.round(cell * 0.3f * Theme.easeOutBack(age / 260f)));
			Theme.dot(g, cx, cy, r, HIT_COLOR);
			Theme.dot(g, cx, cy, Math.max(1, r / 2), 0xFFFFD0D0);
		}
		// who fired: a small tick in the shooter's color
		int s = Math.max(2, cell / 6);
		Theme.roundRect(g, cx - cell / 2 + 1, cy - cell / 2 + 1, s, s, 0, shooterColor);
	}

	private void flushRings(Gfx g) {
		for (float[] r : rings) Theme.ring(g, r[0], r[1], r[2], 1, 1.2f, (int) r[3]);
		rings.clear();
	}

	private int gridCell(int gx, int gy, int cell) {
		if (mouseX < gx || mouseY < gy || mouseX >= gx + cell * N || mouseY >= gy + cell * N) return -1;
		return ((mouseY - gy) / cell) * N + (mouseX - gx) / cell;
	}

	private int mateTint(Member mate) {
		return Theme.lerp(STEEL, color(mate), 0.55f);
	}

	// ----- placement -----

	private void drawPlacement(Gfx g, long now) {
		Member me = game.meMember(), mate = game.mate();
		int top = py + 54;
		int availH = ph - 54 - 50;
		int listW = 150;
		int cell = Math.max(6, Math.min(availH / N, (pw - 32 - listW - 16) / N));
		int gx = px + 16 + 3, gy = top + 3;
		boolean locked = me.locked() || session.isEnded() || !me.active();
		if (locked) carrying = -1;
		int tc = teamColors()[game.myTeam()];

		Theme.text(g, font, "YOUR TEAM'S BOARD", gx - 3, top - 12, tc);
		int hoverCell = gridCell(gx, gy, cell);
		int myHover = hoverCell >= 0 ? game.myShipAt(hoverCell) : -1;
		Member hoverOwner = hoverCell >= 0 ? game.ownerAt(hoverCell) : null;

		Theme.beginBatch();
		water(g, gx, gy, cell, Theme.lerp(Theme.SURFACE_EDGE, tc, 0.35f));
		if (mate != null) {
			for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
				Ship s = mate.ship(i);
				if (!s.placed() || (!mate.active() && !mate.committed())) continue;
				boolean hov = hoverOwner == mate && game.shipIndexAt(mate, hoverCell) == i;
				ship(g, gx, gy, cell, i, s.x, s.y, s.horizontal, Theme.lerp(mateTint(mate), 0xFFFFFFFF, hov ? 0.2f : 0f));
			}
		}
		for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
			Ship s = me.ship(i);
			if (!s.placed()) continue;
			float hv = hoverAnim("ship" + i, !locked && carrying < 0 && myHover == i);
			ship(g, gx, gy, cell, i, s.x, s.y, s.horizontal, Theme.lerp(STEEL, 0xFFB9C2D6, hv));
		}
		boolean ok = false;
		int fx = 0, fy = 0;
		if (carrying >= 0 && hoverCell >= 0) {
			int size = BattleshipSession.SHIP_SIZES[carrying];
			int hx = hoverCell % N, hy = hoverCell / N;
			fx = carryHorizontal ? hx - (size - 1) / 2 : hx;
			fy = carryHorizontal ? hy : hy - (size - 1) / 2;
			ok = game.canPlace(carrying, fx, fy, carryHorizontal);
			int color = ok ? Theme.GREEN : Theme.RED;
			for (int k = 0; k < size; k++) {
				int cx = carryHorizontal ? fx + k : fx, cy = carryHorizontal ? fy : fy + k;
				if (cx < 0 || cx >= N || cy < 0 || cy >= N) continue;
				Theme.roundRect(g, gx + cx * cell + 1, gy + cy * cell + 1, cell - 2, cell - 2, Math.min(3, cell / 4), Theme.alpha(color, 0.45f));
			}
			if (ok) ship(g, gx, gy, cell, carrying, fx, fy, carryHorizontal, Theme.alpha(STEEL, 0.6f));
		}
		Theme.endBatch(g);

		if (carrying >= 0 && hoverCell >= 0) {
			final int ax = fx, ay = fy;
			clickable(gx, gy, cell * N, cell * N, () -> {
				if (game.place(carrying, ax, ay, carryHorizontal)) carrying = -1;
			});
		} else if (!locked && carrying < 0) {
			clickable(gx, gy, cell * N, cell * N, () -> {
				int c = gridCell(gx, gy, cell);
				int idx = c >= 0 ? game.myShipAt(c) : -1;
				if (idx >= 0) pickUp(idx);
			});
		}
		if (hoverOwner != null && hoverOwner != me && carrying < 0) {
			int idx = game.shipIndexAt(hoverOwner, hoverCell);
			hint = hoverOwner.name() + "'s " + BattleshipSession.SHIP_NAMES[idx];
		}

		// fleet list and buttons
		int lx = gx + cell * N + 16, lw = px + pw - 16 - lx;
		int ly = top - 12;
		Theme.text(g, font, "YOUR SHIPS", lx, ly, Theme.TEXT_FAINT);
		ly += 12;
		int rowH = compact ? 14 : 18, rowStep = compact ? 16 : 21;
		for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
			boolean placed = me.ship(i).placed();
			boolean hov = !locked && isHovered(lx, ly, lw, rowH);
			float hv = hoverAnim("row" + i, hov);
			int edge = carrying == i ? Theme.ACCENT : Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv);
			Theme.beginBatch();
			Theme.card(g, lx, ly, lw, rowH, 7, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), edge);
			int size = BattleshipSession.SHIP_SIZES[i];
			for (int k = 0; k < size; k++) Theme.roundRect(g, lx + lw - 8 - (size - k) * 6, ly + rowH / 2 - 2, 5, 4, 1, placed ? Theme.GREEN : Theme.SURFACE_EDGE);
			Theme.endBatch(g);
			Theme.text(g, font, Theme.fit(font, BattleshipSession.SHIP_NAMES[i], lw - 50), lx + 8, ly + rowH / 2 - 4, placed ? Theme.TEXT : Theme.TEXT_DIM);
			if (!locked) {
				final int idx = i;
				clickable(lx, ly, lw, rowH, () -> pickUp(idx));
			}
			ly += rowStep;
		}
		Runnable random = () -> {
			carrying = -1;
			game.randomize();
		};
		boolean canReady = !locked && carrying < 0 && game.allPlaced() && !game.overlapsMate();
		if (compact) {
			// Rotate, Random and Ready share one row
			ly += 2;
			int bw = (lw - 8) / 3;
			button(g, "rotate", "Rotate", lx, ly, bw, 16, UiScreen.Style.SECONDARY, carrying >= 0 && !locked, this::rotate);
			button(g, "random", "Random", lx + bw + 4, ly, bw, 16, UiScreen.Style.SECONDARY, !locked, random);
			button(g, "ready", me.locked() ? "Ready!" : "Ready", lx + 2 * (bw + 4), ly, lw - 2 * (bw + 4), 16, UiScreen.Style.SUCCESS, canReady, game::lockShips);
			ly += 20;
		} else {
			ly += 4;
			int bw = (lw - 6) / 2;
			button(g, "rotate", "Rotate", lx, ly, bw, 18, UiScreen.Style.SECONDARY, carrying >= 0 && !locked, this::rotate);
			button(g, "random", "Random", lx + bw + 6, ly, bw, 18, UiScreen.Style.SECONDARY, !locked, random);
			ly += 24;
			button(g, "ready", me.locked() ? "Ready!" : "Ready", lx, ly, lw, 20, UiScreen.Style.SUCCESS, canReady, game::lockShips);
			ly += 28;
		}
		boolean clash = !locked && game.overlapsMate();
		String tip = clash ? "A ship overlaps " + (mate == null ? "your teammate" : mate.name()) + "'s: move it"
				: carrying >= 0 ? "R or right-click rotates" : (locked ? "" : "Click a ship to move it");
		// short windows have room for one line: the tip when it matters, otherwise the teammate
		boolean showTip = !tip.isEmpty() && (!compact || clash || carrying >= 0 || mate == null);
		if (showTip) Theme.text(g, font, Theme.fit(font, tip, lw), lx, ly, clash ? Theme.AMBER : Theme.TEXT_FAINT);
		if (showTip || !compact) ly += 14;
		if (mate != null && (!compact || !showTip)) {
			Theme.dot(g, lx + 4, ly + 4, 3, color(mate));
			int placed = 0;
			for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
				if (mate.ship(i).placed()) placed++;
			}
			String ms = !mate.active() ? (mate.committed() ? " left (ships stay)" : " left") : mate.committed() || mate.locked() ? " is ready" : " placing " + placed + "/5";
			Theme.text(g, font, Theme.fit(font, mate.name() + ms, lw - 12), lx + 11, ly, mate.locked() || mate.committed() ? Theme.GREEN : Theme.TEXT_DIM);
		}

		int sy = py + ph - 40;
		int cx = px + pw / 2;
		if (session.isEnded()) {
			ended(g);
			return;
		}
		String dots = ".".repeat((int) ((now / 400) % 4));
		String line;
		int color = Theme.TEXT;
		if (!me.locked()) {
			line = "Place your 5 ships around " + (mate == null ? "your teammate" : mate.name()) + "'s, then press Ready";
		} else {
			List<String> waiting = new ArrayList<>();
			for (Member m : game.members()) {
				if (m.active() && !m.committed() && m != me) waiting.add(m.name());
			}
			line = waiting.isEmpty() ? "Starting" + dots : "Waiting for " + String.join(", ", waiting) + dots;
			color = Theme.TEXT_DIM;
		}
		Theme.textCentered(g, font, Theme.fit(font, line, pw - 24), cx, sy, color);
		drawNotice(g, cx, sy + 13);
	}

	private void pickUp(int idx) {
		Ship s = game.meMember().ship(idx);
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

	private void drawRoster(Gfx g) {
		int y = py + 38;
		int chipW = Math.min(118, (pw - 32 - 3 * 6 - 24) / 4);
		int my = game.myTeam(), en = game.enemyTeam();
		List<Member> left = game.team(my), right = game.team(en);
		int x = px + 16;
		for (Member m : left) {
			rosterChip(g, m, x, y, chipW);
			x += chipW + 6;
		}
		x = px + pw - 16 - chipW;
		for (int i = right.size() - 1; i >= 0; i--) {
			rosterChip(g, right.get(i), x, y, chipW);
			x -= chipW + 6;
		}
	}

	private void rosterChip(Gfx g, Member m, int x, int y, int w) {
		boolean turn = game.phase() == Phase.BATTLE && m.team() == game.turnTeam() && m.active();
		int edge = turn ? Theme.lerp(Theme.SURFACE_EDGE, teamColors()[m.team()], 0.7f) : Theme.SURFACE_EDGE;
		Theme.card(g, x, y, w, 20, 10, Theme.SURFACE, edge);
		Theme.dot(g, x + 10, y + 10, 4, m.active() ? color(m) : Theme.SURFACE_EDGE);
		int afloat = 0;
		if (m.committed()) {
			for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
				if (!game.isSunk(m.name(), i)) afloat++;
			}
		}
		String right = !m.active() ? (m.committed() ? afloat + "/5 left" : "left") : m.committed() ? afloat + "/5" : "-";
		int rw = font.width(right);
		String name = m == game.meMember() && !spectating() ? "You" : m.name();
		Theme.text(g, font, Theme.fit(font, name, w - 26 - rw), x + 18, y + 6, m.active() ? Theme.TEXT : Theme.TEXT_FAINT);
		Theme.text(g, font, right, x + w - 8 - rw, y + 6, afloat == 0 && m.committed() ? HIT_COLOR : Theme.TEXT_DIM);
		if (isHovered(x, y, w, 20)) hint = m.name() + ": " + afloat + " of 5 ships afloat";
	}

	private String turnBanner() {
		int t = game.turnTeam();
		List<Member> shooters = new ArrayList<>();
		for (Member m : game.team(t)) {
			if (m.active()) shooters.add(m);
		}
		List<String> parts = new ArrayList<>();
		if (shooters.size() == 1) {
			Member m = shooters.get(0);
			int fired = game.shotsThisTurn();
			parts.add(who(m) + (m == game.meMember() ? " fire" : " fires") + " both shots (" + fired + "/2)");
		} else {
			for (Member m : shooters) {
				boolean fired = game.shotsThisTurn(m) > 0;
				parts.add(who(m) + (fired ? " fired" : " to fire"));
			}
		}
		String head = t == game.myTeam() && !spectating() ? "Your team's turn: " : BattleshipTeamSession.TEAM_NAMES[t] + "'s turn: ";
		return head + String.join("  ·  ", parts);
	}

	private void drawBattle(Gfx g, long now) {
		drawRoster(g);
		int cx = px + pw / 2;
		int my = game.myTeam(), en = game.enemyTeam();
		Member me = game.meMember(), mate = game.mate();
		if (game.phase() == Phase.BATTLE) {
			boolean ours = game.turnTeam() == my;
			Theme.textCentered(g, font, Theme.fit(font, turnBanner(), pw - 24), cx, py + 66, ours ? teamColors()[my] : Theme.TEXT_DIM);
		}

		int top = py + 92;
		int footer = 58;
		int availH = ph - 92 - footer;
		int gap = 22;
		int cell = Math.max(5, Math.min((pw - 32 - gap - 12) / (2 * N), availH / N));
		int total = cell * N * 2 + gap;
		int myX = px + (pw - total) / 2, enX = myX + cell * N + gap, gy = top;
		float in = Theme.easeOut((now - game.phaseAt()) / 350f);
		int slide = game.phase() == Phase.BATTLE ? Math.round((1 - in) * 8) : 0;
		myX -= slide;
		enX += slide;
		boolean canFire = game.canFire();

		Theme.text(g, font, "YOUR TEAM", myX - 3, gy - 13, teamColors()[my]);
		String enLabel = BattleshipTeamSession.TEAM_NAMES[en].toUpperCase() + (canFire ? "  ·  your shot" : "");
		Theme.text(g, font, enLabel, enX - 3, gy - 13, canFire ? teamColors()[my] : teamColors()[en]);

		int myHover = gridCell(myX, gy, cell), enHover = gridCell(enX, gy, cell);
		boolean canAim = canFire && enHover >= 0 && game.cellState(en, enHover) == BattleshipTeamSession.NONE && !game.pendingAt(enHover);
		if (game.phase() == Phase.BATTLE) game.aim(canAim ? enHover : -1);
		float aim = hoverAnim("aim", canAim);

		Theme.beginBatch();
		// your team's board: both fleets, enemy shots
		water(g, myX, gy, cell, Theme.lerp(Theme.SURFACE_EDGE, teamColors()[my], 0.35f));
		for (Member m : new Member[] {me, mate}) {
			if (m == null || !m.committed()) continue;
			for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
				Ship s = m.ship(i);
				if (!s.placed()) continue;
				int base = m == me ? STEEL : mateTint(m);
				int color = game.isSunk(m.name(), i) ? Theme.lerp(base, HIT_COLOR, 0.45f) : base;
				ship(g, myX, gy, cell, i, s.x, s.y, s.horizontal, color);
			}
		}
		for (int c = 0; c < N * N; c++) {
			int k = game.cellState(my, c);
			if (k == BattleshipTeamSession.NONE) continue;
			Member by = member(game.cellShooter(my, c));
			shot(g, myX + (c % N) * cell + cell / 2, gy + (c / N) * cell + cell / 2, cell, k, now - game.cellTime(my, c), by == null ? Theme.TEXT_FAINT : color(by));
		}

		// enemy board: revealed fleets at the end, your team's shots, crosshairs
		water(g, enX, gy, cell, Theme.lerp(Theme.SURFACE_EDGE, teamColors()[en], 0.35f));
		if (Boolean.TRUE.equals(game.verified())) {
			float fade = Theme.clamp((now - game.overAt()) / 600f);
			for (Member m : game.team(en)) {
				Ship[] f = game.revealedShips(m);
				if (f == null) continue;
				for (int i = 0; i < BattleshipTeamSession.SHIPS; i++) {
					if (!game.isSunk(m.name(), i)) ship(g, enX, gy, cell, i, f[i].x, f[i].y, f[i].horizontal, Theme.alpha(STEEL, 0.5f * fade));
				}
			}
		}
		if (canAim || aim > 0.01f) {
			int hc = enHover >= 0 ? enHover : 0;
			int hx = hc % N, hy = hc / N;
			int mc = color(me);
			int line = Theme.alpha(mc, 0.12f * aim);
			if (enHover >= 0) {
				Theme.roundRect(g, enX, gy + hy * cell, cell * N, cell, 0, line);
				Theme.roundRect(g, enX + hx * cell, gy, cell, cell * N, 0, line);
				int ax = enX + hx * cell, ay = gy + hy * cell;
				outline(g, ax, ay, cell, cell, Theme.alpha(mc, aim));
				int m = cell / 2;
				Theme.roundRect(g, ax + m, ay + 2, 1, cell - 4, 0, Theme.alpha(mc, 0.6f * aim));
				Theme.roundRect(g, ax + 2, ay + m, cell - 4, 1, 0, Theme.alpha(mc, 0.6f * aim));
			}
		}
		int mateAim = mate != null && mate.active() && game.phase() == Phase.BATTLE ? mate.aim() : -1;
		if (mateAim >= 0 && mateAim < N * N) {
			int ax = enX + (mateAim % N) * cell, ay = gy + (mateAim / N) * cell;
			int mc = color(mate);
			outline(g, ax, ay, cell, cell, mc);
			outline(g, ax + 1, ay + 1, cell - 2, cell - 2, Theme.alpha(mc, 0.4f));
		}
		for (int c = 0; c < N * N; c++) {
			int k = game.cellState(en, c);
			if (k == BattleshipTeamSession.NONE) continue;
			Member by = member(game.cellShooter(en, c));
			shot(g, enX + (c % N) * cell + cell / 2, gy + (c / N) * cell + cell / 2, cell, k, now - game.cellTime(en, c), by == null ? Theme.TEXT_FAINT : color(by));
		}
		for (BattleshipTeamSession.Sunk s : game.sunk(en)) {
			int minX = N, minY = N, maxX = -1, maxY = -1;
			for (int c : s.cells()) {
				if (c < 0 || c >= N * N) continue;
				minX = Math.min(minX, c % N);
				minY = Math.min(minY, c / N);
				maxX = Math.max(maxX, c % N);
				maxY = Math.max(maxY, c / N);
			}
			if (maxX < 0) continue;
			outline(g, enX + minX * cell + 1, gy + minY * cell + 1, (maxX - minX + 1) * cell - 2, (maxY - minY + 1) * cell - 2, Theme.alpha(HIT_COLOR, 0.9f));
		}
		Theme.endBatch(g);

		// on top: fresh splashes, shots in flight, the teammate's name by their crosshair
		flushRings(g);
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 90.0);
		for (BattleshipTeamSession.Shot s : game.pendingShots()) {
			int bx = s.target() == en ? enX : myX;
			Member by = member(s.shooter());
			int pc = by == me ? Theme.AMBER : by == null ? Theme.TEXT_DIM : color(by);
			Theme.ring(g, bx + (s.cell() % N) * cell + cell / 2f, gy + (s.cell() / N) * cell + cell / 2f, cell * 0.3f, 1, 1.2f, Theme.alpha(pc, 0.4f + 0.6f * pulse));
		}
		if (mateAim >= 0 && mateAim < N * N) {
			int ax = enX + (mateAim % N) * cell;
			int ay = gy + (mateAim / N) * cell;
			String nm = mate.name();
			int nw = font.width(nm);
			int lx = Math.max(enX, Math.min(enX + cell * N - nw, ax + cell / 2 - nw / 2));
			Theme.text(g, font, nm, lx, ay - 10 < gy ? ay + cell + 2 : ay - 10, color(mate));
		}

		// tooltips: whose ship, who fired
		if (myHover >= 0) hint = cellHint(my, myHover, true);
		else if (enHover >= 0 && !canAim) hint = cellHint(en, enHover, false);

		if (canFire) {
			final int ex = enX, fc = cell;
			clickable(ex, gy, cell * N, cell * N, () -> {
				int c = gridCell(ex, gy, fc);
				if (c >= 0) game.fire(c);
			});
		}
		drawBattleFooter(g, now);
	}

	private String cellHint(int team, int cell, boolean ours) {
		StringBuilder b = new StringBuilder();
		if (ours) {
			Member owner = game.ownerAt(cell);
			if (owner != null) {
				int idx = game.shipIndexAt(owner, cell);
				b.append(owner == game.meMember() ? "Your " : owner.name() + "'s ").append(BattleshipSession.SHIP_NAMES[idx]);
			}
		}
		int k = game.cellState(team, cell);
		if (k != BattleshipTeamSession.NONE) {
			if (b.length() > 0) b.append("  ·  ");
			String by = game.cellShooter(team, cell);
			Member m = member(by);
			b.append(k == BattleshipTeamSession.HIT ? "Hit" : "Miss").append(" by ").append(m == game.meMember() ? "you" : by);
		}
		return b.length() == 0 ? null : b.toString();
	}

	private void drawBattleFooter(Gfx g, long now) {
		int cx = px + pw / 2;
		int by = py + ph - 28;
		int sy = py + ph - 46;
		if (session.isEnded()) {
			ended(g);
			return;
		}
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (game.phase() == Phase.OVER) {
			boolean won = game.winner() == game.myTeam();
			String text;
			int color;
			if (game.forfeit()) {
				text = won ? "The other team left: your team wins" : "Your team left";
				color = won ? Theme.GREEN : Theme.RED;
			} else if (Boolean.FALSE.equals(game.verified())) {
				text = "A board didn't verify (not counted)";
				color = Theme.RED;
			} else {
				text = won ? "Your team sank their fleet!" : BattleshipTeamSession.TEAM_NAMES[game.winner()] + " sank your fleet";
				color = won ? Theme.GREEN : Theme.RED;
			}
			statusText(g, text, color, true, game.overAt(), cx, sy - 4, pw - 24);
			if (!game.forfeit() && game.verified() == null) {
				Theme.textCentered(g, font, "Checking boards" + dots, cx, by + 4, Theme.TEXT_FAINT);
			} else if (!game.allPresent()) {
				backToMenuButton(g, cx, by);
			} else {
				boolean iWant = game.meMember().wantsRematch();
				String label;
				UiScreen.Style style;
				if (iWant) {
					label = "Waiting for " + String.join(", ", game.rematchWaitingOn());
					style = UiScreen.Style.SECONDARY;
				} else if (game.othersWantRematch()) {
					label = "Accept rematch";
					style = UiScreen.Style.SUCCESS;
				} else {
					label = "Rematch";
					style = UiScreen.Style.PRIMARY;
				}
				int w = Math.min(pw - 40, Math.max(110, font.width(label) + 24));
				button(g, "rematch", Theme.fit(font, label, w - 12), cx - w / 2, by, w, 20, style, !iWant, game::requestRematch);
			}
			return;
		}
		String status;
		int color;
		boolean mine = false;
		for (BattleshipTeamSession.Shot s : game.pendingShots()) mine |= s.shooter().equalsIgnoreCase(game.meMember().name());
		if (mine) {
			status = "Firing" + dots;
			color = Theme.AMBER;
		} else if (game.canFire()) {
			status = "Your shot: pick a cell on " + BattleshipTeamSession.TEAM_NAMES[game.enemyTeam()] + "'s board";
			color = teamColors()[game.myTeam()];
		} else if (game.turnTeam() == game.myTeam()) {
			status = "Waiting for your teammate" + dots;
			color = Theme.TEXT_DIM;
		} else {
			status = BattleshipTeamSession.TEAM_NAMES[game.turnTeam()] + " is aiming" + dots;
			color = Theme.TEXT_DIM;
		}
		Theme.textCentered(g, font, Theme.fit(font, status, pw - 24), cx, sy + 6, color);
		drawNotice(g, cx, sy + 20);
	}
}
