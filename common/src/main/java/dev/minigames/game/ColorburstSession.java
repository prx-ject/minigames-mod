package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Colorburst: our own colour-and-number card game for 2 to 4 players (rules in {@link ColorburstRules}).
 *
 * <p>Fair cards without trusting anyone, as in Blackjack: at the start of each game every player commits
 * to a random seed and reveals it once all commitments are in; the seeds shuffle the deck, so every
 * client deals exactly the same cards. Each client then checks every move it receives against the
 * rules and stops the game if one doesn't verify. The screen only shows your own hand (spectators see
 * every hand).
 *
 * <p>The lobby's host picks whether +2 and +4 can be stacked; the choice travels with the host's seed
 * commitment, before anything is dealt.
 */
public final class ColorburstSession extends GameSession {
	public enum Phase { SEEDING, PLAYING, OVER }

	/** One player at the table. Seats stay after their player leaves, marked inactive. */
	public static final class Seat {
		private final String name;
		private boolean active = true;
		private String hash, seed;
		private boolean wantRematch;
		private int wins;

		Seat(String name) {
			this.name = name;
		}

		public String name() {
			return name;
		}

		public boolean active() {
			return active;
		}

		public boolean wantsRematch() {
			return wantRematch;
		}

		/** Games this player won at this table. */
		public int wins() {
			return wins;
		}
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final List<Seat> seats = new ArrayList<>();
	private final int meIdx;
	private final String host;
	private boolean stacking;
	private int round = 1;
	/** Restarts of the seed exchange within a round (someone left before revealing). */
	private int epoch;
	private int starter;
	private Phase phase = Phase.SEEDING;

	// seed exchange
	private String mySeed, myNonce;
	private boolean revealSent;
	private final List<Seat> epochSeats = new ArrayList<>();

	private ColorburstRules.Table table;
	private String lastMoveText = "";
	private long lastMoveAt, topAt;
	private String resultText = "";
	private long overAt;
	private int recordedRound;

	public ColorburstSession(Info info) {
		super(info);
		for (String p : info.players()) seats.add(new Seat(p));
		int mine = indexOf(info.me());
		if (spectating()) {
			mine = -1;
		} else if (mine < 0) {
			seats.add(new Seat(info.me()));
			mine = seats.size() - 1;
		}
		meIdx = mine;
		host = MinigamesClient.state().lobbyHost(info.id());
		if (iAmHost()) stacking = MinigamesClient.config().colorburstStacking;
		startSeeding();
	}

	private boolean iAmHost() {
		return meIdx >= 0 && host != null && host.equalsIgnoreCase(me());
	}

	// ----- state for the screen -----

	public Phase phase() {
		return phase;
	}

	public List<Seat> seats() {
		return Collections.unmodifiableList(seats);
	}

	public int meIndex() {
		return meIdx;
	}

	/** The game in play (null while the deck is being shuffled for the first game). */
	public ColorburstRules.Table table() {
		return table;
	}

	public boolean stacking() {
		return stacking;
	}

	public int round() {
		return round;
	}

	public String lastMoveText() {
		return lastMoveText;
	}

	public long lastMoveAt() {
		return lastMoveAt;
	}

	/** When the card on top of the discard pile was played. */
	public long topAt() {
		return topAt;
	}

	public String resultText() {
		return resultText;
	}

	public long overAt() {
		return overAt;
	}

	public int activeCount() {
		int n = 0;
		for (Seat s : seats) {
			if (s.active) n++;
		}
		return n;
	}

	/** Seat to move, or -1. */
	public int turnIndex() {
		return phase == Phase.PLAYING && table != null ? table.turn() : -1;
	}

	public List<Integer> myHand() {
		return meIdx < 0 || table == null ? List.of() : table.hand(meIdx);
	}

	public boolean iWantRematch() {
		return meIdx >= 0 && seats.get(meIdx).wantRematch;
	}

	public boolean othersWantRematch() {
		for (int i = 0; i < seats.size(); i++) {
			if (i != meIdx && seats.get(i).active && seats.get(i).wantRematch) return true;
		}
		return false;
	}

	public List<String> rematchWaitingOn() {
		List<String> out = new ArrayList<>();
		for (int i = 0; i < seats.size(); i++) {
			Seat s = seats.get(i);
			if (i != meIdx && s.active && !s.wantRematch) out.add(s.name);
		}
		return out;
	}

	@Override
	public boolean isMyTurn() {
		return meIdx >= 0 && !isEnded() && phase == Phase.PLAYING && table.turn() == meIdx && seats.get(meIdx).active;
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		return switch (phase) {
			case SEEDING -> "Shuffling the deck";
			case PLAYING -> {
				String who = isMyTurn() ? "Your turn" : seats.get(table.turn()).name + "'s turn";
				yield meIdx < 0 ? who : who + "  ·  " + table.hand(meIdx).size() + " cards";
			}
			case OVER -> resultText;
		};
	}

	// ----- what I can do -----

	public boolean canPlay(int card) {
		return isMyTurn() && table.canPlay(meIdx, card);
	}

	public boolean canDraw() {
		return isMyTurn() && table.canDraw(meIdx);
	}

	public boolean canPass() {
		return isMyTurn() && table.canPass(meIdx);
	}

	public boolean canTake() {
		return isMyTurn() && table.canTake(meIdx);
	}

	/** "Last card!" can be said on my turn while I hold two cards (it goes with the play that leaves one). */
	public boolean canCall() {
		return isMyTurn() && table.hand(meIdx).size() == 2;
	}

	// ----- seed exchange -----

	private void startSeeding() {
		starter = nextActiveSeat(starter, true);
		epochSeats.clear();
		for (int i = 0; i < seats.size(); i++) {
			Seat s = seats.get((starter + i) % seats.size());
			s.hash = null;
			s.seed = null;
			if (s.active) epochSeats.add(s);
		}
		if (meIdx < 0) {
			revealSent = true; // spectators only collect everyone's seeds
			return;
		}
		mySeed = randomHex();
		myNonce = randomHex();
		revealSent = false;
		String hash = HexFormat.of().formatHex(sha256(mySeed + ":" + myNonce));
		seats.get(meIdx).hash = hash;
		JsonObject d = data("seed_commit");
		d.addProperty("epoch", epoch);
		d.addProperty("hash", hash);
		if (iAmHost()) d.addProperty("stacking", stacking);
		sendData(d);
	}

	private void maybeRevealSeed() {
		if (revealSent) return;
		for (Seat s : epochSeats) {
			if (s.hash == null) return;
		}
		revealSent = true;
		seats.get(meIdx).seed = mySeed;
		JsonObject d = data("seed_reveal");
		d.addProperty("epoch", epoch);
		d.addProperty("seed", mySeed);
		d.addProperty("nonce", myNonce);
		sendData(d);
		maybeDeal();
	}

	private void maybeDeal() {
		if (phase != Phase.SEEDING || !revealSent) return;
		List<String> seeds = new ArrayList<>();
		for (Seat s : epochSeats) {
			if (s.seed == null) return;
			seeds.add(s.seed);
		}
		long seed = ColorburstRules.seedOf(sha256(String.join(":", seeds) + ":" + id() + ":" + round + ":" + epoch));
		int[] order = new int[epochSeats.size()];
		for (int i = 0; i < order.length; i++) order[i] = seats.indexOf(epochSeats.get(i));
		boolean[] active = new boolean[seats.size()];
		for (int i = 0; i < active.length; i++) active[i] = seats.get(i).active;
		table = new ColorburstRules.Table(seats.size(), seed, stacking, order, active);
		phase = Phase.PLAYING;
		long now = MinigamesClient.now();
		topAt = now;
		lastMoveAt = now;
		lastMoveText = "Dealt 7 cards each" + (stacking ? "  ·  stacking is on" : "");
	}

	// ----- local actions -----

	/** Plays a card from my hand; chosen is the colour for a wild; call says "Last card!" with it. */
	public void play(int card, int chosen, boolean call) {
		if (!canPlay(card)) return;
		if (ColorburstRules.isWild(card) && (chosen < 0 || chosen >= ColorburstRules.COLORS)) return;
		JsonObject d = data("play");
		d.addProperty("card", card);
		if (ColorburstRules.isWild(card)) d.addProperty("color", chosen);
		if (call) d.addProperty("call", true);
		sendData(d);
		applyPlay(meIdx, card, chosen, call);
	}

	public void draw() {
		if (!canDraw()) return;
		sendData(data("draw"));
		applySimple(meIdx, "draw");
	}

	public void pass() {
		if (!canPass()) return;
		sendData(data("pass"));
		applySimple(meIdx, "pass");
	}

	public void take() {
		if (!canTake()) return;
		sendData(data("take"));
		applySimple(meIdx, "take");
	}

	public void requestRematch() {
		if (phase != Phase.OVER || meIdx < 0 || seats.get(meIdx).wantRematch || isEnded()) return;
		seats.get(meIdx).wantRematch = true;
		sendData(data("rematch"));
		checkRematch();
	}

	// ----- messages -----

	@Override
	public void onData(JsonObject data) {
		onData(opponent(), data);
	}

	@Override
	public void onSpectatorData(String from, JsonObject data) {
		onData(from, data);
	}

	@Override
	public void onData(String from, JsonObject data) {
		if (intOf(data, "round") != round) return;
		int idx = indexOf(from);
		if (idx < 0 || idx == meIdx) return;
		Seat s = seats.get(idx);
		int e = intOf(data, "epoch");
		switch (str(data, "type")) {
			case "seed_commit" -> {
				if (phase != Phase.SEEDING || e != epoch || !epochSeats.contains(s) || s.hash != null || !data.has("hash")) return;
				s.hash = str(data, "hash");
				// the host's rule choice; spectators don't know the host and take it from whoever sends it
				if (data.has("stacking") && (host == null ? true : host.equalsIgnoreCase(s.name))) {
					try {
						stacking = data.get("stacking").getAsBoolean();
					} catch (RuntimeException ignored) {
					}
				}
				if (meIdx >= 0) maybeRevealSeed();
			}
			case "seed_reveal" -> {
				if (phase != Phase.SEEDING || e != epoch || s.hash == null || s.seed != null) return;
				String seed = str(data, "seed"), nonce = str(data, "nonce");
				if (!HexFormat.of().formatHex(sha256(seed + ":" + nonce)).equals(s.hash)) {
					fail(s);
					return;
				}
				s.seed = seed;
				maybeDeal();
			}
			case "play" -> {
				if (phase != Phase.PLAYING || !s.active) return;
				int card = intOf(data, "card");
				int color = data.has("color") ? intOf(data, "color") : -1;
				boolean call = data.has("call") && bool(data, "call");
				if (!table.canPlay(idx, card) || (ColorburstRules.isWild(card) && (color < 0 || color >= ColorburstRules.COLORS))) {
					fail(s);
					return;
				}
				applyPlay(idx, card, color, call);
				moved(s);
			}
			case "draw", "pass", "take" -> {
				if (phase != Phase.PLAYING || !s.active) return;
				String type = str(data, "type");
				boolean ok = switch (type) {
					case "draw" -> table.canDraw(idx);
					case "pass" -> table.canPass(idx);
					default -> table.canTake(idx);
				};
				if (!ok) {
					fail(s);
					return;
				}
				applySimple(idx, type);
				moved(s);
			}
			case "rematch" -> {
				if (phase != Phase.OVER || !s.active || s.wantRematch) return;
				s.wantRematch = true;
				if (!checkRematch()) MinigamesClient.state().onRematchRequested(this, s.name);
			}
			default -> {
			}
		}
	}

	private void moved(Seat s) {
		if (phase == Phase.PLAYING && isMyTurn()) MinigamesClient.state().onOpponentMoved(this, s.name);
	}

	@Override
	public void onMemberLeft(String name) {
		int idx = indexOf(name);
		if (idx < 0 || idx == meIdx) return;
		Seat s = seats.get(idx);
		if (!s.active) return;
		s.active = false;
		s.wantRematch = false;
		lastMoveText = s.name + " left";
		lastMoveAt = MinigamesClient.now();
		switch (phase) {
			case SEEDING -> {
				if (s.seed == null) {
					// nobody could have dealt without their seed: shuffle again without them
					epoch++;
					startSeeding();
				}
			}
			case PLAYING -> {
				table.leave(idx);
				lastMoveText = s.name + " left: their cards are out of play";
			}
			case OVER -> checkRematch();
		}
	}

	private void fail(Seat s) {
		MinigamesClient.state().abort(this, s.name + "'s move didn't verify");
	}

	// ----- applying moves (identically on every client) -----

	private String who(int idx) {
		return idx == meIdx ? "You" : seats.get(idx).name;
	}

	private void applyPlay(int idx, int card, int chosen, boolean call) {
		table.play(idx, card, chosen, call);
		long now = MinigamesClient.now();
		topAt = now;
		lastMoveAt = now;
		StringBuilder t = new StringBuilder(caughtText());
		t.append(who(idx)).append(" played ").append(ColorburstRules.name(card));
		if (ColorburstRules.isWild(card)) t.append(", ").append(ColorburstRules.COLOR_NAMES[table.color()]);
		if (table.victim() >= 0) t.append(": ").append(who(table.victim())).append(" drew ").append(table.victimDrew());
		else if (table.skipped() >= 0) t.append(": ").append(who(table.skipped())).append(table.skipped() == meIdx ? " are" : " is").append(" skipped");
		else if (table.pending() > 0) t.append(": +").append(table.pending()).append(" waiting");
		if (table.called(idx)) t.append("  ·  Last card!");
		lastMoveText = t.toString();
		if (table.over()) win(idx);
	}

	private void applySimple(int idx, String type) {
		switch (type) {
			case "draw" -> table.draw(idx);
			case "pass" -> table.pass(idx);
			default -> table.take(idx);
		}
		lastMoveAt = MinigamesClient.now();
		String c = caughtText();
		lastMoveText = c + switch (type) {
			case "draw" -> table.lastDrew() == 0 ? who(idx) + " couldn't draw: the deck is empty"
					: who(idx) + " drew a card" + (table.turn() == idx ? "" : idx == meIdx ? " and couldn't play it" : "");
			case "pass" -> who(idx) + " kept the card";
			default -> who(idx) + " took " + table.lastDrew();
		};
	}

	private String caughtText() {
		if (table.caught() < 0) return "";
		int c = table.caught();
		return who(c) + " didn't say \"Last card!\": +2.  ";
	}

	private void win(int idx) {
		phase = Phase.OVER;
		overAt = MinigamesClient.now();
		seats.get(idx).wins++;
		for (Seat s : seats) s.wantRematch = false;
		resultText = idx == meIdx ? "You win!" : seats.get(idx).name + " wins";
		if (recordedRound == round || isEnded() || meIdx < 0) return;
		recordedRound = round;
		reportOutcome(List.of(seats.get(idx).name));
		if (idx == meIdx) {
			for (int i = 0; i < seats.size(); i++) {
				if (i != meIdx && seats.get(i).active) recordStat(seats.get(i).name, Stats.Result.WIN);
			}
			reportWin(round);
		} else {
			recordStat(seats.get(idx).name, Stats.Result.LOSS);
		}
	}

	/** Starts the next game once everyone still at the table has asked. Returns true if it did. */
	private boolean checkRematch() {
		if (phase != Phase.OVER || isEnded() || (meIdx >= 0 && !seats.get(meIdx).active) || activeCount() < 2) return false;
		for (Seat s : seats) {
			if (s.active && !s.wantRematch) return false;
		}
		wagerNextRound();
		round++;
		epoch = 0;
		starter = nextActiveSeat(starter, false);
		phase = Phase.SEEDING;
		table = null;
		for (Seat s : seats) s.wantRematch = false;
		lastMoveText = "";
		resultText = "";
		startSeeding();
		return true;
	}

	// ----- helpers -----

	private int indexOf(String name) {
		for (int i = 0; i < seats.size(); i++) {
			if (seats.get(i).name.equalsIgnoreCase(name)) return i;
		}
		return -1;
	}

	private int nextActiveSeat(int idx, boolean inclusive) {
		int n = seats.size();
		for (int k = inclusive ? 0 : 1; k <= n; k++) {
			int i = Math.floorMod(idx + k, n);
			if (seats.get(i).active) return i;
		}
		return idx;
	}

	private JsonObject data(String type) {
		JsonObject d = new JsonObject();
		d.addProperty("type", type);
		d.addProperty("round", round);
		return d;
	}

	private static String str(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
		} catch (RuntimeException e) {
			return "";
		}
	}

	private static int intOf(JsonObject o, String key) {
		try {
			return o.has(key) ? o.get(key).getAsInt() : -1;
		} catch (RuntimeException e) {
			return -1;
		}
	}

	private static boolean bool(JsonObject o, String key) {
		try {
			return o.get(key).getAsBoolean();
		} catch (RuntimeException e) {
			return false;
		}
	}

	private static String randomHex() {
		byte[] b = new byte[16];
		RANDOM.nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

	private static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
