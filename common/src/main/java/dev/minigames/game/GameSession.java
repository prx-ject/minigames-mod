package dev.minigames.game;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/** One live match against other players. Subclasses hold the game's rules and state. */
public abstract class GameSession {
	/**
	 * How this session takes part in its match.
	 * PLAY: a normal match through the relay. SPECTATE: a read-only copy that follows someone
	 * else's match. AI: my side of a game against a local computer opponent. BOT: the computer
	 * opponent's own copy of the rules. SOLO: a game with nobody else (Blackjack against the house).
	 */
	public enum Kind { PLAY, SPECTATE, AI, BOT, SOLO }

	/**
	 * What the relay told us when the match started.
	 *
	 * @param players everyone in the match in seat order, starting with the first player (2 for most games)
	 */
	public record Info(MiniGame game, String id, String me, String opponent, boolean iStart, List<String> players, Kind kind) {
		public Info {
			players = List.copyOf(players);
		}

		public Info(MiniGame game, String id, String me, String opponent, boolean iStart, List<String> players) {
			this(game, id, me, opponent, iStart, players, Kind.PLAY);
		}

		/** A 1-on-1 match. */
		public Info(MiniGame game, String id, String me, String opponent, boolean iStart) {
			this(game, id, me, opponent, iStart, iStart ? List.of(me, opponent) : List.of(opponent, me));
		}

		/** A group match: the opponent label lists everyone else. */
		public static Info group(MiniGame game, String id, String me, List<String> players) {
			return group(game, id, me, players, Kind.PLAY);
		}

		public static Info group(MiniGame game, String id, String me, List<String> players, Kind kind) {
			List<String> others = new ArrayList<>();
			for (String p : players) {
				if (!p.equalsIgnoreCase(me)) others.add(p);
			}
			return new Info(game, id, me, String.join(", ", others), !players.isEmpty() && players.get(0).equalsIgnoreCase(me), players, kind);
		}

		public Info withKind(Kind k) {
			return new Info(game, id, me, opponent, iStart, players, k);
		}
	}

	protected final Info info;
	private boolean ended;
	private String endReason = "";
	/** Who is watching this match (players see "N watching"; spectators see the list). */
	private List<String> watchers = List.of();
	/** Spectators: false while the relay is still replaying the match so far. */
	private boolean live = true;
	private long stungAt = -100_000;

	// ----- vs AI: the two sessions of a local game pass their messages to each other -----
	private GameSession peer;
	/** A game against the computer that the relay mirrors so friends can watch it (both sides share it). */
	private boolean mirrored;
	private final List<JsonObject> unsent = new ArrayList<>();

	protected GameSession(Info info) {
		this.info = info;
		if (info.kind() == Kind.SPECTATE) live = false;
	}

	public MiniGame game() {
		return info.game();
	}

	public String id() {
		return info.id();
	}

	public String me() {
		return info.me();
	}

	public Kind kind() {
		return info.kind();
	}

	/** True for a read-only session that follows someone else's match. */
	public boolean spectating() {
		return info.kind() == Kind.SPECTATE;
	}

	/** True for my side of a local game against the computer (or a solo game). */
	public boolean offline() {
		return info.kind() == Kind.AI || info.kind() == Kind.SOLO;
	}

	/** The other player's name; in a group match, everyone else's names joined with commas. */
	public String opponent() {
		return info.opponent();
	}

	/** Everyone in the match, in seat order. */
	public List<String> players() {
		return info.players();
	}

	public boolean isEnded() {
		return ended;
	}

	public String endReason() {
		return endReason;
	}

	public List<String> watchers() {
		return watchers;
	}

	public void setWatchers(List<String> names) {
		watchers = List.copyOf(names);
	}

	public boolean isLive() {
		return live;
	}

	public void setLive() {
		live = true;
	}

	/** True when it's the local player's move (shown in the menu's game list). */
	public abstract boolean isMyTurn();

	/** Short status line for the menu, such as "Your turn". */
	public abstract String statusLine();

	/** Handles game data sent by the opponent. */
	public abstract void onData(JsonObject data);

	/** Handles game data from a named player. Group games override this; others ignore the name. */
	public void onData(String from, JsonObject data) {
		onData(data);
	}

	/** A game message from another player (or the computer): kept for the replay, then handled. */
	public void receive(String from, JsonObject data) {
		record(from, data);
		onData(from, data);
	}

	/** Someone left a group match that goes on without them. */
	public void onMemberLeft(String name) {
	}

	// ----- spectating -----

	/**
	 * A game message seen as a spectator. 1-on-1 games are followed from the first player's side:
	 * that player's own messages replay as local moves ({@link #onOwnData}), the other player's
	 * arrive as usual. Group games override this and take everyone's messages the same way.
	 */
	public void onSpectatorData(String from, JsonObject data) {
		if (from.equalsIgnoreCase(info.me())) onOwnData(data);
		else onData(from, data);
	}

	/** Spectators of a 1-on-1 game: replays a message the followed player sent. */
	protected void onOwnData(JsonObject data) {
	}

	/** Extra data a player sends only to spectators (hidden information such as a fleet). */
	public void onSpec(String from, JsonObject data) {
	}

	/** Sends extra data to spectators only (local games: only when mirrored for watching). */
	protected void sendSpec(JsonObject data) {
		if (ended) return;
		if (info.kind() == Kind.AI || info.kind() == Kind.BOT) {
			mirror("ai_spec", data);
			return;
		}
		if (info.kind() != Kind.PLAY) return;
		JsonObject msg = new JsonObject();
		msg.addProperty("t", "spec");
		msg.addProperty("id", info.id());
		msg.add("data", data);
		MinigamesClient.connection().send(msg);
	}

	// ----- sending -----

	/** Sends game data to the other players. */
	protected void sendData(JsonObject data) {
		if (ended) return;
		record(info.me(), data);
		switch (info.kind()) {
			case PLAY -> {
				JsonObject msg = new JsonObject();
				msg.addProperty("t", "game");
				msg.addProperty("id", info.id());
				msg.add("data", data);
				MinigamesClient.connection().send(msg);
			}
			case AI, BOT -> {
				if (peer == null) {
					unsent.add(data.deepCopy());
				} else {
					deliver(data.deepCopy());
				}
			}
			default -> {
				// spectators never send; solo games have nobody to send to
			}
		}
	}

	private void deliver(JsonObject data) {
		GameSession to = peer;
		String from = info.me();
		mirror("ai_game", data);
		// next tick, like a message from the network: never inside the sender's own move
		MinigamesClient.runLater(0, () -> {
			if (!to.isEnded()) to.receive(from, data);
		});
	}

	/** Copies one message of a game against the computer to the relay, for anyone watching it. */
	private void mirror(String type, JsonObject data) {
		if (!mirrored) return;
		JsonObject msg = new JsonObject();
		msg.addProperty("t", type);
		msg.addProperty("id", info.id());
		msg.addProperty("from", info.me());
		msg.add("data", data.deepCopy());
		MinigamesClient.connection().send(msg);
	}

	/**
	 * Lets friends watch this game against the computer: the relay lists it in the Watch tab and passes
	 * both sides' moves on to anyone watching. Call before {@link #link}, so the opening messages go too.
	 */
	public static void mirrorForWatching(GameSession mine, GameSession bot) {
		JsonObject msg = new JsonObject();
		msg.addProperty("t", "ai_watch");
		msg.addProperty("id", mine.info.id());
		msg.addProperty("game", mine.game().id());
		com.google.gson.JsonArray names = new com.google.gson.JsonArray();
		names.add(mine.info.me());
		names.add(bot.info.me());
		msg.add("players", names);
		MinigamesClient.connection().send(msg);
		mine.mirrored = true;
		bot.mirrored = true;
	}

	/** Stops mirroring a game against the computer (it was closed); watchers are told it ended. */
	public void stopMirroring() {
		if (!mirrored) return;
		mirrored = false;
		if (peer != null) peer.mirrored = false;
		JsonObject msg = new JsonObject();
		msg.addProperty("t", "ai_end");
		msg.addProperty("id", info.id());
		MinigamesClient.connection().send(msg);
	}

	/** Connects my session and the computer's copy so they pass messages to each other. */
	public static void link(GameSession mine, GameSession bot) {
		mine.peer = bot;
		bot.peer = mine;
		for (JsonObject d : mine.unsent) mine.deliver(d);
		for (JsonObject d : bot.unsent) bot.deliver(d);
		mine.unsent.clear();
		bot.unsent.clear();
	}

	public GameSession peer() {
		return peer;
	}

	/** Adds a finished game to the scoreboard, but only for real matches against people. */
	protected void recordStat(String opponent, Stats.Result result) {
		// win/lose sting, once per result (group games record one result per opponent)
		if ((info.kind() == Kind.PLAY || info.kind() == Kind.AI || info.kind() == Kind.SOLO) && MinigamesClient.now() - stungAt > 2500) {
			stungAt = MinigamesClient.now();
			dev.minigames.Sounds.sting(result == Stats.Result.WIN ? 1 : result == Stats.Result.LOSS ? -1 : 0);
		}
		if (info.kind() == Kind.PLAY || info.kind() == Kind.AI) keepReplay(opponent, result);
		if (info.kind() != Kind.PLAY) return;
		Stats.record(opponent, game().id(), result);
		// head to head, this one result says who won the round (bigger games report it themselves)
		if (info.players().size() <= 2) {
			reportOutcome(result == Stats.Result.WIN ? List.of(info.me()) : result == Stats.Result.LOSS ? List.of(opponent) : List.of());
		}
	}

	// ----- replays: the last game of Chess and Connect 4 can be watched again -----

	private final List<dev.minigames.Replays.Entry> recorded = new ArrayList<>();
	private dev.minigames.ReplayPlayer replay;

	/** Replayable games: the round being played now (0: this game keeps no replays). */
	protected int replayRound() {
		return 0;
	}

	/** Replayable games: whether I made the first move of the round being played now. */
	protected boolean iStartedRound() {
		return info.iStart();
	}

	/** Non-null when this session is a saved game being played back. */
	public dev.minigames.ReplayPlayer replay() {
		return replay;
	}

	public void setReplay(dev.minigames.ReplayPlayer player) {
		replay = player;
	}

	/** A replay was rebuilt up to some move: anything still animating from the fast catch-up can stop. */
	public void settleReplay() {
	}

	private void record(String from, JsonObject data) {
		if (replayRound() <= 0 || (info.kind() != Kind.PLAY && info.kind() != Kind.AI)) return;
		if (recorded.size() >= 4000) return;
		recorded.add(new dev.minigames.Replays.Entry(from, data.deepCopy()));
	}

	/** A round just ended: once its last message is sent (next tick), save it as this game's replay. */
	private void keepReplay(String opponent, Stats.Result result) {
		int round = replayRound();
		if (round <= 0) return;
		boolean iStarted = iStartedRound();
		String res = result == Stats.Result.WIN ? "win" : result == Stats.Result.LOSS ? "loss" : "draw";
		boolean vsAi = info.kind() == Kind.AI;
		MinigamesClient.runLater(0, () -> {
			List<dev.minigames.Replays.Entry> moves = new ArrayList<>();
			for (dev.minigames.Replays.Entry e : recorded) {
				JsonObject d = e.data();
				int r = d.has("round") ? d.get("round").getAsInt() : -1;
				if (r != round) continue;
				JsonObject copy = d.deepCopy();
				copy.addProperty("round", 1); // a replay is one game: its own round 1
				moves.add(new dev.minigames.Replays.Entry(e.from(), copy));
			}
			// keep only this round and later (a rematch may already have started)
			recorded.removeIf(e -> {
				JsonObject d = e.data();
				return !d.has("round") || d.get("round").getAsInt() <= round;
			});
			dev.minigames.Replays.save(new dev.minigames.Replays.Replay(game().id(), info.me(), opponent, iStarted, moves,
					System.currentTimeMillis(), res, vsAi));
		});
	}

	// ----- friend wagers (the relay holds the chips and pays out) -----

	private int wager;
	private int pot;
	private int wagerRound;
	private String wagerState = "";
	private String wagerReason = "";
	private List<String> wagerWinners = List.of();
	private int myPayout = -1;
	private boolean outcomeSent;

	/** Each player's stake for a round (0: not a wagered match). */
	public int wager() {
		return wager;
	}

	public int pot() {
		return pot;
	}

	/** live, settled or off (empty until the relay says). */
	public String wagerState() {
		return wagerState;
	}

	/** My chips are on the table and I haven't finished this round: leaving now loses them. */
	public boolean wagerAtRisk() {
		return wager > 0 && "live".equals(wagerState) && !outcomeSent && info.kind() == Kind.PLAY && !isEnded();
	}

	/** A short line for the screen: the pot, or how the last wagered round went. Empty: nothing to show. */
	public String wagerLine() {
		if (wager <= 0) return "";
		return switch (wagerState) {
			case "live" -> "Pot " + pot + " chips";
			case "settled" -> {
				boolean iWon = wagerWinners.stream().anyMatch(n -> n.equalsIgnoreCase(info.me()));
				if (spectating()) yield wagerWinners.isEmpty() ? "Pot returned" : String.join(" & ", wagerWinners) + " won " + pot;
				if (iWon) yield "You won " + Math.max(0, myPayout) + " chips";
				if (wagerReason.equals("draw")) yield "Draw: stakes returned";
				if (wagerReason.equals("disagree") || wagerReason.equals("no_result")) yield "Results didn't match: stakes returned";
				yield "You lost " + wager + " chips";
			}
			case "off" -> "No wager: not enough chips";
			default -> "Wager " + wager;
		};
	}

	/** 1 = I won the last wagered round, -1 = lost, 0 = otherwise. */
	public int wagerResult() {
		if (!"settled".equals(wagerState) || spectating()) return 0;
		if (wagerWinners.stream().anyMatch(n -> n.equalsIgnoreCase(info.me()))) return 1;
		return wagerReason.isEmpty() || wagerReason.equals("forfeit") ? -1 : 0;
	}

	public void setWager(int amount) {
		wager = Math.max(0, amount);
	}

	/** The relay's word on the wager: a round's stakes held (live), paid out (settled), or no more wagers (off). */
	public void onWager(JsonObject msg) {
		try {
			int round = msg.has("round") ? msg.get("round").getAsInt() : 0;
			if (msg.has("amount")) wager = msg.get("amount").getAsInt();
			pot = msg.has("pot") ? msg.get("pot").getAsInt() : pot;
			String state = msg.has("state") ? msg.get("state").getAsString() : "";
			if (state.equals("live") && round != wagerRound) {
				outcomeSent = false;
				wagerWinners = List.of();
				myPayout = -1;
				wagerReason = "";
			}
			wagerRound = round;
			wagerState = state;
			if (state.equals("settled")) {
				List<String> w = new ArrayList<>();
				if (msg.has("winners") && msg.get("winners").isJsonArray()) msg.getAsJsonArray("winners").forEach(e -> w.add(e.getAsString()));
				wagerWinners = w;
				wagerReason = msg.has("reason") ? msg.get("reason").getAsString() : "";
				myPayout = -1;
				if (msg.has("payouts") && msg.get("payouts").isJsonObject()) {
					for (var e : msg.getAsJsonObject("payouts").entrySet()) {
						if (e.getKey().equalsIgnoreCase(info.me())) myPayout = e.getValue().getAsInt();
					}
				}
				if (!spectating()) {
					int r = wagerResult();
					if (r > 0) MinigamesClient.state().notifyWager("You won " + Math.max(0, myPayout) + " chips", game().name());
					else if (r < 0) MinigamesClient.state().notifyWager("You lost " + wager + " chips", game().name());
				}
			}
		} catch (RuntimeException ignored) {
		}
	}

	/** Tells the relay who won this round, as my game saw it (wagered matches only; once a round). */
	protected void reportOutcome(java.util.Collection<String> winners) {
		if (info.kind() != Kind.PLAY || wager <= 0 || !"live".equals(wagerState) || outcomeSent) return;
		outcomeSent = true;
		JsonObject m = new JsonObject();
		m.addProperty("t", "outcome");
		m.addProperty("id", info.id());
		com.google.gson.JsonArray a = new com.google.gson.JsonArray();
		for (String n : winners) a.add(n);
		m.add("winners", a);
		MinigamesClient.connection().send(m);
	}

	/** A rematch began: the relay wagers it again once everyone has started it (and can still cover it). */
	protected void wagerNextRound() {
		if (info.kind() != Kind.PLAY || wager <= 0 || "off".equals(wagerState)) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "wager_round");
		m.addProperty("id", info.id());
		MinigamesClient.connection().send(m);
	}

	/** Tells the relay I won this match, for the wins leaderboard. Relay matches only (never vs AI or solo). */
	protected void reportWin(int round) {
		reportWin(round, null);
	}

	/**
	 * Tells the relay I won (round > 0: that round of the match; mode: a separate board such as
	 * "team" for wins_battleship_team). Relay matches only.
	 */
	protected void reportWin(int round, String mode) {
		if (info.kind() != Kind.PLAY) return;
		MinigamesClient.state().leaderboards().reportWin(game().id(), info.id(), mode, round);
		if (announcesWins()) MinigamesClient.state().leaderboards().announceWin(info.id(), round, winScore(), winPoints(), winTeam());
	}

	/** Whether a won match gets a "Name has beaten Name in Game" line in the shared chat. */
	protected boolean announcesWins() {
		return true;
	}

	/** The match score for the chat line, such as "2-1" (null: none). */
	protected String winScore() {
		return null;
	}

	/** Points for the chat line (-1: none). */
	protected int winPoints() {
		return -1;
	}

	/** Teammates who won with me, for the chat line (empty: just me). */
	protected java.util.List<String> winTeam() {
		return java.util.List.of();
	}

	/** Called when the relay says the match is over (opponent left or disconnected). */
	public void markEnded(String reason) {
		ended = true;
		endReason = reason;
	}
}
