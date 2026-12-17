package com.carolinarollergirls.scoreboard.json;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.PreparedOfficial;
import com.carolinarollergirls.scoreboard.core.interfaces.PreparedTeam;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.event.ScoreBoardEventProvider.Source;

public class CopyOnLoadTests {

    private ScoreBoardImpl sb;

    @Before
    public void setUp() throws Exception {
        GameImpl.setQuickClockThreshold(0L);
        sb = new ScoreBoardImpl(false);
        sb.postAutosaveUpdate();
    }

    @After
    public void tearDown() {
        sb.close();
    }

    private void load(Map<String, Object> state) {
        sb.runInBatch(new Runnable() {
            @Override
            public void run() {
                ScoreBoardJSONSetter.set(sb, state, Source.JSON);
            }
        });
    }

    @Test
    public void testNamesOfUnconnectedTeamKept() {
        Map<String, Object> state = new HashMap<>();
        String t = "ScoreBoard.Game(g1).Team(1).";
        state.put(t + "PreparedTeamConnected", false);
        state.put(t + "LeagueName", "Gotham");
        state.put(t + "TeamName", "All Stars");
        state.put(t + "Skater(s1).Name", "Violet");
        state.put(t + "Skater(s1).RosterNumber", "4");
        state.put(t + "Skater(s1).Pronouns", "she/her");
        load(state);

        Team team = sb.getGame("g1").getTeam(Team.ID_1);
        assertEquals("Gotham", team.get(Team.LEAGUE_NAME));
        assertEquals("All Stars", team.get(Team.TEAM_NAME));
        Skater s = team.getSkater("s1");
        assertEquals("Violet", s.get(Skater.NAME));
        assertEquals("4", s.get(Skater.ROSTER_NUMBER));
        assertEquals("she/her", s.get(Skater.PRONOUNS));
    }

    @Test
    public void testFileDoesNotWriteThroughToStoredTeam() {
        PreparedTeam pt = sb.getOrCreate(ScoreBoard.PREPARED_TEAM, "pt");
        pt.set(Team.TEAM_NAME, "New Name");
        PreparedTeam.PreparedSkater ps = pt.getOrCreate(PreparedTeam.SKATER, "ps1");
        ps.set(Skater.NAME, "New Skater");

        Map<String, Object> state = new HashMap<>();
        String t = "ScoreBoard.Game(g2).Team(1).";
        state.put(t + "PreparedTeam", "pt");
        state.put(t + "PreparedTeamConnected", false);
        state.put(t + "TeamName", "Old Name");
        state.put(t + "Skater(ps1).PreparedSkater", "ps1");
        state.put(t + "Skater(ps1).Name", "Old Skater");
        t = "ScoreBoard.Game(g2).Team(2).";
        state.put(t + "PreparedTeam", "pt");
        state.put(t + "PreparedTeamConnected", true);
        state.put(t + "TeamName", "Old Name");
        state.put(t + "Skater(ps1).PreparedSkater", "ps1");
        state.put(t + "Skater(ps1).Name", "Old Skater");
        load(state);

        // the stored team isn't changed by the file
        assertEquals("New Name", pt.get(Team.TEAM_NAME));
        assertEquals("New Skater", ps.get(Skater.NAME));
        // the game keeps what the file says when not connected
        Game g = sb.getGame("g2");
        assertEquals("Old Name", g.getTeam(Team.ID_1).get(Team.TEAM_NAME));
        // the game copies the prepared game when connected
        assertEquals("New Name", g.getTeam(Team.ID_2).get(Team.TEAM_NAME));
    }

    @Test
    public void testFileDoesNotWriteThroughToStoredOfficial() {
        PreparedOfficial po = sb.getOrCreate(ScoreBoard.PREPARED_OFFICIAL, "po");
        po.set(Official.NAME, "New Official");

        // the copy is active while the name is loaded
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("ScoreBoard.Game(g3).Nso(o1).PreparedOfficial", "po");
        state.put("ScoreBoard.Game(g3).Nso(o1).Name", "Old Official");
        load(state);

        assertEquals("New Official", po.get(Official.NAME));
    }
}
