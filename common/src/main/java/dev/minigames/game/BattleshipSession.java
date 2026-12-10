package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Battleship on a 10x10 grid with the classic fleet.
 *
 * <p>Fairness: when a player is ready they send a hash of their layout plus a random nonce. During
 * the battle each side answers the other's shots honestly from its own board. When the game ends
 * both reveal layout and nonce, and each side checks the reveal against the hash and against every
 * hit/miss/sunk answer it was given. A board that doesn't check out isn't counted.
 */
public final class BattleshipSession extends GameSession {
	public static final int N = 10;
	public static final String[] SHIP_NAMES = {"Carrier", "Battleship", "Cruiser", "Submarine", "Destroyer"};
	public static final int[] SHIP_SIZES = {5, 4, 3, 3, 2};
	public static final int SHIPS = SHIP_SIZES.length;
	public static final int NONE = 0, MISS = 1, HIT = 2;

	public enum Phase { PLACING, BATTLE, OVER }

	/** A ship's position: top-left cell and direction. x = -1 means not placed. */
	public static final class Ship {
		public int x = -1, y = -1;
		public boolean horizontal = true;

		public boolean placed() {
			return x >= 0;
		}
	}

	/** An enemy ship we've sunk, with the cells its owner reported. */
	public record Sunk(int index, String name, int[] cells) {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private int round = 1;
	private boolean iStartRound;
	private Phase phase = Phase.PLACING;
	private final Ship[] ships = new Ship[SHIPS];
	private boolean iReady;
	private String myNonce;
	private String theirHash;
	private long battleStartedAt;

	private boolean myShot;
	private int pendingShot = -1;
	private long pendingAt;
	private final int[] myShots = new int[N * N], theirShots = new int[N * N];
	private final long[] myShotAt = new long[N * N], theirShotAt = new long[N * N];
	private final Map<Integer, Boolean> reported = new HashMap<>();
	private final List<Sunk> enemySunk = new ArrayList<>();

	private boolean iWon;
	private long overAt;
	/** null while waiting for the opponent's reveal, then whether their board checked out. */
	private Boolean verified;
	private Ship[] theirShips;
	private Ship[] specShips;

	private boolean iWantRematch, theyWantRematch;
	private int myWins, theirWins;
	private int recordedRound;

	public BattleshipSession(Info info) {
		super(info);
		this.iStartRound = info.iStart();
		for (int i = 0; i < SHIPS; i++) ships[i] = new Ship();
	}

	// ----- state for the screen -----

	public Phase phase() {
		return phase;
	}

	public Ship ship(int i) {
		return ships[i];
	}

	public boolean iReady() {
		return iReady;
	}

	public boolean theyAreReady() {
		return theirHash != null;
	}

	public long battleStartedAt() {
		return battleStartedAt;
	}

	public boolean myShot() {
		return !spectating() && shotOpen();
	}

	private boolean shotOpen() {
		return phase == Phase.BATTLE && myShot && pendingShot < 0 && !isEnded();
	}

	/** True while the followed (left-hand) player is to shoot, for spectators. */
	public boolean firstPlayerShoots() {
		return phase == Phase.BATTLE && myShot;
	}

	/** Spectators: the other player's fleet as they sent it when they locked it, else null. */
	public Ship[] specShips() {
		return specShips;
	}

	public int pendingShot() {
		return pendingShot;
	}

	public long pendingAt() {
		return pendingAt;
	}

	public int myShotAt(int cell) {
		return myShots[cell];
	}

	public long myShotTime(int cell) {
		return myShotAt[cell];
	}

	public int theirShotAt(int cell) {
		return theirShots[cell];
	}

	public long theirShotTime(int cell) {
		return theirShotAt[cell];
	}

	public List<Sunk> enemySunk() {
		return enemySunk;
	}

	public boolean enemyShipSunk(int index) {
		for (Sunk s : enemySunk) {
			if (s.index() == index) return true;
		}
		return false;
	}

	public boolean myShipSunk(int index) {
		if (!ships[index].placed()) return false;
		for (int c : cells(index)) {
			if (theirShots[c] != HIT) return false;
		}
		return true;
	}

	public boolean iWon() {
		return iWon;
	}

	public long overAt() {
		return overAt;
	}

	public Boolean verified() {
		return verified;
	}

	/** The opponent's revealed fleet once the game is over and their board checked out, else null. */
	public Ship[] theirShips() {
		return Boolean.TRUE.equals(verified) ? theirShips : null;
	}

	public boolean iWantRematch() {
		return iWantRematch;
	}

	public boolean theyWantRematch() {
		return theyWantRematch;
	}

	public int myWins() {
		return myWins;
	}

	public int theirWins() {
		return theirWins;
	}

	@Override
	public boolean isMyTurn() {
		if (isEnded() || spectating()) return false;
		return (phase == Phase.PLACING && !iReady) || myShot();
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		return switch (phase) {
			case PLACING -> iReady ? "Waiting for " + opponent() : "Place your ships";
			case BATTLE -> myShot() ? "Your shot" : opponent() + "'s shot";
			case OVER -> iWon ? "You won" : opponent() + " won";
		};
	}

	// ----- geometry -----

	public static int[] cells(int index, int x, int y, boolean horizontal) {
		int size = SHIP_SIZES[index];
		int[] out = new int[size];
		for (int k = 0; k < size; k++) {
			int cx = horizontal ? x + k : x, cy = horizontal ? y : y + k;
			out[k] = cy * N + cx;
		}
		return out;
	}

	private int[] cells(int index) {
		Ship s = ships[index];
		return s.placed() ? cells(index, s.x, s.y, s.horizontal) : new int[0];
	}

	/** Index of my ship covering a cell, or -1. */
	public int shipAt(int cell) {
		return shipAt(ships, cell, -1);
	}

	private static int shipAt(Ship[] fleet, int cell, int ignore) {
		int cx = cell % N, cy = cell / N;
		for (int i = 0; i < SHIPS; i++) {
			Ship s = fleet[i];
			if (i == ignore || s == null || !s.placed()) continue;
			int size = SHIP_SIZES[i];
			if (s.horizontal ? (cy == s.y && cx >= s.x && cx < s.x + size) : (cx == s.x && cy >= s.y && cy < s.y + size)) return i;
		}
		return -1;
	}

	/** Whether ship i fits at (x,y) without leaving the grid or overlapping another placed ship. */
	public boolean canPlace(int i, int x, int y, boolean horizontal) {
		return fits(ships, i, x, y, horizontal);
	}

	private static boolean fits(Ship[] fleet, int i, int x, int y, boolean horizontal) {
		int size = SHIP_SIZES[i];
		if (x < 0 || y < 0) return false;
		if (horizontal ? x + size > N || y >= N : y + size > N || x >= N) return false;
		for (int c : cells(i, x, y, horizontal)) {
			if (shipAt(fleet, c, i) >= 0) return false;
		}
		return true;
	}

	// ----- placement -----

	public boolean place(int i, int x, int y, boolean horizontal) {
		if (phase != Phase.PLACING || iReady || !canPlace(i, x, y, horizontal)) return false;
		ships[i].x = x;
		ships[i].y = y;
		ships[i].horizontal = horizontal;
		return true;
	}

	public void unplace(int i) {
		if (phase != Phase.PLACING || iReady) return;
		ships[i].x = -1;
		ships[i].y = -1;
	}

	public boolean allPlaced() {
		for (Ship s : ships) {
			if (!s.placed()) return false;
		}
		return true;
	}

	public void randomize() {
		if (phase != Phase.PLACING || iReady) return;
		Random r = new Random();
		for (int attempt = 0; attempt < 200; attempt++) {
			for (Ship s : ships) s.x = s.y = -1;
			boolean ok = true;
			for (int i = 0; i < SHIPS && ok; i++) {
				ok = false;
				for (int t = 0; t < 200; t++) {
					boolean h = r.nextBoolean();
					int x = r.nextInt(N), y = r.nextInt(N);
					if (canPlace(i, x, y, h)) {
						place(i, x, y, h);
						ok = true;
						break;
					}
				}
			}
			if (ok) return;
		}
	}

	/** Locks the layout and sends its commitment. */
	public void ready() {
		if (phase != Phase.PLACING || iReady || !allPlaced() || isEnded()) return;
		iReady = true;
		byte[] n = new byte[16];
		RANDOM.nextBytes(n);
		myNonce = HexFormat.of().formatHex(n);
		JsonObject s = data("layout");
		s.addProperty("layout", layout(ships));
		sendSpec(s); // spectators see the fleet (sent before the commitment, so it always arrives first)
		JsonObject d = data("commit");
		d.addProperty("hash", hash(layout(ships), myNonce));
		sendData(d);
		maybeStartBattle();
	}

	private void maybeStartBattle() {
		if (phase == Phase.PLACING && iReady && theirHash != null) {
			phase = Phase.BATTLE;
			myShot = iStartRound;
			battleStartedAt = MinigamesClient.now();
		}
	}

	// ----- battle -----

	public void fire(int cell) {
		if (!shotOpen() || cell < 0 || cell >= N * N || myShots[cell] != NONE) return;
		pendingShot = cell;
		pendingAt = MinigamesClient.now();
		JsonObject d = data("fire");
		d.addProperty("cell", cell);
		sendData(d);
	}

	public void requestRematch() {
		if (phase != Phase.OVER || iWantRematch || isEnded()) return;
		iWantRematch = true;
		sendData(data("rematch"));
		if (theyWantRematch) newRound();
	}

	@Override
	public void onData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		switch (type) {
			case "commit" -> {
				if (phase != Phase.PLACING || theirHash != null || !data.has("hash")) return;
				theirHash = data.get("hash").getAsString();
				maybeStartBattle();
			}
			case "fire" -> onFire(data);
			case "result" -> onResult(data);
			case "reveal" -> onReveal(data);
			case "rematch" -> {
				if (phase != Phase.OVER) return;
				theyWantRematch = true;
				if (iWantRematch) newRound();
				else MinigamesClient.state().onRematchRequested(this);
			}
			default -> {
			}
		}
	}

	@Override
	public void onSpec(String from, JsonObject data) {
		if (!"layout".equals(str(data, "type")) || !data.has("round") || data.get("round").getAsInt() != round) return;
		Ship[] fleet = parseLayout(str(data, "layout"));
		if (fleet == null) return;
		if (from.equalsIgnoreCase(me())) {
			if (phase != Phase.PLACING || iReady) return;
			for (int i = 0; i < SHIPS; i++) {
				ships[i].x = fleet[i].x;
				ships[i].y = fleet[i].y;
				ships[i].horizontal = fleet[i].horizontal;
			}
			ready();
		} else {
			specShips = fleet;
		}
	}

	@Override
	protected void onOwnData(JsonObject data) {
		if (!data.has("round") || data.get("round").getAsInt() != round) return;
		switch (str(data, "type")) {
			case "fire" -> {
				if (data.has("cell")) fire(data.get("cell").getAsInt());
			}
			case "rematch" -> requestRematch();
			default -> {
			}
		}
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	/** My shots so far (NONE/MISS/HIT per cell), for the computer player. */
	public int[] myShotsCopy() {
		return myShots.clone();
	}

	private void onFire(JsonObject data) {
		int cell = data.has("cell") ? data.get("cell").getAsInt() : -1;
		if (phase != Phase.BATTLE || myShot || cell < 0 || cell >= N * N || theirShots[cell] != NONE) return;
		int idx = shipAt(cell);
		boolean hit = idx >= 0;
		theirShots[cell] = hit ? HIT : MISS;
		theirShotAt[cell] = MinigamesClient.now();
		JsonObject d = data("result");
		d.addProperty("cell", cell);
		d.addProperty("hit", hit);
		if (hit && myShipSunk(idx)) {
			d.addProperty("sunk", SHIP_NAMES[idx]);
			JsonArray arr = new JsonArray();
			for (int c : cells(idx)) arr.add(c);
			d.add("cells", arr);
		}
		sendData(d);
		myShot = true;
		MinigamesClient.state().onOpponentMoved(this);
		boolean allSunk = true;
		for (int i = 0; i < SHIPS; i++) allSunk &= myShipSunk(i);
		if (allSunk) finish(false);
	}

	private void onResult(JsonObject data) {
		int cell = data.has("cell") ? data.get("cell").getAsInt() : -1;
		if (phase != Phase.BATTLE || pendingShot < 0 || cell != pendingShot) return;
		boolean hit = data.has("hit") && data.get("hit").getAsBoolean();
		myShots[cell] = hit ? HIT : MISS;
		myShotAt[cell] = MinigamesClient.now();
		reported.put(cell, hit);
		pendingShot = -1;
		myShot = false;
		if (hit && data.has("sunk") && !data.get("sunk").isJsonNull()) {
			String name = data.get("sunk").getAsString();
			int index = -1;
			for (int i = 0; i < SHIPS; i++) {
				if (SHIP_NAMES[i].equals(name) && !enemyShipSunk(i)) {
					index = i;
					break;
				}
			}
			int[] cells = new int[0];
			if (data.has("cells") && data.get("cells").isJsonArray()) {
				JsonArray arr = data.getAsJsonArray("cells");
				cells = new int[arr.size()];
				for (int k = 0; k < arr.size(); k++) cells[k] = arr.get(k).getAsInt();
			}
			if (index >= 0) enemySunk.add(new Sunk(index, name, cells));
		}
		if (enemySunk.size() >= SHIPS) finish(true);
	}

	private void finish(boolean won) {
		if (phase == Phase.OVER) return;
		phase = Phase.OVER;
		iWon = won;
		overAt = MinigamesClient.now();
		if (won) myWins++;
		else theirWins++;
		JsonObject d = data("reveal");
		d.addProperty("layout", layout(ships));
		d.addProperty("nonce", myNonce);
		sendData(d);
	}

	private void onReveal(JsonObject data) {
		if (phase != Phase.OVER || verified != null) return;
		String layout = data.has("layout") ? data.get("layout").getAsString() : "";
		String nonce = data.has("nonce") ? data.get("nonce").getAsString() : "";
		Ship[] fleet = parseLayout(layout);
		boolean ok = fleet != null && theirHash != null && hash(layout, nonce).equals(theirHash);
		if (ok) {
			// every answer they gave us must match the board they committed to
			for (Map.Entry<Integer, Boolean> e : reported.entrySet()) {
				if ((shipAt(fleet, e.getKey(), -1) >= 0) != e.getValue()) ok = false;
			}
			for (Sunk s : enemySunk) {
				Ship sh = fleet[s.index()];
				int[] real = cells(s.index(), sh.x, sh.y, sh.horizontal);
				for (int c : real) {
					if (!Boolean.TRUE.equals(reported.get(c))) ok = false;
				}
			}
			// and if we lost, they really did sink everything; if we won, every ship was really sunk
			if (iWon) {
				for (int i = 0; i < SHIPS; i++) {
					Ship sh = fleet[i];
					for (int c : cells(i, sh.x, sh.y, sh.horizontal)) {
						if (myShots[c] != HIT) ok = false;
					}
				}
			}
		}
		verified = ok;
		theirShips = fleet;
		if (ok && recordedRound != round && !isEnded()) {
			recordedRound = round;
			recordStat(opponent(), iWon ? Stats.Result.WIN : Stats.Result.LOSS);
			if (iWon) reportWin(round);
		}
		if (!ok) {
			// the result stands on screen but doesn't count
			if (iWon) myWins--;
			else theirWins--;
		}
	}

	private void newRound() {
		wagerNextRound();
		round++;
		iStartRound = !iStartRound;
		phase = Phase.PLACING;
		for (Ship s : ships) s.x = s.y = -1;
		iReady = false;
		myNonce = null;
		theirHash = null;
		myShot = false;
		pendingShot = -1;
		java.util.Arrays.fill(myShots, NONE);
		java.util.Arrays.fill(theirShots, NONE);
		java.util.Arrays.fill(myShotAt, 0L);
		java.util.Arrays.fill(theirShotAt, 0L);
		reported.clear();
		enemySunk.clear();
		iWon = false;
		overAt = 0;
		verified = null;
		theirShips = null;
		specShips = null;
		iWantRematch = theyWantRematch = false;
	}

	// ----- layout encoding -----

	/** "x,y,h;x,y,h;..." in fleet order, h = 1 for horizontal. */
	private static String layout(Ship[] fleet) {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < SHIPS; i++) {
			if (i > 0) b.append(';');
			b.append(fleet[i].x).append(',').append(fleet[i].y).append(',').append(fleet[i].horizontal ? 1 : 0);
		}
		return b.toString();
	}

	/** Parses and validates a layout (in bounds, no overlap), or returns null. */
	private static Ship[] parseLayout(String s) {
		try {
			String[] parts = s.split(";");
			if (parts.length != SHIPS) return null;
			Ship[] fleet = new Ship[SHIPS];
			for (int i = 0; i < SHIPS; i++) {
				String[] f = parts[i].split(",");
				if (f.length != 3) return null;
				int x = Integer.parseInt(f[0].trim()), y = Integer.parseInt(f[1].trim());
				boolean h = f[2].trim().equals("1");
				if (!fits(fleet, i, x, y, h)) return null;
				Ship sh = new Ship();
				sh.x = x;
				sh.y = y;
				sh.horizontal = h;
				fleet[i] = sh;
			}
			return fleet;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private JsonObject data(String type) {
		JsonObject d = new JsonObject();
		d.addProperty("type", type);
		d.addProperty("round", round);
		return d;
	}

	private static String hash(String layout, String nonce) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest((layout + ":" + nonce).getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
