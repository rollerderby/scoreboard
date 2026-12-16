package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertEquals;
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
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.game.OfficialImpl;
import com.carolinarollergirls.scoreboard.core.game.PenaltyImpl;
import com.carolinarollergirls.scoreboard.core.game.SkaterImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Expulsion;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.Penalty;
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
    private static final String YES_NO = "YES  |  NO"; // as in the blank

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
        assertEquals("2", text(score, 4, 7));
        // after recalculating, the totals include the points of the initial trips
        FormulaEvaluator eval = score.getWorkbook().getCreationHelper().createFormulaEvaluator();
        assertEquals(4.0, eval.evaluate(score.getRow(3).getCell(36)).getNumberValue(), 0.0);
        assertEquals(3.0, eval.evaluate(score.getRow(3).getCell(16)).getNumberValue(), 0.0);
        assertEquals(5.0, eval.evaluate(score.getRow(4).getCell(17)).getNumberValue(), 0.0);
        // sums in a trip cell also carry their result, which is shown as long as the cell isn't recalculated
        assertEquals("=4+0", text(score, 5, 7));
        assertEquals(4.0, score.getRow(5).getCell(7).getNumericCellValue(), 0.0);
        assertEquals("=4+4+4", text(score, 6, 34));
        assertEquals(12.0, score.getRow(6).getCell(34).getNumericCellValue(), 0.0);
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

    @Test
    public void testTooManyRefs() throws Exception {
        g.set(Game.HEAD_REF, official(Game.REF, Official.ROLE_HR, "Head Ref"));
        for (int i = 1; i <= 8; i++) { official(Game.REF, Official.ROLE_OPR, "Ref " + i); }
        Official jr = official(Game.REF, Official.ROLE_JR, "Jammer Ref");
        jr.set(Official.P1_TEAM, t1);
        g.startJam();
        advance(10000);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // 7 rows below the head referee in the blank; 2 rows are added for the other 9 referees, above the note
        assertEquals("Head Ref", text(igrf, 79, 2));
        int opr = 0;
        for (int row = 80; row <= 88; row++) {
            if (Official.ROLE_OPR.equals(text(igrf, row, 0))) { opr++; }
        }
        assertEquals(8, opr);
        assertTrue(text(igrf, 89, 0), text(igrf, 89, 0).startsWith("Positions may be left blank"));
        assertEquals("=A56", text(igrf, 90, 0));
        assertTrue(igrf.getMergedRegions().toString(),
                   igrf.getMergedRegions().contains(CellRangeAddress.valueOf("A90:M90")));
        assertEquals("IGRF!$A$1:$M$92", wb.getPrintArea(wb.getSheetIndex(igrf)));
        // other sheets still find the referees where the blank has them; the last row moved with its links
        assertEquals("IF(ISBLANK(IGRF!C80), \"\", IGRF!C80)",
                     wb.getSheet("Rosters").getRow(3).getCell(10).getCellFormula());
        assertEquals("IF(ISBLANK(IGRF!C89),\"\",IGRF!C89)",
                     wb.getSheet("Rosters").getRow(10).getCell(10).getCellFormula());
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

    private void penalty(Skater s, int number, String code) {
        Penalty p = new PenaltyImpl(s, number);
        s.add(Skater.PENALTY, p);
        p.set(Penalty.CODE, code);
    }

    private Official official(Child<Official> type, String role, String name) {
        Official o = new OfficialImpl(g, UUID.randomUUID().toString(), type);
        g.add(type, o);
        o.set(Official.ROLE, role);
        o.set(Official.NAME, name);
        return o;
    }
}
