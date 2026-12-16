package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.carolinarollergirls.scoreboard.core.ScoreBoardImpl;
import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.game.SkaterImpl;
import com.carolinarollergirls.scoreboard.core.game.TeamImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Role;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;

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
    public void testInsertJamRows() throws IOException {
        // a period laid out as in the statsbook, with 4 jam rows (4-7) and the totals in row 8: jam numbers, points
        // and a running total on Score, the jam numbers again on Lineups, offsets on OS Offset, and the score on IGRF
        XSSFWorkbook wb = new XSSFWorkbook();
        Sheet score = wb.createSheet("Score");
        Sheet lineups = wb.createSheet("Lineups");
        Sheet offset = wb.createSheet("OS Offset");
        Sheet igrf = wb.createSheet("IGRF");
        CellStyle jamStyle = wb.createCellStyle();
        CellStyle lastStyle = wb.createCellStyle();
        lastStyle.setBorderBottom(BorderStyle.THICK);
        for (int r = 3; r <= 6; r++) {
            Row row = score.createRow(r);
            int n = r + 1;
            row.createCell(0).setCellFormula(r == 3 ? "1" : "A" + (n - 1) + "+1");
            row.createCell(1).setCellValue(r);
            row.createCell(2).setCellFormula("B" + n + (r == 3 ? "" : "+C" + (n - 1)) + "+'OS Offset'!B" + n);
            for (int c = 0; c <= 2; c++) { row.getCell(c).setCellStyle(r == 6 ? lastStyle : jamStyle); }
            lineups.createRow(r).createCell(0).setCellFormula("IF(Score!A" + n + "=\"\",\"\",Score!A" + n + ")");
            offset.createRow(r).createCell(1).setCellValue(10);
        }
        Row totals = score.createRow(7);
        totals.createCell(0).setCellFormula("COUNT(A4:A7)");
        totals.createCell(2).setCellFormula("MAX(C4:C7)");
        igrf.createRow(0).createCell(0).setCellFormula("Score!C8");

        StatsbookExporter.insertJamRows(wb, 6, 2, 1);

        // the new rows are copies of the one above, the last row keeps its style, the ranges cover the new rows
        assertEquals("COUNT(A4:A9)", score.getRow(9).getCell(0).getCellFormula());
        assertEquals("Score!C10", igrf.getRow(0).getCell(0).getCellFormula());
        assertEquals("B9+C8+'OS Offset'!B9", score.getRow(8).getCell(2).getCellFormula());
        assertEquals("IF(Score!A8=\"\",\"\",Score!A8)", lineups.getRow(7).getCell(0).getCellFormula());
        assertEquals(jamStyle.getIndex(), score.getRow(6).getCell(2).getCellStyle().getIndex());
        assertEquals(lastStyle.getIndex(), score.getRow(8).getCell(2).getCellStyle().getIndex());
        assertFalse(((XSSFCell) score.getRow(7).getCell(2)).getCTCell().isSetV());

        // fill in the new rows' offsets and points as the exporter would
        for (int r = 6; r <= 7; r++) {
            score.getRow(r).getCell(1).setCellValue(r);
            offset.createRow(r).createCell(1).setCellValue(10);
        }
        offset.getRow(8).getCell(1).setCellValue(10);
        score.getRow(8).getCell(1).setCellValue(8);
        XSSFFormulaEvaluator.evaluateAllFormulaCells(wb);
        assertEquals(6, score.getRow(9).getCell(0).getNumericCellValue(), 0);
        assertEquals(6, lineups.getRow(8).getCell(0).getNumericCellValue(), 0);
        // points 3+4+5+6+7+8 plus 6 offsets of 10
        assertEquals(93, igrf.getRow(0).getCell(0).getNumericCellValue(), 0);
    }

    @Test
    public void testExportAddsJamRows() throws Exception {
        for (String blank : new String[] {"wftda-statsbook-full-A4.xlsx", "wftda-statsbook-full-us-letter.xlsx"}) {
            // 21 jams with a star pass in period 1: 42 rows, 4 more than the blank has
            Workbook wb = export(blank, 21);
            Sheet score = wb.getSheet("Score");
            assertEquals(blank, 21, score.getRow(43).getCell(0).getNumericCellValue(), 0);
            assertEquals(blank, "SP", score.getRow(44).getCell(0).getStringCellValue());
            assertEquals(blank, "IF(COUNT(A4:A45),COUNT(A4:A45),\"\")", score.getRow(45).getCell(0).getCellFormula());
            assertEquals(blank, "IF(COUNT(Score!A4:A45)=0,\"\",Score!R46)",
                         wb.getSheet("IGRF").getRow(35).getCell(2).getCellFormula());
            assertEquals(blank, "IF(Score!A45=\"\",\"\",Score!A45)",
                         wb.getSheet("Lineups").getRow(44).getCell(0).getCellFormula());
            // period 2 moved down with its formulas
            assertEquals(blank, "IF(COUNT(A50:A87),COUNT(A50:A87),\"\")", score.getRow(87).getCell(0).getCellFormula());
            // the shading still alternates row by row (the last row has its own border)
            for (int r = 6; r <= 43; r++) {
                assertEquals(blank + " row " + r, score.getRow(r - 2).getCell(1).getCellStyle().getIndex(),
                             score.getRow(r).getCell(1).getCellStyle().getIndex());
            }
            // the SK sheet has 2 rows for each new row, numbered on from the jam above
            Sheet sk = wb.getSheet("SK");
            assertEquals(blank, "A77+1", sk.getRow(78).getCell(0).getCellFormula());
            assertEquals(blank, "A83+1", sk.getRow(84).getCell(0).getCellFormula());
            assertEquals(blank, "Per 1 Total", sk.getRow(86).getCell(0).getStringCellValue());
            assertEquals(blank,
                         "IF(ISNA(MATCH($A85,Score!A$4:A$45,0)),\"\",MATCH($A85,Score!A$4:A$45,0)+ROW(Score!A$3))",
                         sk.getRow(84).getCell(1).getCellFormula());
            assertEquals(blank, "Per 2", sk.getRow(93).getCell(0).getStringCellValue());
            assertEquals(blank,
                         "IF(ISNA(MATCH($A96,Score!A$50:A$87,0)),\"\",MATCH($A96,Score!A$50:A$87,0)+ROW(Score!A$49))",
                         sk.getRow(95).getCell(1).getCellFormula());
            for (int r = 8; r <= 83; r++) {
                assertEquals(blank + " SK row " + r, sk.getRow(r - 4).getCell(2).getCellStyle().getIndex(),
                             sk.getRow(r).getCell(2).getCellStyle().getIndex());
            }
            wb.close();
        }
    }

    @Test
    public void testExportAddsEvenRows() throws Exception {
        // 20 jams, 19 of them with a star pass: 39 rows, 1 more than the blank has; 2 are added for the shading
        Workbook wb = export("wftda-statsbook-full-A4.xlsx", 20, 19);
        Sheet score = wb.getSheet("Score");
        assertEquals("IF(COUNT(A4:A43),COUNT(A4:A43),\"\")", score.getRow(43).getCell(0).getCellFormula());
        assertEquals("Per 1 Total", wb.getSheet("SK").getRow(82).getCell(0).getStringCellValue());
        wb.close();
    }

    @Test
    public void testExportFullBlankUnchanged() throws Exception {
        // 19 jams with a star pass: exactly the 38 rows of the blank
        Workbook wb = export("wftda-statsbook-full-A4.xlsx", 19);
        Sheet score = wb.getSheet("Score");
        assertEquals("SP", score.getRow(40).getCell(0).getStringCellValue());
        assertEquals("IF(COUNT(A4:A41),COUNT(A4:A41),\"\")", score.getRow(41).getCell(0).getCellFormula());
        wb.close();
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

    // plays the jams in period 1, each with a star pass by team 1, and exports the game into the blank
    private Workbook export(String blank, int jams) throws Exception { return export(blank, jams, jams); }
    // plays the jams in period 1, the first ones with a star pass by team 1, and exports the game into the blank
    private Workbook export(String blank, int jams, int starPasses) throws Exception {
        ScoreBoard sb = new ScoreBoardImpl(false);
        sb.postAutosaveUpdate();
        sb.getSettings().set(ScoreBoard.SETTING_STATSBOOK_INPUT, BlankStatsbooks.get(blank).getAbsolutePath());
        waitForBlankCheck(sb);
        Game g = sb.getCurrentGame().get(CurrentGame.GAME);
        for (int i = 0; i < jams; i++) {
            g.startJam();
            ScoreBoardClock.getInstance().advance(10000);
            if (i < starPasses) { g.getTeam(Team.ID_1).set(Team.STAR_PASS, true); }
            ScoreBoardClock.getInstance().advance(10000);
            g.stopJamTO();
            ScoreBoardClock.getInstance().advance(30000);
        }
        BasePath.set(dir.getRoot()); // where the statsbook is written
        new StatsbookExporter(g).join();
        BasePath.set(oldBasePath);
        assertEquals(blank, "", g.get(Game.EXPORT_BLOCKED_BY));
        File f = new File(dir.getRoot(), "html/game-data/xlsx/" + g.getFilename() + ".xlsx");
        return WorkbookFactory.create(f);
    }
}
