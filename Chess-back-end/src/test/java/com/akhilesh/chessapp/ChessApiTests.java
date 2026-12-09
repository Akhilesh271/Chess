package com.akhilesh.chessapp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"chess.ai.think-ms=0", "chess.ai.max-depth=4"})
@AutoConfigureMockMvc
class ChessApiTests {
    @Autowired MockMvc mvc;

    @Test void stateTracksLegalMovesAndFoolsMateThroughTheApi() throws Exception {
        mvc.perform(post("/chess/start")).andExpect(status().isOk());
        mvc.perform(get("/chess/state"))
                .andExpect(jsonPath("$.turn").value("white"))
                .andExpect(jsonPath("$.status").value("ONGOING"))
                .andExpect(jsonPath("$.legalMoves.e2").isArray())
                .andExpect(jsonPath("$.pieces.e1").value("wK"));
        move(1,5,2,5); // f3
        move(6,4,4,4); // e5
        move(1,6,3,6); // g4
        move(7,3,3,7); // Qh4#
        mvc.perform(get("/chess/state"))
                .andExpect(jsonPath("$.status").value("CHECKMATE"))
                .andExpect(jsonPath("$.inCheck").value(true))
                .andExpect(jsonPath("$.turn").value("white"))
                .andExpect(jsonPath("$.legalMoves").isEmpty())
                .andExpect(jsonPath("$.history[0].san").value("f3"))
                .andExpect(jsonPath("$.history[3].san").value("Qh4#"));
        mvc.perform(post("/chess/aiMove")).andExpect(status().isOk())
                .andExpect(content().string("Game over. Status: CHECKMATE"));
        mvc.perform(post("/chess/start")).andExpect(status().isOk());
        mvc.perform(get("/chess/state"))
                .andExpect(jsonPath("$.status").value("ONGOING"))
                .andExpect(jsonPath("$.inCheck").value(false))
                .andExpect(jsonPath("$.history").isEmpty());
    }

    @Test void servesTheNewInterface() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Show engine analysis")));
    }

    @Test void analysisIsReadOnlyAndAiCanReturnItsActualSearch() throws Exception {
        mvc.perform(post("/chess/start")).andExpect(status().isOk());
        String before = mvc.perform(get("/chess/fen")).andReturn().getResponse().getContentAsString();
        mvc.perform(get("/chess/analysis")).andExpect(status().isOk())
                .andExpect(jsonPath("$.turn").value("white"))
                .andExpect(jsonPath("$.depth").value(4))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[0].san.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)))
                .andExpect(jsonPath("$.evaluation.centipawns").isNumber());
        mvc.perform(get("/chess/fen")).andExpect(content().string(before));
        mvc.perform(post("/chess/aiMove?includeAnalysis=true")).andExpect(status().isOk())
                .andExpect(jsonPath("$.pieces").isMap())
                .andExpect(jsonPath("$.analysis.turn").value("white"))
                .andExpect(jsonPath("$.analysis.lines.length()").value(3));
        mvc.perform(get("/chess/state")).andExpect(jsonPath("$.turn").value("black"));
    }

    private void move(int x, int y, int tx, int ty) throws Exception {
        mvc.perform(post("/chess/move").contentType(MediaType.APPLICATION_JSON)
                .content("{\"from\":{\"x\":"+x+",\"y\":"+y+"},\"to\":{\"x\":"+tx+",\"y\":"+ty+"}}"))
                .andExpect(status().isOk());
    }
}
