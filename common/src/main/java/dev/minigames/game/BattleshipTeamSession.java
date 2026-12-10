package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;
import dev.minigames.game.BattleshipSession.Ship;

/**
 * Battleship for four players in two teams of two, on one 14x14 board per team.
 *
 * <p>Flow: pick teams, then each player places their own classic fleet on the team's shared board,
 * then the teams take turns. In a team's turn each teammate still playing fires one shot (a player
 * left alone fires both); the turn passes once both shots are answered.
 *
 * <p>The relay sends every game message to all four players, so what only a teammate may see (live
 * ship positions, the final layout with its nonce, the aim crosshair) is encrypted: every player
 * publishes an X25519 key at the start and teammates derive a shared AES-GCM key from it.
 *
 * <p>Fairness works as in 1-on-1: each player commits to a hash of their own layout, shots are
 * answered by the owner of the ship hit (misses by the first-seated defender still playing), and at
 * the end everyone reveals, or a teammate reveals for someone who left. Every client then checks
 * every layout against its hash and every answer it saw. A board that doesn't check out means the
 * game isn't counted.
 */
public final class BattleshipTeamSession extends GameSession {
	public static final int N = 14;
	public static final int SHIPS = BattleshipSession.SHIPS;
	public static final int NONE = 0, MISS = 1, HIT = 2;
	public static final int TEAM_A = 0, TEAM_B = 1;
	public static final String[] TEAM_NAMES = {"Team A", "Team B"};

	public enum Phase { TEAMS, PLACING, BATTLE, OVER }

	/** One of the four players. Members stay in the list after leaving, marked inactive. */
	public static final class Member {
		private final String name;
		private final int seat;
		private boolean active = true;
		/** Team asked for in the team pick (-1 none). */
		private int pref = -1;
		/** The team layout ("ABAB" in seat order) this player said Ready to, or null. */
		private String readySnap;
		private PublicKey pub;
		/** Team once teams are set, -1 before. */
		private int team = -1;
		/** Ships as far as I know them: mine, and my teammate's (sent to me encrypted). */
		private final Ship[] ships = new Ship[SHIPS];
		private boolean locked;
		private String nonce;
		/** Commitment to the layout, null until they're ready to battle. */
		private String hash;
		private String revealLayout, revealNonce;
		private boolean wantRematch;
		/** Cell my teammate is aiming at on the enemy board, -1 when none. */
		private int aim = -1;

		Member(String name, int seat) {
			this.name = name;
			this.seat = seat;
			for (int i = 0; i < SHIPS; i++) ships[i] = new Ship();
		}

		public String name() {
			return name;
		}

		public int seat() {
			return seat;
		}

		public boolean active() {
			return active;
		}

		public int team() {
			return team;
		}

		public int pref() {
			return pref;
		}

		public boolean locked() {
			return locked;
		}

		public boolean committed() {
			return hash != null;
		}

		public boolean wantsRematch() {
			return wantRematch;
		}

		public int aim() {
			return aim;
		}

		public Ship ship(int i) {
			return ships[i];
		}

		void clearShips() {
			for (Ship s : ships) {
				s.x = s.y = -1;
				s.horizontal = true;
			}
		}
	}

	/** One shot, from when it's fired until it's answered. */
	public static final class Shot {
		private final String shooter;
		private final int turn, cell, target;
		private final long firedAt;
		private int result = NONE;
		private String owner;
		private boolean sunk;

		Shot(String shooter, int turn, int cell, int target, long firedAt) {
			this.shooter = shooter;
			this.turn = turn;
			this.cell = cell;
			this.target = target;
			this.firedAt = firedAt;
		}

		public String shooter() {
			return shooter;
		}

		public int cell() {
			return cell;
		}

		public int target() {
			return target;
		}

		public int result() {
			return result;
		}

		public long firedAt() {
			return firedAt;
		}
	}

	/** A sunk ship: whose it was, which of their five, and its cells. */
	public record Sunk(String owner, int index, int[] cells) {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final List<Member> members = new ArrayList<>();
	private final Member me;
	private final KeyPair keys;
	private SecretKey teamKey;
	private Member teamKeyFor;

	private int round = 1;
	private Phase phase = Phase.TEAMS;
	private long phaseAt = MinigamesClient.now();

	// battle
	private int turnTeam, turnNo;
	private final List<Shot> shots = new ArrayList<>();
	private final int[][] board = new int[2][N * N];
	private final long[][] boardAt = new long[2][N * N];
	private final String[][] boardBy = new String[2][N * N];
	private final List<List<Sunk>> sunk = List.of(new ArrayList<>(), new ArrayList<>());

	// end
	private int winner = -1;
	private boolean forfeit;
	private long overAt;
	private Boolean verified;
	private int recordedRound;
	private final int[] teamWins = new int[2];

	private String notice = "";
	private long noticeAt;

	// aim throttle
	private int aimSent = -1, aimWanted = -1;
	private long aimSentAt;

	public BattleshipTeamSession(Info info) {
		super(info);
		List<String> names = info.players();
		for (int i = 0; i < names.size(); i++) members.add(new Member(names.get(i), i));
		Member mine = spectating() ? new Member(info.me(), members.size()) : find(info.me());
		if (spectating()) {
			// watching: a stand-in that sits on no team and is never in the member list
		} else if (mine == null) {
			mine = new Member(info.me(), members.size());
			members.add(mine);
		}
		me = mine;
		KeyPair kp = null;
		try {
			kp = KeyPairGenerator.getInstance("X25519").generateKeyPair();
		} catch (GeneralSecurityException e) {
			MinigamesClient.LOGGER.warn("Minigames: X25519 unavailable", e);
		}
		keys = kp;
		if (members.size() != 4) {
			MinigamesClient.state().abort(this, "2v2 needs exactly 4 players");
			return;
		}
		if (keys == null) {
			MinigamesClient.state().abort(this, "Team encryption isn't available");
			return;
		}
		JsonObject d = data("key");
		d.addProperty("pub", Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
		sendData(d);
	}

	// ----- state for the screen -----

	public Phase phase() {
		return phase;
	}

	public long phaseAt() {
		return phaseAt;
	}

	public List<Member> members() {
		return Collections.unmodifiableList(members);
	}

	public Member meMember() {
		return me;
	}

	/** My teammate once teams are set, else null. */
	public Member mate() {
		if (me.team < 0) return null;
		for (Member m : members) {
			if (m != me && m.team == me.team) return m;
		}
		return null;
	}

	public List<Member> team(int t) {
		List<Member> out = new ArrayList<>();
		for (Member m : members) {
			if (m.team == t) out.add(m);
		}
		return out;
	}

	public int myTeam() {
		return me.team;
	}

	public int enemyTeam() {
		return me.team < 0 ? -1 : 1 - me.team;
	}

	public int turnTeam() {
		return turnTeam;
	}

	public int teamWins(int t) {
		return teamWins[t];
	}

	public String notice() {
		return MinigamesClient.now() - noticeAt < 6000 ? notice : "";
	}

	public long noticeAt() {
		return noticeAt;
	}

	public int cellState(int team, int cell) {
		return board[team][cell];
	}

	public long cellTime(int team, int cell) {
		return boardAt[team][cell];
	}

	/** Who fired the first shot that landed on this cell, or null. */
	public String cellShooter(int team, int cell) {
		return boardBy[team][cell];
	}

	public List<Sunk> sunk(int team) {
		return Collections.unmodifiableList(sunk.get(team));
	}

	public boolean isSunk(String owner, int index) {
		for (List<Sunk> list : sunk) {
			for (Sunk s : list) {
				if (s.owner().equalsIgnoreCase(owner) && s.index() == index) return true;
			}
		}
		return false;
	}

	/** Ships still afloat on a team's board, as far as this client knows (5 per committed member). */
	public int shipsLeft(int team) {
		return shipCount(team) - sunk.get(team).size();
	}

	public int shipCount(int team) {
		int n = 0;
		for (Member m : members) {
			if (m.team == team && m.hash != null) n += SHIPS;
		}
		return n;
	}

	/** Shots of the current turn that haven't been answered yet. */
	public List<Shot> pendingShots() {
		List<Shot> out = new ArrayList<>();
		for (Shot s : shots) {
			if (s.result == NONE) out.add(s);
		}
		return out;
	}

	public int shotsThisTurn() {
		int n = 0;
		for (Shot s : shots) {
			if (s.turn == turnNo) n++;
		}
		return n;
	}

	public int shotsThisTurn(Member m) {
		int n = 0;
		for (Shot s : shots) {
			if (s.turn == turnNo && s.shooter.equalsIgnoreCase(m.name)) n++;
		}
		return n;
	}

	public int winner() {
		return winner;
	}

	public boolean forfeit() {
		return forfeit;
	}

	public long overAt() {
		return overAt;
	}

	public Boolean verified() {
		return verified;
	}

	/** A player's revealed fleet once every board checked out, else null. */
	public Ship[] revealedShips(Member m) {
		return Boolean.TRUE.equals(verified) && m.revealLayout != null ? parseLayout(m.revealLayout, true) : null;
	}

	public int activeIn(int team) {
		int n = 0;
		for (Member m : members) {
			if (m.team == team && m.active) n++;
		}
		return n;
	}

	public boolean allPresent() {
		for (Member m : members) {
			if (!m.active) return false;
		}
		return true;
	}

	@Override
	protected List<String> winTeam() {
		List<String> out = new ArrayList<>();
		if (me == null) return out;
		for (Member m : members) {
			if (m != me && m.team == me.team && m.team >= 0) out.add(m.name);
		}
		return out;
	}

	@Override
	public boolean isMyTurn() {
		if (isEnded() || !me.active || spectating()) return false;
		return switch (phase) {
			case TEAMS -> !iReady();
			case PLACING -> !me.locked;
			case BATTLE -> canFire();
			case OVER -> false;
		};
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (spectating()) {
			return switch (phase) {
				case TEAMS -> "Picking teams";
				case PLACING -> "Placing ships";
				case BATTLE -> TEAM_NAMES[turnTeam] + "'s turn";
				case OVER -> winner >= 0 ? TEAM_NAMES[winner] + " won" : "Over";
			};
		}
		return switch (phase) {
			case TEAMS -> iReady() ? "Waiting for teams" : "Pick a team";
			case PLACING -> me.locked ? "Waiting for the others" : "Place your ships";
			case BATTLE -> canFire() ? "Your shot" : turnTeam == me.team ? "Your team's turn" : "Enemy team's turn";
			case OVER -> winner == me.team ? "Your team won" : "Your team lost";
		};
	}

	// ----- team pick -----

	/** Teams as they stand from everyone's picks, per seat; three on one team bumps the last-seated. */
	public int[] assignment() {
		int[] t = new int[members.size()];
		for (int i = 0; i < t.length; i++) t[i] = members.get(i).pref;
		for (int team = 0; team < 2; team++) {
			int count = 0;
			for (int i = 0; i < t.length; i++) {
				if (t[i] != team) continue;
				if (++count > 2) t[i] = 1 - team;
			}
		}
		return t;
	}

	private String snapshot() {
		StringBuilder b = new StringBuilder();
		for (int t : assignment()) b.append(t == 0 ? 'A' : t == 1 ? 'B' : '-');
		return b.toString();
	}

	public int teamCount(int team) {
		int n = 0;
		for (int t : assignment()) {
			if (t == team) n++;
		}
		return n;
	}

	public boolean teamsFull() {
		return members.size() == 4 && teamCount(0) == 2 && teamCount(1) == 2;
	}

	public boolean isReady(Member m) {
		return m.readySnap != null && m.readySnap.equals(snapshot());
	}

	public boolean iReady() {
		return isReady(me);
	}

	/** Team the player would be on right now (from the picks), -1 for none. */
	public int pickedTeam(Member m) {
		return assignment()[members.indexOf(m)];
	}

	public void pickTeam(int team) {
		if (phase != Phase.TEAMS || isEnded() || iReady() || team < 0 || team > 1) return;
		if (pickedTeam(me) == team) return;
		int others = 0;
		int[] a = assignment();
		for (int i = 0; i < a.length; i++) {
			if (members.get(i) != me && a[i] == team) others++;
		}
		if (others >= 2) return;
		me.pref = team;
		JsonObject d = data("team");
		d.addProperty("team", team == 0 ? "A" : "B");
		sendData(d);
	}

	public void readyTeams() {
		if (phase != Phase.TEAMS || isEnded() || iReady() || !teamsFull()) return;
		me.readySnap = snapshot();
		JsonObject d = data("ready");
		d.addProperty("teams", me.readySnap);
		sendData(d);
		maybeLockTeams();
	}

	private void maybeLockTeams() {
		if (phase != Phase.TEAMS || !teamsFull()) return;
		for (Member m : members) {
			if (!isReady(m)) return;
		}
		int[] a = assignment();
		for (int i = 0; i < a.length; i++) members.get(i).team = a[i];
		teamKey = null;
		teamKeyFor = null;
		setPhase(Phase.PLACING);
		sendShips();
	}

	// ----- placement -----

	public static int[] cells(int index, int x, int y, boolean horizontal) {
		int size = BattleshipSession.SHIP_SIZES[index];
		int[] out = new int[size];
		for (int k = 0; k < size; k++) {
			int cx = horizontal ? x + k : x, cy = horizontal ? y : y + k;
			out[k] = cy * N + cx;
		}
		return out;
	}

	private static boolean covers(Ship s, int index, int cell) {
		if (s == null || !s.placed()) return false;
		int cx = cell % N, cy = cell / N, size = BattleshipSession.SHIP_SIZES[index];
		return s.horizontal ? (cy == s.y && cx >= s.x && cx < s.x + size) : (cx == s.x && cy >= s.y && cy < s.y + size);
	}

	private static int shipAt(Ship[] fleet, int cell, int ignore) {
		for (int i = 0; i < SHIPS; i++) {
			if (i != ignore && covers(fleet[i], i, cell)) return i;
		}
		return -1;
	}

	private static boolean fits(Ship[] fleet, int i, int x, int y, boolean horizontal) {
		int size = BattleshipSession.SHIP_SIZES[i];
		if (x < 0 || y < 0) return false;
		if (horizontal ? x + size > N || y >= N : y + size > N || x >= N) return false;
		for (int c : cells(i, x, y, horizontal)) {
			if (shipAt(fleet, c, i) >= 0) return false;
		}
		return true;
	}

	/** My teammate's ships count on our board if they're still here or committed before leaving. */
	private boolean mateCounts(Member mate) {
		return mate != null && (mate.active || mate.hash != null);
	}

	/** Index of my ship on a cell, or -1. */
	public int myShipAt(int cell) {
		return shipAt(me.ships, cell, -1);
	}

	/** Who owns the ship on a cell of my team's board (me or my teammate), or null. */
	public Member ownerAt(int cell) {
		if (shipAt(me.ships, cell, -1) >= 0) return me;
		Member mate = mate();
		if (mateCounts(mate) && shipAt(mate.ships, cell, -1) >= 0) return mate;
		return null;
	}

	public int shipIndexAt(Member owner, int cell) {
		return owner == null ? -1 : shipAt(owner.ships, cell, -1);
	}

	public boolean canPlace(int i, int x, int y, boolean horizontal) {
		if (!fits(me.ships, i, x, y, horizontal)) return false;
		Member mate = mate();
		if (!mateCounts(mate)) return true;
		for (int c : cells(i, x, y, horizontal)) {
			if (shipAt(mate.ships, c, -1) >= 0) return false;
		}
		return true;
	}

	private boolean placingOpen() {
		return phase == Phase.PLACING && !me.locked && !isEnded() && me.active;
	}

	public boolean place(int i, int x, int y, boolean horizontal) {
		if (!placingOpen() || !canPlace(i, x, y, horizontal)) return false;
		me.ships[i].x = x;
		me.ships[i].y = y;
		me.ships[i].horizontal = horizontal;
		sendShips();
		return true;
	}

	public void unplace(int i) {
		if (!placingOpen()) return;
		me.ships[i].x = -1;
		me.ships[i].y = -1;
		sendShips();
	}

	public boolean allPlaced() {
		for (Ship s : me.ships) {
			if (!s.placed()) return false;
		}
		return true;
	}

	/** Places only my own ships at random, around my teammate's. */
	public void randomize() {
		if (!placingOpen()) return;
		Random r = new Random();
		for (int attempt = 0; attempt < 300; attempt++) {
			me.clearShips();
			boolean ok = true;
			for (int i = 0; i < SHIPS && ok; i++) {
				ok = false;
				for (int t = 0; t < 300; t++) {
					boolean h = r.nextBoolean();
					int x = r.nextInt(N), y = r.nextInt(N);
					if (canPlace(i, x, y, h)) {
						me.ships[i].x = x;
						me.ships[i].y = y;
						me.ships[i].horizontal = h;
						ok = true;
						break;
					}
				}
			}
			if (ok) break;
		}
		sendShips();
	}

	private boolean overlaps(Ship[] a, Ship[] b) {
		for (int i = 0; i < SHIPS; i++) {
			if (!a[i].placed()) continue;
			for (int c : cells(i, a[i].x, a[i].y, a[i].horizontal)) {
				if (shipAt(b, c, -1) >= 0) return true;
			}
		}
		return false;
	}

	/** True when one of my ships sits on my teammate's (their move arrived after I placed). */
	public boolean overlapsMate() {
		Member mate = mate();
		return mateCounts(mate) && overlaps(me.ships, mate.ships);
	}

	/** Locks my layout; the commitment goes out once my teammate's is locked too and nothing overlaps. */
	public void lockShips() {
		if (!placingOpen() || !allPlaced()) return;
		Member mate = mate();
		if (mateCounts(mate) && overlaps(me.ships, mate.ships)) return;
		me.locked = true;
		me.nonce = randomHex();
		JsonObject p = new JsonObject();
		p.addProperty("kind", "lock");
		p.addProperty("layout", layout(me.ships));
		p.addProperty("nonce", me.nonce);
		JsonObject s = data("lock");
		s.addProperty("layout", layout(me.ships));
		sendSpec(s); // spectators see every fleet (the nonce stays with the team)
		sendTeam(p);
		checkCommit();
	}

	private void sendShips() {
		if (phase != Phase.PLACING) return;
		JsonObject p = new JsonObject();
		p.addProperty("kind", "ships");
		p.addProperty("layout", layout(me.ships));
		JsonObject s = data("ships");
		s.addProperty("layout", layout(me.ships));
		sendSpec(s);
		sendTeam(p);
	}

	private void checkCommit() {
		if (phase != Phase.PLACING || !me.locked || me.hash != null || isEnded()) return;
		Member mate = mate();
		if (mate != null && mate.active && !mate.locked) return;
		if (mateCounts(mate) && overlaps(me.ships, mate.ships)) return;
		me.hash = hash(layout(me.ships), me.nonce);
		JsonObject d = data("commit");
		d.addProperty("hash", me.hash);
		sendData(d);
		maybeStartBattle();
	}

	private void maybeStartBattle() {
		if (phase != Phase.PLACING) return;
		for (Member m : members) {
			if (m.active && m.hash == null) return;
		}
		turnTeam = startTeam();
		turnNo = 0;
		setPhase(Phase.BATTLE);
		checkForfeit();
	}

	/** The first-seated player's team starts round 1; starts alternate after that. */
	private int startTeam() {
		int t = members.get(0).team;
		return round % 2 == 1 ? t : 1 - t;
	}

	// ----- battle -----

	public boolean canFire() {
		if (phase != Phase.BATTLE || isEnded() || !me.active || me.team != turnTeam) return false;
		if (shotsThisTurn() >= 2) return false;
		if (activeIn(me.team) >= 2 && shotsThisTurn(me) > 0) return false;
		for (Shot s : shots) {
			if (s.result == NONE && s.shooter.equalsIgnoreCase(me.name)) return false;
		}
		return true;
	}

	/** True when a shot is already on its way to this enemy cell (mine or my teammate's). */
	public boolean pendingAt(int cell) {
		for (Shot s : shots) {
			if (s.result == NONE && s.cell == cell && s.target == enemyTeam()) return true;
		}
		return false;
	}

	public void fire(int cell) {
		if (!canFire() || cell < 0 || cell >= N * N) return;
		int enemy = enemyTeam();
		if (board[enemy][cell] != NONE || pendingAt(cell)) return;
		shots.add(new Shot(me.name, turnNo, cell, enemy, MinigamesClient.now()));
		JsonObject d = data("fire");
		d.addProperty("cell", cell);
		d.addProperty("turn", turnNo);
		sendData(d);
		aim(-1);
	}

	/** Where I'm aiming, shown to my teammate (sent at most every 80 ms). */
	public void aim(int cell) {
		aimWanted = cell;
		if (phase != Phase.BATTLE || mate() == null || !mate().active) return;
		long now = MinigamesClient.now();
		if (aimWanted != aimSent && now - aimSentAt >= 80) {
			aimSent = aimWanted;
			aimSentAt = now;
			JsonObject p = new JsonObject();
			p.addProperty("kind", "aim");
			p.addProperty("cell", aimSent);
			sendTeam(p);
		}
	}

	private void onFire(Member m, JsonObject data) {
		if (phase != Phase.BATTLE || !m.active || m.team != turnTeam) return;
		int cell = intOf(data, "cell"), turn = intOf(data, "turn");
		if (turn != turnNo || cell < 0 || cell >= N * N || shotsThisTurn() >= 2) return;
		if (activeIn(m.team) >= 2 && shotsThisTurn(m) > 0) return;
		for (Shot s : shots) {
			if (s.result == NONE && s.shooter.equalsIgnoreCase(m.name)) return;
		}
		Shot shot = new Shot(m.name, turn, cell, 1 - m.team, MinigamesClient.now());
		shots.add(shot);
		m.aim = -1;
		maybeAnswer(shot);
		if (m.team != me.team) MinigamesClient.state().onOpponentMoved(this, m.name);
	}

	/** Who answers a shot on my team's board: the ship's owner, else the first-seated player still here. */
	private Member answerer(int cell) {
		Member owner = ownerAt(cell);
		if (owner != null && owner.active) return owner;
		for (Member m : members) {
			if (m.team == me.team && m.active) return m;
		}
		return null;
	}

	private void maybeAnswer(Shot shot) {
		if (shot.result != NONE || shot.target != me.team || !me.active || phase != Phase.BATTLE) return;
		if (answerer(shot.cell) != me) return;
		Member owner = ownerAt(shot.cell);
		boolean hit = owner != null;
		JsonObject d = data("result");
		d.addProperty("shooter", shot.shooter);
		d.addProperty("turn", shot.turn);
		d.addProperty("cell", shot.cell);
		d.addProperty("hit", hit);
		Sunk s = null;
		if (hit) {
			d.addProperty("owner", owner.name);
			int idx = shipAt(owner.ships, shot.cell, -1);
			Ship sh = owner.ships[idx];
			int[] cs = cells(idx, sh.x, sh.y, sh.horizontal);
			boolean all = true;
			for (int c : cs) {
				if (c != shot.cell && board[me.team][c] != HIT) all = false;
			}
			if (all && !isSunk(owner.name, idx)) {
				s = new Sunk(owner.name, idx, cs);
				d.addProperty("sunk", true);
				d.addProperty("ship", idx);
				JsonArray arr = new JsonArray();
				for (int c : cs) arr.add(c);
				d.add("cells", arr);
			}
		}
		sendData(d);
		applyResult(shot, hit, hit ? owner.name : null, s);
	}

	private void onResult(Member m, JsonObject data) {
		if (phase != Phase.BATTLE || !m.active) return;
		String shooter = str(data, "shooter");
		int turn = intOf(data, "turn"), cell = intOf(data, "cell");
		Shot shot = null;
		for (Shot s : shots) {
			if (s.turn == turn && s.shooter.equalsIgnoreCase(shooter) && s.cell == cell) shot = s;
		}
		if (shot == null || shot.result != NONE || shot.target != m.team) return;
		boolean hit = data.has("hit") && data.get("hit").getAsBoolean();
		Sunk s = null;
		if (hit && data.has("sunk") && data.get("sunk").getAsBoolean()) {
			int idx = intOf(data, "ship");
			int[] cs = new int[0];
			try {
				JsonArray arr = data.getAsJsonArray("cells");
				cs = new int[arr.size()];
				for (int k = 0; k < arr.size(); k++) cs[k] = arr.get(k).getAsInt();
			} catch (RuntimeException e) {
				// leave it empty: it fails verification at the end
			}
			if (idx >= 0 && idx < SHIPS) s = new Sunk(str(data, "owner"), idx, cs);
		}
		applyResult(shot, hit, hit ? str(data, "owner") : null, s);
	}

	private void applyResult(Shot shot, boolean hit, String owner, Sunk s) {
		long now = MinigamesClient.now();
		shot.result = hit ? HIT : MISS;
		shot.owner = owner;
		int t = shot.target;
		if (board[t][shot.cell] == NONE) {
			boardAt[t][shot.cell] = now;
			boardBy[t][shot.cell] = shot.shooter;
		}
		if (hit) board[t][shot.cell] = HIT;
		else if (board[t][shot.cell] == NONE) board[t][shot.cell] = MISS;
		if (s != null && !isSunk(s.owner(), s.index())) {
			sunk.get(t).add(s);
			shot.sunk = true;
		}
		checkWin();
		if (phase != Phase.BATTLE) return;
		int answered = 0;
		for (Shot x : shots) {
			if (x.turn == turnNo && x.result != NONE) answered++;
		}
		if (answered >= 2) {
			turnNo++;
			turnTeam = 1 - turnTeam;
			for (Member m : members) m.aim = -1;
			aimSent = -1;
		}
	}

	private void checkWin() {
		if (phase != Phase.BATTLE) return;
		for (int t = 0; t < 2; t++) {
			int total = shipCount(t);
			if (total > 0 && sunk.get(t).size() >= total) {
				finish(1 - t, false);
				return;
			}
		}
	}

	private void checkForfeit() {
		if (phase != Phase.PLACING && phase != Phase.BATTLE) return;
		for (int t = 0; t < 2; t++) {
			if (activeIn(t) == 0) {
				finish(1 - t, true);
				return;
			}
		}
	}

	private void finish(int win, boolean byForfeit) {
		if (phase == Phase.OVER) return;
		winner = win;
		forfeit = byForfeit;
		overAt = MinigamesClient.now();
		for (Member m : members) {
			m.wantRematch = false;
			m.aim = -1;
		}
		setPhase(Phase.OVER);
		if (me != null) {
			List<String> winners = new ArrayList<>();
			for (Member m : members) {
				if (m.team == win) winners.add(m.name);
			}
			reportOutcome(winners);
		}
		if (byForfeit) {
			// the other team left: shown as our win, so it counts on the wins leaderboard too
			if (me != null && me.active && me.team == win) reportWin(round, "team");
			return;
		}
		teamWins[win]++;
		if (me.active && me.hash != null) sendReveal(me);
		Member mate = mate();
		if (mate != null && !mate.active) sendReveal(mate);
		tryVerify();
	}

	private void sendReveal(Member who) {
		if (who.hash == null || who.nonce == null || who.revealLayout != null) return;
		who.revealLayout = layout(who.ships);
		who.revealNonce = who.nonce;
		JsonObject d = data("reveal");
		d.addProperty("for", who.name);
		d.addProperty("layout", who.revealLayout);
		d.addProperty("nonce", who.revealNonce);
		sendData(d);
	}

	private void onReveal(Member from, JsonObject data) {
		if (phase != Phase.OVER || forfeit) return;
		Member who = find(str(data, "for"));
		if (who == null || who.revealLayout != null) return;
		if (who != from && !(who.team == from.team && !who.active)) return;
		who.revealLayout = str(data, "layout");
		who.revealNonce = str(data, "nonce");
		tryVerify();
	}

	private void tryVerify() {
		if (phase != Phase.OVER || forfeit || verified != null) return;
		for (Member m : members) {
			if (m.hash == null || m.revealLayout != null) continue;
			Member mm = teammateOf(m);
			if (m.active || (mm != null && mm.active)) return; // still on its way
			setVerified(false); // nobody left who can show this board
			return;
		}
		setVerified(verifyAll());
	}

	private boolean verifyAll() {
		for (int t = 0; t < 2; t++) {
			// layouts: parse, match the commitment, no overlap between teammates
			List<Member> owners = new ArrayList<>();
			List<Ship[]> fleets = new ArrayList<>();
			for (Member m : members) {
				if (m.team != t || m.hash == null) continue;
				Ship[] f = parseLayout(m.revealLayout, true);
				if (f == null || !hash(m.revealLayout, m.revealNonce).equals(m.hash)) return false;
				for (Ship[] other : fleets) {
					if (overlaps(f, other)) return false;
				}
				owners.add(m);
				fleets.add(f);
			}
			// every answer about this board
			Set<Integer> hits = new HashSet<>();
			for (Shot s : shots) {
				if (s.target != t || s.result == NONE) continue;
				String realOwner = null;
				for (int k = 0; k < owners.size(); k++) {
					if (shipAt(fleets.get(k), s.cell, -1) >= 0) realOwner = owners.get(k).name;
				}
				if ((s.result == HIT) != (realOwner != null)) return false;
				if (realOwner != null) {
					if (s.owner == null || !s.owner.equalsIgnoreCase(realOwner)) return false;
					hits.add(s.cell);
				}
			}
			// sunk reports must be real, and every ship that went down must have been reported
			int reported = 0;
			for (int k = 0; k < owners.size(); k++) {
				Ship[] f = fleets.get(k);
				for (int i = 0; i < SHIPS; i++) {
					int[] cs = cells(i, f[i].x, f[i].y, f[i].horizontal);
					boolean allHit = true;
					for (int c : cs) allHit &= hits.contains(c);
					Sunk rep = null;
					for (Sunk s : sunk.get(t)) {
						if (s.owner().equalsIgnoreCase(owners.get(k).name) && s.index() == i) rep = s;
					}
					if (allHit != (rep != null)) return false;
					if (rep != null) {
						reported++;
						int[] a = rep.cells().clone(), b = cs.clone();
						Arrays.sort(a);
						Arrays.sort(b);
						if (!Arrays.equals(a, b)) return false;
					}
				}
			}
			if (reported != sunk.get(t).size()) return false;
		}
		return true;
	}

	private void setVerified(boolean ok) {
		verified = ok;
		if (!ok) {
			teamWins[winner]--;
			return;
		}
		if (recordedRound == round || isEnded() || me.team < 0) return;
		recordedRound = round;
		Stats.Result r = winner == me.team ? Stats.Result.WIN : Stats.Result.LOSS;
		for (Member m : members) {
			if (m.team == enemyTeam()) recordStat(m.name, r);
		}
		if (r == Stats.Result.WIN) reportWin(round, "team");
	}

	// ----- rematch -----

	public boolean canRematch() {
		return phase == Phase.OVER && !isEnded() && allPresent() && (forfeit || verified != null);
	}

	public void requestRematch() {
		if (!canRematch() || me.wantRematch) return;
		me.wantRematch = true;
		sendData(data("rematch"));
		checkRematch();
	}

	public boolean othersWantRematch() {
		for (Member m : members) {
			if (m != me && m.wantRematch) return true;
		}
		return false;
	}

	public List<String> rematchWaitingOn() {
		List<String> out = new ArrayList<>();
		for (Member m : members) {
			if (m != me && !m.wantRematch) out.add(m.name);
		}
		return out;
	}

	private boolean checkRematch() {
		if (phase != Phase.OVER || isEnded() || !allPresent()) return false;
		for (Member m : members) {
			if (!m.wantRematch) return false;
		}
		newRound();
		return true;
	}

	private void newRound() {
		wagerNextRound();
		round++;
		for (Member m : members) {
			m.readySnap = null;
			m.team = -1;
			m.clearShips();
			m.locked = false;
			m.nonce = null;
			m.hash = null;
			m.revealLayout = m.revealNonce = null;
			m.wantRematch = false;
			m.aim = -1;
		}
		teamKey = null;
		teamKeyFor = null;
		shots.clear();
		for (int t = 0; t < 2; t++) {
			Arrays.fill(board[t], NONE);
			Arrays.fill(boardAt[t], 0L);
			Arrays.fill(boardBy[t], null);
			sunk.get(t).clear();
		}
		winner = -1;
		forfeit = false;
		overAt = 0;
		verified = null;
		turnNo = 0;
		aimSent = aimWanted = -1;
		notice = "";
		setPhase(Phase.TEAMS);
	}

	// ----- messages -----

	@Override
	public void onData(JsonObject data) {
		// every 2v2 message comes with its sender's name
	}

	@Override
	public void onData(String from, JsonObject data) {
		Member m = find(from);
		if (m == null || m == me) return;
		String type = str(data, "type");
		try {
			if (type.equals("key")) {
				if (m.pub == null) {
					byte[] b = Base64.getDecoder().decode(str(data, "pub"));
					m.pub = KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(b));
				}
				return;
			}
			if (intOf(data, "round") != round) return;
			switch (type) {
				case "team" -> {
					if (phase != Phase.TEAMS || !m.active) return;
					String t = str(data, "team");
					m.pref = t.equals("A") ? 0 : t.equals("B") ? 1 : -1;
					maybeLockTeams();
				}
				case "ready" -> {
					if (phase != Phase.TEAMS || !m.active) return;
					m.readySnap = str(data, "teams");
					maybeLockTeams();
				}
				case "tp" -> onTeamPrivate(m, data);
				case "commit" -> {
					if (phase != Phase.PLACING || m.hash != null || !m.active || !data.has("hash")) return;
					m.hash = str(data, "hash");
					if (m == mate() || spectating()) m.locked = true;
					maybeStartBattle();
				}
				case "fire" -> onFire(m, data);
				case "result" -> onResult(m, data);
				case "reveal" -> onReveal(m, data);
				case "rematch" -> {
					if (phase != Phase.OVER || !m.active || m.wantRematch) return;
					m.wantRematch = true;
					if (!checkRematch()) MinigamesClient.state().onRematchRequested(this, m.name);
				}
				default -> {
				}
			}
		} catch (GeneralSecurityException | RuntimeException e) {
			MinigamesClient.LOGGER.warn("Minigames: bad 2v2 Battleship message from {}", from, e);
		}
	}

	@Override
	public void onSpectatorData(String from, JsonObject data) {
		onData(from, data);
	}

	/** Spectators: a player's ships while placing ("ships") and when they lock them ("lock"). */
	@Override
	public void onSpec(String from, JsonObject data) {
		Member m = find(from);
		if (m == null || phase != Phase.PLACING || m.hash != null || intOf(data, "round") != round) return;
		String kind = str(data, "type");
		if (!kind.equals("ships") && !kind.equals("lock")) return;
		Ship[] f = parseLayout(str(data, "layout"), kind.equals("lock"));
		if (f != null) copyFleet(f, m.ships);
	}

	/** Spectators: whose ship is on a cell of a team's board, or null. */
	public Member shipOwnerAt(int team, int cell) {
		for (Member m : members) {
			if (m.team == team && (m.active || m.hash != null) && shipAt(m.ships, cell, -1) >= 0) return m;
		}
		return null;
	}

	private void onTeamPrivate(Member m, JsonObject data) {
		if (m != mate()) return;
		JsonObject p = openTeam(m, data);
		if (p == null) return;
		switch (str(p, "kind")) {
			case "ships" -> {
				if (phase != Phase.PLACING || m.locked) return;
				Ship[] f = parseLayout(str(p, "layout"), false);
				if (f != null) copyFleet(f, m.ships);
			}
			case "lock" -> {
				if (phase != Phase.PLACING || m.hash != null) return;
				Ship[] f = parseLayout(str(p, "layout"), true);
				if (f == null) return;
				copyFleet(f, m.ships);
				m.locked = true;
				m.nonce = str(p, "nonce");
				// both locked onto the same water at once: the later-seated one moves
				if (me.locked && me.hash == null && me.seat > m.seat && overlaps(me.ships, m.ships)) {
					me.locked = false;
					me.nonce = null;
					JsonObject u = new JsonObject();
					u.addProperty("kind", "unlock");
					sendTeam(u);
					setNotice("Your ships overlap " + m.name + "'s: move one and press Ready");
				}
				checkCommit();
			}
			case "unlock" -> {
				if (phase == Phase.PLACING && m.hash == null) m.locked = false;
			}
			case "aim" -> {
				if (phase == Phase.BATTLE) m.aim = intOf(p, "cell");
			}
			default -> {
			}
		}
	}

	@Override
	public void onMemberLeft(String name) {
		Member m = find(name);
		if (m == null || m == me || !m.active) return;
		m.active = false;
		m.aim = -1;
		m.wantRematch = false;
		setNotice(m.name + " left" + (m == mate() ? (phase == Phase.BATTLE ? ": you fire both shots now" : "") : ""));
		switch (phase) {
			case TEAMS -> MinigamesClient.state().abort(this, m.name + " left before the teams were set");
			case PLACING -> {
				if (m == mate() && m.hash == null) {
					m.clearShips();
					m.locked = false;
				}
				checkForfeit();
				checkCommit();
				maybeStartBattle();
			}
			case BATTLE -> {
				checkForfeit();
				// shots the leaver would have answered now fall to whoever is left
				for (Shot s : new ArrayList<>(shots)) maybeAnswer(s);
			}
			case OVER -> {
				if (m == mate()) sendReveal(m);
				tryVerify();
			}
		}
	}

	// ----- team-only messages (AES-GCM with an X25519-derived key) -----

	private SecretKey teamKey() {
		Member mate = mate();
		if (mate == null || mate.pub == null || keys == null) return null;
		if (teamKey != null && teamKeyFor == mate) return teamKey;
		try {
			KeyAgreement ka = KeyAgreement.getInstance("X25519");
			ka.init(keys.getPrivate());
			ka.doPhase(mate.pub, true);
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(ka.generateSecret());
			String a = me.name.toLowerCase(), b = mate.name.toLowerCase();
			md.update(("minigames-bs2v2|" + id() + "|" + (a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a)).getBytes(StandardCharsets.UTF_8));
			teamKey = new SecretKeySpec(md.digest(), "AES");
			teamKeyFor = mate;
			return teamKey;
		} catch (GeneralSecurityException e) {
			MinigamesClient.LOGGER.warn("Minigames: couldn't set up the team key", e);
			return null;
		}
	}

	private void sendTeam(JsonObject payload) {
		Member mate = mate();
		if (mate == null || !mate.active) return;
		SecretKey key = teamKey();
		if (key == null) return;
		try {
			byte[] iv = new byte[12];
			RANDOM.nextBytes(iv);
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
			c.updateAAD((me.name.toLowerCase() + "|" + round).getBytes(StandardCharsets.UTF_8));
			byte[] ct = c.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
			JsonObject d = data("tp");
			d.addProperty("iv", Base64.getEncoder().encodeToString(iv));
			d.addProperty("ct", Base64.getEncoder().encodeToString(ct));
			sendData(d);
		} catch (GeneralSecurityException e) {
			MinigamesClient.LOGGER.warn("Minigames: couldn't encrypt a team message", e);
		}
	}

	private JsonObject openTeam(Member from, JsonObject data) {
		SecretKey key = teamKey();
		if (key == null) return null;
		try {
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.getDecoder().decode(str(data, "iv"))));
			c.updateAAD((from.name.toLowerCase() + "|" + round).getBytes(StandardCharsets.UTF_8));
			byte[] pt = c.doFinal(Base64.getDecoder().decode(str(data, "ct")));
			return JsonParser.parseString(new String(pt, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (GeneralSecurityException | RuntimeException e) {
			MinigamesClient.LOGGER.warn("Minigames: couldn't read a team message from {}", from.name);
			return null;
		}
	}

	// ----- helpers -----

	private void setPhase(Phase p) {
		phase = p;
		phaseAt = MinigamesClient.now();
	}

	private void setNotice(String text) {
		notice = text;
		noticeAt = MinigamesClient.now();
	}

	private Member find(String name) {
		for (Member m : members) {
			if (m.name.equalsIgnoreCase(name)) return m;
		}
		return null;
	}

	private Member teammateOf(Member m) {
		if (m.team < 0) return null;
		for (Member o : members) {
			if (o != m && o.team == m.team) return o;
		}
		return null;
	}

	private static void copyFleet(Ship[] from, Ship[] to) {
		for (int i = 0; i < SHIPS; i++) {
			to[i].x = from[i].x;
			to[i].y = from[i].y;
			to[i].horizontal = from[i].horizontal;
		}
	}

	/** "x,y,h;..." in fleet order, h = 1 for horizontal, x = -1 for a ship not placed yet. */
	private static String layout(Ship[] fleet) {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < SHIPS; i++) {
			if (i > 0) b.append(';');
			b.append(fleet[i].x).append(',').append(fleet[i].y).append(',').append(fleet[i].horizontal ? 1 : 0);
		}
		return b.toString();
	}

	/** Parses a layout and checks it (in bounds, no overlap); complete = every ship must be placed. */
	private static Ship[] parseLayout(String s, boolean complete) {
		try {
			String[] parts = s.split(";");
			if (parts.length != SHIPS) return null;
			Ship[] fleet = new Ship[SHIPS];
			for (int i = 0; i < SHIPS; i++) fleet[i] = new Ship();
			for (int i = 0; i < SHIPS; i++) {
				String[] f = parts[i].split(",");
				if (f.length != 3) return null;
				int x = Integer.parseInt(f[0].trim()), y = Integer.parseInt(f[1].trim());
				boolean h = f[2].trim().equals("1");
				if (x < 0) {
					if (complete) return null;
					continue;
				}
				if (!fits(fleet, i, x, y, h)) return null;
				fleet[i].x = x;
				fleet[i].y = y;
				fleet[i].horizontal = h;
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

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static int intOf(JsonObject o, String key) {
		try {
			return o.has(key) ? o.get(key).getAsInt() : -1;
		} catch (RuntimeException e) {
			return -1;
		}
	}

	private static String randomHex() {
		byte[] n = new byte[16];
		RANDOM.nextBytes(n);
		return HexFormat.of().formatHex(n);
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
