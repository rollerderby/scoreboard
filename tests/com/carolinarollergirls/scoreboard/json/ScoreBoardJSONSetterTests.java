package com.carolinarollergirls.scoreboard.json;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.Expulsion;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.event.ScoreBoardEventProvider.Source;

public class ScoreBoardJSONSetterTests {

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

    @Test
    public void testExpulsionDetailsLoaded() {
        // as in a saved game: the expulsion comes before the skater and its penalty
        Map<String, Object> state = new LinkedHashMap<>();
        String g = "ScoreBoard.Game(g1).";
        state.put(g + "Expulsion(p0).Id", "p0");
        state.put(g + "Expulsion(p0).ExtraInfo", "Fighting");
        state.put(g + "Expulsion(p0).Suspension", true);
        state.put(g + "Team(1).Skater(s1).RosterNumber", "12");
        state.put(g + "Team(1).Skater(s1).Penalty(0).Id", "p0");
        state.put(g + "Team(1).Skater(s1).Penalty(0).Code", "X");
        sb.runInBatch(new Runnable() {
            @Override
            public void run() {
                ScoreBoardJSONSetter.set(sb, state, Source.JSON);
            }
        });

        Game game = sb.getGame("g1");
        assertEquals(1, game.numberOf(Game.EXPULSION));
        Expulsion e = game.getAll(Game.EXPULSION).iterator().next();
        assertEquals("Fighting", e.get(Expulsion.EXTRA_INFO));
        assertTrue(e.get(Expulsion.SUSPENSION));
    }
}
