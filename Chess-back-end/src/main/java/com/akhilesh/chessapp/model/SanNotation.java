package com.akhilesh.chessapp.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Standard algebraic notation generated from the legal moves of the position. */
public final class SanNotation {
    private SanNotation() {}

    public static String square(Pair square) {
        return "" + (char) ('a' + square.getY()) + (square.getX() + 1);
    }

    public static String prefix(Map<String, String> pieces, Map<Pair, ? extends Set<Pair>> legalMoves,
                                Pair from, Pair to, String promotion) {
        Set<Pair> destinations = legalMoves.get(from);
        if (destinations == null || !destinations.contains(to)) {
            throw new IllegalArgumentException("SAN requires a legal move.");
        }
        String source = square(from), target = square(to);
        String piece = pieces.get(source);
        char type = piece.charAt(1);
        if (type == 'K' && Math.abs(from.getY() - to.getY()) == 2) {
            return to.getY() > from.getY() ? "O-O" : "O-O-O";
        }
        boolean capture = pieces.containsKey(target) || (type == 'P' && from.getY() != to.getY());
        StringBuilder san = new StringBuilder();
        if (type == 'P') {
            if (capture) san.append(source.charAt(0));
        } else {
            san.append(type);
            boolean ambiguous = false, sameFile = false, sameRank = false;
            for (var candidate : legalMoves.entrySet()) {
                Pair origin = candidate.getKey();
                if (origin.equals(from) || !piece.equals(pieces.get(square(origin)))
                        || !candidate.getValue().contains(to)) continue;
                ambiguous = true;
                sameFile |= origin.getY() == from.getY();
                sameRank |= origin.getX() == from.getX();
            }
            if (ambiguous) {
                if (!sameFile) san.append(source.charAt(0));
                else if (!sameRank) san.append(source.charAt(1));
                else san.append(source);
            }
        }
        if (capture) san.append('x');
        san.append(target);
        if (type == 'P' && (to.getX() == 0 || to.getX() == 7)) {
            String promoted = promotion != null && promotion.matches("[qrnbQRNB]")
                    ? promotion.toUpperCase(java.util.Locale.ROOT) : "Q";
            san.append('=').append(promoted);
        }
        return san.toString();
    }

    public static String suffix(boolean check, boolean noLegalMoves) {
        return check ? (noLegalMoves ? "#" : "+") : "";
    }

    public static String format(BitBoard board, int move, int promotionType) {
        int start = (move >> 6) & 63, target = move & 63;
        Map<Pair, HashSet<Pair>> legal = new HashMap<>();
        for (int candidate : board.generateLegalMoves()) {
            Pair from = new Pair(((candidate >> 6) & 63) / 8, ((candidate >> 6) & 63) % 8);
            Pair to = new Pair((candidate & 63) / 8, (candidate & 63) % 8);
            legal.computeIfAbsent(from, key -> new HashSet<>()).add(to);
        }
        String promotion = switch (promotionType) {
            case ChessConstants.KNIGHT -> "N";
            case ChessConstants.ROOK -> "R";
            case ChessConstants.BISHOP -> "B";
            default -> "Q";
        };
        String san = prefix(board.toPieceMap(), legal, new Pair(start / 8, start % 8),
                new Pair(target / 8, target % 8), promotion);
        BitBoard next = board.copy();
        next.performBitwiseMove(start, target, promotionType);
        boolean check = next.isKingInCheck(next.turn);
        return san + suffix(check, check && next.generateLegalMoves().isEmpty());
    }
}
