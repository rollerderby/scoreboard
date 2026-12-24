package com.carolinarollergirls.scoreboard.core.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.fasterxml.jackson.jr.ob.JSON;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Period;
import com.carolinarollergirls.scoreboard.core.interfaces.Role;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks.PulledGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks.ServerGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks.Track;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks.TrackGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Tracks.TracksException;
import com.carolinarollergirls.scoreboard.event.ScoreBoardEventProvider.Source;
import com.carolinarollergirls.scoreboard.json.ScoreBoardJSONListener;
import com.carolinarollergirls.scoreboard.utils.BasePath;
import com.carolinarollergirls.scoreboard.utils.ScoreBoardClock;
import com.carolinarollergirls.scoreboard.utils.ValWithId;

public class TracksImplTests {

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();
    private File oldDir;

    private ScoreBoardImpl server;
    private ScoreBoardImpl track2;
    private ScoreBoardImpl track3;
    private Game game;
    private boolean serverReachable = true;

    // the tracks reach the tournament server directly, with the request and answer going through JSON as over HTTP
    private TracksImpl.Remote remote = new TracksImpl.Remote() {
        @Override
        public Map<String, Object> call(String address, String action, Map<String, String> params,
                                        Map<String, Object> body) throws IOException {
            if (!serverReachable) { throw new IOException("Connection refused"); }
            assertEquals("tournament", address);
            Map<String, Object> b = body == null ? null : JSON.std.mapFrom(JSON.std.asString(body));
            if ("push".equals(action)) { lastPush = b; }
            try {
                Map<String, Object> answer =
                    JSON.std.mapFrom(JSON.std.asString(server.getTracks().handle(action, params, b, "192.168.1.12")));
                if ("status".equals(action)) { statusMessages++; }
                return answer;
            } catch (TracksException e) { throw new IOException(e.getMessage()); }
        }
    };
    private int statusMessages = 0;
    private Map<String, Object> lastPush;

    @Before
    public void setUp() throws Exception {
        oldDir = BasePath.get();
        BasePath.set(dir.getRoot());
        dir.newFolder("config", "penalties");
        Files.copy(oldDir.toPath().resolve("config/penalties/wftda2018.json"),
                   dir.getRoot().toPath().resolve("config/penalties/wftda2018.json"));
        ScoreBoardClock.getInstance().stop();
        GameImpl.setQuickClockThreshold(0L);

        server = newScoreBoard();
        server.getSettings().set(Tracks.SETTING_TOURNAMENT_SERVER, "true");
        track2 = newScoreBoard();
        track2.getSettings().set(Tracks.SETTING_SERVER, "tournament");
        track2.getSettings().set(Tracks.SETTING_TRACK, "2");
        track3 = newScoreBoard();
        track3.getSettings().set(Tracks.SETTING_SERVER, "tournament");
        track3.getSettings().set(Tracks.SETTING_TRACK, "3");

        // a game prepared on the tournament server for track 2
        game = server.getOrCreate(ScoreBoard.GAME, "g1");
        game.getTeam(Team.ID_1).set(Team.TEAM_NAME, "Home");
        game.getTeam(Team.ID_2).set(Team.TEAM_NAME, "Away");
        game.add(Game.EVENT_INFO, new ValWithId(Game.INFO_GAME_NUMBER, "7"));
        game.add(Game.EVENT_INFO, new ValWithId(Tracks.INFO_TRACK, "2"));
    }

    private ScoreBoardImpl newScoreBoard() {
        ScoreBoardImpl sb = new ScoreBoardImpl(false);
        ((TracksImpl) sb.getTracks()).setRemote(remote);
        sb.postAutosaveUpdate();
        new ScoreBoardJSONListener(sb, sb.getJsm());
        return sb;
    }

    @After
    public void tearDown() throws Exception {
        server.close();
        track2.close();
        track3.close();
        BasePath.set(oldDir);
        ScoreBoardClock.getInstance().start(false);
        GameImpl.setQuickClockThreshold(1000L);
    }

    private void advance(long time_ms) { ScoreBoardClock.getInstance().advance(time_ms); }

    // in one batch as from the operator's screen, so the JSON state never shows a jam half started or ended, and
    // the JSON state caught up afterwards, as it has long before the next button press on a real track
    private void startJam(final Game g) {
        g.runInBatch(new Runnable() {
            @Override
            public void run() {
                g.startJam();
            }
        });
        ((ScoreBoardImpl) g.getScoreBoard()).getJsm().waitForSent();
    }
    private void stopJamTO(final Game g) {
        g.runInBatch(new Runnable() {
            @Override
            public void run() {
                g.stopJamTO();
            }
        });
        ((ScoreBoardImpl) g.getScoreBoard()).getJsm().waitForSent();
    }

    // the game's JSON state is updated asynchronously - let it catch up as it would between ticks, also on the
    // tournament server: a pull or push there reads its JSON state
    private void tick(ScoreBoardImpl sb) {
        for (ScoreBoardImpl s : new ScoreBoardImpl[] {server, track2, track3}) { s.getJsm().waitForSent(); }
        sb.getTracks().tick();
    }

    private Game pullOn(ScoreBoardImpl track) {
        tick(track);
        ServerGame sg = track.getTracks().get(Tracks.SERVER_GAME, "g1");
        assertNotNull(sg);
        sg.execute(ServerGame.PULL);
        return track.getGame("g1");
    }

    @Test
    public void testOnlyWhenSetUp() {
        server.getSettings().set(Tracks.SETTING_TOURNAMENT_SERVER, "false");
        try {
            server.getTracks().handle("games", new HashMap<>(), null, "192.168.1.12");
            fail();
        } catch (TracksException e) { assertEquals(403, e.getStatus()); }
        tick(track2);
        assertTrue(track2.getTracks().get(Tracks.SERVER_ERROR).contains("not set up as tournament server"));
        assertEquals(0, track2.getTracks().numberOf(Tracks.SERVER_GAME));
    }

    @Test
    public void testGameList() {
        tick(track2);
        assertEquals("", track2.getTracks().get(Tracks.SERVER_ERROR));
        ServerGame sg = track2.getTracks().get(Tracks.SERVER_GAME, "g1");
        assertEquals("7", sg.get(ServerGame.GAME_NO));
        assertEquals("2", sg.get(ServerGame.TRACK_NAME));
        assertEquals("Prepared", sg.get(ServerGame.STATE));
        assertEquals("", sg.get(ServerGame.RUNS_ON));
        assertTrue(sg.get(ServerGame.NAME).contains("Home"));
        // the tournament server's own game is listed too
        assertEquals(2, track2.getTracks().numberOf(Tracks.SERVER_GAME));

        server.remove(ScoreBoard.GAME, game);
        tick(track2);
        assertNull(track2.getTracks().get(Tracks.SERVER_GAME, "g1"));
    }

    @Test
    public void testPullAndPush() {
        Game g = pullOn(track2);
        assertNotNull(g);
        assertEquals("Home", g.getTeam(Team.ID_1).get(Team.TEAM_NAME));
        assertEquals(g, track2.getCurrentGame().getSourceElement());
        PulledGame pg = track2.getTracks().get(Tracks.PULLED_GAME, "g1");
        assertEquals("2", pg.get(PulledGame.TRACK_NAME));
        TrackGame tg = server.getTracks().get(Tracks.TRACK_GAME, "g1");
        assertEquals("2", tg.get(TrackGame.TRACK_NAME));

        // the copy on the tournament server can't be changed, the track's can
        assertNotNull(server.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));
        String ownGame = server.getCurrentGame().get(CurrentGame.GAME).getId();
        assertNull(server.getTracks().readOnlyReason("ScoreBoard.Game(" + ownGame + ").Team(1).TeamName"));
        assertNull(track2.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));
        assertNull(track2.getTracks().readOnlyReason("ScoreBoard.CurrentGame.Team(1).TeamName"));

        // play a jam on the track
        startJam(g);
        advance(30000);
        g.getTeam(Team.ID_1).set(Team.TRIP_SCORE, 4);
        tick(track2); // the game as written at the start of the jam, the points come with the end of the jam
        assertEquals(Game.State.RUNNING, server.getGame("g1").get(Game.STATE));
        assertTrue(server.getGame("g1").isInJam());
        assertEquals(0, server.getGame("g1").getTeam(Team.ID_1).getScore());
        stopJamTO(g);
        advance(1000);
        tick(track2);
        assertEquals("", pg.get(PulledGame.ERROR));
        assertNotEquals(0L, (long) pg.get(PulledGame.PUSHED));
        Game copy = server.getGame("g1");
        assertNotEquals(game, copy); // replaced
        assertEquals(4, copy.getTeam(Team.ID_1).getScore());
        assertEquals(Game.State.RUNNING, copy.get(Game.STATE));
        assertEquals(1, copy.getCurrentPeriodNumber());
        assertEquals(1, copy.getCurrentPeriod().numberOf(Period.JAM));

        // nothing changed: no push
        long pushed = pg.get(PulledGame.PUSHED);
        advance(1000);
        tick(track2);
        assertEquals(pushed, (long) pg.get(PulledGame.PUSHED));

        // another jam, pushed again - replacing, not adding to, the copy
        startJam(g);
        advance(20000);
        g.getTeam(Team.ID_2).set(Team.TRIP_SCORE, 3);
        tick(track2); // the game as written at the start of the jam
        assertEquals(0, server.getGame("g1").getTeam(Team.ID_2).getScore());
        assertTrue(server.getGame("g1").isInJam());
        stopJamTO(g);
        tick(track2);
        copy = server.getGame("g1");
        assertEquals(4, copy.getTeam(Team.ID_1).getScore());
        assertEquals(3, copy.getTeam(Team.ID_2).getScore());
        assertEquals(2, copy.getCurrentPeriod().numberOf(Period.JAM));

        // the list shows where it runs
        tick(track3);
        assertEquals("2", track3.getTracks().get(Tracks.SERVER_GAME, "g1").get(ServerGame.RUNS_ON));
    }

    @Test
    public void testOtherTrackCantPull() {
        Game g = pullOn(track2);
        assertNull(pullOn(track3));
        assertTrue(track3.getTracks().get(Tracks.SERVER_ERROR).contains("runs on track 2"));

        // released on the tournament server (say track 2's laptop broke down): track 3 can take over
        server.getTracks().get(Tracks.TRACK_GAME, "g1").execute(TrackGame.RELEASE);
        // track 2 plays on, and finds out with its next push
        startJam(g);
        advance(10000);
        stopJamTO(g);
        assertNotNull(pullOn(track3));
        assertEquals("3", server.getTracks().get(Tracks.TRACK_GAME, "g1").get(TrackGame.TRACK_NAME));
        tick(track2);
        assertTrue(track2.getTracks().get(Tracks.PULLED_GAME, "g1").get(PulledGame.ERROR).contains("track 3"));
    }

    @Test
    public void testServerUnreachable() {
        Game g = pullOn(track2);
        PulledGame pg = track2.getTracks().get(Tracks.PULLED_GAME, "g1");
        serverReachable = false;
        startJam(g);
        advance(10000);
        g.getTeam(Team.ID_1).set(Team.TRIP_SCORE, 2);
        stopJamTO(g);
        tick(track2);
        assertEquals("Connection refused", pg.get(PulledGame.ERROR));
        assertEquals("Connection refused", track2.getTracks().get(Tracks.SERVER_ERROR));
        assertEquals(0, server.getGame("g1").getTeam(Team.ID_1).getScore());

        serverReachable = true;
        tick(track2);
        assertEquals("", pg.get(PulledGame.ERROR));
        assertEquals(2, server.getGame("g1").getTeam(Team.ID_1).getScore());
    }

    @Test
    public void testHandOverAndTakeBack() {
        Game g = pullOn(track2);
        PulledGame pg = track2.getTracks().get(Tracks.PULLED_GAME, "g1");
        startJam(g);
        advance(10000);
        g.getTeam(Team.ID_1).set(Team.TRIP_SCORE, 2);
        stopJamTO(g);
        // ended early, during a timeout, as with End Game on the IGRF tab
        advance(31000); // after the time the teams have to call an official review
        g.timeout();
        g.set(Game.OFFICIAL_SCORE, true, Source.WS);
        assertEquals(Game.State.FINISHED, g.get(Game.STATE));

        // a finished game stays on the track while the NSOs check their paperwork
        tick(track2);
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertNull(track2.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));

        // handed over from the IGRF tab
        pg.execute(PulledGame.HAND_OVER);
        assertNotEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertNotEquals(0L, (long) server.getTracks().get(Tracks.TRACK_GAME, "g1").get(TrackGame.HANDED_OVER));
        assertEquals(Game.State.FINISHED, server.getGame("g1").get(Game.STATE));
        assertNotNull(track2.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));
        assertNotNull(track2.getTracks().readOnlyReason("ScoreBoard.CurrentGame.Team(1).TeamName"));
        assertNull(server.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));

        // reviewed on the tournament server
        server.getGame("g1").getTeam(Team.ID_2).set(Team.TEAM_NAME, "Away (corrected)");

        // taken back with the review's changes
        pg.execute(PulledGame.TAKE_BACK);
        g = track2.getGame("g1");
        assertEquals("Away (corrected)", g.getTeam(Team.ID_2).get(Team.TEAM_NAME));
        assertEquals(Game.State.FINISHED, g.get(Game.STATE));
        assertEquals(1, g.getCurrentPeriodNumber());
        assertEquals(2, g.getTeam(Team.ID_1).getScore());
        assertEquals(g, track2.getCurrentGame().getSourceElement());
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertNull(track2.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));
        assertNotNull(server.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));
        tick(track2);
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));

        // and handed over again
        pg.execute(PulledGame.HAND_OVER);
        assertNotEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
    }

    @Test
    public void testHandOverWhileServerUnreachable() {
        Game g = pullOn(track2);
        PulledGame pg = track2.getTracks().get(Tracks.PULLED_GAME, "g1");
        startJam(g);
        advance(10000);
        stopJamTO(g);

        // the tournament server can't be reached when the operator presses Hand Over
        serverReachable = false;
        pg.execute(PulledGame.HAND_OVER);
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertEquals("Not handed over: Connection refused", pg.get(PulledGame.HAND_OVER_ERROR));
        assertNull(track2.getTracks().readOnlyReason("ScoreBoard.Game(g1).Team(1).TeamName"));

        // back again: the game is sent as usual, but the operator still has to hand it over
        serverReachable = true;
        tick(track2);
        assertEquals("", pg.get(PulledGame.ERROR));
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertEquals("Not handed over: Connection refused", pg.get(PulledGame.HAND_OVER_ERROR));

        // pressed again
        pg.execute(PulledGame.HAND_OVER);
        assertNotEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertEquals("", pg.get(PulledGame.HAND_OVER_ERROR));
        assertNotEquals(0L, (long) server.getTracks().get(Tracks.TRACK_GAME, "g1").get(TrackGame.HANDED_OVER));
    }

    @Test
    public void testPullAgainKeepsTracksVersion() {
        Game g = pullOn(track2);
        g.getTeam(Team.ID_1).set(Team.TEAM_NAME, "Home on track");
        track2.getTracks().get(Tracks.SERVER_GAME, "g1").execute(ServerGame.PULL);
        assertEquals("Home on track", track2.getGame("g1").getTeam(Team.ID_1).get(Team.TEAM_NAME));
    }

    @Test
    public void testPushOnlyItsGame() {
        pullOn(track2);
        Map<String, String> params = new HashMap<>();
        params.put("game", "g1");
        params.put("track", "2");
        Map<String, Object> state = new HashMap<>();
        state.put("ScoreBoard.Game(g1).Id", "g1");
        state.put("ScoreBoard.Settings.Setting(ScoreBoard.Tracks.TournamentServer)", "false");
        Map<String, Object> body = new HashMap<>();
        body.put("state", state);
        try {
            server.getTracks().handle("push", params, body, "192.168.1.12");
            fail();
        } catch (TracksException e) { assertEquals(400, e.getStatus()); }
        assertEquals("true", server.getSettings().get(Tracks.SETTING_TOURNAMENT_SERVER));
    }

    @Test
    public void testValuesReadOnlyFromScreens() {
        pullOn(track2);
        ((TracksImpl) track2.getTracks()).sendStatus();
        tick(track3);
        ServerGame sg = track3.getTracks().get(Tracks.SERVER_GAME, "g1");
        PulledGame pg = track2.getTracks().get(Tracks.PULLED_GAME, "g1");
        TrackGame tg = server.getTracks().get(Tracks.TRACK_GAME, "g1");
        Track t = server.getTracks().get(Tracks.TRACK, "2");

        sg.set(ServerGame.RUNS_ON, "5", Source.WS);
        pg.set(PulledGame.SERVER, "elsewhere", Source.WS);
        pg.set(PulledGame.HANDED_OVER, 1L, Source.WS);
        tg.set(TrackGame.TRACK_NAME, "5", Source.WS);
        t.set(Track.SCORE_1, 99, Source.WS);
        t.set(Track.CONNECTED, false, Source.WS);
        assertEquals("2", sg.get(ServerGame.RUNS_ON));
        assertEquals("tournament", pg.get(PulledGame.SERVER));
        assertEquals(0L, (long) pg.get(PulledGame.HANDED_OVER));
        assertEquals("2", tg.get(TrackGame.TRACK_NAME));
        assertEquals(0, (int) t.get(Track.SCORE_1));
        assertTrue(t.get(Track.CONNECTED));

        // the commands still work from a screen
        tg.execute(TrackGame.RELEASE, Source.WS);
        assertNull(server.getTracks().get(Tracks.TRACK_GAME, "g1"));
    }

    @Test
    public void testTrackStatus() {
        Game g = pullOn(track2);
        g.getTeam(Team.ID_1).set(Team.TEAM_NAME, "Home");
        startJam(g);
        advance(12300);
        g.getTeam(Team.ID_1).set(Team.TRIP_SCORE, 4);
        g.getTeam(Team.ID_2).set(Team.LEAD, true);
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertTrue(track2.getTracks().get(Tracks.SERVER_CONNECTED));

        Track t = server.getTracks().get(Tracks.TRACK, "2");
        assertTrue(t.get(Track.CONNECTED));
        assertEquals("192.168.1.12", t.get(Track.REMOTE_ADDR));
        assertEquals("g1", t.get(Track.GAME));
        assertEquals("Running", t.get(Track.GAME_STATE));
        assertEquals(1, (int) t.get(Track.PERIOD));
        assertEquals(1, (int) t.get(Track.JAM));
        assertTrue(t.get(Track.IN_JAM));
        assertEquals("Jam", t.get(Track.CLOCK));
        assertEquals(120000L - 13000L, (long) t.get(Track.CLOCK_TIME)); // whole seconds, as a display shows them
        assertEquals("Home", t.get(Track.TEAM_1));
        assertEquals(4, (int) t.get(Track.SCORE_1));
        assertEquals(0, (int) t.get(Track.SCORE_2));
        assertFalse(t.get(Track.LEAD_1));
        assertTrue(t.get(Track.LEAD_2));

        // nothing new: nothing sent
        int sent = statusMessages;
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertEquals(sent, statusMessages);
        stopJamTO(g);
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertEquals(sent + 1, statusMessages);
        assertEquals("Lineup", t.get(Track.CLOCK));
        assertFalse(t.get(Track.IN_JAM));
        assertEquals(3, (int) t.get(Track.TIMEOUTS_1));
        assertEquals(1, (int) t.get(Track.OFFICIAL_REVIEWS_2));
        assertEquals("", t.get(Track.TIMEOUT_OWNER));
        g.getTeam(Team.ID_1).execute(Team.TIMEOUT);
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertEquals("Timeout", t.get(Track.CLOCK));
        assertEquals(2, (int) t.get(Track.TIMEOUTS_1));
        assertEquals("1", t.get(Track.TIMEOUT_OWNER));
        assertFalse(t.get(Track.OFFICIAL_REVIEW));
        advance(30000);
        stopJamTO(g);
        advance(1000);
        startJam(g);
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertEquals("", t.get(Track.TIMEOUT_OWNER));
        stopJamTO(g);
        ((TracksImpl) track2.getTracks()).sendStatus();

        // no word from the track for a while
        t.set(Track.LAST_SEEN, System.currentTimeMillis() - 31000);
        tick(server);
        assertFalse(t.get(Track.CONNECTED));
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertFalse(t.get(Track.CONNECTED)); // nothing new to send yet
        advance(1000);
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertTrue(t.get(Track.CONNECTED));

        // the track stops reporting - only counts from the address it reported from
        t.execute(Track.REMOVE);
        assertNotNull(server.getTracks().get(Tracks.TRACK, "2")); // not while it's connected
        Map<String, String> track2Param = new HashMap<>();
        track2Param.put("track", "2");
        server.getTracks().handle("gone", track2Param, new HashMap<>(), "192.168.1.99");
        assertTrue(t.get(Track.CONNECTED));
        track2.getSettings().set(Tracks.SETTING_TRACK, "");
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertFalse(t.get(Track.CONNECTED));
        assertFalse(track2.getTracks().get(Tracks.SERVER_CONNECTED));
        assertEquals(4, (int) t.get(Track.SCORE_1));
        t.execute(Track.REMOVE);
        assertNull(server.getTracks().get(Tracks.TRACK, "2"));

        // reporting again under another track name: the old one is gone
        track2.getSettings().set(Tracks.SETTING_TRACK, "2");
        ((TracksImpl) track2.getTracks()).sendStatus();
        t = server.getTracks().get(Tracks.TRACK, "2");
        assertTrue(t.get(Track.CONNECTED));
        track2.getSettings().set(Tracks.SETTING_TRACK, "Two");
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertFalse(t.get(Track.CONNECTED));
        assertTrue(server.getTracks().get(Tracks.TRACK, "Two").get(Track.CONNECTED));
        track2.getSettings().set(Tracks.SETTING_TRACK, "");
        ((TracksImpl) track2.getTracks()).sendStatus();
        t.execute(Track.REMOVE);
        server.getTracks().get(Tracks.TRACK, "Two").execute(Track.REMOVE);
        assertNull(server.getTracks().get(Tracks.TRACK, "2"));
        assertNull(server.getTracks().get(Tracks.TRACK, "Two"));
        track2.getSettings().set(Tracks.SETTING_TRACK, "2");

        serverReachable = false;
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertFalse(track2.getTracks().get(Tracks.SERVER_CONNECTED));

        // not a tournament server
        serverReachable = true;
        server.getSettings().set(Tracks.SETTING_TOURNAMENT_SERVER, "false");
        ((TracksImpl) track2.getTracks()).sendStatus();
        assertFalse(track2.getTracks().get(Tracks.SERVER_CONNECTED));
        assertNull(server.getTracks().get(Tracks.TRACK, "2"));
    }

    @Test
    public void testPushWithSkaterInBox() {
        Game g = pullOn(track2);
        Team t = g.getTeam(Team.ID_1);
        Skater s = t.getOrCreate(Team.SKATER, "s1");
        s.set(Skater.ROSTER_NUMBER, "12");
        t.field(s, Role.BLOCKER);
        startJam(g);
        advance(20000);
        s.setPenaltyBox(true);
        advance(10000);
        stopJamTO(g);
        // still in the box in the next jam
        tick(track2);
        assertEquals("", track2.getTracks().get(Tracks.PULLED_GAME, "g1").get(PulledGame.ERROR));

        // the keys of a push come in any order
        @SuppressWarnings("unchecked")
        Map<String, Object> state = (Map<String, Object>) lastPush.get("state");
        Map<String, String> params = new HashMap<>();
        params.put("game", "g1");
        params.put("track", "2");
        for (int seed = 0; seed < 30; seed++) {
            List<String> keys = new ArrayList<>(state.keySet());
            Collections.shuffle(keys, new Random(seed));
            Map<String, Object> shuffled = new LinkedHashMap<>();
            for (String k : keys) { shuffled.put(k, state.get(k)); }
            Map<String, Object> body = new HashMap<>();
            body.put("state", shuffled);
            server.getTracks().handle("push", params, body, "192.168.1.12");
            assertTrue(server.getGame("g1").getTeam(Team.ID_1).getSkater("s1").isPenaltyBox());
        }
    }

    @Test
    public void testVersionCheck() {
        ((TracksImpl) server.getTracks()).setVersion("v2027.2");

        // the same release
        ((TracksImpl) track2.getTracks()).setVersion("v2027.2");
        Game g = pullOn(track2);
        assertNotNull(g);
        assertEquals("v2027.2", track2.getTracks().get(Tracks.SERVER_VERSION));
        ((TracksImpl) track2.getTracks()).sendStatus();
        Track t2 = server.getTracks().get(Tracks.TRACK, "2");
        assertEquals("v2027.2", t2.get(Track.VERSION));
        assertFalse(t2.get(Track.REFUSED));
        assertTrue(t2.get(Track.CONNECTED));

        // an older or a newer release is refused
        for (String v : new String[] {"v2027.1", "v2027.3", "v2026-beta1"}) {
            ScoreBoardImpl other = newScoreBoard();
            other.getSettings().set(Tracks.SETTING_SERVER, "tournament");
            other.getSettings().set(Tracks.SETTING_TRACK, "4");
            ((TracksImpl) other.getTracks()).setVersion(v);
            tick(other);
            assertEquals("The tournament server runs CRG v2027.2, this track " + v +
                             ". Install the same version on both, or games can lose data.",
                         other.getTracks().get(Tracks.SERVER_ERROR));
            assertEquals(0, other.getTracks().numberOf(Tracks.SERVER_GAME));
            ((TracksImpl) other.getTracks()).sendStatus();
            assertFalse(other.getTracks().get(Tracks.SERVER_CONNECTED));
            Track t4 = server.getTracks().get(Tracks.TRACK, "4");
            assertEquals(v, t4.get(Track.VERSION));
            assertTrue(t4.get(Track.REFUSED));
            assertFalse(t4.get(Track.CONNECTED));
        }

        // a build from a branch on either side isn't checked
        ((TracksImpl) track3.getTracks()).setVersion("v2027.1-12-gabcdef0-20261208120000");
        tick(track3);
        assertEquals("", track3.getTracks().get(Tracks.SERVER_ERROR));
        assertEquals("v2027.2", track3.getTracks().get(Tracks.SERVER_VERSION));

        // the tournament server updated during the tournament: track 2 can't push any more
        ((TracksImpl) server.getTracks()).setVersion("v2027.3");
        startJam(g);
        advance(10000);
        stopJamTO(g);
        tick(track2);
        assertTrue(track2.getTracks().get(Tracks.PULLED_GAME, "g1").get(PulledGame.ERROR).contains("v2027.3"));
        assertEquals(Game.State.PREPARED, server.getGame("g1").get(Game.STATE));
    }
}
