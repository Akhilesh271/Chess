package com.akhilesh.chessapp.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.akhilesh.chessapp.service.*;
import static org.junit.jupiter.api.Assertions.*;

class SanNotationTests {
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
        board.castlingRights = parts[2].equals("KQ") ? 3 : 0;
        if (parts.length > 3 && !parts[3].equals("-")) board.enPassantSquare = square(parts[3]);
        return board;
    }
    private int square(String s) { return (s.charAt(1)-'1')*8 + s.charAt(0)-'a'; }
    private int move(String uci) { return (square(uci.substring(0,2)) << 6) | square(uci.substring(2,4)); }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "4k3/8/8/8/8/8/4P3/4K3 w - - | e2e4 | 4 | e4",
        "7k/8/8/8/8/8/8/KN3N2 w - - | b1d2 | 4 | Nbd2",
        "7k/8/8/8/8/8/8/KN3N2 w - - | f1d2 | 4 | Nfd2",
        "7k/8/8/8/8/R7/8/R6K w - - | a1a2 | 4 | R1a2",
        "7k/8/8/8/8/1N6/8/1N3N1K w - - | b1d2 | 4 | Nb1d2",
        "4r2k/8/8/8/8/8/2N1N3/4K3 w - - | c2d4 | 4 | Nd4",
        "4k3/5p2/8/8/2B5/8/8/4K3 w - - | c4f7 | 4 | Bxf7+",
        "7k/8/8/3pP3/8/8/8/K7 w - d6 | e5d6 | 4 | exd6",
        "4k3/8/8/8/8/8/8/R3K2R w KQ - | e1g1 | 4 | O-O",
        "4k3/8/8/8/8/8/8/R3K2R w KQ - | e1c1 | 4 | O-O-O",
        "7k/P7/8/8/8/8/8/7K w - - | a7a8 | 4 | a8=Q+",
        "7k/P7/8/8/8/8/8/7K w - - | a7a8 | 1 | a8=N",
        "7k/P7/8/8/8/8/8/7K w - - | a7a8 | 2 | a8=B",
        "7k/P7/8/8/8/8/8/7K w - - | a7a8 | 3 | a8=R+",
        "1r5k/P7/8/8/8/8/8/7K w - - | a7b8 | 4 | axb8=Q+",
        "7k/8/5KQ1/8/8/8/8/8 w - - | g6g7 | 4 | Qg7#",
        "7k/5K2/8/6Q1/8/8/8/8 w - - | g5g6 | 4 | Qg6"
    })
    void formatsSan(String fen, String move, int promotion, String expected) {
        BitBoard board = position(fen);
        String before = board.toFEN();
        assertEquals(expected, SanNotation.format(board, move(move), promotion));
        assertEquals(before, board.toFEN());
    }

    @Test void gameplayHistoryUsesSanWithoutRecordingInvalidMoves() {
        Gameplay game = new Gameplay(new BitboardEngine(position("7k/P7/8/8/8/8/8/7K w - -")));
        assertFalse(game.makeMove(new Pair(6,0), new Pair(5,0), null));
        assertTrue(game.getHistory().isEmpty());
        assertTrue(game.makeMove(new Pair(6,0), new Pair(7,0), "n"));
        assertEquals("a8=N", game.getHistory().getFirst().san());
        game.startNewGame();
        assertTrue(game.getHistory().isEmpty());
    }
}
