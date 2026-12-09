package com.akhilesh.chessapp.AI;

import com.akhilesh.chessapp.model.*;
import com.akhilesh.chessapp.service.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BitboardAITests {
    private final BitboardAI ai = new BitboardAI(0, 4);

    private BitBoard position(String fen) {
        new PrecomputedMoveData();
        BitBoard board = new BitBoard();
        String[] parts = fen.split(" ");
        int rank = 7, file = 0;
        for (char c : parts[0].toCharArray()) {
            if (c == '/') { rank--; file = 0; }
            else if (Character.isDigit(c)) file += c - '0';
            else {
                int type = "pnbrqk".indexOf(Character.toLowerCase(c));
                int colour = Character.isUpperCase(c) ? 0 : 1;
                board.bitboards[colour * 6 + type] |= 1L << (rank * 8 + file++);
            }
        }
        board.turn = parts[1].equals("w") ? 0 : 1;
        board.castlingRights = 0;
        board.generateLegalMoves(); // refresh occupancy
        return board;
    }

    private void apply(BitBoard board, AiMove move) {
        assertNotNull(move);
        board.performBitwiseMove(move.getFrom().getX()*8 + move.getFrom().getY(),
                move.getTo().getX()*8 + move.getTo().getY(), ChessConstants.QUEEN);
    }

    @Test void findsMateInOneForWhite() {
        BitBoard board = position("7k/8/5KQ1/8/8/8/8/8 w - - 0 1");
        apply(board, ai.findBestMove(board));
        assertTrue(board.isKingInCheck(board.turn));
        assertTrue(board.generateLegalMoves().isEmpty());
    }

    @Test void findsMateInOneForBlack() {
        BitBoard board = position("8/8/8/8/8/5kq1/8/7K b - - 0 1");
        apply(board, ai.findBestMove(board));
        assertTrue(board.isKingInCheck(board.turn));
        assertTrue(board.generateLegalMoves().isEmpty());
    }

    @Test void recognizesMateAtDepthZero() {
        BitBoard board = position("7k/6Q1/5K2/8/8/8/8/8 b - - 0 1");
        assertEquals(-99996, ai.minimax(board, 0, -100000, 100000, 4));
        assertNull(ai.findBestMove(board));
    }

    @Test void recognizesStalemateAtDepthZero() {
        BitBoard board = position("7k/5K2/6Q1/8/8/8/8/8 b - - 0 1");
        assertEquals(0, ai.minimax(board, 0, -100000, 100000, 4));
        assertFalse(board.isKingInCheck(board.turn));
        assertNull(ai.findBestMove(board));
    }

    @Test void mateScoresPreferEarlierWinsAndLaterLosses() {
        BitBoard board = position("7k/6Q1/5K2/8/8/8/8/8 b - - 0 1");
        int earlyLoss = ai.minimax(board, 0, -100000, 100000, 1);
        int lateLoss = ai.minimax(board, 0, -100000, 100000, 3);
        assertTrue(earlyLoss < lateLoss);
        assertTrue(-earlyLoss > -lateLoss);
    }

    @Test void gameplayReportsCheckmateAndRejectsFurtherMoves() {
        BitBoard board = position("7k/6Q1/5K2/8/8/8/8/8 b - - 0 1");
        Gameplay game = new Gameplay(new BitboardEngine(board)); game.game();
        assertEquals(Gameplay.GameStatus.CHECKMATE, game.getStatus());
        assertFalse(game.makeMove(new Pair(7,7), new Pair(6,7), null));
    }

    @Test void gameplayReportsStalemate() {
        Gameplay game = new Gameplay(new BitboardEngine(position("7k/5K2/6Q1/8/8/8/8/8 b - - 0 1")));
        game.game(); assertEquals(Gameplay.GameStatus.STALEMATE, game.getStatus());
    }

    @Test void checkWithEscapeIsNotCheckmate() {
        Gameplay game = new Gameplay(new BitboardEngine(position("7k/6Q1/4K3/8/8/8/8/8 b - - 0 1")));
        game.game(); assertEquals(Gameplay.GameStatus.ONGOING, game.getStatus());
    }

    @Test void startingPositionPerftMatchesThroughDepthFour() {
        new PrecomputedMoveData(); BitBoard board = new BitBoard(); board.resetBoard();
        assertEquals(20, perft(board, 1)); assertEquals(400, perft(board, 2));
        assertEquals(8902, perft(board, 3)); assertEquals(197281, perft(board, 4));
    }
    @Test void analysisReturnsThreeRankedLegalContinuationsWithoutChangingThePosition() {
        BitBoard board = position("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1");
        String before = board.toFEN();
        var report = ai.searchPosition(board);
        var analysis = report.analysis();
        assertEquals(3, analysis.lines().size());
        assertEquals(4, analysis.depth());
        assertEquals("white", analysis.turn());
        assertEquals(analysis.lines().getFirst().evaluation(), analysis.evaluation());
        int previous = Integer.MAX_VALUE;
        var roots = new java.util.HashSet<String>();
        for (var line : analysis.lines()) {
            assertTrue(roots.add(line.moves().getFirst()));
            assertTrue(line.moves().size() >= 4);
            BitBoard replay = board.copy();
            int moveIndex = 0;
            for (String notation : line.moves()) {
                int from = (notation.charAt(1) - '1') * 8 + notation.charAt(0) - 'a';
                int to = (notation.charAt(3) - '1') * 8 + notation.charAt(2) - 'a';
                assertTrue(replay.generateLegalMoves().contains((from << 6) | to));
                assertEquals(SanNotation.format(replay, (from << 6) | to, ChessConstants.QUEEN), line.san().get(moveIndex++));
                replay.performBitwiseMove(from, to, ChessConstants.QUEEN);
            }
            assertNotNull(line.evaluation().centipawns());
            assertTrue(line.evaluation().centipawns() <= previous);
            previous = line.evaluation().centipawns();
        }
        assertEquals(before, board.toFEN());
        AiMove best = report.bestMove();
        String rootMove = "" + (char)('a' + best.getFrom().getY()) + (best.getFrom().getX()+1)
                + (char)('a' + best.getTo().getY()) + (best.getTo().getX()+1);
        assertEquals(analysis.lines().getFirst().moves().getFirst(), rootMove);
    }

    @Test void analysisShowsBlackMateWithWhitePerspectiveAndStopsTheLineAtMate() {
        var analysis = ai.searchPosition(position("8/8/8/8/8/5kq1/8/7K b - - 0 1")).analysis();
        assertEquals("black", analysis.turn());
        assertNull(analysis.evaluation().centipawns());
        assertEquals(-1, analysis.evaluation().mate());
        assertEquals(1, analysis.lines().getFirst().moves().size());
        assertTrue(analysis.lines().getFirst().san().getFirst().endsWith("#"));
    }

    @Test void analysisHandlesFewerThanThreeMovesAndTerminalPositions() {
        BitBoard board = position("7k/6Q1/4K3/8/8/8/8/8 b - - 0 1");
        var analysis = ai.searchPosition(board).analysis();
        assertEquals(board.generateLegalMoves().size(), analysis.lines().size());
        var terminal = ai.searchPosition(position("7k/5K2/6Q1/8/8/8/8/8 b - - 0 1"));
        assertNull(terminal.bestMove());
        assertTrue(terminal.analysis().lines().isEmpty());
        assertEquals(0, terminal.analysis().evaluation().centipawns());
    }

    private long perft(BitBoard board, int depth) {
        if (depth == 0) return 1;
        long count = 0;
        for (int move : board.generateLegalMoves()) {
            BitBoard next = board.copy(); next.performBitwiseMove((move >> 6) & 63, move & 63, ChessConstants.QUEEN);
            count += perft(next, depth - 1);
        }
        return count;
    }

    @Test void rejectsCoordinatesOutsideBoard() {
        new PrecomputedMoveData(); BitBoard board = new BitBoard(); board.resetBoard();
        BitboardEngine engine = new BitboardEngine(board);
        assertFalse(engine.makeMove(new Pair(0, 9), new Pair(2, 0), null));
        assertFalse(engine.makeMove(null, new Pair(2, 0), null));
    }
}
