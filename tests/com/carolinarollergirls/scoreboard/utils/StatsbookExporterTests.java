package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.game.PenaltyImpl;
import com.carolinarollergirls.scoreboard.core.game.SkaterImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Expulsion;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.Penalty;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;

public class StatsbookExporterTests {
    private static final String A4 = "wftda-statsbook-full-A4.xlsx";
    private static final String YES_NO = "YES  |  NO"; // as in the blank

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private File oldBasePath;
    private Logger oldLogger;
    private List<String> log = new ArrayList<>();
    private ScoreBoard sb;
    private Game g;
    private Team t1;
    private Team t2;

    @Before
    public void setUp() throws Exception {
        oldBasePath = BasePath.get();
        oldLogger = Logger.getInstance();
        Logger.setLogger(new Logger() {
            @Override
            public void log(String msg) {
                log.add(msg);
            }
        });
        new File(dir.getRoot(), "html/game-data/xlsx").mkdirs();
        ScoreBoardClock.getInstance().stop();
        GameImpl.setQuickClockThreshold(0L);
        sb = new ScoreBoardImpl(false);
        sb.postAutosaveUpdate();
        g = sb.getCurrentGame().get(CurrentGame.GAME);
        t1 = g.getTeam(Team.ID_1);
        t2 = g.getTeam(Team.ID_2);
    }

    @After
    public void tearDown() throws Exception {
        ScoreBoardClock.getInstance().start(false);
        GameImpl.setQuickClockThreshold(1000L);
        BasePath.set(oldBasePath);
        Logger.setLogger(oldLogger);
    }

    private static XSSFWorkbook roundTrip(XSSFWorkbook wb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        wb.close();
        return new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()));
    }

    @Test
    public void testSetVersionProperty() throws IOException {
        XSSFWorkbook wb = new XSSFWorkbook();
        StatsbookExporter.setVersionProperty(wb, "v2026.1");

        CustomProperties props = roundTrip(wb).getProperties().getCustomProperties();
        assertEquals("v2026.1", props.getProperty("CRG ScoreBoard Version").getLpwstr());
    }

    @Test
    public void testSetVersionPropertyReplacesExisting() throws IOException {
        XSSFWorkbook wb = new XSSFWorkbook();
        wb.getProperties().getCustomProperties().addProperty("CRG ScoreBoard Version", "v2025.1");
        StatsbookExporter.setVersionProperty(wb, "v2026.1");

        CustomProperties props = roundTrip(wb).getProperties().getCustomProperties();
        assertEquals("v2026.1", props.getProperty("CRG ScoreBoard Version").getLpwstr());
    }

    @Test
    public void testExpulsionAndReviewOnIgrf() throws Exception {
        Skater s = skater(t1, "7");
        g.startJam();
        advance(10000);
        penalty(s, 0, "B"); // expulsion
        g.stopJamTO();
        advance(5000);
        t2.execute(Team.OFFICIAL_REVIEW);
        advance(60000);
        g.stopJamTO();

        Sheet igrf = export(A4).getSheet("IGRF");
        // no suspension checked - it may not be decided yet, so the officials circle it on the form
        assertEquals(YES_NO, text(igrf, 40, 11));
        assertEquals(YES_NO, text(igrf, 6, 11));
        // the boxes in the "Official Reviews" row: was there an OR, was there an expulsion
        assertEquals("Official Reviews", text(igrf, 44, 0));
        assertEquals("YES", text(igrf, 44, 3));
        assertEquals("YES", text(igrf, 44, 10));
    }

    @Test
    public void testThreeExpulsions() throws Exception {
        g.startJam();
        advance(10000);
        for (String number : new String[] {"1", "2", "3"}) { penalty(skater(t1, number), 0, "B"); }
        g.stopJamTO();

        Sheet igrf = export(A4).getSheet("IGRF");
        // the blank has room for two, the third mustn't overwrite the "Official Reviews" row
        assertEquals(YES_NO, text(igrf, 40, 11));
        assertEquals(YES_NO, text(igrf, 42, 11));
        assertEquals("Official Reviews", text(igrf, 44, 0));
        assertEquals("YES", text(igrf, 44, 10));
    }

    @Test
    public void testSuspensionRecommended() throws Exception {
        Skater a = skater(t1, "7");
        g.startJam();
        advance(10000);
        penalty(a, 0, "B");
        penalty(skater(t2, "8"), 0, "X");
        g.stopJamTO();
        g.get(Game.EXPULSION, a.getPenalty("0").getId()).set(Expulsion.SUSPENSION, true);

        Sheet igrf = export(A4).getSheet("IGRF");
        assertEquals("YES", text(igrf, 6, 11));
        // the expulsions in no particular order
        int susp = text(igrf, 40, 0).contains("#7 ") ? 40 : 42;
        assertEquals("YES", text(igrf, susp, 11));
        assertEquals(YES_NO, text(igrf, susp == 40 ? 42 : 40, 11));
    }

    @Test
    public void testSuspensionServed() throws Exception {
        Sheet igrf = export(A4).getSheet("IGRF");
        // nothing happened - the box stays untouched
        assertEquals(YES_NO, text(igrf, 6, 11));
        assertEquals("NO", text(igrf, 44, 10));

        g.set(Game.SUSPENSIONS_SERVED, "Team 1 #12");
        igrf = export(A4).getSheet("IGRF");
        assertEquals("YES", text(igrf, 6, 11));
        assertEquals("Team 1 #12", text(igrf, 39, 4));
    }

    private void penalty(Skater s, int number, String code) {
        Penalty p = new PenaltyImpl(s, number);
        s.add(Skater.PENALTY, p);
        p.set(Penalty.CODE, code);
    }

    // setting the blank starts a check of it in the background; let that finish first, as POI can't open its first
    // workbook in two threads at once
    private static void waitForBlankCheck(ScoreBoard sb) throws InterruptedException {
        long end = System.currentTimeMillis() + 30000;
        while (!"true".equals(sb.get(ScoreBoard.BLANK_STATSBOOK_FOUND)) &&
               !"broken".equals(sb.get(ScoreBoard.BLANK_STATSBOOK_FOUND)) && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
    }

    private Workbook export(String blank) throws Exception {
        sb.getSettings().set(ScoreBoard.SETTING_STATSBOOK_INPUT,
                             new File("tests/statsbooks/" + blank).getAbsolutePath());
        waitForBlankCheck(sb);
        BasePath.set(dir.getRoot()); // where the statsbook is written
        new StatsbookExporter(g).join();
        BasePath.set(oldBasePath);
        assertEquals(blank, "", g.get(Game.EXPORT_BLOCKED_BY));
        File f = new File(dir.getRoot(), "html/game-data/xlsx/" + g.getFilename() + ".xlsx");
        return WorkbookFactory.create(f);
    }

    private Skater skater(Team t, String number) {
        Skater s = new SkaterImpl(t, (String) null);
        s.set(Skater.ROSTER_NUMBER, number);
        t.addSkater(s);
        return s;
    }

    private void advance(long ms) { ScoreBoardClock.getInstance().advance(ms); }

    private static String text(Sheet sheet, int row, int col) {
        Cell c = sheet.getRow(row).getCell(col);
        if (c == null) { return ""; }
        switch (c.getCellType()) {
        case NUMERIC: return String.valueOf((int) c.getNumericCellValue());
        case FORMULA: return "=" + c.getCellFormula();
        case STRING: return c.getStringCellValue();
        default: return "";
        }
    }
}
