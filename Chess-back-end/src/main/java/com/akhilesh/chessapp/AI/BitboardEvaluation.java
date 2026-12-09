package com.akhilesh.chessapp.AI;

import com.akhilesh.chessapp.model.BitBoard;
import com.akhilesh.chessapp.model.ChessConstants;
import com.akhilesh.chessapp.model.PrecomputedMoveData;

/** Symmetric, phase-blended evaluation. All values are centipawns from White's perspective. */
public final class BitboardEvaluation {
    private static final int[] MG_VALUE = {100, 320, 335, 500, 950, 0};
    private static final int[] EG_VALUE = {120, 310, 340, 520, 930, 0};
    private static final int[] PHASE = {0, 1, 1, 2, 4, 0};
    private static final int[] PASSED_MG = {0, 0, 8, 18, 35, 60, 100, 0};
    private static final int[] PASSED_EG = {0, 0, 15, 30, 55, 100, 170, 0};
    private static final int[] MG_MOBILITY = {0, 4, 4, 2, 1, 0};
    private static final int[] EG_MOBILITY = {0, 4, 4, 3, 2, 0};
    private static final int[] ATTACK_WEIGHT = {0, 2, 2, 3, 5, 0};

    private static final class Score {
        int mg, eg;
        void add(int middle, int end) { mg += middle; eg += end; }
    }

    public int evaluateWhite(BitBoard board) {
        long[] occupancy = new long[2];
        int phase = 0;
        for (int c = 0; c < 2; c++) for (int type = 0; type < 6; type++) {
            long pieces = board.bitboards[c * 6 + type];
            occupancy[c] |= pieces;
            phase += PHASE[type] * Long.bitCount(pieces);
        }
        phase = Math.min(24, phase);
        // These positions cannot be won by either side.
        long pawnsOrHeavy = board.bitboards[0] | board.bitboards[6]
                | board.bitboards[3] | board.bitboards[9] | board.bitboards[4] | board.bitboards[10];
        int minors = Long.bitCount(board.bitboards[1] | board.bitboards[2] | board.bitboards[7] | board.bitboards[8]);
        if (pawnsOrHeavy == 0 && minors <= 1) return 0;
        Score white = side(board, 0, occupancy), black = side(board, 1, occupancy);
        return ((white.mg - black.mg) * phase + (white.eg - black.eg) * (24 - phase)) / 24;
    }

    private Score side(BitBoard board, int colour, long[] occupancy) {
        Score score = new Score();
        int base = colour * 6, enemy = (1 - colour) * 6;
        long all = occupancy[0] | occupancy[1];
        long pawns = board.bitboards[base], enemyPawns = board.bitboards[enemy];
        long unsafe = pawnAttacks(enemyPawns, 1 - colour);
        long enemyKing = board.bitboards[enemy + 5];
        long kingRing = enemyKing == 0 ? 0 : PrecomputedMoveData.KING_MOVES[Long.numberOfTrailingZeros(enemyKing)] | enemyKing;
        int pressure = 0, attackers = 0;
        int undeveloped = Long.bitCount((board.bitboards[base + 1] | board.bitboards[base + 2])
                & (colour == 0 ? 0xffL : 0xff00000000000000L));
        for (int type = 0; type < 6; type++) {
            long pieces = board.bitboards[base + type];
            int count = Long.bitCount(pieces);
            score.add(MG_VALUE[type] * count, EG_VALUE[type] * count);
            while (pieces != 0) {
                int sq = Long.numberOfTrailingZeros(pieces);
                pieces &= pieces - 1;
                int file = sq % 8, rank = sq / 8, relativeRank = colour == 0 ? rank : 7 - rank;
                int fileCentre = 7 - Math.abs(2 * file - 7), rankCentre = 7 - Math.abs(2 * rank - 7);
                int centre = fileCentre + rankCentre;
                switch (type) {
                    case 0 -> score.add(relativeRank * 6 + fileCentre * 3, relativeRank * 12 + fileCentre * 2);
                    case 1 -> score.add(centre * 5 - (fileCentre == 0 || rankCentre == 0 ? 18 : 0), centre * 4);
                    case 2 -> score.add(centre * 3 + relativeRank * 2, centre * 3);
                    case 3 -> {
                        score.add(fileCentre, fileCentre);
                        if (relativeRank == 6) score.add(20, 30);
                        long fileMask = ChessConstants.FILE_A << file;
                        if ((pawns & fileMask) == 0) score.add((enemyPawns & fileMask) == 0 ? 20 : 10,
                                (enemyPawns & fileMask) == 0 ? 12 : 8);
                    }
                    case 4 -> score.add(centre - (undeveloped >= 2 && relativeRank > 1 ? 24 : 0), centre * 2);
                    case 5 -> {
                        boolean sheltered = relativeRank == 0 && (file == 1 || file == 2 || file == 6);
                        score.add((sheltered ? 35 : 0) - relativeRank * 18 - fileCentre * 3, centre * 6);
                    }
                    default -> throw new IllegalStateException();
                }
                if (type >= 1 && type <= 4) {
                    long attacks = attacks(type, sq, all);
                    int mobility = Long.bitCount(attacks & ~occupancy[colour] & ~unsafe);
                    score.add(mobility * MG_MOBILITY[type], mobility * EG_MOBILITY[type]);
                    if ((attacks & kingRing) != 0) {
                        pressure += ATTACK_WEIGHT[type] * Long.bitCount(attacks & kingRing);
                        attackers++;
                    }
                    if (type == 3 && (attacks & board.bitboards[base + 3]) != 0) score.add(8, 12);
                }
            }
        }
        if (Long.bitCount(board.bitboards[base + 2]) >= 2) score.add(30, 45);
        // Coordinated attacks matter more than a lone piece looking at the king.
        score.add(Math.min(250, pressure * pressure * Math.min(attackers, 3) / 3), 0);
        pawnStructure(board, colour, all, score);
        kingShelter(board, colour, score);
        conversion(board, colour, score);
        return score;
    }

    private void pawnStructure(BitBoard board, int colour, long all, Score score) {
        long pawns = board.bitboards[colour * 6], enemies = board.bitboards[(1 - colour) * 6];
        for (int file = 0; file < 8; file++) {
            long mask = ChessConstants.FILE_A << file;
            int count = Long.bitCount(pawns & mask);
            if (count > 1) score.add(-14 * (count - 1), -18 * (count - 1));
        }
        long remaining = pawns;
        while (remaining != 0) {
            int sq = Long.numberOfTrailingZeros(remaining); remaining &= remaining - 1;
            int file = sq % 8, rank = sq / 8, advance = colour == 0 ? rank : 7 - rank;
            long neighbours = (file > 0 ? ChessConstants.FILE_A << (file - 1) : 0)
                    | (file < 7 ? ChessConstants.FILE_A << (file + 1) : 0);
            if ((pawns & neighbours) == 0) score.add(-12, -18);
            long sameRank = 0xffL << (rank * 8);
            int behind = rank + (colour == 0 ? -1 : 1);
            long supporters = behind >= 0 && behind < 8 ? 0xffL << (behind * 8) : 0;
            if ((pawns & neighbours & (sameRank | supporters)) != 0) score.add(6, 9);
            long forward = 0;
            for (int r = rank + (colour == 0 ? 1 : -1); r >= 0 && r < 8; r += colour == 0 ? 1 : -1) {
                forward |= 0xffL << (r * 8);
            }
            long fileMask = ChessConstants.FILE_A << file;
            boolean passed = (enemies & forward & (fileMask | neighbours)) == 0
                    && (pawns & forward & fileMask) == 0;
            if (passed) {
                int next = sq + (colour == 0 ? 8 : -8);
                boolean blocked = next >= 0 && next < 64 && (all & (1L << next)) != 0;
                score.add(PASSED_MG[advance] / (blocked ? 2 : 1), PASSED_EG[advance] / (blocked ? 2 : 1));
                if (advance >= 4 && next >= 0 && next < 64) {
                    long ownKing = board.bitboards[colour * 6 + 5], enemyKing = board.bitboards[(1 - colour) * 6 + 5];
                    if (ownKing != 0 && enemyKing != 0) {
                        score.add(0, 4 * (distance(Long.numberOfTrailingZeros(enemyKing), next)
                                - distance(Long.numberOfTrailingZeros(ownKing), next)));
                    }
                }
            }
        }
    }

    private void kingShelter(BitBoard board, int colour, Score score) {
        long king = board.bitboards[colour * 6 + 5];
        if (king == 0) return;
        int sq = Long.numberOfTrailingZeros(king), rank = sq / 8, file = sq % 8;
        if ((colour == 0 ? rank : 7 - rank) > 2) return;
        long pawns = board.bitboards[colour * 6], enemies = board.bitboards[(1 - colour) * 6];
        for (int f = Math.max(0, file - 1); f <= Math.min(7, file + 1); f++) {
            int front = rank + (colour == 0 ? 1 : -1), second = rank + (colour == 0 ? 2 : -2);
            boolean closePawn = front >= 0 && front < 8 && (pawns & (1L << (front * 8 + f))) != 0;
            boolean distantPawn = second >= 0 && second < 8 && (pawns & (1L << (second * 8 + f))) != 0;
            score.add(closePawn ? 12 : distantPawn ? 3 : -14, 0);
            long fileMask = ChessConstants.FILE_A << f;
            if ((pawns & fileMask) == 0) score.add((enemies & fileMask) == 0 ? -18 : -10, 0);
        }
    }

    private void conversion(BitBoard board, int colour, Score score) {
        int base = colour * 6, enemy = (1 - colour) * 6;
        long enemyMaterial = 0;
        for (int type = 0; type < 5; type++) enemyMaterial |= board.bitboards[enemy + type];
        // Guide K+rook/queen vs bare king toward the edge and bring the winning king closer.
        if (enemyMaterial != 0 || (board.bitboards[base + 3] | board.bitboards[base + 4]) == 0
                || board.bitboards[base + 5] == 0 || board.bitboards[enemy + 5] == 0) return;
        int ownKing = Long.numberOfTrailingZeros(board.bitboards[base + 5]);
        int enemyKing = Long.numberOfTrailingZeros(board.bitboards[enemy + 5]);
        int centre = 14 - Math.abs(2 * (enemyKing % 8) - 7) - Math.abs(2 * (enemyKing / 8) - 7);
        score.add(0, (12 - centre) * 10 + (7 - distance(ownKing, enemyKing)) * 6);
    }

    private static int distance(int a, int b) {
        return Math.max(Math.abs(a % 8 - b % 8), Math.abs(a / 8 - b / 8));
    }

    private static long pawnAttacks(long pawns, int colour) {
        return colour == 0 ? ((pawns & ~ChessConstants.FILE_A) << 7) | ((pawns & ~ChessConstants.FILE_H) << 9)
                : ((pawns & ~ChessConstants.FILE_H) >>> 7) | ((pawns & ~ChessConstants.FILE_A) >>> 9);
    }

    private static long attacks(int type, int square, long occupancy) {
        if (type == ChessConstants.KNIGHT) return PrecomputedMoveData.KNIGHT_MOVES[square];
        long result = 0;
        int first = type == ChessConstants.BISHOP ? 4 : 0, last = type == ChessConstants.ROOK ? 4 : 8;
        for (int dir = first; dir < last; dir++) {
            int offset = PrecomputedMoveData.DIRECTION_OFFSETS[dir];
            for (int step = 1; step <= PrecomputedMoveData.NUM_SQUARES_TO_EDGE[square][dir]; step++) {
                long target = 1L << (square + step * offset);
                result |= target;
                if ((occupancy & target) != 0) break;
            }
        }
        return result;
    }
}
