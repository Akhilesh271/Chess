package com.akhilesh.chessapp.AI;

import com.akhilesh.chessapp.model.*;
import org.junit.jupiter.api.Test;
import static com.akhilesh.chessapp.AI.BitboardEvaluationTests.position;
import static org.junit.jupiter.api.Assertions.*;

class BitboardSearchTests {
    private static int encode(AiMove move) {
        return ((move.getFrom().getX() * 8 + move.getFrom().getY()) << 6)
                | (move.getTo().getX() * 8 + move.getTo().getY());
    }

    @Test void quiescenceSeesARecaptureBeyondTheNominalHorizon() {
        BitBoard board = position("3r2k1/8/8/3Q4/8/8/8/6K1 b - -");
        // Black can take the queen on d5. A material-only depth-zero leaf misses this.
        assertTrue(new BitboardAI(0, 1).minimax(board, 0, -100000, 100000, 1) > 400);
    }

    @Test void depthOneDoesNotGrabAPoisonedPawnWithItsQueen() {
        BitBoard board = position("3r2k1/8/8/3p4/8/8/8/3Q2K1 w - -");
        AiMove best = new BitboardAI(0, 1).findBestMove(board);
        int poisonedCapture = (3 << 6) | 35; // Qd1xd5? Rd8xd5
        assertNotEquals(poisonedCapture, encode(best));
        assertTrue(board.generateLegalMoves().contains(encode(best)));
    }

    @Test void takesAnUndefendedQueen() {
        BitBoard board = position("7k/8/8/3q4/8/8/8/3R3K w - -");
        AiMove best = new BitboardAI(0, 2).findBestMove(board);
        assertEquals((3 << 6) | 35, encode(best));
    }

    @Test void quiescenceMustPlayALegalEvasionWhenInCheck() {
        BitBoard board = position("7k/8/8/8/8/4r3/8/4K3 w - -");
        BitboardAI ai = new BitboardAI(0, 1);
        assertTrue(board.isKingInCheck(0));
        int bestEvasion = -100000;
        for (int move : board.generateLegalMoves()) {
            BitBoard next = board.copy(); next.performBitwiseMove((move >> 6) & 63, move & 63, 4);
            bestEvasion = Math.max(bestEvasion, -ai.minimax(next, 0, -100000, 100000, 1));
        }
        assertEquals(bestEvasion, ai.minimax(board, 0, -100000, 100000, 0));
    }

    @Test void multiPvScoresAreExactAtTheReportedDepth() {
        BitBoard board = position("4k3/8/8/8/8/8/4P3/4K3 w - -");
        BitboardAI ai = new BitboardAI(0, 2);
        var result = ai.searchPosition(board);
        assertEquals(2, result.analysis().depth());
        for (var line : result.analysis().lines()) {
            String uci = line.moves().getFirst();
            int from = (uci.charAt(1) - '1') * 8 + uci.charAt(0) - 'a';
            int to = (uci.charAt(3) - '1') * 8 + uci.charAt(2) - 'a';
            BitBoard next = board.copy(); next.performBitwiseMove(from, to, 4);
            assertEquals(-ai.minimax(next, 1, -100000, 100000, 1), line.evaluation().centipawns());
        }
    }

    @Test void smallTimeBudgetStillReturnsLegalMovesAndPreservesTheBoard() {
        new PrecomputedMoveData(); BitBoard board = new BitBoard(); board.resetBoard();
        long[] pieces = board.bitboards.clone();
        var report = new BitboardAI(20, 12).searchPosition(board);
        assertNotNull(report.bestMove());
        assertTrue(board.generateLegalMoves().contains(encode(report.bestMove())));
        assertEquals(3, report.analysis().lines().size());
        assertTrue(report.analysis().depth() >= 0 && report.analysis().depth() <= 12);
        assertTrue(report.analysis().elapsedMs() < 2000);
        assertArrayEquals(pieces, board.bitboards);
        assertEquals(0, board.turn);
        assertEquals(15, board.castlingRights);
        assertEquals(-1, board.enPassantSquare);
    }

    @Test void defaultBudgetReportsMeasuredDepthNodesAndTime() {
        new PrecomputedMoveData(); BitBoard board = new BitBoard(); board.resetBoard();
        var report = new BitboardAI().searchPosition(board);
        assertTrue(report.analysis().depth() >= 1);
        assertTrue(report.analysis().nodes() > 0);
        assertTrue(report.analysis().elapsedMs() < 3000);
        System.out.printf("Opening search: depth %d, %,d nodes, %d ms%n", report.analysis().depth(),
                report.analysis().nodes(), report.analysis().elapsedMs());
    }
}
