package com.akhilesh.chessapp.AI;

import com.akhilesh.chessapp.model.BitBoard;
import com.akhilesh.chessapp.model.ChessConstants;
import com.akhilesh.chessapp.model.Pair;
import com.akhilesh.chessapp.model.SanNotation;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class BitboardAI {

    private static final int CHECKMATE_SCORE = 100000;
    private static final int MAX_PLY = 96;
    private static final int QUIESCENCE_DEPTH = 8;
    private static final int[] PIECE_VALUES = {100, 320, 335, 500, 950, 20000};
    private final BitboardEvaluation evaluation = new BitboardEvaluation();
    private final long thinkTimeMs;
    private final int maxDepth;

    public BitboardAI() { this(1000, 8); }

    @org.springframework.beans.factory.annotation.Autowired
    public BitboardAI(@org.springframework.beans.factory.annotation.Value("${chess.ai.think-ms:1000}") long thinkTimeMs,
                      @org.springframework.beans.factory.annotation.Value("${chess.ai.max-depth:8}") int maxDepth) {
        if (thinkTimeMs < 0 || thinkTimeMs > 60000 || maxDepth < 1 || maxDepth > 12) {
            throw new IllegalArgumentException("Search requires 0–60000 ms and a depth of 1–12.");
        }
        this.thinkTimeMs = thinkTimeMs;
        this.maxDepth = maxDepth;
    }

    private static final class SearchTimeout extends RuntimeException {
        SearchTimeout() { super(null, null, false, false); }
    }
    private static final SearchTimeout TIMEOUT = new SearchTimeout();

    // Every request owns its budget and ordering tables; no search state is shared across requests.
    private static final class SearchContext {
        final long started = System.nanoTime();
        final long deadline;
        final int[][] killers = new int[MAX_PLY][2];
        final int[][][] history = new int[2][64][64];
        List<Integer> previousLine = List.of();
        long nodes;
        SearchContext(long millis) {
            deadline = millis == 0 ? Long.MAX_VALUE : started + millis * 1_000_000;
            for (int[] row : killers) java.util.Arrays.fill(row, -1);
        }
        void checkTime() { if (System.nanoTime() >= deadline) throw TIMEOUT; }
        void visit() { if ((++nodes & 63) == 0) checkTime(); }
        long elapsedMs() { return (System.nanoTime() - started) / 1_000_000; }
    }

    public record Score(Integer centipawns, Integer mate) {}
    public record Line(List<String> moves, List<String> san, Score evaluation) {}
    public record Analysis(int depth, String turn, Score evaluation, List<Line> lines, long nodes, long elapsedMs) {}
    public record SearchReport(AiMove bestMove, Analysis analysis) {}
    private record SearchResult(int score, List<Integer> moves) {}
    private record Candidate(int move, int score, List<Integer> moves) {}

    public AiMove findBestMove(BitBoard board) {
        return searchPosition(board, false).bestMove();
    }

    public SearchReport searchPosition(BitBoard board) {
        return searchPosition(board, true);
    }

    private SearchReport searchPosition(BitBoard original, boolean multiPv) {
        SearchContext context = new SearchContext(thinkTimeMs);
        BitBoard board = original.copy();
        List<Integer> moves = board.generateLegalMoves();
        String turn = board.turn == ChessConstants.WHITE ? "white" : "black";
        int perspective = board.turn == ChessConstants.WHITE ? 1 : -1;
        if (moves.isEmpty()) {
            int score = board.isKingInCheck(board.turn) ? -CHECKMATE_SCORE : 0;
            return new SearchReport(null, new Analysis(0, turn,
                    displayScore(score * perspective), List.of(), context.nodes, context.elapsedMs()));
        }
        // A legal fallback is available even if the first iteration exceeds a very small budget.
        var completed = new java.util.ArrayList<Candidate>();
        for (int move : moves) {
            BitBoard next = after(board, move);
            completed.add(new Candidate(move, -evaluate(next), List.of(move)));
        }
        completed.sort(java.util.Comparator.comparingInt(Candidate::score).reversed());
        int count = multiPv ? Math.min(3, moves.size()) : 1;
        completed = new java.util.ArrayList<>(completed.subList(0, count));
        int completedDepth = 0;
        for (int depth = 1; depth <= maxDepth; depth++) {
            try {
                context.checkTime();
                context.previousLine = completed.getFirst().moves();
                List<Integer> previousRoots = completed.stream().map(Candidate::move).toList();
                orderMoves(board, moves, context, 0);
                // Stable sorting searches the previous iteration's strongest candidates first.
                moves.sort(java.util.Comparator.comparingInt(move -> {
                    int index = previousRoots.indexOf(move);
                    return index < 0 ? previousRoots.size() : index;
                }));
                var candidates = new java.util.ArrayList<Candidate>();
                for (int move : moves) {
                    context.checkTime();
                    // Only a move beating the worst of the top N needs an exact score.
                    int threshold = candidates.size() < count ? -CHECKMATE_SCORE : candidates.getLast().score();
                    SearchResult result = search(after(board, move), depth - 1, -CHECKMATE_SCORE, -threshold, 1, context);
                    int score = -result.score();
                    if (candidates.size() < count || score > threshold) {
                        candidates.add(new Candidate(move, score, prepend(move, result.moves())));
                        candidates.sort(java.util.Comparator.comparingInt(Candidate::score).reversed());
                        if (candidates.size() > count) candidates.removeLast();
                    }
                }
                // Publish only complete iterations, so all displayed lines have comparable scores.
                completed = candidates;
                completedDepth = depth;
                if (Math.abs(completed.getFirst().score()) >= CHECKMATE_SCORE - MAX_PLY) break;
            } catch (SearchTimeout ignored) {
                break;
            }
        }
        Candidate best = completed.getFirst();
        List<Line> lines = completed.stream()
                .map(c -> new Line(coordinateMoves(board, c.moves()), sanMoves(board, c.moves()),
                        displayScore(c.score() * perspective)))
                .toList();
        return new SearchReport(convertToAiMove(best.move(), best.score()),
                new Analysis(completedDepth, turn, lines.getFirst().evaluation(), lines, context.nodes, context.elapsedMs()));
    }

    private Score displayScore(int whiteScore) {
        if (Math.abs(whiteScore) >= CHECKMATE_SCORE - MAX_PLY) {
            int moves = (CHECKMATE_SCORE - Math.abs(whiteScore) + 1) / 2;
            return new Score(null, whiteScore < 0 ? -moves : moves);
        }
        return new Score(whiteScore, null);
    }

    private List<String> coordinateMoves(BitBoard original, List<Integer> moves) {
        BitBoard board = original.copy();
        var notation = new java.util.ArrayList<String>();
        for (int move : moves) {
            int from = (move >> 6) & 63, to = move & 63;
            boolean promotion = (board.bitboards[board.turn * 6 + ChessConstants.PAWN] & (1L << from)) != 0
                    && (to / 8 == 0 || to / 8 == 7);
            notation.add(square(from) + square(to) + (promotion ? "q" : ""));
            board.performBitwiseMove(from, to, ChessConstants.QUEEN);
        }
        return List.copyOf(notation);
    }

    private List<String> sanMoves(BitBoard original, List<Integer> moves) {
        BitBoard board = original.copy();
        var notation = new java.util.ArrayList<String>();
        for (int move : moves) {
            notation.add(SanNotation.format(board, move, ChessConstants.QUEEN));
            board.performBitwiseMove((move >> 6) & 63, move & 63, ChessConstants.QUEEN);
        }
        return List.copyOf(notation);
    }

    private String square(int index) {
        return "" + (char) ('a' + index % 8) + (index / 8 + 1);
    }

    // Fixed-depth entry point for deterministic tactical regression tests.
    int minimax(BitBoard board, int depth, int alpha, int beta, int ply) {
        return search(board, depth, alpha, beta, ply, new SearchContext(0)).score();
    }

    private SearchResult search(BitBoard board, int depth, int alpha, int beta, int ply, SearchContext context) {
        if (depth <= 0) return quiescence(board, alpha, beta, ply, QUIESCENCE_DEPTH, context);
        context.visit();
        List<Integer> moves = board.generateLegalMoves();
        boolean check = board.isKingInCheck(board.turn);
        if (moves.isEmpty()) return new SearchResult(check ? -CHECKMATE_SCORE + ply : 0, List.of());
        if (ply >= MAX_PLY - 1) return new SearchResult(evaluate(board), List.of());
        orderMoves(board, moves, context, ply);
        int best = -CHECKMATE_SCORE;
        List<Integer> bestLine = List.of();
        for (int move : moves) {
            SearchResult result = search(after(board, move), depth - 1, -beta, -alpha, ply + 1, context);
            int score = -result.score();
            if (score > best) { best = score; bestLine = prepend(move, result.moves()); }
            alpha = Math.max(alpha, score);
            if (alpha >= beta) {
                if (!isTactical(board, move)) {
                    if (context.killers[ply][0] != move) {
                        context.killers[ply][1] = context.killers[ply][0];
                        context.killers[ply][0] = move;
                    }
                    int from = (move >> 6) & 63, to = move & 63;
                    context.history[board.turn][from][to] = Math.min(7000,
                            context.history[board.turn][from][to] + depth * depth);
                }
                break;
            }
        }
        return new SearchResult(best, bestLine);
    }

    private SearchResult quiescence(BitBoard board, int alpha, int beta, int ply, int remaining, SearchContext context) {
        context.visit();
        List<Integer> moves = board.generateLegalMoves();
        boolean check = board.isKingInCheck(board.turn);
        if (moves.isEmpty()) return new SearchResult(check ? -CHECKMATE_SCORE + ply : 0, List.of());
        if (ply >= MAX_PLY - 1) return new SearchResult(evaluate(board), List.of());
        int best = check ? -CHECKMATE_SCORE : evaluate(board);
        List<Integer> bestLine = List.of();
        if (!check) {
            if (best >= beta || remaining <= 0) return new SearchResult(best, bestLine);
            alpha = Math.max(alpha, best);
            moves.removeIf(move -> !isTactical(board, move));
        }
        // In check, search every legal evasion; standing pat is never an available move.
        orderMoves(board, moves, context, ply);
        for (int move : moves) {
            SearchResult result = quiescence(after(board, move), -beta, -alpha, ply + 1, remaining - 1, context);
            int score = -result.score();
            if (score > best) { best = score; bestLine = prepend(move, result.moves()); }
            alpha = Math.max(alpha, score);
            if (alpha >= beta) break;
        }
        return new SearchResult(best, bestLine);
    }

    private static BitBoard after(BitBoard board, int move) {
        BitBoard next = board.copy();
        next.performBitwiseMove((move >> 6) & 63, move & 63, ChessConstants.QUEEN);
        return next;
    }

    private static List<Integer> prepend(int move, List<Integer> tail) {
        var line = new java.util.ArrayList<Integer>(tail.size() + 1);
        line.add(move); line.addAll(tail);
        return List.copyOf(line);
    }

    private boolean isTactical(BitBoard board, int move) {
        int from = (move >> 6) & 63, to = move & 63;
        long enemy = board.turn == 0 ? board.blackPieces : board.whitePieces;
        boolean pawn = (board.bitboards[board.turn * 6] & (1L << from)) != 0;
        return (enemy & (1L << to)) != 0 || (pawn && (to == board.enPassantSquare || to < 8 || to >= 56));
    }

    private void orderMoves(BitBoard board, List<Integer> moves, SearchContext context, int ply) {
        moves.sort(java.util.Comparator.comparingInt((Integer move) -> movePriority(board, move, context, ply)).reversed());
    }

    private int movePriority(BitBoard board, int move, SearchContext context, int ply) {
        if (ply < context.previousLine.size() && context.previousLine.get(ply) == move) return 1_000_000;
        int from = (move >> 6) & 63, to = move & 63;
        int attacker = pieceType(board, from, board.turn), victim = pieceType(board, to, 1 - board.turn);
        boolean promotion = attacker == ChessConstants.PAWN && (to < 8 || to >= 56);
        if (attacker == ChessConstants.PAWN && to == board.enPassantSquare) victim = ChessConstants.PAWN;
        if (victim >= 0 || promotion) {
            return 10000 + (victim < 0 ? 0 : 16 * PIECE_VALUES[victim]) - PIECE_VALUES[attacker]
                    + (promotion ? PIECE_VALUES[ChessConstants.QUEEN] : 0);
        }
        if (context.killers[ply][0] == move) return 9000;
        if (context.killers[ply][1] == move) return 8000;
        return context.history[board.turn][from][to]
                + (attacker == ChessConstants.KING && Math.abs(from - to) == 2 ? 500 : 0);
    }

    private int pieceType(BitBoard board, int square, int colour) {
        long mask = 1L << square;
        for (int type = 0; type < 6; type++) if ((board.bitboards[colour * 6 + type] & mask) != 0) return type;
        return -1;
    }

    private int evaluate(BitBoard board) {
        int score = evaluation.evaluateWhite(board);
        return board.turn == ChessConstants.WHITE ? score : -score;
    }

    private AiMove convertToAiMove(int moveInt, int score) {
        int from = (moveInt >> 6) & 0x3F;
        int to = moveInt & 0x3F;

        return new AiMove(indexToPair(from), indexToPair(to), score);
    }

    private Pair indexToPair(int index) {
        return new Pair(index / 8, index % 8);
    }
}
