package dev.minigames.game;

import java.util.Arrays;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Connect 4 rules: 7 columns, 6 rows, discs fall to the lowest free slot. Four in a row wins.
 * The player who starts a round plays FIRST (cyan). Starts alternate on each rematch.
 * Row 0 is the bottom row.
 */
public final class Connect4Session extends GameSession {
	public static final int COLS = 7, ROWS = 6;
	public static final int EMPTY = 0, FIRST = 1, SECOND = 2;
	private static final int[][] DIRS = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};

	private final int[][] board = new int[COLS][ROWS];
	private final long[][] placedAt = new long[COLS][ROWS];
	private int lastCol = -1, lastRow = -1;
	private boolean iStartRound;
	private int turn = FIRST;
	private int round = 1;
	private int winner = EMPTY;
	private boolean draw;
	/** The winning cells as {col, row} pairs, or null. */
	private int[][] winCells;
	private long overAt;
	private long roundStartedAt = MinigamesClient.now();

	private boolean iWantRematch;
	private boolean theyWantRematch;
	private int myWins, theirWins, draws;
	private int recordedRound;

	public Connect4Session(Info info) {
		super(info);
		this.iStartRound = info.iStart();
	}

	// ----- state for the screen -----

	public int cell(int col, int row) {
		return board[col][row];
	}

	public long placedAt(int col, int row) {
		return placedAt[col][row];
	}

	public int lastCol() {
		return lastCol;
	}

	public int lastRow() {
		return lastRow;
	}

	public int myDisc() {
		return iStartRound ? FIRST : SECOND;
	}

	public int theirDisc() {
		return iStartRound ? SECOND : FIRST;
	}

	public int turnDisc() {
		return turn;
	}

	public boolean isOver() {
		return winner != EMPTY || draw;
	}

	public boolean iWon() {
		return winner != EMPTY && winner == myDisc();
	}

	public boolean theyWon() {
		return winner != EMPTY && winner == theirDisc();
	}

	public boolean isDraw() {
		return draw;
	}

	public boolean isWinCell(int col, int row) {
		if (winCells == null) return false;
		for (int[] c : winCells) {
			if (c[0] == col && c[1] == row) return true;
		}
		return false;
	}

	public long overAt() {
		return overAt;
	}

	public long roundStartedAt() {
		return roundStartedAt;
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

	public int draws() {
		return draws;
	}

	/** The row a disc dropped in this column would land in, or -1 if the column is full. */
	public int landingRow(int col) {
		if (col < 0 || col >= COLS) return -1;
		for (int r = 0; r < ROWS; r++) {
			if (board[col][r] == EMPTY) return r;
		}
		return -1;
	}

	@Override
	public boolean isMyTurn() {
		return !spectating() && canMove();
	}

	private boolean canMove() {
		return !isEnded() && !isOver() && turn == myDisc();
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		if (iWon()) return "You won";
		if (theyWon()) return opponent() + " won";
		if (draw) return "Draw";
		return isMyTurn() ? "Your turn" : opponent() + "'s turn";
	}

	@Override
	protected int replayRound() {
		return round;
	}

	@Override
	protected boolean iStartedRound() {
		return iStartRound;
	}

	@Override
	public void settleReplay() {
		for (int c = 0; c < COLS; c++) {
			for (int r = 0; r < ROWS; r++) {
				if (c != lastCol || r != lastRow) placedAt[c][r] = 0L;
			}
		}
	}

	// ----- actions -----

	/** Drops the local player's disc in a column. Returns false if the move isn't allowed. */
	public boolean play(int col) {
		if (!canMove() || landingRow(col) < 0) return false;
		drop(col, myDisc());
		JsonObject d = new JsonObject();
		d.addProperty("type", "move");
		d.addProperty("col", col);
		d.addProperty("round", round);
		sendData(d);
		return true;
	}

	public void requestRematch() {
		if (!isOver() || iWantRematch || isEnded()) return;
		iWantRematch = true;
		JsonObject d = new JsonObject();
		d.addProperty("type", "rematch");
		d.addProperty("round", round);
		sendData(d);
		if (theyWantRematch) newRound();
	}

	@Override
	public void onData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		switch (type) {
			case "move" -> {
				int col = data.has("col") ? data.get("col").getAsInt() : -1;
				if (isOver() || turn != theirDisc() || landingRow(col) < 0) return;
				drop(col, theirDisc());
				MinigamesClient.state().onOpponentMoved(this);
			}
			case "rematch" -> {
				if (!isOver()) return;
				theyWantRematch = true;
				if (iWantRematch) newRound();
				else MinigamesClient.state().onRematchRequested(this);
			}
			default -> {
			}
		}
	}

	@Override
	protected void onOwnData(JsonObject data) {
		String type = data.has("type") ? data.get("type").getAsString() : "";
		int r = data.has("round") ? data.get("round").getAsInt() : -1;
		if (r != round) return;
		if (type.equals("move") && data.has("col")) play(data.get("col").getAsInt());
		else if (type.equals("rematch")) requestRematch();
	}

	/** A copy of the board (board[col][row], row 0 at the bottom), for the computer player. */
	public int[][] boardCopy() {
		int[][] b = new int[COLS][];
		for (int c = 0; c < COLS; c++) b[c] = board[c].clone();
		return b;
	}

	private void drop(int col, int disc) {
		int row = landingRow(col);
		board[col][row] = disc;
		placedAt[col][row] = MinigamesClient.now();
		lastCol = col;
		lastRow = row;
		turn = disc == FIRST ? SECOND : FIRST;
		checkOver(col, row, disc);
	}

	private void checkOver(int col, int row, int disc) {
		for (int[] d : DIRS) {
			int[][] cells = lineThrough(col, row, d[0], d[1], disc);
			if (cells != null) {
				winner = disc;
				winCells = cells;
				overAt = MinigamesClient.now();
				if (disc == myDisc()) myWins++;
				else theirWins++;
				recordRound(disc == myDisc() ? Stats.Result.WIN : Stats.Result.LOSS);
				return;
			}
		}
		for (int c = 0; c < COLS; c++) {
			if (board[c][ROWS - 1] == EMPTY) return;
		}
		draw = true;
		overAt = MinigamesClient.now();
		draws++;
		recordRound(Stats.Result.DRAW);
	}

	/** Four (or more) same discs in a line through (col,row), returned as the first four cells; else null. */
	private int[][] lineThrough(int col, int row, int dc, int dr, int disc) {
		int c = col, r = row;
		while (in(c - dc, r - dr) && board[c - dc][r - dr] == disc) {
			c -= dc;
			r -= dr;
		}
		int[][] cells = new int[4][];
		int n = 0;
		while (in(c, r) && board[c][r] == disc) {
			if (n < 4) cells[n] = new int[] {c, r};
			n++;
			c += dc;
			r += dr;
		}
		return n >= 4 ? cells : null;
	}

	private static boolean in(int c, int r) {
		return c >= 0 && c < COLS && r >= 0 && r < ROWS;
	}

	private void recordRound(Stats.Result result) {
		if (recordedRound == round || isEnded()) return;
		recordedRound = round;
		recordStat(opponent(), result);
		if (result == Stats.Result.WIN) reportWin(round);
	}

	private void newRound() {
		wagerNextRound();
		for (int[] col : board) Arrays.fill(col, EMPTY);
		for (long[] col : placedAt) Arrays.fill(col, 0L);
		lastCol = lastRow = -1;
		iStartRound = !iStartRound;
		turn = FIRST;
		round++;
		winner = EMPTY;
		draw = false;
		winCells = null;
		overAt = 0;
		iWantRematch = false;
		theyWantRematch = false;
		roundStartedAt = MinigamesClient.now();
	}
}
