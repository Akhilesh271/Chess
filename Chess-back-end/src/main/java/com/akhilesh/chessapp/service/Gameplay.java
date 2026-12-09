package com.akhilesh.chessapp.service;

import com.akhilesh.chessapp.model.Board;
import com.akhilesh.chessapp.model.Pair;
import com.akhilesh.chessapp.model.SanNotation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class Gameplay {

    public enum GameStatus {
        ONGOING,
        CHECKMATE,
        STALEMATE
    }

    public record PlayedMove(String colour, String san, String from, String to) {}
    private final java.util.List<PlayedMove> history = new java.util.ArrayList<>();

    public java.util.List<PlayedMove> getHistory() {
        return java.util.List.copyOf(history);
    }

    private final ChessEngine engine;
    private GameStatus status = GameStatus.ONGOING;

    @Autowired
    public Gameplay(ChessEngine engine) {
        this.engine = engine;
    }

    public void startNewGame() {
        engine.resetBoard();
        history.clear();
        this.status = GameStatus.ONGOING;
    }

    public boolean makeMove(Pair from, Pair to, String promotion) {
        if (status != GameStatus.ONGOING) return false;
        var legal = engine.getLegalMoves();
        if (from == null || to == null || !legal.containsKey(from) || !legal.get(from).contains(to)) return false;
        String colour = engine.getFen().split(" ")[1].equals("w") ? "white" : "black";
        String san = SanNotation.prefix(engine.getPieceMap(), legal, from, to, promotion);
        boolean moved = engine.makeMove(from, to, promotion);
        updateGameStatus();
        if (moved) {
            san += SanNotation.suffix(engine.isInCheck(), status != GameStatus.ONGOING);
            history.add(new PlayedMove(colour, san, SanNotation.square(from), SanNotation.square(to)));
        }
        return moved;
    }

    // --- COMPATIBILITY FIXES FOR CONTROLLER & AI ---

    // 1. Restore the game() method
    // Previously this calculated moves. Now the Engine does that.
    // We keep this method to satisfy the Controller, but it just updates status.
    public void game() {
        updateGameStatus();
    }

    // 2. Restore getBoard() for the AI
    public Board getBoard() {
        // The Strategy Pattern in action:
        // If we are using the OOP engine, we can return the Board object.
        if (engine instanceof OopEngine oopEngine) {
            return oopEngine.getBoard();
        }
        // If we are using Bitboards, the legacy AI won't work yet.
        return null;
    }

    // 3. Restore getStatus()
    public GameStatus getStatus() {
        return this.status;
    }

    // Helper to calculate status based on available moves
    private void updateGameStatus() {
        var legalMoves = engine.getLegalMoves();
        if (legalMoves.isEmpty()) {
            this.status = engine.isInCheck() ? GameStatus.CHECKMATE : GameStatus.STALEMATE;
        } else {
            this.status = GameStatus.ONGOING;
        }
    }

    public ChessEngine getEngine() {
        return engine;
    }
}