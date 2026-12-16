package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.game.OfficialImpl;
import com.carolinarollergirls.scoreboard.core.game.SkaterImpl;
import com.carolinarollergirls.scoreboard.core.game.TeamImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.Role;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.event.Child;

public class StatsbookExporterTests {
    private static final String A4 = "wftda-statsbook-full-A4.xlsx";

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
    public void testScoreInitialTripPoints() throws Exception {
        Skater jammer = skater(t1, "12");
        Skater pivot = skater(t1, "34");
        t1.field(jammer, Role.JAMMER);
        t1.field(pivot, Role.PIVOT);
        Skater jammer2 = skater(t2, "56");
        t2.field(jammer2, Role.JAMMER);
        // team 2's jammer scores without completing the initial trip
        g.startJam();
        advance(30000);
        t2.set(Team.TRIP_SCORE, 4);
        // team 1's jammer scores on the initial trip, ends it and then passes the star
        t1.set(Team.TRIP_SCORE, 3);
        advance(5000);
        t1.execute(Team.ADD_TRIP);
        t1.set(Team.STAR_PASS, true);
        advance(10000);
        t1.set(Team.TRIP_SCORE, 2);
        g.stopJamTO();

        advance(30000);
        // team 1's jammer scores on the initial trip and nothing on the next one
        g.startJam();
        advance(15000);
        t1.set(Team.TRIP_SCORE, 4);
        t1.execute(Team.ADD_TRIP);
        advance(15000);
        g.stopJamTO();
        advance(30000);
        // team 2's jammer scores on 11 trips after the initial one: trip 10 and later share the last column
        g.startJam();
        for (int i = 0; i < 11; i++) {
            t2.execute(Team.ADD_TRIP);
            t2.set(Team.TRIP_SCORE, 4);
        }
        g.stopJamTO();

        Sheet score = export(A4).getSheet("Score");
        assertEquals("X", text(score, 3, 25));
        assertEquals("4", text(score, 3, 26));
        assertEquals("4 + NI", score.getRow(3).getCell(26).getCellComment().getString().getString());
        assertEquals("4", text(score, 3, 35));
        assertEquals("3", text(score, 3, 7));
        assertEquals("3 + SP", score.getRow(3).getCell(7).getCellComment().getString().getString());
        assertEquals("2", text(score, 4, 7));
        // after recalculating, the totals include the points of the initial trips
        FormulaEvaluator eval = score.getWorkbook().getCreationHelper().createFormulaEvaluator();
        assertEquals(4.0, eval.evaluate(score.getRow(3).getCell(36)).getNumberValue(), 0.0);
        assertEquals(3.0, eval.evaluate(score.getRow(3).getCell(16)).getNumberValue(), 0.0);
        assertEquals(5.0, eval.evaluate(score.getRow(4).getCell(17)).getNumberValue(), 0.0);
        // sums in a trip cell have no stored result, so they're calculated when the file is opened
        assertEquals("=4+0", text(score, 5, 7));
        assertFalse(((XSSFCell) score.getRow(5).getCell(7)).getCTCell().isSetV());
        assertEquals("=4+4+4", text(score, 6, 34));
        assertFalse(((XSSFCell) score.getRow(6).getCell(34)).getCTCell().isSetV());
    }

    @Test
    public void testTooManyRefs() throws Exception {
        for (int i = 1; i <= 3; i++) { official(Game.NSO, Official.ROLE_SK, "NSO " + i); }
        g.set(Game.HEAD_REF, official(Game.REF, Official.ROLE_HR, "Head Ref"));
        for (int i = 1; i <= 8; i++) { official(Game.REF, Official.ROLE_OPR, "Ref " + i); }
        Official jr = official(Game.REF, Official.ROLE_JR, "Jammer Ref");
        jr.set(Official.P1_TEAM, t1);
        g.startJam();
        advance(10000);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // 7 rows below the head referee; the other 2 referees go into the empty rows right above it
        assertEquals("Head Ref", text(igrf, 79, 2));
        assertTrue(text(igrf, 62, 2), text(igrf, 62, 2).startsWith("NSO "));
        assertEquals("", text(igrf, 76, 2));
        int refs = 0;
        for (int row = 77; row <= 86; row++) {
            if (row != 79 && !"".equals(text(igrf, row, 2))) { refs++; }
        }
        assertEquals(9, refs);
        // the blank's layout is unchanged
        assertTrue(text(igrf, 87, 0), text(igrf, 87, 0).startsWith("Positions may be left blank"));
        assertEquals("=A56", text(igrf, 88, 0));
        assertEquals("IGRF!$A$1:$M$90", wb.getPrintArea(wb.getSheetIndex(igrf)));
        assertEquals("Jammer Ref", text(wb.getSheet("Score"), 0, 14));
    }

    @Test
    public void testTooManyRefsAndNsos() throws Exception {
        for (int i = 1; i <= 19; i++) { official(Game.NSO, Official.ROLE_SK, "NSO " + i); }
        g.set(Game.HEAD_REF, official(Game.REF, Official.ROLE_HR, "Head Ref"));
        for (int i = 1; i <= 8; i++) { official(Game.REF, Official.ROLE_OPR, "Ref " + i); }
        Official jr = official(Game.REF, Official.ROLE_JR, "Jammer Ref");
        jr.set(Official.P1_TEAM, t1);
        g.startJam();
        advance(10000);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // no empty rows above the head referee: 2 referees are left out, the jammer referee is still on the Score sheet
        assertTrue(text(igrf, 78, 2), text(igrf, 78, 2).startsWith("NSO "));
        assertEquals("Head Ref", text(igrf, 79, 2));
        assertTrue(text(igrf, 87, 0), text(igrf, 87, 0).startsWith("Positions may be left blank"));
        int missing = 0;
        for (String l : log) {
            if (l.contains("no room on the IGRF for referee")) { missing++; }
        }
        assertEquals(2, missing);
        assertEquals("Jammer Ref", text(wb.getSheet("Score"), 0, 14));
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
        // a trip score entered in the last jam adds a trip 4 s later (wall time), which could happen during the export
        for (Team t : g.getAll(Game.TEAM)) { ((TeamImpl) t).cancelTripAdvancement(); }
        sb.getSettings().set(ScoreBoard.SETTING_STATSBOOK_INPUT, BlankStatsbooks.get(blank).getAbsolutePath());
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

    private Official official(Child<Official> type, String role, String name) {
        Official o = new OfficialImpl(g, UUID.randomUUID().toString(), type);
        g.add(type, o);
        o.set(Official.ROLE, role);
        o.set(Official.NAME, name);
        return o;
    }
}
