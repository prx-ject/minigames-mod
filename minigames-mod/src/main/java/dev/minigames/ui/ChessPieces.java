package dev.minigames.ui;

import dev.minigames.game.ChessPosition;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Chess pieces drawn from small 16x16 silhouettes, scaled to any size. Minecraft's font does have the
 * Unicode chess glyphs (from Unifont), but they're thin 8px bitmaps, and the "black" ones are only
 * partly filled, so solid silhouettes with an outline read much better on both square colors.
 */
public final class ChessPieces {
	public static final int WHITE_FILL = 0xFFF1F3F8, WHITE_EDGE = 0xFF1C2029;
	public static final int BLACK_FILL = 0xFF23272F, BLACK_EDGE = 0xFFA9B1C2;

	private static final String[][] MASKS = new String[7][];

	static {
		MASKS[ChessPosition.PAWN] = new String[] {
				"................",
				"................",
				"................",
				"................",
				"......####......",
				".....######.....",
				".....######.....",
				"......####......",
				".....######.....",
				"......####......",
				"......####......",
				".....######.....",
				"....########....",
				"...##########...",
				"...##########...",
				"................"};
		MASKS[ChessPosition.KNIGHT] = new String[] {
				"................",
				".......##.......",
				"......####......",
				".....######.....",
				"....###.####....",
				"...#########....",
				"..##########....",
				"..####.######...",
				"...##..######...",
				"......#######...",
				".....########...",
				".....########...",
				"....##########..",
				"...############.",
				"...############.",
				"................"};
		MASKS[ChessPosition.BISHOP] = new String[] {
				"................",
				".......##.......",
				"......####......",
				".....###.##.....",
				".....##.###.....",
				".....######.....",
				"......####......",
				".......##.......",
				"......####......",
				".....######.....",
				"......####......",
				"......####......",
				".....######.....",
				"...##########...",
				"...##########...",
				"................"};
		MASKS[ChessPosition.ROOK] = new String[] {
				"................",
				"................",
				"...##.####.##...",
				"...##.####.##...",
				"...##########...",
				"...##########...",
				"....########....",
				".....######.....",
				".....######.....",
				".....######.....",
				".....######.....",
				"....########....",
				"...##########...",
				"..############..",
				"..############..",
				"................"};
		MASKS[ChessPosition.QUEEN] = new String[] {
				"................",
				"..#....##....#..",
				"..#...####...#..",
				"..##..####..##..",
				"..###.####.###..",
				"...##########...",
				"...##########...",
				"....########....",
				".....######.....",
				".....######.....",
				".....######.....",
				"....########....",
				"...##########...",
				"..############..",
				"..############..",
				"................"};
		MASKS[ChessPosition.KING] = new String[] {
				".......##.......",
				"......####......",
				".......##.......",
				".....######.....",
				"....########....",
				"...##########...",
				"...##########...",
				"....########....",
				".....######.....",
				".....######.....",
				".....######.....",
				"....########....",
				"...##########...",
				"..############..",
				"..############..",
				"................"};
	}

	private ChessPieces() {
	}

	/** Draws a piece (signed: positive White) filling a size x size square at (x,y). */
	public static void draw(GuiGraphicsExtractor g, int piece, float x, float y, float size) {
		int type = Math.abs(piece);
		if (type < ChessPosition.PAWN || type > ChessPosition.KING) return;
		boolean white = piece > 0;
		draw(g, type, white ? WHITE_FILL : BLACK_FILL, white ? WHITE_EDGE : BLACK_EDGE, x, y, size, 1f);
	}

	public static void draw(GuiGraphicsExtractor g, int type, int fill, int edge, float x, float y, float size, float alpha) {
		String[] mask = MASKS[type];
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(size / 16f, size / 16f);
		// soft shadow, then an outline one unit wider, then the fill
		int shadow = Theme.alpha(0x66000000, alpha);
		int edgeC = Theme.alpha(edge, alpha), fillC = Theme.alpha(fill, alpha);
		// all runs go into one GUI element (see Shapes)
		runs(mask, 1, 1, 0, shadow);
		runs(mask, 0, 0, 1, edgeC);
		runs(mask, 0, 0, 0, fillC);
		RUNS.flush(g);
		g.pose().popMatrix();
	}

	/** Fills each horizontal run of '#' in the mask, offset by (dx,dy) and grown by `grow` on every side. */
	private static final Shapes RUNS = new Shapes();

	private static void runs(String[] mask, int dx, int dy, int grow, int color) {
		for (int row = 0; row < mask.length; row++) {
			String line = mask[row];
			int col = 0;
			while (col < line.length()) {
				if (line.charAt(col) != '#') {
					col++;
					continue;
				}
				int start = col;
				while (col < line.length() && line.charAt(col) == '#') col++;
				RUNS.quad(start + dx - grow, row + dy - grow, col + dx + grow, row + 1 + dy + grow, color);
			}
		}
	}
}
