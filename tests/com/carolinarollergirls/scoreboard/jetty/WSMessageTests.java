package com.carolinarollergirls.scoreboard.jetty;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jetty.websocket.api.RemoteEndpoint;
import org.eclipse.jetty.websocket.api.Session;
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
import com.carolinarollergirls.scoreboard.core.interfaces.Rulesets;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.json.JSONStateManager;
import com.carolinarollergirls.scoreboard.utils.BasePath;
import com.carolinarollergirls.scoreboard.utils.Logger;
import com.carolinarollergirls.scoreboard.utils.ScoreBoardClock;

public class WSMessageTests {
    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private File oldDir;
    private ScoreBoardImpl sb;
    private JSONStateManager jsm;
    private Game g;
    private WS.ScoreBoardWebSocket socket;
    private List<Map<String, Object>> sent = new ArrayList<>();
    private Logger oldLogger;

    @Before
    public void setUp() throws Exception {
        oldLogger = Logger.getInstance();
        new Logger() {
            { setLogger(this); }
            @Override
            public void log(String msg) {}
        };
        oldDir = BasePath.get();
        BasePath.set(dir.getRoot());
        dir.newFolder("config", "penalties");
        Files.copy(oldDir.toPath().resolve("config/penalties/wftda2018.json"),
                   dir.getRoot().toPath().resolve("config/penalties/wftda2018.json"));

        ScoreBoardClock.getInstance().stop();
        GameImpl.setQuickClockThreshold(0L);
        sb = new ScoreBoardImpl(false);
        sb.postAutosaveUpdate();
        g = sb.getCurrentGame().get(CurrentGame.GAME);
        jsm = sb.getJsm();
        socket = connect();
    }

    @After
    public void tearDown() throws Exception {
        socket.onClose(1000, "");
        sb.close();
        ScoreBoardClock.getInstance().start(false);
        GameImpl.setQuickClockThreshold(1000L);
        BasePath.set(oldDir);
        new Logger() {
            { setLogger(oldLogger); }
            @Override
            public void log(String msg) {}
        };
    }

    // a socket as WS makes it for a browser, with a session that keeps what is sent to the browser
    private WS.ScoreBoardWebSocket connect() {
        WS ws = new WS(sb, jsm, false);
        WS.ScoreBoardWebSocket s = ws.new ScoreBoardWebSocket("session", "127.0.0.1", "TEST", "JUnit");
        final RemoteEndpoint remote = (RemoteEndpoint) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {RemoteEndpoint.class}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("sendStringByFuture".equals(method.getName())) {
                        synchronized (sent) { sent.add(JSON.std.mapFrom(args[0])); }
                    }
                    return null;
                }
            });
        Session session = (Session) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {Session.class}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    if ("getRemote".equals(method.getName())) { return remote; }
                    if ("getRemoteAddress".equals(method.getName())) {
                        return new InetSocketAddress("127.0.0.1", 1234);
                    }
                    return null;
                }
            });
        s.onOpen(session);
        jsm.waitForSent();
        return s;
    }

    // the error the scoreboard answers a message with, null if none
    private String errorFor(String message) {
        synchronized (sent) { sent.clear(); }
        socket.onMessage(null, message);
        jsm.waitForSent();
        synchronized (sent) {
            for (Map<String, Object> m : sent) {
                if (m.containsKey("error")) { return (String) m.get("error"); }
            }
        }
        return null;
    }

    @Test
    public void testBrokenMessagesGetAnError() {
        assertTrue(errorFor("hello").startsWith("Could not handle message: "));
        assertTrue(errorFor("[1, 2]").startsWith("Could not handle message: "));
        assertEquals("Message without action", errorFor("{}"));
        assertEquals("Message without action", errorFor("{\"action\": 5}"));
        assertEquals("Set without key", errorFor("{\"action\": \"Set\", \"value\": \"Home\"}"));
        assertEquals("Register paths must be a list",
                     errorFor("{\"action\": \"Register\", \"paths\": \"ScoreBoard\"}"));

        // the connection goes on
        String key = "ScoreBoard.Game(" + g.getId() + ").Team(1).TeamName";
        assertNull(errorFor("{\"action\": \"Set\", \"key\": \"" + key + "\", \"value\": \"Home\"}"));
        assertEquals("Home", g.getTeam(Team.ID_1).get(Team.TEAM_NAME));
    }

    @Test
    public void testStartNewGameWithIncompleteData() {
        int games = sb.numberOf(ScoreBoard.GAME);
        String start = "{\"action\": \"StartNewGame\", \"data\": {\"Ruleset\": \"" + Rulesets.ROOT_ID + "\", ";

        // a game already going, without the number of timeouts
        assertTrue(errorFor(start + "\"Advance\": true, \"Points1\": 4, \"Points2\": 0, \"TO2\": 0, \"OR1\": 0, "
                            + "\"OR2\": 0, \"Period\": 1, \"Jam\": 3, \"PeriodClock\": \"0\"}}")
                       .endsWith("StartNewGame with missing or invalid TO1"));
        assertEquals("StartNewGame without data", errorFor("{\"action\": \"StartNewGame\"}"));
        assertTrue(errorFor(start + "\"IntermissionClock\": \"soon\"}}")
                       .endsWith("StartNewGame with invalid IntermissionClock 'soon'"));
        // no game made, the current one stays
        assertEquals(games, sb.numberOf(ScoreBoard.GAME));
        assertEquals(g, sb.getCurrentGame().getSourceElement());
        assertFalse(g.get(Game.IN_PERIOD));

        // without Advance it is a game that hasn't started
        assertNull(errorFor(start + "\"IntermissionClock\": \"\"}}"));
        assertEquals(games + 1, sb.numberOf(ScoreBoard.GAME));
        Game ng = sb.getCurrentGame().getSourceElement();
        assertFalse(g.equals(ng));
        assertFalse(ng.get(Game.IN_PERIOD));
    }
}
