package com.carolinarollergirls.scoreboard.core.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.Clock;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;

public class SettingsImplTests {

    private ScoreBoardImpl sb;
    private SettingsImpl settings;

    @Before
    public void setup() {
        sb = new ScoreBoardImpl(false);

        settings = new SettingsImpl(sb);
    }

    @Test
    public void test_set() {
        settings.set("Example", "ABC");

        assertSame("ABC", settings.get("Example"));

        assertFalse(Boolean.parseBoolean(settings.get(Clock.SETTING_SYNC)));
        settings.set(Clock.SETTING_SYNC, "true");
        assertTrue(Boolean.parseBoolean(settings.get(Clock.SETTING_SYNC)));
    }

    @Test
    public void testSimpleModeDisablesTracking() {
        settings.set(ScoreBoard.SETTING_USE_PBT, "true");
        assertEquals("true", settings.get(ScoreBoard.SETTING_USE_LT));

        settings.set(ScoreBoard.SETTING_SIMPLE_MODE, "true");
        assertEquals("false", settings.get(ScoreBoard.SETTING_USE_LT));
        assertEquals("false", settings.get(ScoreBoard.SETTING_USE_PBT));

        // enabling lineup tracking again (e.g. from the PLT page) leaves simple mode
        settings.set(ScoreBoard.SETTING_USE_LT, "true");
        assertEquals("false", settings.get(ScoreBoard.SETTING_SIMPLE_MODE));
    }
}
