package dev.minigames.ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import dev.minigames.Admin;
import dev.minigames.MinigamesClient;
import dev.minigames.chat.ChatState;
import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The hidden admin panel (only opens once the relay has accepted this player's admin key):
 * players (chips, mute, kick, ban, pranks), live matches, chat clean-up, server switches and the log.
 * A "mod" sees the same panel with only mute, kick, chat delete and announcements enabled.
 */
public final class AdminScreen extends UiScreen {
	private static final String[] TABS = {"Players", "Matches", "Chat", "Server", "Log", "Staff"};
	/** 0 = until "Stop pranks". */
	private static final int[] PRANK_SECONDS = {15, 30, 60, 120, 300, 600, 0};
	private static final int GOLD = 0xFFFFD770;

	/** CI screenshot check only: draw with made-up data. */
	public static boolean preview;

	private static int tab;
	private static String selected = "";
	private static String staffSel = "";
	private static boolean addAsMod = true;
	private EditBox staffBox;
	private static int prankIdx = 1;
	private static int chipsInput = 1000;
	private static int jackpotInput;
	private static int boardIdx;
	private float scroll, scrollTarget;

	private int px, py, pw, ph;
	private EditBox announceBox;

	// the "Any sound" picker (replaces the player actions while it's open)
	private static final float[] PITCHES = {0.5f, 0.75f, 1f, 1.5f, 2f};
	private static boolean soundOpen;
	private static String soundPick = "";
	private static boolean soundBehind = true;
	private static int pitchIdx = 2;
	private static List<String> allSounds;
	private static String startQuery = "";
	private EditBox soundBox;
	private String lastQuery = null;
	private List<String> matches = List.of();

	public AdminScreen() {
		super("Admin");
	}

	private static Admin admin() {
		return MinigamesClient.state().admin();
	}

	@Override
	protected void init() {
		pw = Math.min(520, width - 24);
		ph = Math.min(310, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		announceBox = new EditBox(font, 0, 0, 100, 12, Component.literal("Announcement"));
		announceBox.setMaxLength(160);
		announceBox.setBordered(false);
		announceBox.setTextColor(Theme.TEXT);
		announceBox.visible = announceBox.active = false;
		addRenderableWidget(announceBox);
		soundBox = new EditBox(font, 0, 0, 100, 12, Component.literal("Search sounds"));
		soundBox.setMaxLength(80);
		soundBox.setBordered(false);
		soundBox.setTextColor(Theme.TEXT);
		soundBox.visible = soundBox.active = false;
		soundBox.setValue(startQuery);
		startQuery = "";
		addRenderableWidget(soundBox);
		staffBox = new EditBox(font, 0, 0, 100, 12, Component.literal("Name or UUID"));
		staffBox.setMaxLength(36);
		staffBox.setBordered(false);
		staffBox.setTextColor(Theme.TEXT);
		staffBox.visible = staffBox.active = false;
		addRenderableWidget(staffBox);
	}

	@Override
	public void onClose() {
		dev.minigames.mc.Mc.setScreen(new MenuScreen());
	}

	@Override
	protected void drawContents(Gfx g) {
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);
		Admin a = admin();
		if (!preview) {
			if (!a.isAdmin()) {
				onClose();
				return;
			}
			a.refresh(false);
		}

		// header: title, role, tabs, back
		Theme.textScaled(g, font, "Admin", px + 16, py + 13, 1.5f, Theme.TEXT);
		String role = preview ? "ADMIN" : a.role().toUpperCase();
		int rx = px + 16 + Math.round(font.width("Admin") * 1.5f) + 6;
		Theme.card(g, rx, py + 14, font.width(role) + 10, 12, 6, Theme.lerp(Theme.PANEL, GOLD, 0.25f), GOLD);
		Theme.text(g, font, role, rx + 5, py + 16, GOLD);
		int tx = rx + font.width(role) + 18;
		if (tab == 5 && !full()) tab = 0;
		for (int i = 0; i < TABS.length; i++) {
			if (i == 5 && !full()) continue; // the Staff tab is for admins only
			int w = font.width(TABS[i]) + 14;
			final int idx = i;
			button(g, "tab" + i, TABS[i], tx, py + 12, w, 16, i == tab ? UiScreen.Style.PRIMARY : UiScreen.Style.GHOST, true, () -> {
				tab = idx;
				scroll = scrollTarget = 0;
			});
			tx += w + 3;
		}
		button(g, "back", "Back", px + pw - 16 - 48, py + 12, 48, 16, UiScreen.Style.SECONDARY, true, this::onClose);
		g.fill(px + 1, py + 38, px + pw - 1, py + 39, Theme.PANEL_EDGE);

		announceBox.visible = announceBox.active = tab == 3;
		staffBox.visible = staffBox.active = tab == 5;
		soundBox.visible = soundBox.active = false; // drawSoundPicker shows it
		int top = py + 46, bottom = py + ph - 22;
		switch (tab) {
			case 0 -> drawPlayers(g, top, bottom);
			case 1 -> drawMatches(g, top, bottom);
			case 2 -> drawChat(g, top, bottom);
			case 3 -> drawServer(g, top, bottom);
			case 5 -> drawStaff(g, top, bottom);
			default -> drawLog(g, top, bottom);
		}

		// the relay's answer to the last action
		String res = a.lastResult();
		if (!res.isEmpty()) Theme.text(g, font, Theme.fit(font, res, pw - 32), px + 16, py + ph - 16, a.lastOk() ? Theme.GREEN : Theme.RED);
	}

	private boolean full() {
		return preview || admin().isFullAdmin();
	}

	/** Admins can do everything; a mod only what an admin ticked for them in the Staff tab. */
	private boolean can(String perm) {
		return preview || admin().can(perm);
	}

	// ----- players -----

	private void drawPlayers(Gfx g, int top, int bottom) {
		List<Admin.Player> ps = preview ? previewPlayers() : admin().players();
		int lx = px + 16, lw = Math.max(100, Math.min(150, pw / 4));
		Theme.text(g, font, "ONLINE (" + ps.size() + ")", lx, top, Theme.TEXT_FAINT);
		int y = top + 12;
		Admin.Player sel = null;
		for (Admin.Player p : ps) {
			if (p.name().equalsIgnoreCase(selected)) sel = p;
			if (y + 22 > bottom) continue;
			boolean on = p.name().equalsIgnoreCase(selected);
			float hv = hoverAnim("p:" + p.name(), isHovered(lx, y, lw, 20));
			Theme.card(g, lx, y, lw, 20, 6, on ? Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.3f) : Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
					on ? Theme.ACCENT : Theme.SURFACE_EDGE);
			Theme.dot(g, lx + 9, y + 10, 3, ChatState.nameColor(p.name()));
			String tag = p.mutedUntil() != null ? " (muted)" : !p.role().isEmpty() ? " (" + p.role() + ")" : "";
			Theme.text(g, font, Theme.fit(font, p.name() + tag, lw - 22 - font.width(String.valueOf(p.chips()))), lx + 16, y + 6, p.mutedUntil() != null ? Theme.AMBER : Theme.TEXT);
			String chips = String.valueOf(p.chips());
			Theme.text(g, font, chips, lx + lw - 6 - font.width(chips), y + 6, GOLD);
			final String name = p.name();
			clickable(lx, y, lw, 20, () -> selected = name);
			y += 22;
		}
		if (ps.isEmpty()) Theme.text(g, font, "Nobody online", lx, top + 14, Theme.TEXT_DIM);

		int x = lx + lw + 12, w = px + pw - 16 - x;
		g.fill(x - 6, top, x - 5, bottom, Theme.PANEL_EDGE);
		if (sel == null) {
			Theme.textCentered(g, font, "Pick a player", x + w / 2, top + 40, Theme.TEXT_DIM);
			return;
		}
		Admin a = admin();
		String name = sel.name();
		if (soundOpen) {
			drawSoundPicker(g, x, w, top, bottom, name);
			return;
		}
		Theme.textScaled(g, font, name, x, top, 1.35f, Theme.TEXT);
		String sub = sel.chips() + " chips" + (sel.playing().isEmpty() ? "" : "  ·  playing " + gameNames(sel.playing()));
		Theme.text(g, font, Theme.fit(font, sub, w), x, top + 14, Theme.TEXT_DIM);
		button(g, "profile", "Profile", x + w - 50, top, 50, 14, UiScreen.Style.GHOST, true, () -> ProfileScreen.open(name));
		button(g, "history", "History", x + w - 50 - 4 - 50, top, 50, 14, UiScreen.Style.GHOST, can("chips"), () -> ChipHistoryScreen.open(name));
		y = top + 28;

		// chips
		Theme.text(g, font, "CHIPS", x, y + 3, Theme.TEXT_FAINT);
		int bx = x + 44;
		amountField(g, "chips", bx, y, 58, 14, chipsInput, 10_000_000, can("chips"), v -> chipsInput = v);
		bx += 62;
		int bw = (x + w - bx - 9) / 4;
		button(g, "set", "Set", bx, y, bw, 14, UiScreen.Style.SECONDARY, can("chips"), () -> a.act("chips_set", "name", name, "amount", chipsInput));
		button(g, "give", "Give", bx + bw + 3, y, bw, 14, UiScreen.Style.SUCCESS, can("chips"), () -> a.act("chips_give", "name", name, "amount", chipsInput));
		button(g, "take", "Take", bx + (bw + 3) * 2, y, bw, 14, UiScreen.Style.DANGER, can("chips"), () -> a.act("chips_give", "name", name, "amount", -chipsInput));
		button(g, "reset", armed("reset:" + name) ? "Sure?" : "Reset", bx + (bw + 3) * 3, y, bw, 14, UiScreen.Style.SECONDARY, can("chips"),
				() -> confirmClick("reset:" + name, () -> a.act("wallet_reset", "name", name)));
		y += 22;

		// chat
		Theme.text(g, font, "CHAT", x, y + 3, Theme.TEXT_FAINT);
		bx = x + 44;
		bw = (x + w - bx - 9) / 4;
		boolean muted = sel.mutedUntil() != null;
		button(g, "m10", pick("Mute 10m", "10m", bw), bx, y, bw, 14, UiScreen.Style.SECONDARY, can("chat"), () -> a.act("mute", "name", name, "minutes", 10));
		button(g, "m60", pick("Mute 1h", "1h", bw), bx + bw + 3, y, bw, 14, UiScreen.Style.SECONDARY, can("chat"), () -> a.act("mute", "name", name, "minutes", 60));
		button(g, "mall", pick("Mute", "Mute", bw), bx + (bw + 3) * 2, y, bw, 14, UiScreen.Style.SECONDARY, can("chat"), () -> a.act("mute", "name", name, "minutes", 0));
		button(g, "unmute", pick("Unmute", "Un", bw), bx + (bw + 3) * 3, y, bw, 14, UiScreen.Style.SUCCESS, muted && can("chat"), () -> a.act("unmute", "name", name));
		y += 22;

		// access
		Theme.text(g, font, "ACCESS", x, y + 3, Theme.TEXT_FAINT);
		bw = (x + w - bx - 9) / 4;
		button(g, "kick", armed("kick:" + name) ? "Sure?" : "Kick", bx, y, bw, 14, UiScreen.Style.DANGER, can("kick"),
				() -> confirmClick("kick:" + name, () -> a.act("kick", "name", name)));
		button(g, "ban1", armed("ban1:" + name) ? "Sure?" : pick("Ban 1 day", "Ban 1d", bw), bx + bw + 3, y, bw, 14, UiScreen.Style.DANGER, can("ban"),
				() -> confirmClick("ban1:" + name, () -> a.act("ban", "name", name, "minutes", 1440)));
		button(g, "banall", armed("banall:" + name) ? "Sure?" : pick("Ban for good", "Ban", bw), bx + (bw + 3) * 2, y, bw, 14, UiScreen.Style.DANGER, can("ban"),
				() -> confirmClick("banall:" + name, () -> a.act("ban", "name", name, "minutes", 0)));
		button(g, "lbrm", armed("lbrm:" + name) ? "Sure?" : pick("Wipe scores", "Wipe", bw), bx + (bw + 3) * 3, y, bw, 14, UiScreen.Style.DANGER, can("scores"),
				() -> confirmClick("lbrm:" + name, () -> a.act("board_remove", "name", name)));
		y += 22;

		// pranks
		Theme.text(g, font, "PRANKS", x, y + 3, Theme.TEXT_FAINT);
		int secs = PRANK_SECONDS[prankIdx];
		button(g, "secs", secs == 0 ? "\u221E" : secs >= 60 ? secs / 60 + "m" : secs + "s", bx, y, 30, 14, UiScreen.Style.SECONDARY, can("pranks"),
				() -> prankIdx = (prankIdx + 1) % PRANK_SECONDS.length);
		int px2 = bx + 33;
		bw = (x + w - px2 - 6) / 3;
		button(g, "pj", pick("James Mode", "James", bw), px2, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"), () -> prank(a, name, "james", secs));
		button(g, "pjw", pick("...but WORSE", "WORSE", bw), px2 + bw + 3, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"),
				() -> prank(a, name, "james_worse", secs));
		button(g, "phb", "Herobrine", px2 + (bw + 3) * 2, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"),
				() -> prank(a, name, "herobrine", secs));
		y += 17;
		bw = (x + w - bx - 9) / 4;
		button(g, "pd", pick("Dinnerbone", "Flip mobs", bw), bx, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"),
				() -> prank(a, name, "dinnerbone", secs));
		button(g, "ph", pick("Hotbar shuffle", "Hotbar", bw), bx + bw + 3, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"),
				() -> prank(a, name, "hotbar", secs));
		button(g, "pp", pick("Potato mode", "Potato", bw), bx + (bw + 3) * 2, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"),
				() -> prank(a, name, "potato", secs));
		button(g, "pto", armed("pto:" + name) ? "Sure?" : "Time out", bx + (bw + 3) * 3, y, bw, 14, UiScreen.Style.DANGER, can("pranks"),
				() -> confirmClick("pto:" + name, () -> a.act("prank", "name", name, "effect", "timeout")));
		y += 17;
		bw = (x + w - bx - 9) / 4;
		button(g, "pn", pick("Fake jackpot", "Jackpot", bw), bx, y, bw, 14, UiScreen.Style.SECONDARY, can("pranks"),
				() -> a.act("prank", "name", name, "effect", "notice", "title", "JACKPOT!", "text", "You won 1,000,000 chips"));
		button(g, "ps", pick("Spooky sound", "Spooky", bw), bx + bw + 3, y, bw, 14, UiScreen.Style.SECONDARY, can("pranks"), () -> a.act("prank", "name", name, "effect", "sound"));
		button(g, "pany", pick("Any sound...", "Sound...", bw), bx + (bw + 3) * 2, y, bw, 14, UiScreen.Style.SECONDARY, can("pranks"), () -> {
			soundOpen = true;
			scroll = scrollTarget = 0;
		});
		button(g, "pstop", pick("Stop pranks", "Stop", bw), bx + (bw + 3) * 3, y, bw, 14, UiScreen.Style.SECONDARY, can("pranks"), () -> a.act("prank", "name", name, "effect", "stop"));
		y += 17;
		button(g, "pjs", "Jumpscare", bx, y, bw, 14, UiScreen.Style.PRIMARY, can("pranks"), () -> a.act("prank", "name", name, "effect", "jumpscare"));
		int allW = x + w - (bx + bw + 3);
		button(g, "pall", pick("Prank all (everything but Time out)", "Prank all", allW), bx + bw + 3, y, allW, 14, UiScreen.Style.DANGER, can("pranks"),
				() -> prank(a, name, "all", secs));
		y += 22;
		if (y + 10 <= bottom) Theme.text(g, font, Theme.fit(font, secs == 0 ? "\u221E keeps pranks on until you press Stop." : "Pranks switch off by themselves, or with Stop.", w), x, y, Theme.TEXT_FAINT);
	}

	/** Search every sound this game knows, pick one, and play it to the player (or try it yourself first). */
	private void drawSoundPicker(Gfx g, int x, int w, int top, int bottom, String name) {
		Admin a = admin();
		if (allSounds == null) allSounds = dev.minigames.mc.Mc.soundIds();
		Theme.text(g, font, Theme.fit(font, "PLAY A SOUND TO " + name.toUpperCase(), w - 56), x, top + 3, Theme.TEXT_FAINT);
		button(g, "sback", "Back", x + w - 50, top, 50, 14, UiScreen.Style.SECONDARY, true, () -> soundOpen = false);

		// search box
		int y = top + 18;
		Theme.card(g, x, y, w, 16, 6, Theme.PANEL, soundBox.isFocused() ? Theme.ACCENT : Theme.SURFACE_EDGE);
		soundBox.visible = soundBox.active = true;
		soundBox.setX(x + 6);
		soundBox.setY(y + 4);
		soundBox.setWidth(w - 12);
		if (soundBox.getValue().isEmpty() && !soundBox.isFocused()) Theme.text(g, font, "Search, e.g. creeper, door, villager...", x + 6, y + 4, Theme.TEXT_FAINT);
		clickable(x, y, w, 16, () -> {
			soundBox.setFocused(true);
			setFocused(soundBox);
		});
		String q = soundBox.getValue().trim().toLowerCase();
		if (!q.equals(lastQuery)) {
			lastQuery = q;
			List<String> out = new ArrayList<>();
			String[] words = q.split("\\s+");
			for (String id : allSounds) {
				boolean hit = true;
				for (String word : words) if (!word.isEmpty() && !id.contains(word)) hit = false;
				if (hit) out.add(id);
			}
			matches = out;
			scroll = scrollTarget = 0;
		}

		// controls at the bottom
		int cy = bottom - 16;
		int bw = (w - 9) / 4;
		button(g, "swhere", soundBehind ? pick("Behind them", "Behind", bw) : pick("In their head", "In head", bw), x, cy, bw, 14, UiScreen.Style.SECONDARY, true,
				() -> soundBehind = !soundBehind);
		button(g, "spitch", "Pitch " + trimPitch(PITCHES[pitchIdx]), x + bw + 3, cy, bw, 14, UiScreen.Style.SECONDARY, true,
				() -> pitchIdx = (pitchIdx + 1) % PITCHES.length);
		boolean has = !soundPick.isEmpty();
		button(g, "stry", pick("Try it", "Try", bw), x + (bw + 3) * 2, cy, bw, 14, UiScreen.Style.SECONDARY, has,
				() -> dev.minigames.mc.Mc.playSoundId(soundPick, PITCHES[pitchIdx], false));
		button(g, "splay", pick("Play to them", "Play", bw), x + (bw + 3) * 3, cy, bw, 14, UiScreen.Style.PRIMARY, has && can("pranks"),
				() -> a.act("prank", "name", name, "effect", "sound", "sound", soundPick, "behind", soundBehind, "pitch", PITCHES[pitchIdx]));

		// results
		int listTop = y + 20, listBottom = cy - 18;
		String shown = has ? "Picked: " + soundPick : matches.size() + " sounds";
		Theme.text(g, font, Theme.fit(font, shown, w), x, cy - 12, has ? GOLD : Theme.TEXT_FAINT);
		int rowH = 12;
		float maxScroll = Math.max(0, matches.size() * rowH - (listBottom - listTop));
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = Theme.approach(scroll, scrollTarget, dt, 20f);
		g.enableScissor(x, listTop, x + w, listBottom);
		int first = Math.max(0, (int) (scroll / rowH));
		for (int i = first; i < matches.size(); i++) {
			int ry = listTop + i * rowH - Math.round(scroll);
			if (ry > listBottom) break;
			String id = matches.get(i);
			boolean on = id.equals(soundPick);
			boolean hov = isHovered(x, ry, w, rowH) && mouseIn(listTop, listBottom);
			if (on || hov) g.fill(x, ry, x + w, ry + rowH, on ? Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.35f) : Theme.SURFACE_HOVER);
			String label = id.startsWith("minecraft:") ? id.substring(10) : id;
			Theme.text(g, font, Theme.fit(font, label, w - 8), x + 4, ry + 2, on ? Theme.TEXT : Theme.TEXT_DIM);
			if (mouseIn(listTop, listBottom)) clickable(x, ry, w, rowH, () -> soundPick = id);
		}
		g.disableScissor();
		if (matches.isEmpty()) Theme.text(g, font, "No sounds match", x + 4, listTop + 4, Theme.TEXT_DIM);
	}

	private boolean mouseIn(int top, int bottom) {
		return mouseY >= top && mouseY < bottom;
	}

	private static String trimPitch(float p) {
		return p == (int) p ? String.valueOf((int) p) : String.valueOf(p);
	}

	/** The long label when it fits the button, otherwise the short one. */
	/** Sends a timed prank; 0 seconds means it stays on until "Stop pranks". */
	private static void prank(Admin a, String name, String effect, int secs) {
		if (secs == 0) a.act("prank", "name", name, "effect", effect, "forever", true);
		else a.act("prank", "name", name, "effect", effect, "seconds", secs);
	}

	private String pick(String longLabel, String shortLabel, int bw) {
		return font.width(longLabel) + 8 <= bw ? longLabel : shortLabel;
	}

	private static String gameNames(List<String> ids) {
		List<String> out = new ArrayList<>();
		for (String id : ids) {
			MiniGame g = Games.byId(id);
			out.add(g != null ? g.name() : id);
		}
		return String.join(", ", out);
	}

	// ----- matches -----

	// ----- Staff: add admins and mods by name or UUID, and pick what each mod may do -----

	private void drawStaff(Gfx g, int top, int bottom) {
		Admin a = admin();
		int lx = px + 16, lw = Math.min(210, (pw - 44) / 2);
		int x = lx + lw + 12, w = px + pw - 16 - x;
		g.fill(x - 6, top, x - 5, bottom, Theme.PANEL_EDGE);

		// left: add someone
		Theme.text(g, font, "ADD STAFF", lx, top, Theme.TEXT_FAINT);
		int y = top + 11;
		Theme.card(g, lx, y, lw, 16, 6, Theme.PANEL, staffBox.isFocused() ? Theme.ACCENT : Theme.SURFACE_EDGE);
		staffBox.setX(lx + 6);
		staffBox.setY(y + 4);
		staffBox.setWidth(lw - 12);
		staffBox.setTextColor(Theme.TEXT);
		if (staffBox.getValue().isEmpty() && !staffBox.isFocused()) Theme.text(g, font, "Minecraft name or UUID", lx + 6, y + 4, Theme.TEXT_FAINT);
		clickable(lx, y, lw, 16, () -> {
			staffBox.setFocused(true);
			setFocused(staffBox);
		});
		y += 20;
		int hw = (lw - 3) / 2;
		button(g, "asadmin", "Admin", lx, y, hw, 14, addAsMod ? UiScreen.Style.SECONDARY : UiScreen.Style.PRIMARY, true, () -> addAsMod = false);
		button(g, "asmod", "Mod", lx + hw + 3, y, hw, 14, addAsMod ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, true, () -> addAsMod = true);
		y += 18;
		String typed = staffBox.getValue().trim();
		boolean isUuid = typed.replace("-", "").matches("[0-9a-fA-F]{32}");
		button(g, "staffadd", "Add " + (addAsMod ? "mod" : "admin"), lx, y, lw, 16, UiScreen.Style.SUCCESS, !typed.isEmpty(), () -> {
			if (isUuid) a.act("staff_add", "uuid", typed, "role", addAsMod ? "mod" : "admin");
			else a.act("staff_add", "name", typed, "role", addAsMod ? "mod" : "admin");
			staffBox.setValue("");
		});
		y += 24;
		Admin.NewKey nk = preview ? new Admin.NewKey("", "Steve", "kX3v9QpL2mNa", true) : a.newKey();
		if (nk != null) {
			Theme.card(g, lx, y, lw, 52, 6, Theme.SURFACE, GOLD);
			Theme.text(g, font, Theme.fit(font, "Key for " + nk.who(), lw - 12), lx + 6, y + 5, Theme.TEXT_DIM);
			Theme.text(g, font, nk.key(), lx + 6, y + 17, GOLD);
			String how = nk.delivered() ? "Sent to their game. They're signed in." : "They get it the next time they join.";
			Theme.text(g, font, Theme.fit(font, how, lw - 12), lx + 6, y + 29, Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, "Or they type /mgadmin login KEY in Chat.", lw - 12), lx + 6, y + 39, Theme.TEXT_FAINT);
			y += 58;
		}
		if (y + 20 <= bottom) {
			Theme.text(g, font, Theme.fit(font, "Admins can do everything.", lw), lx, y, Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, "Pick what each mod can do on the right.", lw), lx, y + 10, Theme.TEXT_FAINT);
		}

		// right: everyone with a role
		Theme.text(g, font, "STAFF", x, top, Theme.TEXT_FAINT);
		y = top + 11;
		List<Admin.Owner> owners = preview ? List.of(new Admin.Owner("Hades", "admin")) : a.owners();
		List<Admin.Staff> staff = preview
				? List.of(new Admin.Staff("s1", "Mira", "", "mod", List.of("chat", "kick", "pranks"), "Hades", true, true),
						new Admin.Staff("s2", "", "1234567890abcdef1234567890abcdef", "admin", List.of(), "Hades", false, false))
				: a.staff();
		if (staffSel.isEmpty() && preview) staffSel = "s1";
		for (Admin.Owner o : owners) {
			if (y + 16 > bottom) break;
			Theme.card(g, x, y, w, 14, 5, Theme.SURFACE, Theme.SURFACE_EDGE);
			Theme.text(g, font, Theme.fit(font, (o.name().isEmpty() ? "(any name)" : o.name()), w - 80), x + 6, y + 3, Theme.TEXT);
			String tag = o.role() + " · config";
			Theme.text(g, font, tag, x + w - 6 - font.width(tag), y + 3, Theme.TEXT_FAINT);
			y += 16;
		}
		Admin.Staff sel = null;
		for (Admin.Staff st : staff) {
			if (st.id().equals(staffSel)) sel = st;
			if (y + 16 > bottom) continue;
			boolean on = st.id().equals(staffSel);
			float hv = hoverAnim("st:" + st.id(), isHovered(x, y, w, 14));
			Theme.card(g, x, y, w, 14, 5, on ? Theme.lerp(Theme.SURFACE, Theme.ACCENT, 0.3f) : Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv),
					on ? Theme.ACCENT : Theme.SURFACE_EDGE);
			Theme.dot(g, x + 8, y + 7, 3, st.online() ? Theme.GREEN : Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, st.label(), w - 100), x + 15, y + 3, Theme.TEXT);
			String tag = st.role() + (st.delivered() ? "" : " · waiting");
			Theme.text(g, font, tag, x + w - 6 - font.width(tag), y + 3, st.role().equals("admin") ? GOLD : Theme.TEXT_DIM);
			final String id = st.id();
			clickable(x, y, w, 14, () -> staffSel = id);
			y += 16;
		}
		if (owners.isEmpty() && staff.isEmpty()) Theme.text(g, font, "Nobody yet", x, y + 2, Theme.TEXT_DIM);
		if (sel == null) return;

		// the picked one: role, a mod's permissions, remove
		y += 6;
		if (y + 60 > bottom) y = bottom - 60;
		final Admin.Staff s = sel;
		Theme.text(g, font, Theme.fit(font, s.label() + (s.uuid().isEmpty() ? "" : "  " + s.uuid().substring(0, 8)), w - 70), x, y + 3, Theme.TEXT);
		String rk = "strm:" + s.id();
		button(g, rk, armed(rk) ? "Sure?" : "Remove", x + w - 60, y, 60, 14, UiScreen.Style.DANGER, true,
				() -> confirmClick(rk, () -> a.act("staff_remove", "id", s.id())));
		y += 17;
		int rw = (w - 3) / 2;
		button(g, "stadm", "Admin", x, y, rw, 14, s.role().equals("admin") ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, true,
				() -> a.act("staff_update", "id", s.id(), "role", "admin"));
		button(g, "stmod", "Mod", x + rw + 3, y, rw, 14, s.role().equals("mod") ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, true,
				() -> a.act("staff_update", "id", s.id(), "role", "mod"));
		y += 18;
		if (!s.role().equals("mod")) return;
		for (int i = 0; i < Admin.PERMS.length; i++) {
			String perm = Admin.PERMS[i][0];
			boolean has = s.perms().contains(perm);
			int bx = x + (i % 2) * (rw + 3), by = y + (i / 2) * 16;
			if (by + 14 > bottom) break;
			button(g, "perm:" + perm, Theme.fit(font, (has ? "\u2714 " : "") + Admin.PERMS[i][1], rw - 8), bx, by, rw, 14,
					has ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY, true, () -> {
						List<String> next = new java.util.ArrayList<>(s.perms());
						if (has) next.remove(perm);
						else next.add(perm);
						com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
						for (String p : next) arr.add(p);
						a.actJson("staff_update", "id", s.id(), "perms", arr);
					});
		}
	}

	private void drawMatches(Gfx g, int top, int bottom) {
		List<Admin.Match> ms = preview ? List.of(new Admin.Match("a", "chess", List.of("Steve", "Mira"), 500, 320, false),
				new Admin.Match("b", "connect4", List.of("Alex", "Computer"), 0, 45, true)) : admin().matches();
		int x = px + 16, w = pw - 32;
		Theme.text(g, font, "LIVE MATCHES (" + ms.size() + ")", x, top, Theme.TEXT_FAINT);
		int y = top + 12;
		if (ms.isEmpty()) Theme.text(g, font, "No matches running", x, y + 4, Theme.TEXT_DIM);
		for (Admin.Match m : ms) {
			if (y + 24 > bottom) break;
			Theme.card(g, x, y, w, 24, 6, Theme.SURFACE, Theme.SURFACE_EDGE);
			MiniGame game = Games.byId(m.game());
			Theme.text(g, font, Theme.fit(font, String.join(" vs ", m.players()), w / 2), x + 8, y + 4, Theme.TEXT);
			String sub = (game != null ? game.name() : m.game()) + "  ·  " + age(m.ageSeconds()) + (m.vsAi() ? "  ·  vs computer" : "");
			Theme.text(g, font, Theme.fit(font, sub, w / 2), x + 8, y + 14, Theme.TEXT_FAINT);
			if (m.pot() > 0) {
				String pot = "Pot " + m.pot();
				Theme.text(g, font, pot, x + w - 100 - font.width(pot), y + 8, GOLD);
			}
			String key = "end:" + m.id();
			String label = armed(key) ? "Sure?" : m.pot() > 0 ? "End + refund" : "End";
			button(g, key, label, x + w - 92, y + 5, 86, 14, UiScreen.Style.DANGER, can("matches"), () -> confirmClick(key, () -> admin().act("match_end", "id", m.id())));
			y += 27;
		}
	}

	private static String age(int seconds) {
		return seconds < 60 ? seconds + "s" : seconds < 3600 ? seconds / 60 + "m" : seconds / 3600 + "h";
	}

	// ----- chat -----

	private void drawChat(Gfx g, int top, int bottom) {
		int x = px + 16, w = pw - 32;
		Theme.text(g, font, "RECENT CHAT", x, top, Theme.TEXT_FAINT);
		List<ChatState.Msg> all = new ArrayList<>();
		for (ChatState.Msg m : MinigamesClient.state().chat().messages()) {
			if (!m.system() && (m.to() == null || m.to().isEmpty()) && m.id() != null && !m.id().isEmpty()) all.add(m);
		}
		int rowH = 16;
		int fit = Math.max(1, (bottom - top - 12) / rowH);
		int y = top + 12;
		if (all.isEmpty()) Theme.text(g, font, "No messages", x, y + 4, Theme.TEXT_DIM);
		for (int i = Math.max(0, all.size() - fit); i < all.size(); i++) {
			ChatState.Msg m = all.get(i);
			String text = m.text() != null && !m.text().isEmpty() ? m.text() : m.gif() != null ? "[GIF]" : "[item]";
			Theme.text(g, font, m.from(), x, y + 4, ChatState.nameColor(m.from()));
			int tx = x + font.width(m.from()) + 6;
			Theme.text(g, font, Theme.fit(font, text, x + w - 60 - tx), tx, y + 4, Theme.TEXT_DIM);
			button(g, "del:" + m.id(), "Delete", x + w - 52, y + 1, 52, 13, UiScreen.Style.GHOST, can("chat"), () -> admin().act("chat_delete", "id", m.id()));
			y += rowH;
		}
	}

	// ----- server -----

	private void drawServer(Gfx g, int top, int bottom) {
		Admin a = admin();
		int x = px + 16, w = pw - 32;
		// announcement
		Theme.text(g, font, "ANNOUNCEMENT (a pop-up for everyone online)", x, top, Theme.TEXT_FAINT);
		int y = top + 11;
		int boxW = w - 64;
		Theme.card(g, x, y, boxW, 16, 6, Theme.PANEL, announceBox.isFocused() ? Theme.ACCENT : Theme.SURFACE_EDGE);
		announceBox.setX(x + 6);
		announceBox.setY(y + 4);
		announceBox.setWidth(boxW - 12);
		announceBox.setTextColor(Theme.TEXT);
		if (announceBox.getValue().isEmpty() && !announceBox.isFocused()) Theme.text(g, font, "Type a message...", x + 6, y + 4, Theme.TEXT_FAINT);
		clickable(x, y, boxW, 16, () -> {
			announceBox.setFocused(true);
			setFocused(announceBox);
		});
		button(g, "announce", "Send", x + w - 58, y, 58, 16, UiScreen.Style.PRIMARY, can("chat") && !announceBox.getValue().isBlank(), () -> {
			a.act("announce", "text", announceBox.getValue());
			announceBox.setValue("");
		});
		y += 24;

		// games on and off
		Theme.text(g, font, "GAMES (click to switch off or on)", x, y, Theme.TEXT_FAINT);
		y += 11;
		List<MiniGame> games = Games.all();
		int cols = 4, cw = (w - (cols - 1) * 3) / cols;
		for (int i = 0; i < games.size(); i++) {
			MiniGame gm = games.get(i);
			int cx = x + (i % cols) * (cw + 3), cy = y + (i / cols) * 16;
			boolean off = (preview ? List.of("holdem") : a.disabled()).contains(gm.id());
			button(g, "game:" + gm.id(), Theme.fit(font, (off ? "OFF  " : "") + gm.name(), cw - 8), cx, cy, cw, 14,
					off ? UiScreen.Style.DANGER : UiScreen.Style.SECONDARY, can("games"), () -> a.act("game_toggle", "game", gm.id(), "off", !off));
		}
		y += ((games.size() + cols - 1) / cols) * 16 + 6;

		// jackpot and a leaderboard reset
		int half = (w - 10) / 2;
		Theme.text(g, font, "SLOTS JACKPOT", x, y + 3, Theme.TEXT_FAINT);
		if (jackpotInput == 0) jackpotInput = preview ? 4210 : a.jackpot();
		int jx = x + font.width("SLOTS JACKPOT") + 6;
		amountField(g, "jackpot", jx, y, 60, 14, jackpotInput, 10_000_000, can("chips"), v -> jackpotInput = v);
		button(g, "jset", "Set", jx + 64, y, 34, 14, UiScreen.Style.SECONDARY, can("chips"), () -> a.act("jackpot_set", "amount", jackpotInput));
		List<String> boards = new ArrayList<>();
		for (String b : preview ? List.of("updraft", "snake", "wins_chess") : a.boards()) {
			if (!b.startsWith("plays_") && !b.equals("casino")) boards.add(b);
		}
		int bx = x + half + 10;
		Theme.text(g, font, "RESET BOARD", bx, y + 3, Theme.TEXT_FAINT);
		if (!boards.isEmpty()) {
			boardIdx = Math.floorMod(boardIdx, boards.size());
			String board = boards.get(boardIdx);
			int sx = bx + font.width("RESET BOARD") + 6, sw = x + w - sx - 52;
			button(g, "board", Theme.fit(font, board, sw - 8), sx, y, sw, 14, UiScreen.Style.GHOST, can("scores"), () -> boardIdx++);
			String key = "breset:" + board;
			button(g, key, armed(key) ? "Sure?" : "Reset", x + w - 48, y, 48, 14, UiScreen.Style.DANGER, can("scores"),
					() -> confirmClick(key, () -> a.act("board_reset", "board", board)));
		}
		y += 22;

		// bans and mutes
		List<Admin.Mark> bans = preview ? List.of(new Admin.Mark("Griefer42", 0, "cheating")) : a.bans();
		List<Admin.Mark> mutes = preview ? List.of() : a.mutes();
		Theme.text(g, font, "BANNED (" + bans.size() + ")", x, y, Theme.TEXT_FAINT);
		Theme.text(g, font, "MUTED (" + mutes.size() + ")", bx, y, Theme.TEXT_FAINT);
		int by = y + 11;
		for (Admin.Mark b : bans) {
			if (by + 14 > bottom) break;
			Theme.text(g, font, Theme.fit(font, b.name() + "  " + untilText(b.until()) + (b.reason().isEmpty() ? "" : "  · " + b.reason()), half - 56), x, by + 3, Theme.TEXT_DIM);
			button(g, "unban:" + b.name(), "Unban", x + half - 50, by, 50, 13, UiScreen.Style.SUCCESS, can("ban"), () -> a.act("unban", "name", b.name()));
			by += 15;
		}
		by = y + 11;
		for (Admin.Mark m : mutes) {
			if (by + 14 > bottom) break;
			Theme.text(g, font, Theme.fit(font, m.name() + "  " + untilText(m.until()), half - 56), bx, by + 3, Theme.TEXT_DIM);
			button(g, "unmute:" + m.name(), "Unmute", x + w - 50, by, 50, 13, UiScreen.Style.SUCCESS, can("chat"), () -> a.act("unmute", "name", m.name()));
			by += 15;
		}
	}

	private static String untilText(long until) {
		if (until <= 0) return "for good";
		long mins = Math.max(1, (until - System.currentTimeMillis()) / 60000);
		return mins < 120 ? mins + "m left" : mins < 2880 ? mins / 60 + "h left" : mins / 1440 + "d left";
	}

	// ----- log -----

	private void drawLog(Gfx g, int top, int bottom) {
		int x = px + 16, w = pw - 32;
		Theme.text(g, font, "ADMIN LOG (newest first)", x, top, Theme.TEXT_FAINT);
		List<Admin.LogEntry> log = preview ? List.of(new Admin.LogEntry(System.currentTimeMillis(), "Hades", "pranked", "Steve", "james, 30s"),
				new Admin.LogEntry(System.currentTimeMillis() - 60000, "Hades", "gave chips", "Mira", "1000 -> 6000")) : admin().log();
		int rowH = 11;
		int listTop = top + 12, viewH = bottom - listTop;
		float maxScroll = Math.max(0, log.size() * rowH - viewH);
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = Theme.approach(scroll, scrollTarget, dt, 20f);
		g.enableScissor(x, listTop, x + w, bottom);
		SimpleDateFormat fmt = new SimpleDateFormat("MMM d HH:mm");
		int y = listTop - Math.round(scroll);
		for (int i = log.size() - 1; i >= 0; i--) {
			Admin.LogEntry e = log.get(i);
			if (y + rowH >= listTop && y <= bottom) {
				String when = fmt.format(new Date(e.at()));
				Theme.text(g, font, when, x, y, Theme.TEXT_FAINT);
				int tx = x + 70;
				Theme.text(g, font, e.by(), tx, y, ChatState.nameColor(e.by()));
				tx += font.width(e.by()) + 5;
				String rest = e.act() + (e.target().isEmpty() ? "" : " " + e.target()) + (e.detail().isEmpty() ? "" : "  · " + e.detail());
				Theme.text(g, font, Theme.fit(font, rest, x + w - tx), tx, y, Theme.TEXT_DIM);
			}
			y += rowH;
		}
		g.disableScissor();
		if (log.isEmpty()) Theme.text(g, font, "Nothing yet", x, listTop + 4, Theme.TEXT_DIM);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scrollTarget -= (float) scrollY * 20;
		return true;
	}

	// ----- screenshot check -----

	private static List<Admin.Player> previewPlayers() {
		return List.of(new Admin.Player("Alex", 3330, null, List.of(), ""), new Admin.Player("Mira", 8920, null, List.of("chess"), "mod"),
				new Admin.Player("Steve", 6105, 0L, List.of("chess"), ""));
	}

	/** For the screenshot check: show a tab with a player picked. */
	public static void previewTab(int t, String player) {
		preview = true;
		tab = t;
		selected = player;
		soundOpen = false;
	}

	/** For the screenshot check: the sound picker with a search typed in. */
	public static void previewSound(String query, String pick) {
		previewTab(0, "Steve");
		soundOpen = true;
		soundPick = pick;
		startQuery = query;
	}
}
