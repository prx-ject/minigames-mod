package dev.minigames.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.MinigamesState;
import dev.minigames.Stats;
import dev.minigames.Updater;
import dev.minigames.game.ChessPosition;
import dev.minigames.game.GameSession;
import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.net.RelayConnection;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** The main menu: who's online, invites, running matches, and settings. */
public final class MenuScreen extends UiScreen {
	private static final int[] AVATAR_COLORS = {0xFF7C5CFF, 0xFF4FC3F7, 0xFFFF6B9A, 0xFF3DDC97, 0xFFFFB547, 0xFFB388FF, 0xFF64FFDA};

	private boolean settings;
	private MiniGame selectedGame = Games.all().get(0);
	private float playerScroll;
	private float playerScrollTarget;
	private EditBox relayBox;
	private EditBox keyBox;
	/** Which header tab is open: Watch, Scoreboard (Play when neither, Settings is its own flag). */
	private boolean scoreboard, watch;
	/** Difficulty picked for "Play vs AI": 0 Easy, 1 Medium, 2 Hard. */
	private static int aiLevel = 1;
	private float watchScroll, watchScrollTarget;
	/** 0 = pill on Play, 1 = pill on Scoreboard; slides toward the open tab. */
	private float tabAnim;
	private float boardScroll;
	private float boardScrollTarget;
	/** Scoreboard tab shows the relay's leaderboards instead of the per-opponent record. */
	private static boolean boardLeaderboard;
	private float boardAnim = boardLeaderboard ? 1 : 0;
	/** The Leaderboard view's dropdown and table. */
	private final LeaderboardView leaderboardView = new LeaderboardView(this);
	/** Name of the game tile under the mouse this frame, shown in place of the selected game's name. */
	private String hoverName;
	/** Players picked for a group invite (Wordweave), in the order they were added. */
	private final Set<String> picked = new LinkedHashSet<>();
	/** Small tooltip drawn at the mouse this frame, or null. */
	private String hoverHint;
	/** Battleship mode picked in the 1v1 | 2v2 toggle. */
	private boolean battleship2v2;
	private float modeAnim;
	/** The Chat tab (Settings is its own flag). */
	private boolean chatTab;
	private final ChatPanel chatPanel = new ChatPanel(this);
	/** The Settings tab's right column scrolls (it has the chat options under the game ones). */
	private float settingsScroll, settingsScrollTarget;
	private int settingsClipTop = Integer.MIN_VALUE, settingsClipBottom = Integer.MAX_VALUE;

	// panel layout, computed in init()
	private int px, py, pw, ph;

	public MenuScreen() {
		super("Minigames");
		settings = !MinigamesClient.config().isConfigured();
		tabAnim = settings ? 4 : 0;
	}

	/** The menu opened on the Chat tab (the "Open Minigames chat" key). */
	public static MenuScreen chat() {
		MenuScreen s = new MenuScreen();
		if (!s.settings) {
			s.chatTab = true;
			s.tabAnim = 3;
		}
		return s;
	}

	/** A small tooltip at the mouse this frame (for the chat panel). */
	void hint(String text) {
		hoverHint = text;
	}

	@Override
	protected void init() {
		pw = Math.min(440, width - 24);
		ph = Math.min(290, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;

		MinigamesConfig cfg = MinigamesClient.config();
		int fx = px + 16, fw = settingsColW();
		relayBox = new EditBox(font, fx + 8, py + 84, fw - 16, 12, Component.literal("Relay address"));
		relayBox.setMaxLength(128);
		relayBox.setBordered(false);
		relayBox.setTextColor(Theme.TEXT);
		relayBox.setValue(relayBox.getValue().isEmpty() ? cfg.relay : relayBox.getValue());
		relayBox.setHint(Component.literal("Empty = default relay (" + MinigamesConfig.DEFAULT_RELAY + ")"));
		keyBox = new EditBox(font, fx + 8, py + 124, fw - 16, 12, Component.literal("Relay key"));
		keyBox.setMaxLength(64);
		keyBox.setBordered(false);
		keyBox.setTextColor(Theme.TEXT);
		keyBox.setValue(cfg.key);
		keyBox.setHint(Component.literal("Leave empty if your relay has no key"));
		addRenderableWidget(relayBox);
		addRenderableWidget(keyBox);
		for (EditBox box : chatPanel.init(px + 16, py + 48, pw - 32, ph - 48 - 12)) addRenderableWidget(box);
		updateWidgets();
		if (chatTab && !settings) chatPanel.focusInput();
	}

	@Override
	public void removed() {
		super.removed();
		// GIF textures are freed when the menu closes (they download again next time)
		dev.minigames.chat.GifCache.clear();
	}

	private void updateWidgets() {
		if (relayBox == null) return;
		relayBox.visible = settings;
		keyBox.visible = settings;
		relayBox.active = settings;
		keyBox.active = settings;
		if (!settings) {
			relayBox.setFocused(false);
			keyBox.setFocused(false);
			setFocused(null);
		}
		chatPanel.setVisible(chatTab && !settings);
	}

	private void setSettings(boolean on) {
		settings = on;
		updateWidgets();
	}

	/** Width of each of the Settings tab's two columns. */
	private int settingsColW() {
		return (pw - 32 - 14) / 2;
	}

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 12, 1f);
		Theme.card(g, px, py, pw, ph, 12, Theme.PANEL, Theme.PANEL_EDGE);

		// header
		Theme.textScaled(g, font, "Minigames", px + 18, py + 14, 1.5f, Theme.TEXT);
		drawStatus(g);
		g.fill(px + 1, py + 40, px + pw - 1, py + 41, Theme.PANEL_EDGE);

		if (settings) {
			drawSettings(g);
			return;
		}
		RelayConnection.Status status = MinigamesClient.connection().status();
		if (chatTab) {
			chatPanel.draw(g);
		} else if (scoreboard) {
			drawScoreboard(g);
		} else if (watch) {
			if (status == RelayConnection.Status.ONLINE) drawWatch(g);
			else drawOfflineBody(g, status, px + pw / 2);
		} else if (status != RelayConnection.Status.ONLINE) {
			// games against the computer still work offline
			drawOfflineBody(g, status, px + (int) (pw * 0.56f) / 2);
			drawSideColumn(g);
		} else {
			drawPlayers(g);
			drawSideColumn(g);
		}

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) {
			int w = font.width(err) + 20;
			int ey = chatTab ? py + 54 : py + ph - 26; // in Chat, clear of the input box
			Theme.card(g, px + (pw - w) / 2, ey, w, 18, 9, 0xFF3A1A1F, 0xFF6B2A32);
			Theme.textCentered(g, font, err, px + pw / 2, ey + 5, 0xFFFFB3B3);
		}

		if (hoverHint != null) {
			int w = font.width(hoverHint) + 12;
			int hx = Math.min(mouseX + 8, width - w - 4), hy = mouseY - 18;
			Theme.card(g, hx, hy, w, 14, 6, 0xF0101318, Theme.SURFACE_EDGE);
			Theme.text(g, font, hoverHint, hx + 6, hy + 3, Theme.TEXT_DIM);
			hoverHint = null;
		}
	}

	private void drawStatus(GuiGraphicsExtractor g) {
		RelayConnection.Status status = MinigamesClient.connection().status();
		String label;
		int color;
		switch (status) {
			case ONLINE -> {
				int n = MinigamesClient.state().online().size();
				label = "Online" + (n > 0 ? "  ·  " + n + (n == 1 ? " friend" : " friends") : "");
				color = Theme.GREEN;
			}
			case CONNECTING -> {
				label = "Connecting";
				color = Theme.AMBER;
			}
			case OFFLINE -> {
				label = "Offline";
				color = Theme.RED;
			}
			default -> {
				label = "Not set up";
				color = Theme.TEXT_FAINT;
			}
		}
		// status pill on the far right
		int gx = px + pw - 12 + 6;

		// Play / Scoreboard / Settings tabs sit between the title and the status pill
		int tabsX = px + 104;
		int tabsRight = tabsX + drawTabs(g, tabsX, py + 12);
		if (gx - font.width(label) - 24 - 6 < tabsRight + 6) {
			// not enough room: drop the friend count from the status pill
			int dot = label.indexOf("  ·");
			if (dot > 0) label = label.substring(0, dot);
		}

		int w = font.width(label) + 24;
		int sx = gx - w - 6;
		Theme.card(g, sx, py + 12, w, 16, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		float pulse = status == RelayConnection.Status.CONNECTING
				? 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 180.0)
				: 1f;
		Theme.dot(g, sx + 10, py + 20, 3, Theme.lerp(Theme.SURFACE, color, 0.35f + 0.65f * pulse));
		Theme.text(g, font, label, sx + 17, py + 16, Theme.TEXT_DIM);
	}

	// ----- online view -----

	private void drawPlayers(GuiGraphicsExtractor g) {
		MinigamesState state = MinigamesClient.state();
		int cx = px + 16, cy = py + 52;
		int cw = (int) (pw * 0.56f) - 24;
		int ch = ph - 52 - 34;
		Theme.text(g, font, "PLAYERS WITH THE MOD", cx, cy, Theme.TEXT_FAINT);

		List<MinigamesState.Player> players = state.online();
		picked.removeIf(n -> players.stream().noneMatch(p -> p.name().equalsIgnoreCase(n)));
		boolean group = isGroupGame();
		int listY = cy + 14, listH = ch - 14 - (group ? 26 : 0);
		if (group) drawGroupBar(g, cx, listY + listH + 6, cw);
		if (players.isEmpty()) {
			Theme.card(g, cx, listY, cw, 60, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, "Nobody else is online yet", cx + cw / 2, listY + 18, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Your friend needs the mod and relay set up", cx + cw / 2, listY + 32, Theme.TEXT_FAINT);
			return;
		}

		int rowH = 28, gap = 4;
		int contentH = players.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		playerScrollTarget = Math.max(0, Math.min(maxScroll, playerScrollTarget));
		playerScroll = Theme.approach(playerScroll, playerScrollTarget, dt, 20f);

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		int y = listY - Math.round(playerScroll);
		for (MinigamesState.Player p : players) {
			if (y + rowH >= listY && y <= listY + listH) drawPlayerRow(g, p, cx, y, cw, rowH, listY, listH);
			y += rowH + gap;
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int trackH = listH;
			int thumbH = Math.max(16, Math.round(trackH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((trackH - thumbH) * (playerScroll / maxScroll));
			Theme.roundRect(g, cx + cw + 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	private void drawPlayerRow(GuiGraphicsExtractor g, MinigamesState.Player p, int x, int y, int w, int h, int clipY, int clipH) {
		MinigamesState state = MinigamesClient.state();
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("row:" + p.name(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.SURFACE_EDGE);

		int color = AVATAR_COLORS[Math.floorMod(p.name().toLowerCase().hashCode(), AVATAR_COLORS.length)];
		Theme.dot(g, x + 15, y + h / 2, 9, color);
		Theme.textCentered(g, font, p.name().substring(0, 1).toUpperCase(), x + 15, y + h / 2 - 4, 0xFFFFFFFF);

		MinigamesState.Outgoing out = state.outgoingTo(p.name());
		int bw = out != null ? 64 : 54;
		int bx = x + w - bw - 6, by = y + (h - 16) / 2;
		Theme.text(g, font, Theme.fit(font, p.name(), bx - x - 36), x + 30, y + h / 2 - 4, Theme.TEXT);

		if (!inClip) return;
		if (Games.isSolo(selectedGame)) return; // nothing to invite to
		if (out != null) {
			long secs = Math.max(0, 60 - (MinigamesClient.now() - out.sentAt()) / 1000);
			boolean hov = isHovered(bx, by, bw, 16);
			button(g, "cancel:" + p.name(), hov ? "Cancel" : "Sent  " + secs + "s", bx, by, bw, 16,
					hov ? UiScreen.Style.DANGER : UiScreen.Style.SECONDARY, true, () -> state.cancelInvite(out));
		} else if (isGroupGame()) {
			// pick up to 3 players, then invite them together from the bar under the list
			MinigamesState.Lobby lobby = state.myLobby();
			boolean inLobby = lobby != null && !lobby.stateOf(p.name()).isEmpty() && !lobby.stateOf(p.name()).equals("declined");
			boolean on = isPicked(p.name());
			boolean full = picked.size() >= MinigamesState.MAX_GROUP - 1;
			String label = inLobby ? "In lobby" : on ? "Added" : "Add";
			button(g, "pick:" + p.name(), label, bx, by, bw, 16, on ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY,
					!inLobby && lobby == null && (on || !full), () -> togglePick(p.name()));
		} else {
			button(g, "invite:" + p.name(), "Invite", bx, by, bw, 16, UiScreen.Style.PRIMARY, true,
					() -> state.invite(p.name(), selectedGame));
		}
	}

	// ----- group invites (Wordweave) -----

	/** Games that can be played by up to 4 people (Battleship only in its 2v2 mode). */
	private boolean isGroupGame() {
		return selectedGame == Games.WORDWEAVE || selectedGame == Games.BLACKJACK || selectedGame == Games.COLORBURST || isTeamBattleship();
	}

	/** 2v2 Battleship: always exactly 3 invitees. */
	private boolean isTeamBattleship() {
		return selectedGame == Games.BATTLESHIP && battleship2v2;
	}

	/** Small "1v1 | 2v2" segmented toggle for Battleship. */
	private void drawModeToggle(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		String[] labels = {"1v1", "2v2"};
		modeAnim = Theme.approach(modeAnim, battleship2v2 ? 1 : 0, dt, 16f);
		int half = (w - 4) / 2;
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float[] hv = new float[2];
		for (int i = 0; i < 2; i++) {
			int sx = x + 2 + i * half;
			hv[i] = hoverAnim("mode:" + i, isHovered(sx, y, half, h));
			if ((i == 1) != battleship2v2 && hv[i] > 0.01f) Theme.roundRect(g, sx, y + 2, half, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv[i]));
		}
		int pillX = Math.round(x + 2 + half * modeAnim);
		Theme.roundRect(g, pillX, y + 2, half, h - 4, (h - 4) / 2, Theme.lerp(Games.BATTLESHIP.accent(), 0xFF000000, 0.35f));
		for (int i = 0; i < 2; i++) {
			int sx = x + 2 + i * half;
			float near = Theme.clamp(1 - Math.abs(modeAnim - i));
			Theme.textCentered(g, font, labels[i], sx + half / 2, y + (h - 8) / 2, Theme.lerp(Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv[i]), 0xFFFFFFFF, near));
			final boolean team = i == 1;
			clickable(sx, y, half, h, () -> battleship2v2 = team);
		}
	}

	private boolean isPicked(String name) {
		for (String n : picked) {
			if (n.equalsIgnoreCase(name)) return true;
		}
		return false;
	}

	private void togglePick(String name) {
		if (!picked.removeIf(n -> n.equalsIgnoreCase(name)) && picked.size() < MinigamesState.MAX_GROUP - 1) picked.add(name);
	}

	/** "Invite N players" under the player list, or a hint when nobody is picked yet. */
	private void drawGroupBar(GuiGraphicsExtractor g, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		int n = picked.size();
		if (state.myLobby() != null) {
			Theme.text(g, font, Theme.fit(font, "Your lobby is open on the right", w), x + 2, y + 5, Theme.TEXT_FAINT);
			return;
		}
		boolean team = isTeamBattleship();
		if (n == 0) {
			String tip = team ? "Add 3 players: 2v2 needs four"
					: selectedGame == Games.BLACKJACK ? "Add 1 to 3 players for the table" : "Add up to 3 players to play together";
			Theme.text(g, font, Theme.fit(font, tip, w), x + 2, y + 5, Theme.TEXT_FAINT);
			return;
		}
		String label = team ? "Invite 3 players" : "Invite " + n + (n == 1 ? " player" : " players");
		int bw = Math.min(w, font.width(label) + 28);
		if (team && n < 3 && isHovered(x, y, bw, 18)) hoverHint = "2v2 needs exactly 3 more players (" + n + "/3)";
		button(g, "groupinvite", label, x, y, bw, 18, UiScreen.Style.PRIMARY, !team || n == 3, () -> {
			state.inviteGroup(new ArrayList<>(picked), selectedGame);
			picked.clear();
		});
		button(g, "groupclear", "Clear", x + bw + 4, y, Math.min(48, w - bw - 4), 18, UiScreen.Style.GHOST, true, picked::clear);
	}

	/** A lobby I host (with Start and Cancel) or have joined (waiting for the host). Returns its height. */
	private int drawLobby(GuiGraphicsExtractor g, MinigamesState.Lobby l, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		int h = lobbyHeight(l);
		float glow = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 400.0);
		Theme.card(g, x, y, w, h, 8, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, l.game().accent(), 0.35f + 0.35f * glow));
		int ry = y + 7;
		for (MinigamesState.Member m : l.members()) {
			int color;
			String label;
			switch (m.state()) {
				case "host" -> {
					color = l.game().accent();
					label = "host";
				}
				case "accepted" -> {
					color = Theme.GREEN;
					label = "joined";
				}
				case "declined" -> {
					color = Theme.RED;
					label = "declined";
				}
				default -> {
					float p = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 200.0);
					color = Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.4f + 0.6f * p);
					label = "waiting";
				}
			}
			Theme.dot(g, x + 10, ry + 3, 3, color);
			boolean me = m.name().equalsIgnoreCase(MinigamesState.myName());
			int lw = font.width(label);
			Theme.text(g, font, Theme.fit(font, m.name() + (me ? " (you)" : ""), w - 30 - lw), x + 17, ry, m.state().equals("declined") ? Theme.TEXT_FAINT : Theme.TEXT);
			Theme.text(g, font, label, x + w - 8 - lw, ry, Theme.lerp(color, Theme.TEXT_FAINT, 0.3f));
			ry += 11;
		}
		int by = y + h - 22;
		int bw = (w - 20) / 2;
		if (hasRulesRow(l)) stackingToggle(g, "lobbystack:" + l.id(), x + 8, ry + 3, w - 16);
		if (l.mine()) {
			int n = l.accepted() + 1;
			// 2v2 Battleship starts only with all four; Wordweave with anyone who joined
			boolean team = l.game() == Games.BATTLESHIP;
			int need = team ? MinigamesState.MAX_GROUP : 2;
			String startLabel = team ? "Start (" + n + "/4)" : n >= 2 ? "Start (" + n + ")" : "Start";
			button(g, "lobbystart:" + l.id(), startLabel, x + 8, by, bw, 16, UiScreen.Style.SUCCESS, n >= need,
					() -> state.startLobby(l));
			if (team && n < need && isHovered(x + 8, by, bw, 16)) hoverHint = "2v2 starts when all 3 have joined";
			button(g, "lobbycancel:" + l.id(), "Cancel", x + 12 + bw, by, bw, 16, UiScreen.Style.DANGER, true, () -> state.cancelLobby(l));
		} else {
			String dots = ".".repeat((int) ((MinigamesClient.now() / 400) % 4));
			Theme.text(g, font, Theme.fit(font, "Waiting for " + l.host() + dots, bw + 4), x + 8, by + 4, Theme.TEXT_DIM);
			button(g, "lobbyleave:" + l.id(), "Leave", x + 12 + bw, by, bw, 16, UiScreen.Style.DANGER, true, () -> state.cancelLobby(l));
		}
		return h;
	}

	/** Colorburst lobbies I host have a row for the host's rule choice. */
	private static boolean hasRulesRow(MinigamesState.Lobby l) {
		return l.mine() && l.game() == Games.COLORBURST;
	}

	private static int lobbyHeight(MinigamesState.Lobby l) {
		return 8 + l.members().size() * 11 + 4 + 16 + 6 + (hasRulesRow(l) ? 20 : 0);
	}

	/** Colorburst's "Stacking +2/+4" switch: the host's choice, sent to everyone when the game starts. */
	private void stackingToggle(GuiGraphicsExtractor g, String key, int x, int y, int w) {
		MinigamesConfig cfg = MinigamesClient.config();
		String label = "Stacking +2 / +4: " + (cfg.colorburstStacking ? "On" : "Off");
		button(g, key, Theme.fit(font, label, w - 12), x, y, w, 16, cfg.colorburstStacking ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY, true, () -> {
			cfg.colorburstStacking = !cfg.colorburstStacking;
			cfg.save();
		});
		if (isHovered(x, y, w, 16)) hoverHint = "On: a +2 can be answered with a +2 or +4, and a +4 with a +4, passing the total on";
	}

	private void drawSideColumn(GuiGraphicsExtractor g) {
		MinigamesState state = MinigamesClient.state();
		int x = px + (int) (pw * 0.56f) + 4, w = px + pw - 16 - x;
		int y = py + 52;

		// game picker
		Theme.text(g, font, "GAME", x, y, Theme.TEXT_FAINT);
		y += 14;
		// one row of icon tiles (wraps if the panel is narrow), then the selected game's name and tagline
		List<MiniGame> games = Games.all();
		int tileGap = 4;
		int perRow = Math.max(1, Math.min(games.size(), (w + tileGap) / (24 + tileGap)));
		int tile = Math.min(32, (w - tileGap * (perRow - 1)) / perRow);
		int tileH = 24;
		for (int i = 0; i < games.size(); i++) {
			MiniGame game = games.get(i);
			int tx = x + (i % perRow) * (tile + tileGap), ty = y + (i / perRow) * (tileH + tileGap);
			boolean sel = game == selectedGame;
			boolean hov = isHovered(tx, ty, tile, tileH);
			float hv = hoverAnim("game:" + game.id(), hov);
			float sv = hoverAnim("gamesel:" + game.id(), sel);
			int edge = Theme.lerp(Theme.lerp(Theme.SURFACE_EDGE, 0xFF3A4150, hv), game.accent(), sv);
			int fill = Theme.lerp(Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE, game.accent(), 0.14f), sv);
			int lift = Math.round(hv);
			Theme.card(g, tx, ty - lift, tile, tileH, 8, fill, edge);
			drawGameIcon(g, game, tx + tile / 2, ty - lift + tileH / 2, 8);
			if (hov && !sel) hoverName = game.name();
			clickable(tx, ty, tile, tileH, () -> selectedGame = game);
		}
		y += ((games.size() + perRow - 1) / perRow) * (tileH + tileGap) + 2;
		String shown = hoverName != null ? hoverName : selectedGame.name();
		int textW = w;
		String tagline = selectedGame.tagline();
		if (selectedGame == Games.BATTLESHIP) {
			int tw = 62;
			textW = w - tw - 6;
			drawModeToggle(g, x + w - tw, y + 2, tw, 16);
			if (battleship2v2) tagline = "Two teams of two, 14x14 boards";
		}
		Theme.text(g, font, Theme.fit(font, shown, textW), x + 1, y, hoverName != null ? Theme.TEXT_DIM : Theme.TEXT);
		Theme.text(g, font, Theme.fit(font, tagline, textW), x + 1, y + 11, Theme.TEXT_FAINT);
		hoverName = null;
		y += 22;

		// against the computer: works offline too
		drawAiRow(g, x, y, w);
		y += 22;

		// group lobbies I host or joined
		for (MinigamesState.Lobby l : state.joinedLobbies()) {
			int h = lobbyHeight(l);
			if (y + 18 + h > py + ph - 8) break;
			y += 4;
			String gameLabel = l.game().name().toUpperCase() + (l.game() == Games.BATTLESHIP ? " 2V2" : "");
			Theme.text(g, font, Theme.fit(font, l.mine() ? "YOUR LOBBY  ·  " + gameLabel : "LOBBY  ·  " + l.host().toUpperCase(), w), x, y, Theme.TEXT_FAINT);
			y += 14;
			y += drawLobby(g, l, x, y, w) + 4;
		}

		// incoming invites
		List<MinigamesState.Invite> invites = state.invites();
		if (!invites.isEmpty()) {
			y += 4;
			Theme.text(g, font, "INVITES", x, y, Theme.TEXT_FAINT);
			y += 14;
			for (int i = 0; i < Math.min(2, invites.size()); i++) {
				if (y + 42 > py + ph - 8) break;
				MinigamesState.Invite inv = invites.get(invites.size() - 1 - i);
				float glow = 0.5f + 0.5f * (float) Math.sin(MinigamesClient.now() / 300.0);
				Theme.card(g, x, y, w, 42, 8, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, inv.game().accent(), glow));
				String from = Theme.fit(font, inv.from(), w - 16);
				Theme.text(g, font, from, x + 8, y + 6, Theme.TEXT);
				String what = !inv.group() ? inv.game().name()
						: inv.game() == Games.BATTLESHIP ? "2v2 " + inv.game().name()
						: inv.players().size() + "-player " + inv.game().name();
				Theme.text(g, font, Theme.fit(font, what, Math.max(0, w - 20 - font.width(from))), x + 8 + font.width(from) + 4, y + 6, Theme.TEXT_FAINT);
				if (inv.group() && isHovered(x, y, w, 42)) {
					List<String> others = new ArrayList<>();
					for (String n : inv.players()) {
						if (!n.equalsIgnoreCase(inv.from()) && !n.equalsIgnoreCase(MinigamesState.myName())) others.add(n);
					}
					hoverHint = others.isEmpty() ? null : "Also invited: " + String.join(", ", others);
				}
				int bw = (w - 20) / 2;
				button(g, "accept:" + inv.id(), "Accept", x + 8, y + 20, bw, 16, UiScreen.Style.SUCCESS, true, () -> state.accept(inv));
				button(g, "decline:" + inv.id(), "Decline", x + 12 + bw, y + 20, bw, 16, UiScreen.Style.DANGER, true, () -> state.decline(inv));
				y += 46;
			}
		}

		// running matches
		List<GameSession> sessions = state.sessions();
		if (!sessions.isEmpty()) {
			y += 4;
			Theme.text(g, font, "YOUR MATCHES", x, y, Theme.TEXT_FAINT);
			y += 14;
			for (int i = 0; i < Math.min(2, sessions.size()); i++) {
				GameSession s = sessions.get(sessions.size() - 1 - i);
				if (y + 28 > py + ph - 8) break;
				float hv = hoverAnim("match:" + s.id(), isHovered(x, y, w, 28));
				int edge = s.isMyTurn() ? Theme.GREEN : Theme.SURFACE_EDGE;
				Theme.card(g, x, y, w, 28, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), edge);
				String who = s.spectating() ? "Watching " + String.join(s.players().size() > 2 ? ", " : " vs ", s.players())
						: s.kind() == GameSession.Kind.SOLO ? s.game().name() + "  ·  solo"
						: "vs " + s.opponent();
				Theme.text(g, font, Theme.fit(font, who, w - 16), x + 8, y + 5, s.spectating() ? Theme.AMBER : Theme.TEXT);
				Theme.text(g, font, Theme.fit(font, s.isEnded() ? s.endReason() : s.statusLine(), w - 16), x + 8, y + 16,
						s.isMyTurn() ? Theme.GREEN : Theme.TEXT_DIM);
				clickable(x, y, w, 28, () -> minecraft.gui.setScreen(s.game().screens().apply(s)));
				y += 32;
			}
		}
	}

	/** "Play vs AI" with an Easy / Medium / Hard picker; Blackjack plays solo against the house. */
	private void drawAiRow(GuiGraphicsExtractor g, int x, int y, int w) {
		MinigamesState state = MinigamesClient.state();
		if (selectedGame == Games.UPDRAFT) {
			int best = MinigamesClient.config().updraftBest;
			String label = best > 0 ? "Play  ·  best " + best : "Play Updraft";
			button(g, "updraft", Theme.fit(font, label, w - 12), x, y, w, 16, UiScreen.Style.PRIMARY, true,
					() -> minecraft.gui.setScreen(new UpdraftScreen()));
			return;
		}
		if (selectedGame == Games.SNAKE) {
			int best = SnakeScreen.bestShown();
			String label = best > 0 ? "Play  ·  best " + best : "Play Snake";
			button(g, "snake", Theme.fit(font, label, w - 12), x, y, w, 16, UiScreen.Style.PRIMARY, true,
					() -> minecraft.gui.setScreen(new SnakeScreen()));
			return;
		}
		if (selectedGame == Games.COLORBURST) {
			// the rule you'll use when you host (also switchable in your lobby)
			stackingToggle(g, "stacking", x, y, w);
			return;
		}
		if (selectedGame == Games.BLACKJACK) {
			button(g, "solo", "Play solo vs the house", x, y, w, 16, UiScreen.Style.SECONDARY, true, () -> state.startVsAi(selectedGame, aiLevel));
			return;
		}
		if (!dev.minigames.ai.Bots.supports(selectedGame.id())) return;
		int bw = 56, h = 16;
		int sw = w - bw - 4;
		int seg = (sw - 4) / 3;
		Theme.beginBatch();
		Theme.card(g, x, y, sw, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < 3; i++) {
			int sx = x + 2 + i * seg;
			float hv = hoverAnim("ai:" + i, isHovered(sx, y, seg, h));
			if (i == aiLevel) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(selectedGame.accent(), 0xFF000000, 0.35f));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < 3; i++) {
			int sx = x + 2 + i * seg;
			String label = Theme.fit(font, dev.minigames.ai.Bots.LEVELS[i], seg - 4);
			Theme.textCentered(g, font, label, sx + seg / 2, y + (h - 8) / 2, i == aiLevel ? 0xFFFFFFFF : Theme.TEXT_DIM);
			final int level = i;
			clickable(sx, y, seg, h, () -> aiLevel = level);
		}
		button(g, "vsai", "vs AI", x + w - bw, y, bw, h, UiScreen.Style.PRIMARY, true, () -> state.startVsAi(selectedGame, aiLevel));
		if (selectedGame == Games.BATTLESHIP && battleship2v2 && isHovered(x + w - bw, y, bw, h)) hoverHint = "The computer plays 1v1 Battleship";
	}

	// ----- watch tab -----

	/** Matches running on the relay that can be watched. */
	private void drawWatch(GuiGraphicsExtractor g) {
		MinigamesState state = MinigamesClient.state();
		long now = MinigamesClient.now();
		// refresh every few seconds while the tab is open
		if (now - state.watchAskedAt() > 5000) state.requestGames();
		int x = px + 16, w = pw - 32;
		int y = py + 50;
		Theme.text(g, font, "MATCHES YOU CAN WATCH", x, y + 4, Theme.TEXT_FAINT);
		String ago = state.watchListAt() == 0 ? "" : "updated " + Math.max(0, (now - state.watchListAt()) / 1000) + "s ago";
		int rbw = 58;
		Theme.text(g, font, ago, x + w - rbw - 8 - font.width(ago), y + 4, Theme.TEXT_FAINT);
		button(g, "spec:refresh", "Refresh", x + w - rbw, y, rbw, 16, UiScreen.Style.SECONDARY, true, state::requestGames);

		int listY = y + 22, listH = py + ph - 12 - listY;
		List<MinigamesState.Watchable> rows = new ArrayList<>(state.watchList());
		if (rows.isEmpty()) {
			Theme.card(g, x, listY, w, 54, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, state.watchListAt() == 0 ? "Looking for matches..." : "No matches running right now", x + w / 2, listY + 15, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Games your friends start show up here", x + w / 2, listY + 29, Theme.TEXT_FAINT);
			return;
		}
		int rowH = 30, gap = 4;
		int contentH = rows.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		watchScrollTarget = Math.max(0, Math.min(maxScroll, watchScrollTarget));
		watchScroll = Theme.approach(watchScroll, watchScrollTarget, dt, 20f);
		int rowW = maxScroll > 0 ? w - 8 : w;
		g.enableScissor(x, listY, x + rowW, listY + listH);
		int ry = listY - Math.round(watchScroll);
		for (MinigamesState.Watchable m : rows) {
			if (ry + rowH >= listY && ry <= listY + listH) drawWatchRow(g, m, x, ry, rowW, rowH, listY, listH);
			ry += rowH + gap;
		}
		g.disableScissor();
		if (maxScroll > 0) {
			int thumbH = Math.max(16, Math.round(listH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((listH - thumbH) * (watchScroll / maxScroll));
			Theme.roundRect(g, x + w - 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	private void drawWatchRow(GuiGraphicsExtractor g, MinigamesState.Watchable m, int x, int y, int w, int h, int clipY, int clipH) {
		MinigamesState state = MinigamesClient.state();
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("watch:" + m.id(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), Theme.lerp(Theme.SURFACE_EDGE, m.game().accent(), 0.25f + 0.4f * hv));
		drawGameIcon(g, m.game(), x + 16, y + h / 2, 9);

		boolean watching = state.isWatching(m.id());
		int bw = 56;
		int bx = x + w - bw - 7, by = y + (h - 16) / 2;
		String specs = m.spectators() == 0 ? "" : m.spectators() + " watching";
		int specW = specs.isEmpty() ? 0 : font.width(specs) + 10;
		int textW = bx - (x + 32) - 6 - specW;
		String names = m.players().size() > 2 || m.group() ? String.join(", ", m.players()) : String.join(" vs ", m.players());
		Theme.text(g, font, Theme.fit(font, names, textW), x + 32, y + 6, Theme.TEXT);
		String sub = m.game().name() + (m.game() == Games.BATTLESHIP && m.players().size() > 2 ? " 2v2" : "") + (m.started() ? "" : "  ·  starting");
		Theme.text(g, font, Theme.fit(font, sub, textW), x + 32, y + 17, Theme.TEXT_FAINT);
		if (!specs.isEmpty()) Theme.text(g, font, specs, bx - specW, y + h / 2 - 4, Theme.TEXT_DIM);
		if (!inClip) return;
		String label = watching ? "Open" : "Watch";
		button(g, "spec:watch:" + m.id(), label, bx, by, bw, 16, watching ? UiScreen.Style.SUCCESS : UiScreen.Style.PRIMARY, m.watchable() || watching,
				() -> state.spectate(m.id()));
		if (!m.watchable() && isHovered(bx, by, bw, 16)) hoverHint = "This match can't be watched";
	}

	/** Tiny icon for a game card. */
	private void drawGameIcon(GuiGraphicsExtractor g, MiniGame game, int cx, int cy, int radius) {
		Theme.dot(g, cx, cy, radius, Theme.lerp(Theme.PANEL, game.accent(), 0.25f));
		float k = radius / 9f;
		if (game == Games.TIC_TAC_TOE) {
			Theme.line(g, cx - 4.5f * k, cy - 4.5f * k, cx - 0.5f * k, cy - 0.5f * k, 1, 1.5f, Theme.X_COLOR);
			Theme.line(g, cx - 0.5f * k, cy - 4.5f * k, cx - 4.5f * k, cy - 0.5f * k, 1, 1.5f, Theme.X_COLOR);
			Theme.ring(g, cx + 2.5f * k, cy + 2.5f * k, 2.5f * k, 1, 1.5f, Theme.O_COLOR);
		} else if (game == Games.CONNECT_4) {
			// a 2x2 stack of discs
			int r = Math.max(1, Math.round(2 * k));
			int o = Math.max(2, Math.round(2.5f * k));
			Theme.dot(g, cx - o, cy - o, r, Theme.O_COLOR);
			Theme.dot(g, cx + o, cy - o, r, Theme.X_COLOR);
			Theme.dot(g, cx - o, cy + o, r, Theme.X_COLOR);
			Theme.dot(g, cx + o, cy + o, r, Theme.O_COLOR);
		} else if (game == Games.BATTLESHIP) {
			// a little hull with a hit marker
			int hw = Math.max(6, Math.round(12 * k)), hh = Math.max(3, Math.round(4 * k));
			Theme.roundRect(g, cx - hw / 2, cy - hh / 2 + 1, hw, hh, hh / 2, 0xFF8A93A6);
			Theme.roundRect(g, cx - hw / 4, cy - hh / 2 - Math.max(1, hh / 2), hw / 3, Math.max(2, hh / 2), 1, 0xFF8A93A6);
			Theme.dot(g, cx + hw / 4, cy - 1, Math.max(1, Math.round(1.6f * k)), 0xFFFF5C5C);
		} else if (game == Games.WORDWEAVE) {
			// two small letter tiles, slightly overlapping
			float s = Math.max(7, 9 * k);
			WordweaveScreen.drawTile(g, cx - s * 0.85f, cy - s * 0.7f, s, 'W', false, WordweaveScreen.TILE_EDGE, 1f);
			WordweaveScreen.drawTile(g, cx - s * 0.15f, cy - s * 0.3f, s, 'W', true, WordweaveScreen.TILE_EDGE, 1f);
		} else if (game == Games.CHESS) {
			float s = Math.max(9, 15 * k);
			ChessPieces.draw(g, ChessPosition.KNIGHT, cx - s / 2f, cy - s / 2f, s);
		} else if (game == Games.ROCK_PAPER_SCISSORS) {
			// three tiny "hands" in a triangle, one per choice color
			int r = Math.max(1, Math.round(1.8f * k));
			float d = 3.2f * k;
			Theme.dot(g, cx, Math.round(cy - d), r, RpsScreen.CHOICE_COLORS[0]);
			Theme.dot(g, Math.round(cx - d * 0.87f), Math.round(cy + d * 0.5f), r, RpsScreen.CHOICE_COLORS[1]);
			Theme.dot(g, Math.round(cx + d * 0.87f), Math.round(cy + d * 0.5f), r, RpsScreen.CHOICE_COLORS[2]);
		} else if (game == Games.BLACKJACK) {
			// two small cards, fanned
			int cw = Math.max(5, Math.round(7 * k)), chh = Math.max(7, Math.round(10 * k));
			Theme.beginBatch();
			Theme.card(g, cx - cw + 1, cy - chh / 2 - 1, cw, chh, 2, 0xFFF7F6F1, 0xFFB9BEC8);
			Theme.dot(g, cx - cw / 2 + 1, cy - 1, Math.max(1, Math.round(1.5f * k)), 0xFF1E2128);
			Theme.card(g, cx - 1, cy - chh / 2 + 1, cw, chh, 2, 0xFFF7F6F1, 0xFFB9BEC8);
			Theme.dot(g, cx + cw / 2 - 1, cy + 1, Math.max(1, Math.round(1.5f * k)), 0xFFD63B45);
			Theme.endBatch(g);
		} else if (game == Games.UPDRAFT) {
			UpdraftScreen.drawGlider(g, cx + 0.5f, cy + 0.5f, Math.max(8, 13 * k), -0.25f);
		} else if (game == Games.COLORBURST) {
			// a small dark card with the four-colour burst
			int cw = Math.max(7, Math.round(10 * k)), chh = Math.max(10, Math.round(14 * k));
			Theme.card(g, cx - cw / 2, cy - chh / 2, cw, chh, 2, 0xFF1A1D26, 0xFF5A6172);
			ColorCards.burstGui(g, cx, cy, Math.max(3, 4.2f * k));
		} else if (game == Games.SNAKE) {
			SnakeScreen.drawIcon(g, cx, cy, Math.max(8, Math.round(13 * k)));
		} else {
			Theme.textCentered(g, font, game.name().substring(0, 1), cx, cy - 4, Theme.TEXT);
		}
	}

	private void drawOfflineBody(GuiGraphicsExtractor g, RelayConnection.Status status, int cx) {
		int cy = py + 40 + (ph - 40) / 2;
		if (status == RelayConnection.Status.CONNECTING) {
			// spinner
			float a = (MinigamesClient.now() % 900) / 900f;
			for (int i = 0; i < 8; i++) {
				double ang = 2 * Math.PI * (i / 8.0 + a);
				float fade = 0.2f + 0.8f * (i / 7f);
				Theme.dot(g, cx + (int) Math.round(Math.cos(ang) * 10), cy - 14 + (int) Math.round(Math.sin(ang) * 10), 2,
						Theme.lerp(Theme.PANEL, Theme.ACCENT_HOVER, fade));
			}
			Theme.textCentered(g, font, "Connecting to the relay...", cx, cy + 6, Theme.TEXT_DIM);
			Theme.textCentered(g, font, MinigamesClient.config().relay, cx, cy + 18, Theme.TEXT_FAINT);
			return;
		}
		Theme.dot(g, cx, cy - 18, 12, 0xFF3A1A1F);
		Theme.textCentered(g, font, "!", cx, cy - 22, Theme.RED);
		Theme.textCentered(g, font, "Can't reach the relay", cx, cy, Theme.TEXT);
		String err = MinigamesClient.connection().lastError();
		Theme.textCentered(g, font, Theme.fit(font, err.isEmpty() ? "Retrying shortly" : err, pw - 40), cx, cy + 12, Theme.TEXT_DIM);
		button(g, "retry", "Retry now", cx - 66, cy + 30, 62, 18, UiScreen.Style.PRIMARY, true, MinigamesClient::reconnect);
		button(g, "toSettings", "Settings", cx + 4, cy + 30, 62, 18, UiScreen.Style.SECONDARY, true, () -> openTab(4));
	}

	// ----- header tabs -----

	/** Draws the Play / Scoreboard / Settings segmented control and returns its width. */
	private static final String[] TABS = {"Play", "Watch", "Scoreboard", "Chat", "Settings"};
	private static final int CHAT_TAB = 3;

	private int currentTab() {
		return settings ? 4 : chatTab ? CHAT_TAB : scoreboard ? 2 : watch ? 1 : 0;
	}

	private int drawTabs(GuiGraphicsExtractor g, int x, int y) {
		int h = 16;
		int[] w = new int[TABS.length], sx = new int[TABS.length];
		int total = 4;
		// tighten the tabs when the panel is narrow: leave room for a short status pill on the right
		int textSum = 0;
		for (String s : TABS) textSum += font.width(s);
		int room = px + pw - 6 - (font.width("Connecting") + 24) - 8 - x;
		int pad = Math.max(6, Math.min(16, (room - 4 - textSum) / TABS.length));
		for (int i = 0; i < TABS.length; i++) {
			w[i] = font.width(TABS[i]) + pad;
			sx[i] = x + 2 + (total - 4);
			total += w[i];
		}
		int open = currentTab();
		tabAnim = Theme.approach(tabAnim, open, dt, 16f);

		Theme.card(g, x, y, total, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float[] hv = new float[TABS.length];
		for (int i = 0; i < TABS.length; i++) {
			hv[i] = hoverAnim("tab:" + i, isHovered(sx[i], y, w[i], h));
			// hover glow behind tabs that aren't selected
			if (i != open && hv[i] > 0.01f) Theme.roundRect(g, sx[i], y + 2, w[i], h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv[i]));
		}

		// sliding accent pill, between the two tabs it's travelling between
		int a = Math.max(0, Math.min(TABS.length - 1, (int) Math.floor(tabAnim)));
		int b = Math.min(TABS.length - 1, a + 1);
		float t = tabAnim - a;
		float pillX = sx[a] + (sx[b] - sx[a]) * t;
		float pillW = w[a] + (w[b] - w[a]) * t;
		int pillColor = Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv[open]);
		Theme.roundRect(g, Math.round(pillX), y + 2, Math.round(pillW), h - 4, (h - 4) / 2, pillColor);

		for (int i = 0; i < TABS.length; i++) {
			float near = Theme.clamp(1 - Math.abs(tabAnim - i));
			int c = Theme.lerp(Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv[i]), 0xFFFFFFFF, near);
			Theme.textCentered(g, font, TABS[i], sx[i] + w[i] / 2, y + 4, c);
			final int tab = i;
			clickable(sx[i], y, w[i], h, () -> openTab(tab));
		}
		// unread chat messages: a small badge on the Chat tab
		int unread = MinigamesClient.state().chat().unread();
		if (unread > 0 && open != CHAT_TAB) {
			String n = unread > 99 ? "99+" : String.valueOf(unread);
			int bw = Math.max(9, font.width(n) + 5);
			int bx = sx[CHAT_TAB] + w[CHAT_TAB] - bw + 3, by = y - 4;
			Theme.card(g, bx, by, bw, 9, 4, Theme.RED, 0xFF14161B);
			Theme.textCentered(g, font, n, bx + bw / 2 + 1, by + 1, 0xFFFFFFFF);
		}
		return total;
	}

	private void openTab(int tab) {
		watch = tab == 1;
		scoreboard = tab == 2;
		chatTab = tab == CHAT_TAB;
		setSettings(tab == 4);
		if (chatTab) chatPanel.focusInput();
		if (watch && MinigamesClient.connection().status() == RelayConnection.Status.ONLINE) MinigamesClient.state().requestGames();
	}

	// ----- scoreboard view -----

	private void drawScoreboard(GuiGraphicsExtractor g) {
		int x = px + 16, w = pw - 32;
		int y = py + 50;

		// overall summary card
		Stats.Opponent all = Stats.overall();
		int cardH = 40;
		Theme.card(g, x, y, w, cardH, 10, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, "ALL TIME", x + 12, y + 7, Theme.TEXT_FAINT);
		int nx = x + 12;
		nx = drawBigStat(g, nx, y + 19, all.wins, "W", Theme.GREEN);
		nx = drawBigStat(g, nx + 12, y + 19, all.losses, "L", Theme.RED);
		drawBigStat(g, nx + 12, y + 19, all.draws, "D", Theme.AMBER);

		String pct = all.total() == 0 ? "-" : Math.round(all.winRate() * 100) + "%";
		float big = 1.5f;
		int pctW = Math.round(font.width(pct) * big);
		Theme.textScaled(g, font, pct, x + w - 12 - pctW, y + 9, big, Theme.TEXT);
		String sub = all.total() + (all.total() == 1 ? " game" : " games") + "  ·  win rate";
		Theme.text(g, font, sub, x + w - 12 - font.width(sub), y + 25, Theme.TEXT_FAINT);
		drawRateBar(g, x + 10, y + cardH - 4, w - 20, 2, all);

		// per-opponent list, or the relay's leaderboards
		Theme.text(g, font, boardLeaderboard ? "LEADERBOARD" : "BY OPPONENT", x, y + cardH + 8, Theme.TEXT_FAINT);
		drawBoardToggle(g, x + w, y + cardH + 4);
		int listY = y + cardH + 22, listH = py + ph - 12 - listY;
		if (boardLeaderboard) {
			leaderboardView.draw(g, font, x, listY, w, listH);
			return;
		}
		List<Stats.Opponent> rows = Stats.opponents();
		if (rows.isEmpty()) {
			Theme.card(g, x, listY, w, 54, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.textCentered(g, font, "No games yet.", x + w / 2, listY + 15, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Invite a friend to start your record.", x + w / 2, listY + 29, Theme.TEXT_FAINT);
			return;
		}

		int rowH = 30, gap = 4;
		int contentH = rows.size() * (rowH + gap) - gap;
		float maxScroll = Math.max(0, contentH - listH);
		boardScrollTarget = Math.max(0, Math.min(maxScroll, boardScrollTarget));
		boardScroll = Theme.approach(boardScroll, boardScrollTarget, dt, 20f);
		int rowW = maxScroll > 0 ? w - 8 : w;

		g.enableScissor(x, listY, x + rowW, listY + listH);
		int ry = listY - Math.round(boardScroll);
		for (Stats.Opponent o : rows) {
			if (ry + rowH >= listY && ry <= listY + listH) drawScoreRow(g, o, x, ry, rowW, rowH, listY, listH);
			ry += rowH + gap;
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int thumbH = Math.max(16, Math.round(listH * (listH / (float) contentH)));
			int thumbY = listY + Math.round((listH - thumbH) * (boardScroll / maxScroll));
			Theme.roundRect(g, x + w - 3, thumbY, 3, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** "Opponents | Leaderboard" switch at the right end of the scoreboard's list heading (right edge at x). */
	private void drawBoardToggle(GuiGraphicsExtractor g, int right, int y) {
		String[] labels = {"Opponents", "Leaderboard"};
		int h = 14;
		int[] sw = {font.width(labels[0]) + 14, font.width(labels[1]) + 14};
		int w = sw[0] + sw[1] + 4;
		int x = right - w;
		boardAnim = Theme.approach(boardAnim, boardLeaderboard ? 1 : 0, dt, 16f);
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		float pillX = x + 2 + sw[0] * boardAnim;
		float pillW = sw[0] + (sw[1] - sw[0]) * boardAnim;
		Theme.roundRect(g, Math.round(pillX), y + 2, Math.round(pillW), h - 4, (h - 4) / 2,
				Theme.lerp(Theme.ACCENT, Theme.lerp(LeaderboardView.accent(), 0xFF000000, 0.3f), boardAnim));
		Theme.endBatch(g);
		int sx = x + 2;
		for (int i = 0; i < 2; i++) {
			float near = Theme.clamp(1 - Math.abs(boardAnim - i));
			boolean hov = isHovered(sx, y, sw[i], h);
			Theme.textCentered(g, font, labels[i], sx + sw[i] / 2, y + 3, Theme.lerp(hov ? Theme.TEXT : Theme.TEXT_DIM, 0xFFFFFFFF, near));
			final boolean up = i == 1;
			clickable(sx, y, sw[i], h, () -> {
				boardLeaderboard = up;
				if (!up) leaderboardView.close();
			});
			sx += sw[i];
		}
	}

	/** Draws a large number followed by a small letter, returns the x after it. */
	private int drawBigStat(GuiGraphicsExtractor g, int x, int y, int value, String letter, int color) {
		String n = String.valueOf(value);
		float s = 1.5f;
		Theme.textScaled(g, font, n, x, y - 4, s, color);
		int after = x + Math.round(font.width(n) * s) + 2;
		Theme.text(g, font, letter, after, y, Theme.lerp(color, Theme.TEXT_FAINT, 0.4f));
		return after + font.width(letter);
	}

	/** Thin bar: green share = wins / all games. */
	private void drawRateBar(GuiGraphicsExtractor g, int x, int y, int w, int h, Stats.Opponent o) {
		Theme.roundRect(g, x, y, w, h, h / 2, 0xFF2A2F3A);
		if (o.total() == 0) return;
		int gw = Math.round(w * o.winRate());
		if (gw > 0) Theme.roundRect(g, x, y, gw, h, h / 2, Theme.GREEN);
	}

	private void drawScoreRow(GuiGraphicsExtractor g, Stats.Opponent o, int x, int y, int w, int h, int clipY, int clipH) {
		boolean inClip = mouseY >= clipY && mouseY < clipY + clipH;
		float hv = hoverAnim("score:" + o.name.toLowerCase(), inClip && isHovered(x, y, w, h));
		Theme.card(g, x, y, w, h, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
				Theme.lerp(Theme.SURFACE_EDGE, 0xFF3A4150, hv));

		String name = o.name.isEmpty() ? "?" : o.name;
		int color = AVATAR_COLORS[Math.floorMod(name.toLowerCase().hashCode(), AVATAR_COLORS.length)];
		Theme.dot(g, x + 15, y + h / 2, 9, color);
		Theme.textCentered(g, font, name.substring(0, 1).toUpperCase(), x + 15, y + h / 2 - 4, 0xFFFFFFFF);

		// right side, laid out from the right edge inwards
		String pct = Math.round(o.winRate() * 100) + "%";
		int pctX = x + w - 8 - font.width("100%");
		Theme.text(g, font, pct, x + w - 8 - font.width(pct), y + h / 2 - 4, Theme.TEXT);
		int barW = 46;
		int barX = pctX - 6 - barW;
		drawRateBar(g, barX, y + h / 2 - 1, barW, 3, o);

		int colW = 30;
		int dx = barX - 10 - colW;
		int lx = dx - colW;
		int wx = lx - colW;
		drawCount(g, wx, y, h, o.wins, "W", Theme.GREEN);
		drawCount(g, lx, y, h, o.losses, "L", Theme.RED);
		drawCount(g, dx, y, h, o.draws, "D", Theme.AMBER);

		int nameW = wx - (x + 30) - 6;
		Theme.text(g, font, Theme.fit(font, name, nameW), x + 30, y + 6, Theme.TEXT);
		Theme.text(g, font, Theme.fit(font, subLine(o), nameW), x + 30, y + 17, Theme.TEXT_FAINT);
	}

	/** "2h ago  ·  TTT 3-1  C4 1-0" : last played plus a per-game breakdown. */
	private static String subLine(Stats.Opponent o) {
		StringBuilder sb = new StringBuilder(Stats.ago(o.lastPlayed));
		boolean first = true;
		for (MiniGame game : Games.all()) {
			Stats.Record r = o.games.get(game.id());
			if (r == null || r.wins + r.losses + r.draws == 0) continue;
			sb.append(first ? "  ·  " : "  ");
			first = false;
			sb.append(shortName(game)).append(' ').append(r.wins).append('-').append(r.losses);
			if (r.draws > 0) sb.append('-').append(r.draws);
		}
		return sb.toString();
	}

	private static String shortName(MiniGame game) {
		if (game == Games.TIC_TAC_TOE) return "TTT";
		if (game == Games.CONNECT_4) return "C4";
		if (game == Games.ROCK_PAPER_SCISSORS) return "RPS";
		if (game == Games.BATTLESHIP) return "BS";
		if (game == Games.CHESS) return "CH";
		if (game == Games.WORDWEAVE) return "WW";
		if (game == Games.BLACKJACK) return "BJ";
		if (game == Games.UPDRAFT) return "UD";
		if (game == Games.COLORBURST) return "CB";
		if (game == Games.SNAKE) return "SN";
		return game.name();
	}

	private void drawCount(GuiGraphicsExtractor g, int x, int y, int h, int value, String letter, int color) {
		String n = String.valueOf(value);
		Theme.text(g, font, n, x, y + h / 2 - 4, color);
		Theme.text(g, font, letter, x + font.width(n) + 2, y + h / 2 - 4, Theme.lerp(color, Theme.TEXT_FAINT, 0.5f));
	}

	// ----- settings view -----

	private void drawSettings(GuiGraphicsExtractor g) {
		MinigamesConfig cfg = MinigamesClient.config();
		int colW = settingsColW();

		// left column: relay connection
		int fx = px + 16, fw = colW;
		Theme.text(g, font, "RELAY CONNECTION", fx, py + 52, Theme.TEXT_FAINT);
		Theme.text(g, font, "Address", fx, py + 67, Theme.TEXT_DIM);
		boolean f1 = relayBox.isFocused();
		Theme.card(g, fx, py + 78, fw, 22, 8, Theme.SURFACE, f1 ? Theme.ACCENT : Theme.SURFACE_EDGE);
		clickable(fx, py + 78, fw, 22, () -> focusBox(relayBox));

		Theme.text(g, font, "Key (optional)", fx, py + 107, Theme.TEXT_DIM);
		boolean f2 = keyBox.isFocused();
		Theme.card(g, fx, py + 118, fw, 22, 8, Theme.SURFACE, f2 ? Theme.ACCENT : Theme.SURFACE_EDGE);
		clickable(fx, py + 118, fw, 22, () -> focusBox(keyBox));

		// save right under the boxes; the help text shows when hovering it
		button(g, "save", "Save and connect", fx, py + 146, Math.min(fw, 120), 18, UiScreen.Style.PRIMARY, true, this::saveSettings);
		if (isHovered(fx, py + 146, Math.min(fw, 120), 18)) hoverHint = "Leave the address empty for the default relay. Friends must use the same relay.";

		// updates
		int uy = py + 172;
		uy += drawToggle(g, "updates", "Check for updates at launch", "Looks for new versions on GitHub and asks before installing one.",
				cfg.checkUpdates, fx, uy, fw, 1, true, () -> cfg.checkUpdates = !cfg.checkUpdates);
		String st = "v" + Updater.currentVersion() + ": " + Updater.status();
		// one button: Restart now once downloaded, Update while one is available, otherwise Check now
		Updater.Phase phase = Updater.phase();
		String bl;
		UiScreen.Style bs;
		Runnable act;
		if (phase == Updater.Phase.READY) {
			bl = "Restart now";
			bs = UiScreen.Style.SUCCESS;
			act = Updater::restartNow;
		} else if (phase != Updater.Phase.NONE) {
			bl = "Update";
			bs = UiScreen.Style.PRIMARY;
			act = () -> minecraft.gui.setScreen(new UpdatePromptScreen(this));
		} else {
			bl = "Check now";
			bs = UiScreen.Style.SECONDARY;
			act = Updater::checkNow;
		}
		int cbw = font.width(bl) + 12;
		Theme.text(g, font, Theme.fit(font, st, fw - cbw - 6), fx, uy + 3, Theme.TEXT_FAINT);
		if (font.width(st) > fw - cbw - 6 && isHovered(fx, uy, fw - cbw - 6, 14)) hoverHint = st;
		button(g, "checknow", bl, fx + fw - cbw, uy, cbw, 14, bs, true, act);
		if (phase == Updater.Phase.READY && isHovered(fx + fw - cbw, uy, cbw, 14)) {
			hoverHint = "Minecraft will close. Open it again from your launcher to finish.";
		}
		uy += 20;
		// the two James Modes are either/or: turning one on turns the other off
		uy += drawToggle(g, "james", "James Mode", "Turns the world upside down. Controls stay normal. Just for fun.",
				cfg.jamesMode, fx, uy, fw, 1, true, () -> {
					cfg.jamesMode = !cfg.jamesMode;
					if (cfg.jamesMode) cfg.jamesWorse = false;
				});
		drawToggle(g, "jamesworse", "James Mode but WORSE", "Upside-down world, inverted mouse and flipped movement. Good luck.",
				cfg.jamesWorse, fx, uy, fw, 1, true, () -> {
					cfg.jamesWorse = !cfg.jamesWorse;
					if (cfg.jamesWorse) cfg.jamesMode = false;
				});

		// divider
		int dx = fx + colW + 7;
		g.fill(dx, py + 52, dx + 1, py + ph - 14, Theme.PANEL_EDGE);

		// right column: while a game is open
		int rx = dx + 7, rw = px + pw - 16 - rx;
		Theme.text(g, font, "WHILE A GAME IS OPEN", rx, py + 52, Theme.TEXT_FAINT);
		// one-line descriptions here (the full text shows on hover); the column scrolls, with the chat
		// options below the game ones
		int top = py + 66, bottom = py + ph - 10;
		settingsClipTop = top - 4;
		settingsClipBottom = bottom;
		g.enableScissor(rx - 6, top - 4, rx + rw + 6, bottom);
		int y = top - Math.round(settingsScroll);
		y += drawToggle(g, "move", "Move while playing", "Walk, jump, sneak and sprint with a game open. Some anti-cheats flag this.",
				cfg.moveWhilePlaying, rx, y, rw, 1, true, () -> cfg.moveWhilePlaying = !cfg.moveWhilePlaying);
		y += drawToggle(g, "attack", "Attack and use outside the board", "Left-click outside the panel to swing or mine, right-click to use your item.",
				cfg.attackOutside, rx, y, rw, 1, true, () -> cfg.attackOutside = !cfg.attackOutside);
		y += drawToggle(g, "clear", "See the world clearly", "A lighter backdrop behind game screens.",
				cfg.clearBackdrop, rx, y, rw, 1, true, () -> cfg.clearBackdrop = !cfg.clearBackdrop);
		y += drawToggle(g, "pin", "Pin the game over the world", "Esc leaves a small live view; " + MinigamesClient.focusKeyName() + " opens it.",
				cfg.pinnedOverlay, rx, y, rw, 1, true, () -> cfg.pinnedOverlay = !cfg.pinnedOverlay);
		y += drawToggle(g, "automin", "Minimize after my move", "Off: the board stays open until you press " + MinigamesClient.focusKeyName() + " or Esc.",
				cfg.autoMinimize, rx, y, rw, 1, cfg.pinnedOverlay, () -> cfg.autoMinimize = !cfg.autoMinimize);
		// where and how big the pinned view is
		int half = (rw - 4) / 2;
		String corner = Overlay.CORNERS[Math.floorMod(cfg.pinCorner, Overlay.CORNERS.length)];
		String size = Overlay.SIZES[Math.floorMod(cfg.pinSize, Overlay.SIZES.length)];
		boolean pinRowShown = mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		button(g, "pincorner", Theme.fit(font, corner, half - 10), rx, y, half, 16, UiScreen.Style.SECONDARY, cfg.pinnedOverlay && pinRowShown, () -> {
			cfg.pinCorner = Math.floorMod(cfg.pinCorner + 1, Overlay.CORNERS.length);
			cfg.save();
		});
		button(g, "pinsize", Theme.fit(font, size, half - 10), rx + rw - half, y, half, 16, UiScreen.Style.SECONDARY, cfg.pinnedOverlay && pinRowShown, () -> {
			cfg.pinSize = Math.floorMod(cfg.pinSize + 1, Overlay.SIZES.length);
			cfg.save();
		});
		y += 22;
		if (dev.minigames.TweakerooCompat.PRESENT) {
			y += drawToggle(g, "tweakeroo", "Tweakeroo while playing", "Periodic and hold attack/use keep running with a game open.",
					cfg.tweakerooCompat, rx, y, rw, 1, true, () -> cfg.tweakerooCompat = !cfg.tweakerooCompat);
		}

		y += 6;
		Theme.text(g, font, "CHAT", rx, y, Theme.TEXT_FAINT);
		y += 14;
		y += drawToggle(g, "chatmc", "Show chat messages in Minecraft chat", "Relay chat lines also appear in your Minecraft chat, as [Minigames] Name: text.",
				cfg.chatInMinecraft, rx, y, rw, 1, true, () -> cfg.chatInMinecraft = !cfg.chatInMinecraft);
		y += drawToggle(g, "chatnotify", "Chat notifications", "A pop-up and a sound when a message arrives while the Chat tab isn't open.",
				cfg.chatNotifications, rx, y, rw, 1, true, () -> cfg.chatNotifications = !cfg.chatNotifications);
		y += drawToggle(g, "playgifs", "Play GIFs", "Off: GIFs show their first frame and don't move.",
				cfg.playGifs, rx, y, rw, 1, true, () -> cfg.playGifs = !cfg.playGifs);
		g.disableScissor();
		settingsClipTop = Integer.MIN_VALUE;
		settingsClipBottom = Integer.MAX_VALUE;

		// scroll range and a slim scrollbar
		int contentH = y + Math.round(settingsScroll) - top;
		float maxScroll = Math.max(0, contentH - (bottom - top));
		settingsScrollTarget = Math.max(0, Math.min(maxScroll, settingsScrollTarget));
		settingsScroll = Theme.approach(settingsScroll, settingsScrollTarget, dt, 20f);
		if (maxScroll > 0) {
			int viewH = bottom - top;
			int thumbH = Math.max(16, Math.round(viewH * (viewH / (float) contentH)));
			int thumbY = top + Math.round((viewH - thumbH) * (settingsScroll / maxScroll));
			Theme.roundRect(g, px + pw - 9, thumbY, 2, thumbH, 1, Theme.SURFACE_EDGE);
		}
	}

	/** One on/off row: title, a short description and an animated switch. Returns the row's height. */
	private int drawToggle(GuiGraphicsExtractor g, String key, String title, String desc, boolean on, int x, int y, int w, int maxLines,
			boolean enabled, Runnable flip) {
		int sw = 24, sh = 12;
		int textW = w - sw - 8;
		List<String> lines = Theme.wrap(font, desc, textW, maxLines);
		int h = 12 + lines.size() * 10 + 6;
		boolean hov = enabled && isHovered(x - 4, y - 3, w + 8, h) && mouseY >= settingsClipTop && mouseY < settingsClipBottom;
		float hv = hoverAnim("toghov:" + key, hov);
		float a = Theme.easeOut(hoverAnim("tog:" + key, on && enabled));
		// shortened description: show the whole thing as a tooltip
		if (hov && lines.size() == maxLines && font.width(desc) > textW * maxLines - 4) hoverHint = desc;
		if (hv > 0.01f) Theme.roundRect(g, x - 4, y - 3, w + 8, h, 6, Theme.alpha(Theme.SURFACE_HOVER, hv));

		Theme.text(g, font, Theme.fit(font, title, textW), x, y, enabled ? Theme.TEXT : Theme.TEXT_FAINT);
		int ly = y + 12;
		for (String line : lines) {
			Theme.text(g, font, line, x, ly, enabled ? Theme.TEXT_FAINT : Theme.alpha(Theme.TEXT_FAINT, 0.6f));
			ly += 10;
		}

		// switch: rounded track that fills with the accent, knob slides across
		int tx = x + w - sw, ty = y;
		int off = Theme.lerp(0xFF2A2F3A, 0xFF353B48, hv);
		int track = Theme.lerp(off, Theme.lerp(Theme.ACCENT, Theme.ACCENT_HOVER, hv), a);
		Theme.beginBatch();
		Theme.roundRect(g, tx, ty, sw, sh, sh / 2, track);
		int kr = (sh - 4) / 2;
		int kx = tx + 2 + kr + Math.round((sw - sh) * a);
		Theme.dot(g, kx, ty + sh / 2, kr, Theme.lerp(0xFFB8BECC, 0xFFFFFFFF, a));
		Theme.endBatch(g);

		int cy0 = Math.max(y - 3, settingsClipTop), cy1 = Math.min(y - 3 + h, settingsClipBottom);
		if (enabled && cy1 > cy0) clickable(x - 4, cy0, w + 8, cy1 - cy0, () -> {
			flip.run();
			MinigamesClient.config().save();
		});
		return h + 2;
	}

	private void focusBox(EditBox box) {
		relayBox.setFocused(box == relayBox);
		keyBox.setFocused(box == keyBox);
		setFocused(box);
	}

	private void saveSettings() {
		MinigamesConfig cfg = MinigamesClient.config();
		cfg.relay = relayBox.getValue().trim();
		if (cfg.relay.isEmpty()) cfg.relay = MinigamesConfig.DEFAULT_RELAY;
		cfg.key = keyBox.getValue().trim();
		cfg.save();
		MinigamesClient.LOGGER.info("Minigames: settings saved, relay '{}' -> {}:{}", cfg.relay, cfg.host(), cfg.port());
		MinigamesClient.reconnect();
		if (cfg.isConfigured()) openTab(0);
	}

	@Override
	protected void drawExtras(GuiGraphicsExtractor g) {
		// the leaderboard dropdown's list goes over everything else (it forgets itself on other tabs)
		leaderboardView.drawMenu(g, font);
		if (chatTab && !settings) chatPanel.drawPopups(g);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE && leaderboardView.close()) return true;
		if (chatTab && !settings) {
			if (event.key() == InputConstants.KEY_ESCAPE && chatPanel.closePopup()) return true;
			boolean enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER;
			if (enter && chatPanel.inputFocused()) {
				chatPanel.submit();
				return true;
			}
			if (enter && chatPanel.searchFocused()) {
				chatPanel.searchNow();
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (settings) settingsScrollTarget -= (float) scrollY * 20;
		else if (chatTab) chatPanel.scrolled(mouseX, mouseY, scrollY);
		else if (scoreboard) boardScrollTarget -= (float) scrollY * 20;
		else if (watch) watchScrollTarget -= (float) scrollY * 20;
		else playerScrollTarget -= (float) scrollY * 20;
		return true;
	}
}
