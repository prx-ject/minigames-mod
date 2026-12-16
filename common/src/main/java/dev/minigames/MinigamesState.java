package dev.minigames;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.game.GameSession;
import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.net.RelayConnection;
import dev.minigames.ui.GameScreenBase;
import dev.minigames.ui.MenuScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Everything the menu shows: who's online, invites, lobbies and running matches. Game thread only. */
public final class MinigamesState implements RelayConnection.Handler {
	/** Most players in a group match, the host included. */
	public static final int MAX_GROUP = 4;

	public record Player(String name, String uuid) {
	}

	/**
	 * An invite to me. For a group invite, players lists everyone invited (host first); it's empty
	 * for a 1-on-1 challenge.
	 */
	public record Invite(String id, String from, MiniGame game, long receivedAt, List<String> players, int wager, boolean allIn) {
		public boolean group() {
			return !players.isEmpty();
		}
	}

	public record Outgoing(String id, String to, MiniGame game, long sentAt, int wager) {
	}

	public record Notice(String title, String body, int accent, long createdAt) {
	}

	/** One person in a group lobby; state is host, waiting, accepted or declined. */
	public record Member(String name, String state) {
	}

	/** A group lobby I host or was invited to. */
	public record Lobby(String id, MiniGame game, String host, List<Member> members, long createdAt, int wager) {
		public boolean mine() {
			return host.equalsIgnoreCase(myName());
		}

		public String stateOf(String name) {
			for (Member m : members) {
				if (m.name().equalsIgnoreCase(name)) return m.state();
			}
			return "";
		}

		public int accepted() {
			int n = 0;
			for (Member m : members) {
				if (m.state().equals("accepted")) n++;
			}
			return n;
		}
	}

	private final List<Player> online = new ArrayList<>();
	private final List<Invite> invites = new ArrayList<>();
	private final Map<String, Outgoing> outgoing = new LinkedHashMap<>();
	private final Map<String, Lobby> lobbies = new LinkedHashMap<>();
	private final Map<String, GameSession> sessions = new LinkedHashMap<>();
	private final List<Notice> notices = new ArrayList<>();
	private final Leaderboards leaderboards = new Leaderboards();
	private final ChipWallet wallet = new ChipWallet();
	private final Mines mines = new Mines();
	private final Plinko plinko = new Plinko();
	private final Coinflip coinflip = new Coinflip();
	private final Scratch scratch = new Scratch();
	private final HiLo hilo = new HiLo();
	private final Wheel wheel = new Wheel();
	private final dev.minigames.music.MusicState music = new dev.minigames.music.MusicState();
	private final Trio trio = new Trio();
	private final Shop shop = new Shop();
	private final ChipHistory chipHistory = new ChipHistory();
	private final dev.minigames.schem.SchemShare schem = new dev.minigames.schem.SchemShare();
	private final Profiles profiles = new Profiles();
	private final Admin admin = new Admin();
	private final Slots slots = new Slots();
	private final Roulette roulette = new Roulette();
	private final dev.minigames.chat.ChatState chat = new dev.minigames.chat.ChatState();
	/** Who hosted the lobby each group match started from (session id -> name). */
	private final Map<String, String> lobbyHosts = new LinkedHashMap<>();
	private String lastServerError = "";
	private long lastServerErrorAt;

	// ----- read by the UI -----

	public List<Player> online() {
		String me = myName();
		List<Player> others = new ArrayList<>();
		for (Player p : online) {
			if (!p.name().equalsIgnoreCase(me)) others.add(p);
		}
		return others;
	}

	public List<Invite> invites() {
		return invites;
	}

	public Outgoing outgoingTo(String name) {
		for (Outgoing o : outgoing.values()) {
			if (o.to().equalsIgnoreCase(name)) return o;
		}
		return null;
	}

	/** The lobby I host, or null. */
	public Lobby myLobby() {
		for (Lobby l : lobbies.values()) {
			if (l.mine()) return l;
		}
		return null;
	}

	/** Lobbies I host or have accepted, for the menu's lobby cards. */
	public List<Lobby> joinedLobbies() {
		List<Lobby> out = new ArrayList<>();
		for (Lobby l : lobbies.values()) {
			if (l.mine() || l.stateOf(myName()).equals("accepted")) out.add(l);
		}
		return out;
	}

	public List<GameSession> sessions() {
		return new ArrayList<>(sessions.values());
	}

	/** The relay chat (Chat tab). */
	public dev.minigames.chat.ChatState chat() {
		return chat;
	}

	/** High score tables for solo games such as Updraft. */
	public Leaderboards leaderboards() {
		return leaderboards;
	}

	/** My casino chips, kept by the relay. */
	public ChipWallet wallet() {
		return wallet;
	}

	/** The shared roulette table (run by the relay). */
	public Roulette roulette() {
		return roulette;
	}

	/** My Slots spins and the shared jackpot (run by the relay). */
	public Slots slots() {
		return slots;
	}

	/** Profile cards (asked of the relay as they open). */
	public Admin admin() {
		return admin;
	}

	public Profiles profiles() {
		return profiles;
	}

	/** My scratch-off ticket (printed by the relay). */
	public Scratch scratch() {
		return scratch;
	}

	/** My Plinko balls (run by the relay). */
	public Plinko plinko() {
		return plinko;
	}

	public Coinflip coinflip() {
		return coinflip;
	}

	public HiLo hilo() {
		return hilo;
	}

	public dev.minigames.music.MusicState music() {
		return music;
	}

	public Wheel wheel() {
		return wheel;
	}

	public Trio trio() {
		return trio;
	}

	public Shop shop() {
		return shop;
	}

	public ChipHistory chipHistory() {
		return chipHistory;
	}

	/** Litematica schematics shared through the relay. */
	public dev.minigames.schem.SchemShare schem() {
		return schem;
	}

	/** My Mines game (run by the relay). */
	public Mines mines() {
		return mines;
	}

	public List<Notice> notices() {
		long now = MinigamesClient.now();
		notices.removeIf(n -> now - n.createdAt() > 7000);
		return notices;
	}

	/** A recent error from the relay (for example "Bob isn't online"), or empty. */
	public String recentError() {
		return MinigamesClient.now() - lastServerErrorAt < 5000 ? lastServerError : "";
	}

	/** The host of the lobby a group match started from, or null if unknown (spectating, 1-on-1 invites). */
	public String lobbyHost(String sessionId) {
		return lobbyHosts.get(sessionId);
	}

	public static String myName() {
		return Minecraft.getInstance().getUser().getName();
	}

	// ----- actions from the UI -----

	public void invite(String name, MiniGame game) {
		invite(name, game, 0);
	}

	/** wager: chips each player puts in (0: none, -1: all in = the most both of us can cover). */
	public void invite(String name, MiniGame game, int wager) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "invite");
		m.addProperty("to", name);
		m.addProperty("game", game.id());
		addWager(m, wager);
		MinigamesClient.connection().send(m);
	}

	private static void addWager(JsonObject m, int wager) {
		if (wager < 0) m.addProperty("wager", "all");
		else if (wager > 0) m.addProperty("wager", wager);
	}

	/** Games friends can bet chips on (not the casino's own chip games, nor anything played alone). */
	public static boolean wagerable(MiniGame game) {
		return game != null && !Games.isSolo(game) && game != Games.BLACKJACK && game != Games.HOLDEM;
	}

	/** A wager result, as a notice. */
	public void notifyWager(String title, String body) {
		notify(title, body, title.startsWith("You won") ? 0xFFFFD770 : 0xFFFF5C5C);
	}

	/**
	 * Invites several players into a group lobby (one name sends a normal 1-on-1 invite, except for
	 * Colorburst, whose host picks the rules in the lobby).
	 */
	public void inviteGroup(List<String> names, MiniGame game) {
		inviteGroup(names, game, 0);
	}

	public void inviteGroup(List<String> names, MiniGame game, int wager) {
		if (names.isEmpty()) return;
		if (names.size() == 1 && game != Games.COLORBURST) {
			invite(names.get(0), game, wager);
			return;
		}
		JsonObject m = new JsonObject();
		m.addProperty("t", "group_invite");
		JsonArray to = new JsonArray();
		for (String n : names) to.add(n);
		m.add("to", to);
		m.addProperty("game", game.id());
		addWager(m, wager);
		MinigamesClient.connection().send(m);
	}

	public void startLobby(Lobby l) {
		send("group_start", l.id());
	}

	/** Host: closes the lobby. Invitee: leaves it. */
	public void cancelLobby(Lobby l) {
		lobbies.remove(l.id());
		send(l.mine() ? "group_cancel" : "group_decline", l.id());
	}

	public void cancelInvite(Outgoing o) {
		outgoing.remove(o.id());
		send("cancel", o.id());
	}

	public void accept(Invite inv) {
		invites.remove(inv);
		send(inv.group() ? "group_accept" : "accept", inv.id());
	}

	public void decline(Invite inv) {
		invites.remove(inv);
		if (inv.group()) lobbies.remove(inv.id());
		send(inv.group() ? "group_decline" : "decline", inv.id());
	}

	public void leave(GameSession s) {
		sessions.remove(s.id());
		if (s instanceof dev.minigames.game.BlackjackSession bj) bj.onLocalLeave();
		if (s.spectating()) {
			send("unspectate", s.id());
			s.markEnded("You stopped watching");
			return;
		}
		if (!s.isEnded()) {
			if (s.kind() == GameSession.Kind.PLAY) send("leave", s.id());
			s.markEnded("You left");
		}
		endLocalPeer(s);
	}

	/** Ends a match because something went wrong (for example a move that didn't verify), keeping it on screen. */
	public void abort(GameSession s, String reason) {
		if (s.isEnded()) return;
		if (s.kind() == GameSession.Kind.PLAY) send("leave", s.id());
		s.markEnded(reason);
		endLocalPeer(s);
		if (s.kind() == GameSession.Kind.BOT || s.spectating()) return;
		if (!isShowing(s)) notify(s.game().name(), reason, 0xFFFF5C5C);
	}

	/** In a game against the computer, ending one side ends the other. */
	private static void endLocalPeer(GameSession s) {
		s.stopMirroring();
		GameSession p = s.peer();
		if (p != null && !p.isEnded()) p.markEnded(s.kind() == GameSession.Kind.BOT ? "The computer stopped playing" : "Game closed");
	}

	/** Removes a finished match from the list without telling anyone (stops watching a spectated one). */
	public void forget(GameSession s) {
		sessions.remove(s.id());
		if (s.spectating() && !s.isEnded()) send("unspectate", s.id());
		endLocalPeer(s);
	}

	// ----- watching other matches -----

	/** A running match listed in the Watch tab. */
	public record Watchable(String id, MiniGame game, boolean group, List<String> players, int spectators, boolean started, boolean watchable) {
	}

	private final List<Watchable> watchList = new ArrayList<>();
	private long watchListAt = -1;
	private long watchAskedAt = -1;

	public List<Watchable> watchList() {
		return watchList;
	}

	/** When the list last arrived (-1 never). */
	public long watchListAt() {
		return watchListAt;
	}

	public void requestGames() {
		watchAskedAt = MinigamesClient.now();
		JsonObject m = new JsonObject();
		m.addProperty("t", "list_games");
		MinigamesClient.connection().send(m);
	}

	public long watchAskedAt() {
		return watchAskedAt;
	}

	public boolean isWatching(String id) {
		GameSession s = sessions.get(id);
		return s != null && s.spectating();
	}

	public void spectate(String id) {
		GameSession s = sessions.get(id);
		if (s != null) {
			dev.minigames.mc.Mc.setScreen(s.game().screens().apply(s));
			return;
		}
		send("spectate", id);
	}

	// ----- games against the computer -----

	private int localGames;

	/** Starts a local game against the computer (Blackjack: alone against the house). */
	public void startVsAi(MiniGame game, int level) {
		String id = "local-" + (++localGames);
		String me = myName();
		GameSession mine;
		if (game == Games.BLACKJACK) {
			mine = game.sessions().apply(GameSession.Info.group(game, id, me, List.of(me), GameSession.Kind.SOLO));
			if (mine instanceof dev.minigames.game.BlackjackSession bj && wallet.known()) {
				bj.useWallet(java.util.Map.of(me, wallet.chips()), true);
			}
		} else {
			String bot = dev.minigames.ai.Bots.LEVELS[Math.max(0, Math.min(2, level))] + " AI";
			// you start the first game; rematches alternate
			GameSession.Info mi = new GameSession.Info(game, id, me, bot, true, List.of(me, bot), GameSession.Kind.AI);
			GameSession.Info bi = new GameSession.Info(game, id, bot, me, false, List.of(me, bot), GameSession.Kind.BOT);
			mine = game.sessions().apply(mi);
			GameSession theirs = game.sessions().apply(bi);
			if (MinigamesClient.connection().status() == dev.minigames.net.RelayConnection.Status.ONLINE) {
				GameSession.mirrorForWatching(mine, theirs); // friends can watch it from the Watch tab
			}
			GameSession.link(mine, theirs);
			dev.minigames.ai.Bots.start(theirs, level);
		}
		sessions.put(id, mine);
		MinigamesClient.config().notePlayed(game.id());
		dev.minigames.mc.Mc.setScreen(game.screens().apply(mine));
	}

	private static void send(String type, String id) {
		JsonObject m = new JsonObject();
		m.addProperty("t", type);
		m.addProperty("id", id);
		MinigamesClient.connection().send(m);
	}

	// ----- relay events -----

	@Override
	public void onConnected() {
		online.clear();
		invites.clear();
		outgoing.clear();
		lobbies.clear();
		JamesTime.onConnected();
		leaderboards.onConnected();
		wallet.onConnected();
		mines.onConnected();
		hilo.onConnected();
		wheel.requestInfo();
		shop.onConnected();
		trio.onConnected();
		roulette.onConnected();
		admin.onConnected();
		music.onConnected();
	}

	@Override
	public void onDisconnected() {
		online.clear();
		invites.clear();
		outgoing.clear();
		lobbies.clear();
		watchList.clear();
		watchListAt = -1;
		leaderboards.onDisconnected();
		wallet.onDisconnected();
		mines.onDisconnected();
		plinko.onDisconnected();
		coinflip.onDisconnected();
		scratch.onDisconnected();
		hilo.onDisconnected();
		wheel.onDisconnected();
		trio.onDisconnected();
		slots.onDisconnected();
		roulette.onDisconnected();
		chat.onDisconnected();
		music.onDisconnected();
		schem.onDisconnected();
		for (GameSession s : sessions.values()) {
			if (!s.isEnded() && (s.kind() == GameSession.Kind.PLAY || s.spectating())) s.markEnded("Lost connection to the relay");
		}
	}

	@Override
	public void onMessage(JsonObject msg) {
		String t = str(msg, "t");
		switch (t) {
			case "online" -> {
				online.clear();
				for (JsonElement e : msg.getAsJsonArray("players")) {
					JsonObject p = e.getAsJsonObject();
					online.add(new Player(str(p, "name"), str(p, "uuid")));
				}
			}
			case "invite" -> {
				MiniGame game = matchGame(str(msg, "game"));
				if (game == null) return; // a game this version doesn't have
				String from = str(msg, "from");
				invites.removeIf(i -> !i.group() && i.from().equalsIgnoreCase(from));
				int wager = num(msg, "wager");
				invites.add(new Invite(str(msg, "id"), from, game, MinigamesClient.now(), List.of(), wager, bool(msg, "allIn", false)));
				String bet = wager > 0 ? " for " + wager + " chips" : "";
				notify(from + " challenged you", game.name() + bet + "  ·  press " + MinigamesClient.openKeyName() + " to answer", game.accent());
				MinigamesClient.chat(from + " challenged you to " + game.name() + bet + ". Press " + MinigamesClient.openKeyName() + " to answer.");
				dev.minigames.Sounds.invite();
			}
			case "group_invite" -> {
				MiniGame game = matchGame(str(msg, "game"));
				if (game == null) return;
				String from = str(msg, "from");
				List<String> players = names(msg.get("players"));
				if (players.size() < 2) return;
				int wager = num(msg, "wager");
				invites.add(new Invite(str(msg, "id"), from, game, MinigamesClient.now(), players, wager, bool(msg, "allIn", false)));
				String bet = wager > 0 ? " for " + wager + " chips each" : "";
				String body = players.size() + "-player " + game.name() + bet + "  ·  press " + MinigamesClient.openKeyName();
				notify(from + " invited you to a group game", body, game.accent());
				MinigamesClient.chat(from + " invited you to a " + players.size() + "-player game of " + game.name() + bet
						+ " with " + String.join(", ", players) + ". Press " + MinigamesClient.openKeyName() + " to answer.");
				dev.minigames.Sounds.invite();
			}
			case "lobby" -> {
				MiniGame game = matchGame(str(msg, "game"));
				if (game == null) return;
				List<Member> members = new ArrayList<>();
				if (msg.has("players") && msg.get("players").isJsonArray()) {
					for (JsonElement e : msg.getAsJsonArray("players")) {
						JsonObject p = e.getAsJsonObject();
						members.add(new Member(str(p, "name"), str(p, "state")));
					}
				}
				String id = str(msg, "id");
				Lobby old = lobbies.get(id);
				Lobby now = new Lobby(id, game, str(msg, "host"), members, old == null ? MinigamesClient.now() : old.createdAt(), num(msg, "wager"));
				lobbies.put(id, now);
				if (now.mine() && old != null) {
					for (Member m : members) {
						String before = old.stateOf(m.name());
						if (m.state().equals("accepted") && !before.equals("accepted")) notify(m.name() + " joined your lobby", game.name(), game.accent());
						if (m.state().equals("declined") && !before.equals("declined")) notify(m.name() + " declined", game.name(), 0xFFFF5C5C);
					}
				}
			}
			case "lobby_gone" -> {
				String id = str(msg, "id");
				invites.removeIf(i -> i.id().equals(id));
				Lobby l = lobbies.remove(id);
				if (l == null) return;
				String reason = str(msg, "reason");
				if (l.mine()) {
					if (reason.equals("declined")) notify("Nobody's left in your lobby", l.game().name(), 0xFFFF5C5C);
					else if (reason.equals("expired")) notify("Your lobby expired", l.game().name(), 0xFFFF5C5C);
				} else if (l.stateOf(myName()).equals("accepted")) {
					if (reason.equals("cancelled")) notify(l.host() + " closed the lobby", l.game().name(), 0xFFFF5C5C);
					else if (reason.equals("offline")) notify(l.host() + " went offline", l.game().name(), 0xFFFF5C5C);
					else if (reason.equals("expired")) notify("The lobby expired", l.game().name(), 0xFFFF5C5C);
				}
			}
			case "invite_sent" -> {
				MiniGame game = matchGame(str(msg, "game"));
				if (game == null) return;
				outgoing.put(str(msg, "id"), new Outgoing(str(msg, "id"), str(msg, "to"), game, MinigamesClient.now(), num(msg, "wager")));
			}
			case "invite_gone" -> {
				String id = str(msg, "id");
				invites.removeIf(i -> i.id().equals(id));
				Outgoing o = outgoing.remove(id);
				if (o != null && str(msg, "reason").equals("declined")) {
					notify(o.to() + " declined", o.game().name(), 0xFFFF5C5C);
				} else if (o != null && str(msg, "reason").equals("chips")) {
					notify("Wager called off", str(msg, "by") + " doesn't have the chips any more", 0xFFFF5C5C);
				}
			}
			case "start" -> {
				MiniGame game = matchGame(str(msg, "game"));
				if (game == null) return;
				String lobbyId = str(msg, "lobby");
				if (!lobbyId.isEmpty()) {
					Lobby started = lobbies.remove(lobbyId);
					invites.removeIf(i -> i.id().equals(lobbyId));
					// group games whose host picks the rules (Colorburst's stacking) need to know who hosted
					if (started != null) lobbyHosts.put(str(msg, "id"), started.host());
				}
				List<String> players = names(msg.get("players"));
				GameSession.Info info;
				if (players.size() >= 2) {
					info = GameSession.Info.group(game, str(msg, "id"), myName(), players);
				} else {
					String opponent = str(msg, "opponent");
					outgoing.values().removeIf(o -> o.to().equalsIgnoreCase(opponent));
					info = new GameSession.Info(game, str(msg, "id"), myName(), opponent, str(msg, "first").equalsIgnoreCase(myName()));
				}
				GameSession session = game.sessions().apply(info);
				session.setWager(num(msg, "wager"));
				if (session instanceof dev.minigames.game.BlackjackSession bj && msg.has("chips")) bj.useWallet(chipMap(msg), true);
				sessions.put(session.id(), session);
				MinigamesClient.config().notePlayed(game.id());
				dev.minigames.Sounds.invite();
				Minecraft mc = Minecraft.getInstance();
				if (dev.minigames.mc.Mc.screen() == null || dev.minigames.mc.Mc.screen() instanceof MenuScreen) {
					dev.minigames.mc.Mc.setScreen(game.screens().apply(session));
				} else {
					notify(game.name() + " vs " + info.opponent(), "Match started  ·  press " + MinigamesClient.openKeyName(), game.accent());
				}
			}
			case "game" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null && msg.has("data") && msg.get("data").isJsonObject()) {
					String from = str(msg, "from");
					if (s.spectating()) {
						if (!s.isEnded()) s.onSpectatorData(from, msg.getAsJsonObject("data"));
					} else {
						s.receive(from.isEmpty() ? s.opponent() : from, msg.getAsJsonObject("data"));
					}
				}
			}
			case "spec" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null && s.spectating() && !s.isEnded() && msg.has("data") && msg.get("data").isJsonObject()) {
					s.onSpec(str(msg, "from"), msg.getAsJsonObject("data"));
				}
			}
			case "games" -> {
				watchList.clear();
				if (msg.has("games") && msg.get("games").isJsonArray()) {
					for (JsonElement e : msg.getAsJsonArray("games")) {
						if (!e.isJsonObject()) continue;
						JsonObject o = e.getAsJsonObject();
						MiniGame game = matchGame(str(o, "game"));
						if (game == null) continue;
						int specs = 0;
						try {
							specs = o.has("spectators") ? o.get("spectators").getAsInt() : 0;
						} catch (RuntimeException ignored) {
						}
						watchList.add(new Watchable(str(o, "id"), game, bool(o, "group", false), names(o.get("players")), specs,
								bool(o, "started", true), bool(o, "watchable", true)));
					}
				}
				watchListAt = MinigamesClient.now();
			}
			case "spectate_start" -> onSpectateStart(msg);
			case "spectate_live" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null && s.spectating()) s.setLive();
			}
			case "spectators" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null) s.setWatchers(names(msg.get("names")));
			}
			case "member_left" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null && !s.isEnded()) {
					String name = str(msg, "name");
					s.onMemberLeft(name);
					String text = name + (str(msg, "reason").equals("disconnected") ? " disconnected" : " left");
					if (!s.spectating() && !isShowing(s)) notify(s.game().name(), text, 0xFFFF5C5C);
				}
			}
			case "ended" -> {
				GameSession s = sessions.get(str(msg, "id"));
				if (s != null && !s.isEnded()) {
					String who = str(msg, "name");
					if (who.isEmpty()) who = s.opponent();
					String reason;
					if (str(msg, "reason").startsWith("An admin")) {
						reason = str(msg, "reason");
					} else if (s.spectating()) {
						reason = who.isEmpty() || who.contains(",") ? "The match is over" : "The match ended: " + who + " left";
					} else {
						reason = str(msg, "reason").equals("disconnected") ? who + " disconnected" : who + " left the game";
					}
					if (s instanceof dev.minigames.game.BlackjackSession bj) bj.onMemberLeft(who);
					s.markEnded(reason);
					if (!s.spectating() && !isShowing(s)) notify(s.game().name(), reason, 0xFFFF5C5C);
				}
			}
			case "welcome" -> chat.onWelcome(msg);
			case "chat_history" -> chat.onHistory(msg);
			case "chat" -> chat.onChat(msg);
			case "gif_results" -> chat.onGifResults(msg);
			case "error" -> {
				// chat errors (too fast, GIF expired, not online for a DM) go in the chat panel
				if (!msg.has("fatal") && chat.takeError(str(msg, "msg"))) return;
				lastServerError = str(msg, "msg");
				lastServerErrorAt = MinigamesClient.now();
				mines.onError();
				schem.onError();
				plinko.onError();
				coinflip.onError();
				scratch.onError();
				hilo.onError();
				wheel.onError();
				trio.onError();
				shop.onError();
				slots.onError();
			}
			case "leaderboard" -> leaderboards.onLeaderboard(msg);
			case "high_score" -> leaderboards.onHighScore(msg, this);
			case "chips" -> wallet.onChips(msg, this);
			case "chips_sent" -> {
				notice("Chips sent", "You sent " + str(msg, "amount") + " chips to " + str(msg, "to"), 0xFFFFD770);
				Sounds.invite();
			}
			case "prank_bought" -> {
				notice("Prank sent", "You pranked " + str(msg, "to") + " for " + str(msg, "price") + " chips", 0xFFB388FF);
				Sounds.invite();
			}
			case "chips_gift" -> {
				String text = str(msg, "from") + " sent you " + str(msg, "amount") + " chips";
				notice("Chips received", text, 0xFFFFD770);
				MinigamesClient.chat(text);
				Sounds.invite();
			}
			case "mines" -> mines.onMines(msg);
			case "plinko" -> plinko.onPlinko(msg);
			case "coinflip" -> coinflip.onCoinflip(msg);
			case "scratch" -> scratch.onScratch(msg);
			case "hilo" -> hilo.onHilo(msg);
			case "wheel" -> wheel.onWheel(msg);
			case "wheel_info" -> wheel.onInfo(msg);
			case "music" -> music.onMusic(msg);
			case "trio" -> trio.onTrio(msg);
			case "shop" -> shop.onShop(msg);
			case "chip_history" -> chipHistory.onHistory(msg);
			case "schem_upload" -> schem.onUpload(msg);
			case "schem_sent" -> schem.onSent(msg);
			case "schem_offer" -> schem.onOffer(msg);
			case "profile" -> profiles.onProfile(msg);
			case "admin", "admin_key", "staff_key", "admin_state", "admin_log", "admin_log_add", "admin_done" -> admin.onMessage(t, msg);
			case "announce" -> Admin.onAnnounce(msg);
			case "prank" -> Admin.onPrank(msg);
			case "moderation" -> Admin.onModeration(msg);
			case "chat_delete" -> chat.onDelete(str(msg, "id"));
			case "slots" -> slots.onSpin(msg);
			case "slots_info" -> slots.onInfo(msg);
			case "roulette" -> roulette.onRoulette(msg);
			case "wager" -> {
				GameSession ws = sessions.get(str(msg, "id"));
				if (ws != null) ws.onWager(msg);
			}
			case "holdem" -> {
				GameSession hs = sessions.get(str(msg, "id"));
				if (hs instanceof dev.minigames.game.HoldemSession h) h.onTable(msg);
			}
			default -> {
			}
		}
	}

	/** A start message's {name: chips} for Blackjack tables. */
	private static java.util.Map<String, Integer> chipMap(JsonObject msg) {
		java.util.Map<String, Integer> out = new java.util.HashMap<>();
		try {
			for (var e : msg.getAsJsonObject("chips").entrySet()) out.put(e.getKey().toLowerCase(java.util.Locale.ROOT), e.getValue().getAsInt());
		} catch (RuntimeException ignored) {
		}
		return out;
	}

	/** The relay accepted a spectate request: build a read-only copy of the match and open it. */
	private void onSpectateStart(JsonObject msg) {
		MiniGame game = matchGame(str(msg, "game"));
		String id = str(msg, "id");
		if (game == null || id.isEmpty()) return;
		List<String> players = names(msg.get("players"));
		if (players.isEmpty()) return;
		String first = str(msg, "first");
		GameSession.Info info;
		boolean seatGame = game == Games.WORDWEAVE || game == Games.BLACKJACK || game == Games.COLORBURST || game == Games.HOLDEM
				|| players.size() > 2;
		if (seatGame) {
			if (players.size() == 2 && !first.isEmpty() && players.get(1).equalsIgnoreCase(first)) {
				players = List.of(players.get(1), players.get(0)); // a 1-on-1 game's starter sits first
			}
			info = GameSession.Info.group(game, id, myName(), players, GameSession.Kind.SPECTATE);
		} else {
			// 1-on-1 games are followed from the first player's side
			String a = first.isEmpty() ? players.get(0) : first;
			String b = players.size() > 1 ? (players.get(0).equalsIgnoreCase(a) ? players.get(1) : players.get(0)) : "?";
			info = new GameSession.Info(game, id, a, b, true, List.of(a, b), GameSession.Kind.SPECTATE);
		}
		GameSession old = sessions.remove(id);
		if (old != null && !old.isEnded()) old.markEnded("Watching again");
		GameSession session = game.sessions().apply(info);
		if (session instanceof dev.minigames.game.BlackjackSession bj && msg.has("chips")) bj.useWallet(chipMap(msg), false);
		// players who already left are reported by the replayed member_left messages
		sessions.put(id, session);
		Minecraft mc = Minecraft.getInstance();
		if (dev.minigames.mc.Mc.screen() == null || dev.minigames.mc.Mc.screen() instanceof MenuScreen) dev.minigames.mc.Mc.setScreen(game.screens().apply(session));
	}

	// ----- hooks from games -----

	public void onOpponentMoved(GameSession s) {
		onOpponentMoved(s, s.opponent());
	}

	public void onOpponentMoved(GameSession s, String who) {
		if (s.kind() == GameSession.Kind.BOT || s.spectating()) return;
		if (!isShowing(s)) {
			notify(who + " moved", s.game().name() + "  ·  " + s.statusLine(), s.game().accent());
		}
		dev.minigames.Sounds.yourTurn();
	}

	public void onRematchRequested(GameSession s) {
		onRematchRequested(s, s.opponent());
	}

	public void onRematchRequested(GameSession s, String who) {
		if (s.kind() == GameSession.Kind.BOT || s.spectating()) return;
		if (!isShowing(s)) notify(who + " wants a rematch", s.game().name(), s.game().accent());
	}

	public static boolean isShowing(GameSession s) {
		Screen screen = dev.minigames.mc.Mc.screen();
		return screen instanceof GameScreenBase g && g.session() == s;
	}

	/** Shows a pop-up notice (call on the client thread). */
	public void notice(String title, String body, int accent) {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg != null && cfg.doNotDisturb) return; // invites and messages still wait in the menu
		notify(title, body, accent);
	}

	/** A notice that shows even with Do Not Disturb on (staff announcements and such). */
	public void noticeAlways(String title, String body, int accent) {
		notify(title, body, accent);
	}

	private void notify(String title, String body, int accent) {
		// the same notice again (another "Your turn" from that game) replaces the old one instead of stacking
		notices.removeIf(n -> n.title().equals(title) && n.body().equals(body));
		notices.add(new Notice(title, body, accent, MinigamesClient.now()));
		if (notices.size() > 3) notices.remove(0);
	}

	/** Drops invites and lobbies the relay forgot about (it expires them after one and two minutes). */
	public void tick() {
		long now = MinigamesClient.now();
		invites.removeIf(i -> now - i.receivedAt() > (i.group() ? 125_000 : 65_000));
		lobbies.values().removeIf(l -> now - l.createdAt() > 125_000);
		Iterator<Outgoing> it = outgoing.values().iterator();
		while (it.hasNext()) {
			if (now - it.next().sentAt() > 65_000) it.remove();
		}
	}

	/** A game that can be played against others, or null (unknown here, or solo only such as Updraft). */
	private static MiniGame matchGame(String id) {
		MiniGame game = Games.byId(id);
		return game == null || Games.isSolo(game) ? null : game;
	}

	private static List<String> names(JsonElement e) {
		List<String> out = new ArrayList<>();
		if (e == null || !e.isJsonArray()) return out;
		for (JsonElement n : e.getAsJsonArray()) {
			if (n.isJsonPrimitive()) out.add(n.getAsString());
		}
		return out;
	}

	private static int num(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
		} catch (RuntimeException e) {
			return 0;
		}
	}

	private static boolean bool(JsonObject o, String key, boolean def) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : def;
		} catch (RuntimeException e) {
			return def;
		}
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || e.isJsonNull() ? "" : e.getAsString();
	}
}
