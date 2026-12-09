package com.akhilesh.chessapp.AI;

import com.akhilesh.chessapp.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BitboardEvaluationTests {
    private final BitboardEvaluation evaluation = new BitboardEvaluation();

    static BitBoard position(String fen) {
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
        board.generateLegalMoves();
        return board;
    }

    private int score(String fen) { return evaluation.evaluateWhite(position(fen)); }

    @Test void valuesMaterialAndCentralisedKnights() {
        assertTrue(score("4k3/7p/8/8/3N4/8/P7/4K3 w - -")
                > score("4k3/7p/8/8/8/N7/P7/4K3 w - -"));
        assertTrue(score("4k3/8/8/8/8/8/P7/4K3 w - -") > 0);
    }

    @Test void rewardsConnectedPawnsAndPenalisesDoubledIsolatedPawns() {
        assertTrue(score("7k/7p/8/8/8/2PP4/8/K7 w - -")
                > score("7k/7p/8/8/8/2P1P3/8/K7 w - -"));
        assertTrue(score("7k/7p/8/8/2PP4/8/8/K7 w - -")
                > score("7k/7p/8/8/3P4/3P4/8/K7 w - -"));
    }

    @Test void rewardsAdvancedPassedPawns() {
        assertTrue(score("7k/p7/3P4/8/8/8/8/K7 w - -")
                > score("7k/p7/8/8/3P4/8/8/K7 w - -"));
    }

    @Test void rewardsRooksOnOpenFilesAndTheSeventhRank() {
        assertTrue(score("7k/p7/8/8/8/8/P7/3R3K w - -")
                > score("7k/p7/8/8/8/8/P7/R6K w - -"));
        assertTrue(score("6k1/p2R4/8/8/8/8/P7/6K1 w - -")
                > score("6k1/p7/3R4/8/8/8/P7/6K1 w - -"));
    }

    @Test void rewardsBishopPair() {
        assertTrue(score("7k/7p/8/8/8/2B2B2/P7/K7 w - -")
                > score("7k/7p/8/8/8/2B2N2/P7/K7 w - -"));
    }

    @Test void prefersAShelteredCastledKingInTheMiddlegame() {
        BitBoard before = position("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQK2R w - -");
        BitBoard castled = before.copy(); castled.performBitwiseMove(4,6,ChessConstants.QUEEN);
        assertTrue(evaluation.evaluateWhite(castled) > evaluation.evaluateWhite(before));
    }

    @Test void rewardsKingActivityInPawnEndgames() {
        assertTrue(score("4k3/7p/8/8/4K3/8/P7/8 w - -")
                > score("4k3/7p/8/8/8/8/P7/4K3 w - -"));
    }

    @Test void guidesHeavyPieceEndgamesTowardTheEdge() {
        assertTrue(score("7k/8/8/8/8/3K4/8/1Q6 w - -")
                > score("8/8/8/4k3/8/3K4/8/1Q6 w - -"));
    }

    @Test void recognisesBareKingsAndLoneMinorAsDrawn() {
        assertEquals(0, score("7k/8/8/8/8/8/8/K7 w - -"));
        assertEquals(0, score("7k/8/8/8/8/8/8/KB6 w - -"));
        assertEquals(0, score("7k/8/8/8/8/8/8/KN6 w - -"));
    }

    @Test void everyTermIsSymmetricWhenColoursAndRanksAreSwapped() {
        String[] positions = {
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w - -",
            "r1bq1rk1/ppp2ppp/2np1n2/4p3/2B1P3/2NP1N2/PPP2PPP/R1BQ1RK1 w - -",
            "7k/p7/3P4/8/8/2B2B2/P7/K7 w - -",
            "6k1/p2R4/8/8/8/8/P7/6K1 w - -",
            "7k/8/8/8/8/3K4/8/1Q6 w - -"
        };
        for (String fen : positions) {
            BitBoard board = position(fen), mirror = new BitBoard();
            for (int colour = 0; colour < 2; colour++) for (int type = 0; type < 6; type++) {
                mirror.bitboards[(1-colour)*6+type] = Long.reverseBytes(board.bitboards[colour*6+type]);
            }
            assertEquals(-evaluation.evaluateWhite(board), evaluation.evaluateWhite(mirror), fen);
        }
    }
}
