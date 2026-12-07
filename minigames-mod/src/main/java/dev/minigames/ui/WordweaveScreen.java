package dev.minigames.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.minigames.MinigamesClient;
import dev.minigames.game.WordweaveDictionary;
import dev.minigames.game.WordweaveRules;
import dev.minigames.game.WordweaveRules.Placed;
import dev.minigames.game.WordweaveSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

/** Wordweave: board, your rack and a side panel with scores, preview and actions. */
public final class WordweaveScreen extends GameScreenBase {
	private static final int N = WordweaveRules.SIZE;
	public static final int TILE = 0xFFE9E1CF, TILE_EDGE = 0xFFB8AC90, TILE_SHADOW = 0xFF7D735E, TILE_TEXT = 0xFF22252C;
	private static final int SQUARE = 0xFF1E2330;
	private static final String[] CELL_KEYS = new String[N * N];

	static {
		for (int i = 0; i < CELL_KEYS.length; i++) CELL_KEYS[i] = "c" + i;
	}

	/** A tile placed this turn but not played yet: which rack slot it came from and what it shows. */
	private record Pend(int slot, char letter, boolean blank) {
	}

	/** A planned tile knocked off the board by someone else's move, flying back to the rack. */
	private record Returning(int slot, char letter, boolean blank, float fromX, float fromY, long at) {
	}

	private static final int RETURN_MS = 280;

	private final List<Returning> returning = new ArrayList<>();
	private final WordweaveSession game;
	private int px, py, pw, ph, cell, boardX, boardY, board, tile, rackY;

	private final Map<Integer, Pend> pending = new LinkedHashMap<>();
	private final List<Integer> order = new ArrayList<>();
	private int seenRackVersion = -1;
	private int selectedSlot = -1;
	private int pressedSlot = -1;
	private boolean dragging;
	private int pressX, pressY;
	private int blankCell = -1, blankSlot = -1;
	private boolean swapMode;
	private final Set<Integer> swapSel = new LinkedHashSet<>();
	private long resignArmedAt;
	/** Animated score per seat. */
	private final float[] shown;
	private String previewKey;
	private WordweaveRules.Result previewResult;
	private String error = "";
	private long errorAt;

	public WordweaveScreen(WordweaveSession session) {
		super(session);
		this.game = session;
		shown = new float[session.seats().size()];
		for (int i = 0; i < shown.length; i++) shown[i] = session.seats().get(i).score();
	}

	/** Seat colors: you are always the first; the others follow in seat order. */
	private static final int[] SEAT_COLORS = {Theme.X_COLOR, Theme.O_COLOR, 0xFF3DDC97, 0xFFFFB547};

	private int seatColor(int idx) {
		if (game.meIndex() < 0) return SEAT_COLORS[idx % SEAT_COLORS.length];
		if (idx == game.meIndex()) return SEAT_COLORS[0];
		int k = 1;
		for (int i = 0; i < idx; i++) {
			if (i != game.meIndex()) k++;
		}
		return SEAT_COLORS[Math.min(k, SEAT_COLORS.length - 1)];
	}

	@Override
	protected void init() {
		pw = Math.min(480, width - 24);
		ph = Math.min(350, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		boardY = py + 38;
		tile = 26;
		int size = Math.min(ph - 38 - 8 - tile - 14, pw - 32 - 160);
		cell = Math.max(10, size / N);
		board = cell * N;
		boardX = px + 18;
		tile = Math.min(26, Math.max(14, (board - 6 * 4) / 7));
		rackY = boardY + board + 8;
	}

	// ----- rack bookkeeping -----

	private void syncRack() {
		if (game.rackVersion() == seenRackVersion) return;
		seenRackVersion = game.rackVersion();
		order.clear();
		for (int i = 0; i < game.myRack().size(); i++) order.add(i);
		pending.clear();
		returning.clear();
		selectedSlot = pressedSlot = -1;
		dragging = false;
		blankCell = blankSlot = -1;
		swapSel.clear();
		swapMode = false;
		previewKey = null;
	}

	/**
	 * Tiles can be laid out (and checked) whenever the game is being played, even on someone
	 * else's turn: that's planning. Only Play needs it to be your turn. Nothing is sent while planning.
	 */
	private boolean canPlan() {
		return game.phase() == WordweaveSession.Phase.PLAYING && !session.isEnded();
	}

	/** Sends planned tiles back to the rack where someone else has now played a tile. */
	private void bumpClashes(long now) {
		var it = pending.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Integer, Pend> e = it.next();
			int c = e.getKey();
			if (game.letter(c) == 0) continue;
			Pend p = e.getValue();
			returning.add(new Returning(p.slot(), p.blank() ? ' ' : p.letter(), p.blank(),
					boardX + (c % N) * cell + 1, boardY + (c / N) * cell + 1, now));
			it.remove();
			previewKey = null;
		}
		if (blankCell >= 0 && game.letter(blankCell) != 0) blankCell = blankSlot = -1;
		returning.removeIf(r -> now - r.at() > RETURN_MS);
	}

	private boolean returningSlot(int slot) {
		for (Returning r : returning) {
			if (r.slot() == slot) return true;
		}
		return false;
	}

	/** Left edge of a rack slot as currently laid out, or -1. */
	private int slotX(int slot) {
		int gap = 4;
		int total = order.size() * tile + Math.max(0, order.size() - 1) * gap;
		int x0 = boardX + (board - total) / 2;
		int i = order.indexOf(slot);
		return i < 0 ? -1 : x0 + i * (tile + gap);
	}

	private boolean slotUsed(int slot) {
		for (Pend p : pending.values()) {
			if (p.slot() == slot) return true;
		}
		return false;
	}

	private List<Placed> placedList() {
		List<Placed> out = new ArrayList<>();
		for (Map.Entry<Integer, Pend> e : pending.entrySet()) out.add(new Placed(e.getKey(), e.getValue().letter(), e.getValue().blank()));
		return out;
	}

	private WordweaveRules.Result preview() {
		if (pending.isEmpty() || !WordweaveDictionary.isReady()) return null;
		String key = pending.toString() + game.lastMoveAt();
		if (!key.equals(previewKey)) {
			previewKey = key;
			previewResult = game.preview(placedList());
		}
		return previewResult;
	}

	// ----- drawing -----

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		syncRack();
		if (!canPlan()) {
			if (!pending.isEmpty()) {
				pending.clear();
				previewKey = null;
			}
			selectedSlot = -1;
			blankCell = blankSlot = -1;
		}
		if (!game.isMyTurn()) swapMode = false; // swapping is a move, so it stays turn-only
		bumpClashes(now);
		if (pressedSlot >= 0 && !dragging && Math.hypot(mouseX - pressX, mouseY - pressY) > 3) dragging = true;
		for (int i = 0; i < shown.length; i++) shown[i] = Theme.approach(shown[i], game.seats().get(i).score(), dt, 6f);

		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 14, 1f);
		Theme.card(g, px, py, pw, ph, 14, Theme.PANEL, Theme.PANEL_EDGE);
		header(g, "Wordweave", px, py, pw);
		drawBoard(g, now);
		if (spectating()) {
			drawSpectatorSide(g, now);
			return;
		}
		drawRack(g, now);
		drawSide(g, now);
		for (Returning r : returning) {
			int tx = slotX(r.slot());
			if (tx < 0) continue;
			float t = Theme.easeOut((now - r.at()) / (float) RETURN_MS);
			float size = (cell - 2) + (tile - (cell - 2)) * t;
			drawTile(g, r.fromX() + (tx - r.fromX()) * t, r.fromY() + (rackY - r.fromY()) * t, size, r.letter(), r.blank(), TILE_EDGE, 1f);
		}
		if (blankCell >= 0) drawBlankPicker(g);
		if (dragging && pressedSlot >= 0 && pressedSlot < game.myRack().size()) {
			char c = game.myRack().get(pressedSlot);
			drawTile(g, mouseX - tile / 2f, mouseY - tile / 2f, tile, c == WordweaveRules.BLANK ? ' ' : c, c == WordweaveRules.BLANK, TILE_EDGE, 1f);
		}
	}

	private int bonusColor(WordweaveRules.Bonus b) {
		return switch (b) {
			case DL -> 0xFF1F3B54;
			case TL -> 0xFF253C7A;
			case DW -> 0xFF4C2742;
			case TW -> 0xFF5E2A2C;
			default -> SQUARE;
		};
	}

	private static String bonusLabel(WordweaveRules.Bonus b) {
		return switch (b) {
			case DL -> "2L";
			case TL -> "3L";
			case DW -> "2W";
			case TW -> "3W";
			default -> "";
		};
	}

	private int cellUnderMouse() {
		if (mouseX < boardX || mouseY < boardY || mouseX >= boardX + board || mouseY >= boardY + board) return -1;
		return ((mouseY - boardY) / cell) * N + (mouseX - boardX) / cell;
	}

	private void drawBoard(GuiGraphicsExtractor g, long now) {
		Theme.card(g, boardX - 4, boardY - 4, board + 8, board + 8, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		int hover = cellUnderMouse();
		boolean placing = canPlan() && !swapMode && (selectedSlot >= 0 || dragging);
		boolean planning = !game.isMyTurn();
		WordweaveRules.Result r = preview();
		boolean bad = r != null && !r.ok();

		// all 169 squares as one GUI element, then the labels on top
		Theme.beginBatch();
		for (int c = 0; c < N * N; c++) {
			int x = boardX + (c % N) * cell, y = boardY + (c / N) * cell;
			int color = bonusColor(WordweaveRules.bonus(c));
			boolean free = game.letter(c) == 0 && !pending.containsKey(c);
			float hv = hoverAnim(CELL_KEYS[c], placing && free && c == hover);
			color = Theme.lerp(color, Theme.ACCENT, 0.35f * hv);
			Theme.roundRect(g, x + 1, y + 1, cell - 2, cell - 2, Math.min(3, cell / 5), color);
		}
		Theme.endBatch(g);
		for (int c = 0; c < N * N; c++) {
			boolean free = game.letter(c) == 0 && !pending.containsKey(c);
			if (!free) continue;
			int x = boardX + (c % N) * cell, y = boardY + (c / N) * cell;
			WordweaveRules.Bonus b = WordweaveRules.bonus(c);
			if (b != WordweaveRules.Bonus.NONE && cell >= 14) {
				String l = bonusLabel(b);
				float s = 0.5f;
				Theme.textScaled(g, font, l, x + cell / 2f - font.width(l) * s / 2f, y + cell / 2f - 2f, s, Theme.alpha(0xFFFFFFFF, 0.45f));
			}
			if (c == WordweaveRules.CENTER) drawStar(g, x + cell / 2f, y + cell / 2f, now);
		}

		// played tiles, popping in when new
		for (int c = 0; c < N * N; c++) {
			char ch = game.letter(c);
			if (ch == 0) continue;
			int x = boardX + (c % N) * cell, y = boardY + (c / N) * cell;
			float pop = Theme.easeOutBack((now - game.placedAt(c)) / 260f);
			int edge = game.inLastMove(c) ? Theme.lerp(TILE_EDGE, Theme.ACCENT, 0.9f) : TILE_EDGE;
			drawTile(g, x + 1, y + 1, cell - 2, ch, game.isBlank(c), edge, Math.max(0.2f, pop));
		}
		// tiles placed this turn
		for (Map.Entry<Integer, Pend> e : pending.entrySet()) {
			int c = e.getKey();
			int x = boardX + (c % N) * cell, y = boardY + (c / N) * cell;
			Pend p = e.getValue();
			int edge = bad ? Theme.RED : Theme.GREEN;
			if (r == null) edge = Theme.ACCENT;
			if (planning) {
				// a plan: a bit smaller and faded, so it doesn't look played
				drawTile(g, x + 1, y + 1, cell - 2, p.letter(), p.blank(), edge, 0.88f);
				Theme.roundRect(g, x + 2, y + 2, cell - 4, cell - 4, Math.max(2, cell / 5), 0x55141820);
			} else {
				drawTile(g, x + 1, y + 1, cell - 2, p.letter(), p.blank(), edge, 1f);
			}
		}

		if (canPlan() && !swapMode) clickable(boardX, boardY, board, board, this::onBoardClick);
	}

	private void drawStar(GuiGraphicsExtractor g, float cx, float cy, long now) {
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 400.0);
		float r = cell * 0.36f;
		Theme.dot(g, Math.round(cx), Math.round(cy), Math.max(2, Math.round(r * (0.9f + 0.2f * pulse))), Theme.alpha(Theme.AMBER, 0.18f + 0.12f * pulse));
		int col = Theme.lerp(Theme.AMBER, 0xFFFFFFFF, 0.2f * pulse);
		Theme.line(g, cx - r, cy, cx + r, cy, 1, 1.2f, col);
		Theme.line(g, cx, cy - r, cx, cy + r, 1, 1.2f, col);
		float d = r * 0.5f;
		Theme.line(g, cx - d, cy - d, cx + d, cy + d, 1, 1f, Theme.alpha(col, 0.7f));
		Theme.line(g, cx - d, cy + d, cx + d, cy - d, 1, 1f, Theme.alpha(col, 0.7f));
	}

	/** A raised letter tile; letter ' ' with blank=true draws an empty blank. */
	public static void drawTile(GuiGraphicsExtractor g, float x, float y, float size, char letter, boolean blank, int edge, float scale) {
		var font = net.minecraft.client.Minecraft.getInstance().font;
		g.pose().pushMatrix();
		g.pose().translate(x + size / 2f, y + size / 2f);
		g.pose().scale(scale, scale);
		g.pose().translate(-size / 2f, -size / 2f);
		int s = Math.round(size);
		int r = Math.max(2, s / 5);
		Theme.beginBatch(); // shadow, edge and face as one GUI element
		Theme.roundRect(g, 0, 1, s, s, r, TILE_SHADOW);
		Theme.card(g, 0, 0, s, s, r, TILE, edge);
		Theme.endBatch(g);
		if (letter != ' ' && letter != 0) {
			String l = String.valueOf(letter);
			float ls = Math.max(0.75f, size / 15f);
			int color = blank ? Theme.ACCENT : TILE_TEXT;
			Theme.textScaled(g, font, l, s / 2f - font.width(l) * ls / 2f - (blank ? 0 : size * 0.06f), s / 2f - 4 * ls, ls, color);
			if (!blank && size >= 13) {
				String v = String.valueOf(WordweaveRules.value(letter));
				float vs = Math.max(0.45f, size / 40f);
				Theme.textScaled(g, font, v, s - font.width(v) * vs - Math.max(1.5f, size * 0.08f), s - 8 * vs - Math.max(1f, size * 0.06f), vs, 0xFF6A6254);
			}
		}
		g.pose().popMatrix();
	}

	private void drawRack(GuiGraphicsExtractor g, long now) {
		List<Character> rack = game.myRack();
		if (game.phase() == WordweaveSession.Phase.SEEDING) {
			Theme.textCentered(g, font, "Shuffling the bag" + ".".repeat((int) ((now / 400) % 4)), boardX + board / 2, rackY + tile / 2 - 4, Theme.TEXT_DIM);
			return;
		}
		int gap = 4;
		int total = order.size() * tile + Math.max(0, order.size() - 1) * gap;
		int x0 = boardX + (board - total) / 2;
		Theme.roundRect(g, x0 - 6, rackY + tile - 4, total + 12, 8, 4, 0xFF161920);
		for (int i = 0; i < order.size(); i++) {
			int slot = order.get(i);
			if (slot >= rack.size()) continue;
			int x = x0 + i * (tile + gap);
			boolean used = slotUsed(slot) || (dragging && pressedSlot == slot) || blankSlot == slot || returningSlot(slot);
			if (used) {
				Theme.roundRect(g, x, rackY, tile, tile, tile / 5, 0xFF1B1E26);
				continue;
			}
			boolean hov = isHovered(x, rackY, tile, tile);
			float hv = hoverAnim("rack" + slot, hov);
			boolean sel = swapMode ? swapSel.contains(slot) : selectedSlot == slot;
			float sv = hoverAnim("racksel" + slot, sel);
			float lift = hv * 2 + sv * (swapMode ? -2 : 4);
			int edge = swapMode && sel ? Theme.AMBER : Theme.lerp(TILE_EDGE, Theme.ACCENT, sv);
			char c = rack.get(slot);
			drawTile(g, x, rackY - lift, tile, c == WordweaveRules.BLANK ? ' ' : c, c == WordweaveRules.BLANK, edge, 1f);
			final int s = slot;
			clickable(x, rackY - 4, tile, tile + 4, () -> onRackClick(s));
		}
	}

	private void drawBlankPicker(GuiGraphicsExtractor g) {
		g.fill(boardX, boardY, boardX + board, boardY + board, 0x99000000);
		clickable(boardX, boardY, board, board, () -> blankCell = blankSlot = -1);
		int perRow = 9;
		int s = Math.max(14, Math.min(22, (board - 24) / perRow));
		int rows = (26 + perRow - 1) / perRow;
		int w = perRow * (s + 3) + 9, h = rows * (s + 3) + 25;
		int x = boardX + (board - w) / 2, y = boardY + (board - h) / 2;
		Theme.shadow(g, x, y, w, h, 8, 1f);
		Theme.card(g, x, y, w, h, 8, Theme.PANEL, Theme.ACCENT);
		Theme.textCentered(g, font, "Blank tile: pick a letter", x + w / 2, y + 6, Theme.TEXT_DIM);
		for (int i = 0; i < 26; i++) {
			char c = (char) ('A' + i);
			int tx = x + 6 + (i % perRow) * (s + 3), ty = y + 19 + (i / perRow) * (s + 3);
			float hv = hoverAnim("blank" + c, isHovered(tx, ty, s, s));
			drawTile(g, tx, ty - hv, s, c, true, Theme.lerp(TILE_EDGE, Theme.ACCENT, hv), 1f);
			clickable(tx, ty, s, s, () -> {
				pending.put(blankCell, new Pend(blankSlot, c, true));
				blankCell = blankSlot = -1;
				selectedSlot = -1;
			});
		}
	}

	// ----- side panel -----

	private void drawSide(GuiGraphicsExtractor g, long now) {
		int sx = boardX + board + 14, sw = px + pw - 16 - sx;
		int y = boardY - 4;
		boolean playing = game.phase() == WordweaveSession.Phase.PLAYING && !session.isEnded();
		List<WordweaveSession.Seat> seats = game.seats();
		boolean compact = seats.size() > 2;
		int rowH = compact ? 22 : 34, rowGap = compact ? 3 : 4;
		// you first, then everyone else in turn order after you
		for (int k = 0; k < seats.size(); k++) {
			int i = (game.meIndex() + k) % seats.size();
			WordweaveSession.Seat s = seats.get(i);
			String name = i == game.meIndex() ? "You" : s.name();
			drawScore(g, sx, y, sw, rowH, name, Math.round(shown[i]), playing && game.turnIndex() == i, !s.active(), seatColor(i), "seat" + i);
			y += rowH + rowGap;
		}
		y += 2;
		Theme.text(g, font, Theme.fit(font, "Bag: " + game.bagSize() + " tiles left", sw), sx, y, Theme.TEXT_FAINT);
		y += 12;
		if (!game.lastMoveText().isEmpty()) {
			for (String line : wrap(game.lastMoveText(), sw, 2)) {
				Theme.text(g, font, line, sx, y, Theme.TEXT_DIM);
				y += 10;
			}
		}
		y += 4;

		String dots = ".".repeat((int) ((now / 400) % 4));
		int bottom = boardY + board + 8 + tile;
		if (session.isEnded()) {
			for (String line : wrap(session.endReason(), sw, 3)) {
				Theme.text(g, font, line, sx, y, Theme.RED);
				y += 10;
			}
			button(g, "menu", "Back to menu", sx, bottom - 20, sw, 20, UiScreen.Style.SECONDARY, true, () -> {
				MinigamesClient.state().forget(session);
				minecraft.gui.setScreen(new MenuScreen());
			});
			return;
		}
		if (game.phase() == WordweaveSession.Phase.OVER) {
			drawResult(g, sx, y, sw, now);
			String label = game.iWantRematch() ? "Waiting" + dots : game.othersWantRematch() ? "Accept rematch" : "Rematch";
			UiScreen.Style style = game.iWantRematch() ? UiScreen.Style.SECONDARY
					: game.othersWantRematch() ? UiScreen.Style.SUCCESS : UiScreen.Style.PRIMARY;
			button(g, "rematch", Theme.fit(font, label, sw - 8), sx, bottom - 20, sw, 20, style, !game.iWantRematch(), game::requestRematch);
			List<String> waiting = game.rematchWaitingOn();
			if ((game.iWantRematch() || game.othersWantRematch()) && !waiting.isEmpty()) {
				String hint = game.iWantRematch() ? "Waiting for " + String.join(", ", waiting) : "Not yet: " + String.join(", ", waiting);
				int ly = bottom - 34;
				for (String line : wrap(hint, sw, 2)) {
					Theme.text(g, font, line, sx, ly, Theme.TEXT_FAINT);
					ly += 10;
				}
			}
			return;
		}
		if (game.phase() == WordweaveSession.Phase.SEEDING) {
			Theme.text(g, font, "Shuffling the bag" + dots, sx, y, Theme.TEXT_DIM);
			return;
		}

		// preview of the move being built
		int boxH = bottom - 4 * 22 - 4 - y;
		if (boxH > 24) drawPreview(g, sx, y, sw, boxH, dots);

		// actions
		boolean myTurn = game.isMyTurn();
		int by = bottom - 4 * 22 + 2;
		int half = (sw - 4) / 2;
		if (swapMode) {
			button(g, "swapgo", "Swap " + swapSel.size(), sx, by, sw, 20, UiScreen.Style.PRIMARY, !swapSel.isEmpty(), () -> {
				List<Integer> idx = new ArrayList<>(swapSel);
				swapMode = false;
				swapSel.clear();
				game.swap(idx);
			});
			button(g, "swapcancel", "Cancel", sx, by + 22, sw, 18, UiScreen.Style.SECONDARY, true, () -> {
				swapMode = false;
				swapSel.clear();
			});
			Theme.text(g, font, Theme.fit(font, "Click tiles to swap", sw), sx, by + 48, Theme.TEXT_FAINT);
			return;
		}
		WordweaveRules.Result r = preview();
		boolean canPlay = myTurn && r != null && r.ok();
		String playLabel = !myTurn ? "Wait for your turn" : r != null && r.ok() ? "Play  +" + r.score() : "Play";
		button(g, "play", Theme.fit(font, playLabel, sw - 8), sx, by, sw, 20, UiScreen.Style.SUCCESS, canPlay, this::play);
		button(g, "shuffle", "Shuffle", sx, by + 22, half, 18, UiScreen.Style.SECONDARY, true, () -> Collections.shuffle(order));
		button(g, "recall", "Recall", sx + half + 4, by + 22, half, 18, UiScreen.Style.SECONDARY, !pending.isEmpty(), () -> {
			pending.clear();
			blankCell = blankSlot = -1;
		});
		button(g, "swap", "Swap", sx, by + 44, half, 18, UiScreen.Style.SECONDARY, game.canSwap(), () -> {
			pending.clear();
			selectedSlot = -1;
			swapMode = true;
		});
		button(g, "pass", "Pass", sx + half + 4, by + 44, half, 18, UiScreen.Style.SECONDARY, myTurn, () -> {
			pending.clear();
			game.pass();
		});
		boolean armed = now - resignArmedAt < 3000;
		button(g, "resign", armed ? "Click again to resign" : "Resign", sx, by + 66, sw, 18, UiScreen.Style.DANGER, true, () -> {
			if (MinigamesClient.now() - resignArmedAt < 3000) {
				resignArmedAt = 0;
				game.resign();
			} else {
				resignArmedAt = MinigamesClient.now();
			}
		});
	}

	/** Spectators: every seat with its score and its whole rack, then the last move or the result. */
	private void drawSpectatorSide(GuiGraphicsExtractor g, long now) {
		int sx = boardX + board + 14, sw = px + pw - 16 - sx;
		int y = boardY - 4;
		boolean playing = game.phase() == WordweaveSession.Phase.PLAYING && !session.isEnded();
		List<WordweaveSession.Seat> seats = game.seats();
		int mini = Math.max(9, Math.min(16, (sw - 6 * 2) / 7));
		for (int i = 0; i < seats.size(); i++) {
			WordweaveSession.Seat s = seats.get(i);
			drawScore(g, sx, y, sw, 20, s.name(), Math.round(shown[i]), playing && game.turnIndex() == i, !s.active(), seatColor(i), "seat" + i);
			y += 22;
			List<Character> rack = s.rack();
			if (s.active() && !rack.isEmpty()) {
				for (int k = 0; k < rack.size(); k++) {
					char ch = rack.get(k);
					drawTile(g, sx + 2 + k * (mini + 2), y, mini, ch == WordweaveRules.BLANK ? ' ' : ch, ch == WordweaveRules.BLANK, TILE_EDGE, 1f);
				}
				y += mini + 4;
			}
		}
		y += 2;
		Theme.text(g, font, Theme.fit(font, "Bag: " + game.bagSize() + " tiles left", sw), sx, y, Theme.TEXT_FAINT);
		y += 12;
		String dots = ".".repeat((int) ((now / 400) % 4));
		String text = session.isEnded() ? session.endReason()
				: game.phase() == WordweaveSession.Phase.SEEDING ? "Shuffling the bag" + dots
				: game.phase() == WordweaveSession.Phase.OVER ? game.resultText()
				: game.lastMoveText();
		int color = session.isEnded() ? Theme.RED : game.phase() == WordweaveSession.Phase.OVER ? Theme.GREEN : Theme.TEXT_DIM;
		for (String line : wrap(text, sw, 3)) {
			Theme.text(g, font, line, sx, y, color);
			y += 10;
		}
		if (game.phase() == WordweaveSession.Phase.OVER && !session.isEnded() && !game.lastMoveText().isEmpty()) {
			for (String line : wrap(game.lastMoveText(), sw, 2)) {
				Theme.text(g, font, line, sx, y, Theme.TEXT_FAINT);
				y += 10;
			}
		}
	}

	private void drawScore(GuiGraphicsExtractor g, int x, int y, int w, int h, String name, int score, boolean active, boolean gone, int color,
			String key) {
		float hv = hoverAnim("turn:" + key, active);
		if (gone) color = Theme.TEXT_FAINT;
		Theme.card(g, x, y, w, h, h >= 30 ? 10 : 8, Theme.lerp(Theme.SURFACE, color, 0.08f * hv), Theme.lerp(Theme.SURFACE_EDGE, color, hv));
		boolean tall = h >= 30;
		int dotY = tall ? y + 11 : y + h / 2;
		Theme.dot(g, x + 11, dotY, 3, Theme.lerp(Theme.SURFACE_EDGE, color, 0.4f + 0.6f * hv));
		String s = gone ? "left" : String.valueOf(score);
		float sc = gone ? 1f : tall ? 1.6f : 1.25f;
		int sw = Math.round(font.width(s) * sc);
		int nameW = w - 30 - sw - (tall || !active ? 0 : font.width(" to play"));
		Theme.text(g, font, Theme.fit(font, name, nameW), x + 19, tall ? y + 7 : y + h / 2 - 4, gone ? Theme.TEXT_FAINT : Theme.TEXT);
		if (active) {
			int ac = Theme.lerp(Theme.TEXT_FAINT, color, hv);
			if (tall) Theme.text(g, font, "to play", x + 19, y + 19, ac);
			else Theme.text(g, font, "to play", x + 19 + font.width(Theme.fit(font, name, nameW)) + 5, y + h / 2 - 4, ac);
		}
		Theme.textScaled(g, font, s, x + w - 10 - sw, tall ? y + 10 : y + h / 2 - 4 * sc, sc, gone ? Theme.TEXT_FAINT : Theme.TEXT);
	}

	private void drawPreview(GuiGraphicsExtractor g, int x, int y, int w, int h, String dots) {
		Theme.card(g, x, y, w, h, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		int ty = y + 6;
		boolean planning = !game.isMyTurn();
		if (planning) {
			int t = game.turnIndex();
			String who = t >= 0 ? game.seats().get(t).name() : game.opponent();
			Theme.text(g, font, Theme.fit(font, "Waiting for " + who + dots, w - 12), x + 6, ty, Theme.TEXT_DIM);
			ty += 12;
			if (pending.isEmpty()) {
				for (String line : wrap("Plan your next move: drag tiles onto the board to check words.", w - 12, Math.max(1, (h - 22) / 10))) {
					Theme.text(g, font, line, x + 6, ty, Theme.TEXT_FAINT);
					ty += 10;
				}
				return;
			}
		}
		if (!WordweaveDictionary.isReady()) {
			Theme.text(g, font, "Loading words" + dots, x + 6, ty, Theme.TEXT_DIM);
			return;
		}
		if (!WordweaveDictionary.isAvailable()) {
			for (String line : wrap("Word list missing from the mod; can't check words", w - 12, 3)) {
				Theme.text(g, font, line, x + 6, ty, Theme.RED);
				ty += 10;
			}
			return;
		}
		if (MinigamesClient.now() - errorAt < 3000 && !error.isEmpty()) {
			for (String line : wrap(error, w - 12, 2)) {
				Theme.text(g, font, line, x + 6, ty, Theme.RED);
				ty += 10;
			}
		}
		WordweaveRules.Result r = preview();
		if (r == null) {
			for (String line : wrap("Your turn. Drag tiles onto the board, or click a tile then a square.", w - 12, 4)) {
				Theme.text(g, font, line, x + 6, ty, Theme.TEXT_FAINT);
				ty += 10;
			}
			return;
		}
		if (!r.error().isEmpty()) {
			for (String line : wrap(r.error(), w - 12, 3)) {
				Theme.text(g, font, line, x + 6, ty, Theme.AMBER);
				ty += 10;
			}
			return;
		}
		int maxLines = Math.max(1, (y + h - 24 - ty) / 10 + 1);
		int shown = 0;
		for (WordweaveRules.Word word : r.words()) {
			if (shown++ >= maxLines) break;
			int color = word.valid() ? Theme.GREEN : Theme.RED;
			Theme.text(g, font, Theme.fit(font, word.text(), w - 40), x + 6, ty, color);
			String sc = word.valid() ? String.valueOf(word.score()) : "not a word";
			Theme.text(g, font, sc, x + w - 6 - font.width(sc), ty, word.valid() ? Theme.TEXT_DIM : Theme.RED);
			ty += 10;
		}
		String total = (planning ? "Planning: " + mainWord(r) + r.score() : "Move: " + r.score()) + " pts" + (pending.size() == WordweaveRules.RACK ? "  (+" + WordweaveRules.WEAVE_BONUS + " Weave)" : "");
		Theme.text(g, font, Theme.fit(font, total, w - 12), x + 6, y + h - 13, r.ok() ? Theme.TEXT : Theme.TEXT_FAINT);
	}

	/** The longest word a plan makes, followed by two spaces, for the planning line. */
	private static String mainWord(WordweaveRules.Result r) {
		String best = "";
		for (WordweaveRules.Word word : r.words()) {
			if (word.text().length() > best.length()) best = word.text();
		}
		return best.isEmpty() ? "" : best + "  ";
	}

	private void drawResult(GuiGraphicsExtractor g, int x, int y, int w, long now) {
		float a = Theme.easeOut((now - game.overAt()) / 400f);
		int color = switch (game.outcome()) {
			case WIN -> Theme.GREEN;
			case LOSS -> Theme.RED;
			default -> Theme.AMBER;
		};
		int h = 52;
		Theme.card(g, x, y, w, h, 10, Theme.lerp(Theme.SURFACE, color, 0.1f * a), Theme.lerp(Theme.SURFACE_EDGE, color, a));
		// winner first, then everyone else by score
		List<WordweaveSession.Seat> ranked = new ArrayList<>();
		for (WordweaveSession.Seat seat : game.seats()) {
			if (seat.active()) ranked.add(seat);
		}
		ranked.sort((a2, b2) -> Integer.compare(b2.score(), a2.score()));
		String winner = ranked.isEmpty() ? "?" : ranked.get(0).name();
		String head = switch (game.outcome()) {
			case WIN -> "You win!";
			case LOSS -> game.resultText().startsWith("You resigned") ? "You resigned" : winner + " wins";
			default -> "It's a tie";
		};
		float s = 1.3f;
		String fitted = Theme.fit(font, head, Math.round((w - 12) / s));
		Theme.textScaled(g, font, fitted, x + w / 2f - font.width(fitted) * s / 2f, y + 8, s, color);
		List<String> parts = new ArrayList<>();
		for (WordweaveSession.Seat seat : ranked) parts.add(String.valueOf(seat.score()));
		String score = String.join("  -  ", parts);
		Theme.textCentered(g, font, Theme.fit(font, score, w - 12), x + w / 2, y + 26, Theme.TEXT);
		Theme.textCentered(g, font, Theme.fit(font, game.resultText(), w - 12), x + w / 2, y + 38, Theme.TEXT_FAINT);
	}

	/** Splits text into at most maxLines lines that fit the width. */
	private List<String> wrap(String text, int width, int maxLines) {
		List<String> lines = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (String word : text.split(" ")) {
			String next = cur.isEmpty() ? word : cur + " " + word;
			if (font.width(next) <= width || cur.isEmpty()) {
				cur.setLength(0);
				cur.append(next);
			} else {
				lines.add(cur.toString());
				cur.setLength(0);
				cur.append(word);
			}
		}
		if (!cur.isEmpty()) lines.add(cur.toString());
		if (lines.size() > maxLines) {
			List<String> cut = new ArrayList<>(lines.subList(0, maxLines));
			cut.set(maxLines - 1, Theme.fit(font, cut.get(maxLines - 1) + " " + lines.get(maxLines), width));
			return cut;
		}
		for (int i = 0; i < lines.size(); i++) lines.set(i, Theme.fit(font, lines.get(i), width));
		return lines;
	}

	// ----- input -----

	private void onRackClick(int slot) {
		if (swapMode) {
			if (!swapSel.remove(slot)) swapSel.add(slot);
			return;
		}
		selectedSlot = selectedSlot == slot ? -1 : slot;
		if (canPlan()) {
			pressedSlot = slot;
			dragging = false;
			pressX = mouseX;
			pressY = mouseY;
		}
	}

	private void onBoardClick() {
		int c = cellUnderMouse();
		if (c < 0) return;
		if (pending.containsKey(c)) {
			pending.remove(c); // take it back
			return;
		}
		if (selectedSlot >= 0 && game.letter(c) == 0) placeSlot(selectedSlot, c);
	}

	private void placeSlot(int slot, int c) {
		if (slot < 0 || slot >= game.myRack().size() || slotUsed(slot) || game.letter(c) != 0 || pending.containsKey(c)) return;
		char letter = game.myRack().get(slot);
		selectedSlot = -1;
		if (letter == WordweaveRules.BLANK) {
			blankCell = c;
			blankSlot = slot;
		} else {
			pending.put(c, new Pend(slot, letter, false));
		}
	}

	private void play() {
		String err = game.play(placedList());
		if (!err.isEmpty()) {
			error = err;
			errorAt = MinigamesClient.now();
		}
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (pressedSlot >= 0) {
			int slot = pressedSlot;
			pressedSlot = -1;
			if (dragging) {
				dragging = false;
				int mx = (int) event.x(), my = (int) event.y();
				if (mx >= boardX && my >= boardY && mx < boardX + board && my < boardY + board && canPlan()) {
					placeSlot(slot, ((my - boardY) / cell) * N + (mx - boardX) / cell);
				}
				selectedSlot = -1;
				return true;
			}
		}
		return super.mouseReleased(event);
	}
}
