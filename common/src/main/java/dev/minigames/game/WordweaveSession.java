package dev.minigames.game;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;
import dev.minigames.game.WordweaveRules.Placed;

/**
 * Wordweave, a crossword-tile game for 2 to 4 players.
 *
 * <p>The shared bag is fair without trusting anyone: every player commits to a random seed, then
 * all reveal, and the seeds (in turn order, starter first) seed one deterministic shuffle. Every
 * client then draws the same tiles in the same order, so each knows every rack and re-checks every
 * move it receives: tiles must come from the mover's rack, the placement must be legal, every word
 * must be in the word list and the score must match.
 *
 * <p>The relay delivers every player's messages to everyone in the same order, which keeps all
 * clients in step, including when someone leaves part way through.
 */
public final class WordweaveSession extends GameSession {
	public enum Phase { SEEDING, PLAYING, OVER }

	public enum Outcome { WIN, LOSS, DRAW }

	/** One seat at the table. Seats stay in the list after their player leaves, marked inactive. */
	public static final class Seat {
		private final String name;
		private boolean active = true;
		private final List<Character> rack = new ArrayList<>();
		private int score;
		private boolean wantRematch;
		private String hash, seed;

		Seat(String name) {
			this.name = name;
		}

		public String name() {
			return name;
		}

		public boolean active() {
			return active;
		}

		public int score() {
			return score;
		}

		public int rackSize() {
			return rack.size();
		}

		/** The tiles on this seat's rack (every client knows them: the bag is shared). */
		public List<Character> rack() {
			return Collections.unmodifiableList(rack);
		}

		public boolean wantsRematch() {
			return wantRematch;
		}
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final List<Seat> seats = new ArrayList<>();
	private final int meIdx;
	private int round = 1;
	/** Restarts of the seed exchange within a round (someone left before revealing). */
	private int epoch;
	private int starter;
	private Phase phase = Phase.SEEDING;

	// seed exchange
	private String mySeed, myNonce;
	private boolean revealSent;
	/** Everyone taking part in this seed exchange, starter first. */
	private final List<Seat> epochSeats = new ArrayList<>();

	// game
	private WordweaveRules.Bag bag;
	private final char[] board = new char[WordweaveRules.SIZE * WordweaveRules.SIZE];
	private final boolean[] blanks = new boolean[WordweaveRules.SIZE * WordweaveRules.SIZE];
	private final long[] placedAt = new long[WordweaveRules.SIZE * WordweaveRules.SIZE];
	private final boolean[] lastMove = new boolean[WordweaveRules.SIZE * WordweaveRules.SIZE];
	private int turn = -1;
	private int scoreless;
	private String lastMoveText = "";
	private long lastMoveAt;
	/** Bumped whenever my rack changes, so the screen knows to refresh its view of it. */
	private int rackVersion;

	private Outcome outcome;
	private String resultText = "";
	private long overAt;
	private int recordedRound;

	public WordweaveSession(Info info) {
		super(info);
		for (String p : info.players()) seats.add(new Seat(p));
		int mine = indexOf(info.me());
		if (spectating()) {
			mine = -1; // watching: no seat of my own
		} else if (mine < 0) {
			seats.add(new Seat(info.me()));
			mine = seats.size() - 1;
		}
		meIdx = mine;
		starter = 0;
		WordweaveDictionary.preload();
		startSeeding();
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

	/** Seat index of the player to move, or -1. */
	public int turnIndex() {
		return phase == Phase.PLAYING ? turn : -1;
	}

	public boolean isGroup() {
		return seats.size() > 2;
	}

	public int activeCount() {
		int n = 0;
		for (Seat s : seats) {
			if (s.active) n++;
		}
		return n;
	}

	public char letter(int cell) {
		return board[cell];
	}

	public boolean isBlank(int cell) {
		return blanks[cell];
	}

	public long placedAt(int cell) {
		return placedAt[cell];
	}

	public boolean inLastMove(int cell) {
		return lastMove[cell];
	}

	public List<Character> myRack() {
		return meIdx < 0 ? List.of() : Collections.unmodifiableList(mySeat().rack);
	}

	/** Copies of the board for the computer player: letters (0 = empty) and which are blanks. */
	public char[] boardCopy() {
		return board.clone();
	}

	public boolean[] blanksCopy() {
		return blanks.clone();
	}

	public int rackVersion() {
		return rackVersion;
	}

	public int bagSize() {
		return bag == null ? WordweaveRules.fullBag().size() : bag.size();
	}

	@Override
	protected int winPoints() {
		return myScore();
	}

	public int myScore() {
		return meIdx < 0 ? 0 : mySeat().score;
	}

	public String lastMoveText() {
		return lastMoveText;
	}

	public long lastMoveAt() {
		return lastMoveAt;
	}

	public boolean canSwap() {
		return isMyTurn() && bag != null && bag.size() >= WordweaveRules.RACK;
	}

	public Outcome outcome() {
		return outcome;
	}

	public String resultText() {
		return resultText;
	}

	public long overAt() {
		return overAt;
	}

	public boolean iWantRematch() {
		return meIdx >= 0 && mySeat().wantRematch;
	}

	/** True when another player still at the table has asked for a rematch. */
	public boolean othersWantRematch() {
		for (Seat s : seats) {
			if (s != mySeat() && s.active && s.wantRematch) return true;
		}
		return false;
	}

	/** Players still at the table who haven't asked for a rematch yet. */
	public List<String> rematchWaitingOn() {
		List<String> out = new ArrayList<>();
		for (Seat s : seats) {
			if (s != mySeat() && s.active && !s.wantRematch) out.add(s.name);
		}
		return out;
	}

	@Override
	public boolean isMyTurn() {
		return meIdx >= 0 && !isEnded() && phase == Phase.PLAYING && turn == meIdx && mySeat().active;
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		return switch (phase) {
			case SEEDING -> "Shuffling the bag";
			case PLAYING -> {
				String who = isMyTurn() ? "Your turn" : seats.get(turn).name + "'s turn";
				if (meIdx < 0) yield who;
				if (seats.size() == 2) yield who + "  ·  " + mySeat().score + "-" + seats.get(1 - meIdx).score;
				yield who + "  ·  you have " + mySeat().score;
			}
			case OVER -> resultText;
		};
	}

	/** Checks a move the local player is building, for the live preview. */
	public WordweaveRules.Result preview(List<Placed> placed) {
		return WordweaveRules.evaluate(board, blanks, placed, WordweaveDictionary::contains);
	}

	// ----- seed exchange -----

	private void startSeeding() {
		starter = nextActive(starter, true);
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
		String hash = HexFormat.of().formatHex(WordweaveRules.sha256(mySeed + ":" + myNonce));
		mySeat().hash = hash;
		JsonObject d = data("seed_commit");
		d.addProperty("epoch", epoch);
		d.addProperty("hash", hash);
		sendData(d);
	}

	private static String randomHex() {
		byte[] b = new byte[16];
		RANDOM.nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

	private void maybeRevealSeed() {
		if (revealSent) return;
		for (Seat s : epochSeats) {
			if (s.hash == null) return;
		}
		revealSent = true;
		mySeat().seed = mySeed;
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
		bag = new WordweaveRules.Bag(WordweaveRules.combineSeeds(seeds));
		// everyone in the exchange draws in turn order, starter first; tiles of anyone who has
		// already left go out of play, so every client draws the same way
		for (Seat s : epochSeats) {
			s.rack.clear();
			s.rack.addAll(bag.draw(WordweaveRules.RACK));
			if (!s.active) s.rack.clear();
		}
		rackVersion++;
		turn = nextActive(starter, true);
		phase = Phase.PLAYING;
		lastMoveAt = MinigamesClient.now();
	}

	// ----- local actions -----

	/** Plays tiles from my rack. Returns an error message, or "" on success. */
	public String play(List<Placed> placed) {
		if (!isMyTurn()) return "Not your turn";
		if (!WordweaveDictionary.isAvailable()) return "Word list isn't loaded";
		List<Character> rest = takeFromRack(mySeat().rack, placed);
		if (rest == null) return "Those tiles aren't on your rack";
		WordweaveRules.Result r = preview(placed);
		if (!r.ok()) return r.error().isEmpty() ? "Not a word: " + String.join(", ", r.invalidWords()) : r.error();

		JsonObject d = data("play");
		JsonArray arr = new JsonArray();
		for (Placed p : placed) {
			JsonObject t = new JsonObject();
			t.addProperty("x", p.cell() % WordweaveRules.SIZE);
			t.addProperty("y", p.cell() / WordweaveRules.SIZE);
			t.addProperty("letter", String.valueOf(p.letter()));
			t.addProperty("blank", p.blank());
			arr.add(t);
		}
		d.add("tiles", arr);
		d.addProperty("score", r.score());
		sendData(d);
		applyPlay(meIdx, placed, rest, r);
		return "";
	}

	public void pass() {
		if (!isMyTurn()) return;
		sendData(data("pass"));
		applyPass(meIdx);
	}

	/** Swaps the tiles at these positions of my rack (canonical order). */
	public void swap(List<Integer> indices) {
		if (!canSwap() || indices.isEmpty()) return;
		List<Integer> idx = cleanIndices(indices, mySeat().rack.size());
		if (idx == null) return;
		JsonObject d = data("swap");
		JsonArray arr = new JsonArray();
		for (int i : idx) arr.add(i);
		d.add("indices", arr);
		sendData(d);
		applySwap(meIdx, idx);
	}

	/**
	 * Resigns. With two players left the other one wins and a rematch is possible; in a bigger game
	 * I drop out (a loss against everyone still playing) and the rest play on.
	 */
	public void resign() {
		if (phase == Phase.OVER || isEnded()) return;
		sendData(data("resign"));
		onResign(meIdx);
	}

	public void requestRematch() {
		if (phase != Phase.OVER || mySeat().wantRematch || isEnded()) return;
		mySeat().wantRematch = true;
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
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		int idx = indexOf(from);
		if (idx < 0 || idx == meIdx) return;
		Seat s = seats.get(idx);
		int e = data.has("epoch") ? data.get("epoch").getAsInt() : -1;
		switch (type) {
			case "seed_commit" -> {
				if (phase != Phase.SEEDING || e != epoch || !epochSeats.contains(s) || s.hash != null || !data.has("hash")) return;
				s.hash = data.get("hash").getAsString();
				maybeRevealSeed();
			}
			case "seed_reveal" -> {
				if (phase != Phase.SEEDING || e != epoch || s.hash == null || s.seed != null) return;
				String seed = str(data, "seed"), nonce = str(data, "nonce");
				if (!HexFormat.of().formatHex(WordweaveRules.sha256(seed + ":" + nonce)).equals(s.hash)) {
					fail(s);
					return;
				}
				s.seed = seed;
				maybeDeal();
			}
			case "play" -> {
				if (phase == Phase.PLAYING && turn == idx && s.active) onPlay(idx, data);
			}
			case "pass" -> {
				if (phase == Phase.PLAYING && turn == idx && s.active) {
					applyPass(idx);
					MinigamesClient.state().onOpponentMoved(this, s.name);
				}
			}
			case "swap" -> {
				if (phase != Phase.PLAYING || turn != idx || !s.active) return;
				List<Integer> list = new ArrayList<>();
				try {
					for (JsonElement el : data.getAsJsonArray("indices")) list.add(el.getAsInt());
				} catch (RuntimeException ex) {
					list = null;
				}
				List<Integer> clean = list == null ? null : cleanIndices(list, s.rack.size());
				if (clean == null || clean.isEmpty() || bag.size() < WordweaveRules.RACK) {
					fail(s);
					return;
				}
				applySwap(idx, clean);
				MinigamesClient.state().onOpponentMoved(this, s.name);
			}
			case "resign" -> {
				if (phase != Phase.OVER && s.active) onResign(idx);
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

	@Override
	public void onMemberLeft(String name) {
		int idx = indexOf(name);
		if (idx < 0 || idx == meIdx) return;
		Seat s = seats.get(idx);
		if (!s.active) return; // already out (resigned)
		s.active = false;
		s.wantRematch = false;
		lastMoveText = s.name + " left";
		lastMoveAt = MinigamesClient.now();
		switch (phase) {
			case SEEDING -> {
				if (s.seed == null) {
					// nobody could have dealt without their seed: start the exchange again without them
					epoch++;
					startSeeding();
				}
				// otherwise their seed still counts and their tiles go out of play when dealt
			}
			case PLAYING -> {
				s.rack.clear();
				if (turn == idx) turn = nextActive(idx, false);
				if (scoreless >= WordweaveRules.maxScoreless(activeCount())) endScoreless();
			}
			case OVER -> {
				s.rack.clear();
				checkRematch();
			}
		}
	}

	private void fail(Seat s) {
		MinigamesClient.state().abort(this, (isGroup() ? s.name + "'s" : "Opponent's") + " move didn't verify");
	}

	private void onPlay(int idx, JsonObject data) {
		Seat s = seats.get(idx);
		List<Placed> placed = new ArrayList<>();
		try {
			for (JsonElement e : data.getAsJsonArray("tiles")) {
				JsonObject t = e.getAsJsonObject();
				int x = t.get("x").getAsInt(), y = t.get("y").getAsInt();
				String letter = t.get("letter").getAsString();
				if (x < 0 || y < 0 || x >= WordweaveRules.SIZE || y >= WordweaveRules.SIZE || letter.length() != 1) throw new IllegalArgumentException();
				placed.add(new Placed(y * WordweaveRules.SIZE + x, Character.toUpperCase(letter.charAt(0)), t.get("blank").getAsBoolean()));
			}
		} catch (RuntimeException e) {
			fail(s);
			return;
		}
		List<Character> rest = takeFromRack(s.rack, placed);
		WordweaveRules.Result r = rest == null ? null : preview(placed);
		int claimed = data.has("score") ? data.get("score").getAsInt() : -1;
		if (r == null || !r.ok() || r.score() != claimed) {
			fail(s);
			return;
		}
		applyPlay(idx, placed, rest, r);
		MinigamesClient.state().onOpponentMoved(this, s.name);
	}

	// ----- applying moves (identically on every client) -----

	private String who(int idx) {
		return idx == meIdx ? "You" : seats.get(idx).name;
	}

	private void applyPlay(int idx, List<Placed> placed, List<Character> rest, WordweaveRules.Result r) {
		long now = MinigamesClient.now();
		Arrays.fill(lastMove, false);
		for (Placed p : placed) {
			board[p.cell()] = p.letter();
			blanks[p.cell()] = p.blank();
			placedAt[p.cell()] = now;
			lastMove[p.cell()] = true;
		}
		Seat s = seats.get(idx);
		s.rack.clear();
		s.rack.addAll(rest);
		s.rack.addAll(bag.draw(WordweaveRules.RACK - s.rack.size()));
		if (idx == meIdx) rackVersion++;
		s.score += r.score();
		scoreless = r.score() > 0 ? 0 : scoreless + 1;

		String main = "";
		for (WordweaveRules.Word w : r.words()) {
			if (w.text().length() > main.length()) main = w.text();
		}
		lastMoveText = who(idx) + " played " + main + " for " + r.score() + (placed.size() == WordweaveRules.RACK ? " (Weave bonus!)" : "");
		lastMoveAt = now;

		if (s.rack.isEmpty() && bag.size() == 0) {
			// going out: gain everyone else's rack value, and they each lose their own
			for (Seat o : seats) {
				if (o == s || !o.active) continue;
				int v = WordweaveRules.rackValue(o.rack);
				o.score -= v;
				s.score += v;
			}
			endByScore(who(idx) + " used every tile");
			return;
		}
		turn = nextActive(idx, false);
		if (scoreless >= WordweaveRules.maxScoreless(activeCount())) endScoreless();
	}

	private void applyPass(int idx) {
		lastMoveText = who(idx) + " passed";
		lastMoveAt = MinigamesClient.now();
		Arrays.fill(lastMove, false);
		turn = nextActive(idx, false);
		scoreless++;
		if (scoreless >= WordweaveRules.maxScoreless(activeCount())) endScoreless();
	}

	private void applySwap(int idx, List<Integer> indices) {
		Seat s = seats.get(idx);
		List<Character> returned = new ArrayList<>();
		// remove from the highest index down so the others stay put
		List<Integer> sorted = new ArrayList<>(indices);
		sorted.sort(Collections.reverseOrder());
		for (int i : sorted) returned.add(0, s.rack.remove(i));
		s.rack.addAll(bag.draw(returned.size()));
		bag.putBack(returned);
		if (idx == meIdx) rackVersion++;
		lastMoveText = who(idx) + " swapped " + returned.size() + (returned.size() == 1 ? " tile" : " tiles");
		lastMoveAt = MinigamesClient.now();
		Arrays.fill(lastMove, false);
		turn = nextActive(idx, false);
		scoreless++;
		if (scoreless >= WordweaveRules.maxScoreless(activeCount())) endScoreless();
	}

	private void onResign(int idx) {
		Seat s = seats.get(idx);
		if (activeCount() <= 2) {
			// head to head: the other player wins
			Map<String, Stats.Result> rec = new LinkedHashMap<>();
			Seat other = null;
			for (Seat o : seats) {
				if (o != s && o.active) other = o;
			}
			if (meIdx >= 0 && other != null) reportOutcome(List.of(other.name));
			if (idx == meIdx) {
				if (other != null) rec.put(other.name, Stats.Result.LOSS);
				finish(Outcome.LOSS, "You resigned", rec);
			} else {
				rec.put(s.name, Stats.Result.WIN);
				finish(other == mySeat() ? Outcome.WIN : Outcome.LOSS, s.name + " resigned" + (other == mySeat() ? ", you win" : ""), rec);
			}
			return;
		}
		// bigger game: they drop out and the rest play on
		s.active = false;
		s.rack.clear();
		s.wantRematch = false;
		if (idx == meIdx) {
			Map<String, Stats.Result> rec = new LinkedHashMap<>();
			for (Seat o : seats) {
				if (o.active) rec.put(o.name, Stats.Result.LOSS);
			}
			finish(Outcome.LOSS, "You resigned", rec);
			MinigamesClient.state().abort(this, "You resigned");
			return;
		}
		if (recordedRound != round && meIdx >= 0) recordStat(s.name, Stats.Result.WIN);
		lastMoveText = s.name + " resigned";
		lastMoveAt = MinigamesClient.now();
		if (phase == Phase.PLAYING) {
			if (turn == idx) turn = nextActive(idx, false);
			if (scoreless >= WordweaveRules.maxScoreless(activeCount())) endScoreless();
		} else if (phase == Phase.SEEDING && s.seed == null) {
			epoch++;
			startSeeding();
		}
	}

	private void endScoreless() {
		for (Seat s : seats) {
			if (s.active) s.score -= WordweaveRules.rackValue(s.rack);
		}
		endByScore(activeCount() == 2 ? "Six scoreless turns in a row" : "Three rounds without a score");
	}

	private void endByScore(String why) {
		Seat me = mySeat();
		int best = Integer.MIN_VALUE;
		for (Seat s : seats) {
			if (s.active) best = Math.max(best, s.score);
		}
		List<Seat> top = new ArrayList<>();
		for (Seat s : seats) {
			if (s.active && s.score == best) top.add(s);
		}
		Map<String, Stats.Result> rec = new LinkedHashMap<>();
		for (Seat s : seats) {
			if (me == null || s == me || !s.active) continue;
			rec.put(s.name, me.score > s.score ? Stats.Result.WIN : me.score < s.score ? Stats.Result.LOSS : Stats.Result.DRAW);
		}
		Outcome o = !top.contains(me) ? Outcome.LOSS : top.size() == 1 ? Outcome.WIN : Outcome.DRAW;
		if (me != null && phase != Phase.OVER) {
			// a tie for first is a draw for the wager: everyone still in gets their stake back
			reportOutcome(top.size() == 1 ? List.of(top.get(0).name) : List.of());
		}
		String text;
		if (me == null) {
			// spectating
			if (top.size() == 1) text = top.get(0).name + " wins with " + best;
			else {
				List<String> names = new ArrayList<>();
				for (Seat s : top) names.add(s.name);
				text = "Tie at " + best + ": " + String.join(", ", names);
			}
			o = top.size() == 1 ? Outcome.WIN : Outcome.DRAW;
		} else if (activeCount() == 2) {
			Seat other = null;
			for (Seat s : seats) {
				if (s != me && s.active) other = s;
			}
			int theirs = other == null ? 0 : other.score;
			text = switch (o) {
				case WIN -> "You win " + me.score + " to " + theirs;
				case LOSS -> (other == null ? "?" : other.name) + " wins " + theirs + " to " + me.score;
				case DRAW -> "Draw, " + me.score + " each";
			};
		} else if (top.size() == 1) {
			text = (top.get(0) == me ? "You win" : top.get(0).name + " wins") + " with " + best;
		} else {
			List<String> names = new ArrayList<>();
			for (Seat s : top) names.add(s == me ? "you" : s.name);
			text = "Tie at " + best + ": " + String.join(", ", names);
		}
		finish(o, text, rec);
		lastMoveText = why;
	}

	private void finish(Outcome o, String text, Map<String, Stats.Result> records) {
		if (phase == Phase.OVER) return;
		phase = Phase.OVER;
		outcome = o;
		resultText = text;
		overAt = MinigamesClient.now();
		for (Seat s : seats) s.wantRematch = false;
		if (recordedRound != round && !isEnded()) {
			recordedRound = round;
			for (Map.Entry<String, Stats.Result> e : records.entrySet()) recordStat(e.getKey(), e.getValue());
			if (o == Outcome.WIN && meIdx >= 0) reportWin(round);
		}
	}

	/** Starts the next round once everyone still at the table has asked. Returns true if it did. */
	private boolean checkRematch() {
		if (phase != Phase.OVER || isEnded() || (meIdx >= 0 && !mySeat().active)) return false;
		for (Seat s : seats) {
			if (s.active && !s.wantRematch) return false;
		}
		newRound();
		return true;
	}

	private void newRound() {
		wagerNextRound();
		round++;
		epoch = 0;
		starter = nextActive(starter, false);
		phase = Phase.SEEDING;
		bag = null;
		for (Seat s : seats) {
			s.rack.clear();
			s.score = 0;
			s.wantRematch = false;
		}
		rackVersion++;
		Arrays.fill(board, (char) 0);
		Arrays.fill(blanks, false);
		Arrays.fill(placedAt, 0L);
		Arrays.fill(lastMove, false);
		turn = -1;
		scoreless = 0;
		lastMoveText = "";
		outcome = null;
		resultText = "";
		overAt = 0;
		startSeeding();
	}

	// ----- helpers -----

	private Seat mySeat() {
		return meIdx < 0 ? null : seats.get(meIdx);
	}

	private int indexOf(String name) {
		for (int i = 0; i < seats.size(); i++) {
			if (seats.get(i).name.equalsIgnoreCase(name)) return i;
		}
		return -1;
	}

	/** The next active seat after idx (or idx itself first when inclusive), going round the table. */
	private int nextActive(int idx, boolean inclusive) {
		int n = seats.size();
		for (int k = inclusive ? 0 : 1; k <= n; k++) {
			int i = Math.floorMod(idx + k, n);
			if (seats.get(i).active) return i;
		}
		return idx;
	}

	/** The rack left after taking the placed tiles out of it, or null if it doesn't hold them. */
	static List<Character> takeFromRack(List<Character> rack, List<Placed> placed) {
		List<Character> rest = new ArrayList<>(rack);
		for (Placed p : placed) {
			Character need = p.blank() ? WordweaveRules.BLANK : p.letter();
			if (!rest.remove(need)) return null;
		}
		return rest;
	}

	private static List<Integer> cleanIndices(List<Integer> indices, int size) {
		List<Integer> out = new ArrayList<>();
		for (int i : indices) {
			if (i < 0 || i >= size || out.contains(i)) return null;
			out.add(i);
		}
		return out;
	}

	private JsonObject data(String type) {
		JsonObject d = new JsonObject();
		d.addProperty("type", type);
		d.addProperty("round", round);
		return d;
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}
}
