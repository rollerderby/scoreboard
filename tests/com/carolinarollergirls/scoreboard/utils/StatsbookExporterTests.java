package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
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
import com.carolinarollergirls.scoreboard.core.game.OfficialImpl;
import com.carolinarollergirls.scoreboard.core.game.PenaltyImpl;
import com.carolinarollergirls.scoreboard.core.game.SkaterImpl;
import com.carolinarollergirls.scoreboard.core.game.TeamImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.Clock;
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Expulsion;
import com.carolinarollergirls.scoreboard.core.interfaces.Fielding;
import com.carolinarollergirls.scoreboard.core.interfaces.FloorPosition;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.Penalty;
import com.carolinarollergirls.scoreboard.core.interfaces.Period;
import com.carolinarollergirls.scoreboard.core.interfaces.Role;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoringTrip;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.core.interfaces.TeamJam;
import com.carolinarollergirls.scoreboard.core.interfaces.Timeout;
import com.carolinarollergirls.scoreboard.event.Child;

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
    private static final String LETTER = "wftda-statsbook-full-us-letter.xlsx";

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
        sb.close();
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
        assertEquals("NO", text(igrf, 40, 11));
        assertEquals("NO", text(igrf, 6, 11));
        // the boxes in the "Official Reviews" row: was there an OR, was there an expulsion
        assertEquals("Official Reviews", text(igrf, 44, 0));
        assertEquals("YES", text(igrf, 44, 3));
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
        assertEquals("NO", text(igrf, susp == 40 ? 42 : 40, 11));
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
    public void testFourExpulsions() throws Exception {
        g.startJam();
        advance(10000);
        for (String number : new String[] {"1", "2", "3", "4"}) { penalty(skater(t1, number), 0, "B"); }
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // the blank has room for two; the others get copies of the second one's rows above "Official Reviews"
        String expulsions = "";
        for (int row = 40; row <= 46; row += 2) {
            expulsions += text(igrf, row, 0);
            assertEquals("Suspension:", text(igrf, row, 10));
            assertEquals("NO", text(igrf, row, 11));
        }
        for (String number : new String[] {"1", "2", "3", "4"}) {
            assertTrue(expulsions, expulsions.contains("#" + number + " "));
        }
        assertTrue(igrf.getMergedRegions().contains(CellRangeAddress.valueOf("A47:J48")));
        assertTrue(igrf.getMergedRegions().contains(CellRangeAddress.valueOf("L47:M47")));
        assertEquals(igrf.getRow(42).getHeight(), igrf.getRow(46).getHeight());
        // everything below moved down by 4 rows, and the links to it with it
        assertEquals("Official Reviews", text(igrf, 48, 0));
        assertEquals("YES", text(igrf, 48, 10));
        assertTrue(text(igrf, 91, 0), text(igrf, 91, 0).startsWith("Positions may be left blank"));
        assertEquals("IGRF!$A$1:$M$94", wb.getPrintArea(wb.getSheetIndex(igrf)));
        assertArrayEquals(new int[] {60}, igrf.getRowBreaks()); // the officials' roster still starts a new page
        assertEquals("IF(ISBLANK(IGRF!C84),\"\",IGRF!C84)",
                     wb.getSheet("Rosters").getRow(3).getCell(10).getCellFormula());
    }

    @Test
    public void testFourExpulsionsImported() throws Exception {
        Official nso = new OfficialImpl(g, UUID.randomUUID().toString(), Game.NSO);
        g.add(Game.NSO, nso);
        nso.set(Official.ROLE, Official.ROLE_JT);
        nso.set(Official.NAME, "Jam Timer");
        Official hr = new OfficialImpl(g, UUID.randomUUID().toString(), Game.REF);
        g.add(Game.REF, hr);
        hr.set(Official.ROLE, Official.ROLE_HR);
        hr.set(Official.NAME, "Head Ref");
        g.set(Game.HEAD_REF, hr);
        g.startJam();
        advance(10000);
        for (String number : new String[] {"2", "3", "4", "5"}) { penalty(skater(t1, number), 0, "B"); }
        g.stopJamTO();

        Workbook wb = export(A4);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        Set<Game> before = new HashSet<>(sb.getAll(ScoreBoard.GAME));
        new StatsbookImporter(sb).read(new ByteArrayInputStream(out.toByteArray()));
        Game imported = null;
        for (Game i : sb.getAll(ScoreBoard.GAME)) {
            if (!before.contains(i)) { imported = i; }
        }
        // the officials are found below the added rows
        assertEquals(1, imported.numberOf(Game.NSO));
        assertEquals("Jam Timer", imported.getAll(Game.NSO).iterator().next().get(Official.NAME));
        assertEquals(1, imported.numberOf(Game.REF));
        assertEquals("Head Ref", imported.get(Game.HEAD_REF).get(Official.NAME));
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

    @Test
    public void testScore() throws Exception {
        Skater j1 = skater(t1, "12");
        Skater j2 = skater(t2, "56");
        // jam 1: team 1 gets lead, scores 4 and 3 and calls it; team 2 loses lead eligibility and doesn't get past
        // the initial trip
        t1.field(j1, Role.JAMMER);
        t2.field(j2, Role.JAMMER);
        g.startJam();
        advance(5000);
        t1.set(Team.LEAD, true);
        t2.set(Team.LOST, true);
        advance(15000);
        t1.set(Team.TRIP_SCORE, 4);
        advance(15000);
        t1.execute(Team.ADD_TRIP);
        t1.set(Team.TRIP_SCORE, 3);
        t1.set(Team.CALLOFF, true);
        g.stopJamTO();
        advance(30000);
        // jam 2: nobody gets lead, the jam runs its full time
        g.startJam();
        advance(120000);

        Sheet score = export(A4).getSheet("Score");
        // team 1: jam, jammer, lost, lead, call, inj, initial trip (empty: it was completed), trips 2 and 3
        assertEquals("1", text(score, 3, 0));
        assertEquals("12", text(score, 3, 1));
        assertEquals("", text(score, 3, 2));
        assertEquals("X", text(score, 3, 3));
        assertEquals("X", text(score, 3, 4));
        assertEquals("", text(score, 3, 6));
        assertEquals("4", text(score, 3, 7));
        assertEquals("3", text(score, 3, 8));
        // team 2: lost, no initial pass
        assertEquals("1", text(score, 3, 19));
        assertEquals("56", text(score, 3, 20));
        assertEquals("X", text(score, 3, 21));
        assertEquals("", text(score, 3, 22));
        assertEquals("X", text(score, 3, 25));
        // jam 2
        assertEquals("2", text(score, 4, 0));
        assertEquals("", text(score, 4, 3));
        assertEquals("", text(score, 4, 4));
        assertEquals("X", text(score, 4, 6));
        assertEquals("2", text(score, 4, 19));
        assertEquals("", text(score, 5, 0));
    }

    @Test
    public void testScoreStarPass() throws Exception {
        Skater jammer = skater(t1, "12");
        Skater pivot = skater(t1, "34");
        t1.field(jammer, Role.JAMMER);
        t1.field(pivot, Role.PIVOT);
        g.startJam();
        advance(5000);
        t1.set(Team.LEAD, true);
        advance(15000);
        t1.set(Team.TRIP_SCORE, 4);
        advance(5000);
        t1.execute(Team.ADD_TRIP);
        t1.set(Team.STAR_PASS, true);
        advance(10000);
        t1.set(Team.TRIP_SCORE, 3);
        g.stopJamTO();
        advance(30000);
        g.startJam();
        advance(10000);
        g.stopJamTO();

        Sheet score = export(A4).getSheet("Score");
        // the jammer's trips on the jam's row, the pivot's on the star pass row; the other team gets SP*
        assertEquals("1", text(score, 3, 0));
        assertEquals("12", text(score, 3, 1));
        assertEquals("X", text(score, 3, 3));
        assertEquals("4", text(score, 3, 7));
        assertEquals("", text(score, 3, 8));
        assertEquals("SP", text(score, 4, 0));
        assertEquals("34", text(score, 4, 1));
        assertEquals("3", text(score, 4, 8));
        assertEquals("1", text(score, 3, 19));
        assertEquals("SP*", text(score, 4, 19));
        // the next jam comes after the star pass row
        assertEquals("2", text(score, 5, 0));
    }

    @Test
    public void testLineups() throws Exception {
        Skater jammer = skater(t1, "12");
        Skater pivot = skater(t1, "34");
        Skater[] blockers = {skater(t1, "5"), skater(t1, "6"), skater(t1, "7")};
        Skater jammer2 = skater(t2, "56");
        Skater blocker2 = skater(t2, "8");
        t1.field(jammer, Role.JAMMER);
        t1.field(pivot, Role.PIVOT);
        for (Skater s : blockers) { t1.field(s, Role.BLOCKER); }
        t2.field(jammer2, Role.JAMMER);
        t2.field(blocker2, Role.BLOCKER);
        t2.set(Team.NO_PIVOT, true);
        g.startJam();
        advance(20000);
        blockers[0].setPenaltyBox(true);
        advance(10000);
        g.stopJamTO();

        Sheet lineups = export(A4).getSheet("Lineups");
        // team 1: no pivot, jammer (number from Score), pivot, blockers, the blocker who went to the box mid-jam
        assertEquals("", text(lineups, 3, 1));
        assertEquals("34", text(lineups, 3, 6));
        assertEquals("5", text(lineups, 3, 10));
        assertEquals("-", text(lineups, 3, 11));
        assertEquals("6", text(lineups, 3, 14));
        assertEquals("7", text(lineups, 3, 18));
        // team 2: no pivot, its blocker in the first blocker's place
        assertEquals("X", text(lineups, 3, 27));
        assertEquals("", text(lineups, 3, 32));
        assertEquals("8", text(lineups, 3, 36));
    }

    @Test
    public void testExportWithoutJams() throws Exception {
        Sheet score = export(A4).getSheet("Score");
        assertEquals("", text(score, 3, 0));
    }

    @Test
    public void testExportWithoutBlank() throws Exception {
        g.startJam();
        g.stopJamTO();
        BasePath.set(dir.getRoot());
        new StatsbookExporter(g).join();
        BasePath.set(oldBasePath);
        assertEquals("", g.get(Game.EXPORT_BLOCKED_BY));
        assertEquals(0, new File(dir.getRoot(), "html/game-data/xlsx").list().length);
    }

    @Test
    public void testExportWithBrokenBlank() throws Exception {
        File broken = dir.newFile("broken.xlsx");
        sb.getSettings().set(ScoreBoard.SETTING_STATSBOOK_INPUT, broken.getAbsolutePath());
        waitForBlankCheck(sb);
        g.startJam();
        g.stopJamTO();
        BasePath.set(dir.getRoot());
        new StatsbookExporter(g).join();
        BasePath.set(oldBasePath);
        assertFalse(new File(dir.getRoot(), "html/game-data/xlsx/" + g.getFilename() + ".xlsx").exists());
    }

    @Test
    public void testRosterAndTeams() throws Exception {
        t1.set(Team.LEAGUE_NAME, "Home League");
        t1.set(Team.TEAM_NAME, "Home Team");
        t1.set(Team.UNIFORM_COLOR, "Red");
        t2.set(Team.TEAM_NAME, "Away Team");
        Skater a = skater(t1, "7");
        a.set(Skater.NAME, "Seven");
        Skater b = skater(t1, "12");
        b.set(Skater.NAME, "Twelve");
        b.set(Skater.FLAGS, "C");
        Skater alt = skater(t1, "21");
        alt.set(Skater.NAME, "Alternate");
        alt.set(Skater.FLAGS, "ALT");
        Skater bench = skater(t1, "99");
        bench.set(Skater.FLAGS, "BC");

        Sheet igrf = export(A4).getSheet("IGRF");
        assertEquals("Home League", text(igrf, 9, 1));
        assertEquals("Home Team", text(igrf, 10, 1));
        assertEquals("Red", text(igrf, 11, 1));
        assertEquals("Away Team", text(igrf, 10, 8));
        // skaters sorted by number, the alternate crossed out, bench staff not on the roster
        assertEquals("12", text(igrf, 13, 1));
        assertEquals("Twelve", text(igrf, 13, 2));
        assertEquals("21*", text(igrf, 14, 1));
        assertEquals("Alternate", text(igrf, 14, 2));
        assertEquals("7", text(igrf, 15, 1));
        assertEquals("", text(igrf, 16, 1));
        assertEquals("Twelve", text(igrf, 48, 1));
    }

    @Test
    public void testPenalties() throws Exception {
        Skater s = skater(t1, "7");
        Skater s2 = skater(t2, "8");
        g.startJam();
        advance(10000);
        penalty(s, 1, "X");
        g.stopJamTO();
        advance(30000);
        g.startJam();
        advance(10000);
        penalty(s, 2, "P");
        penalty(s2, 1, "B");
        penalty(s2, 0, "B"); // expulsion
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet pen = wb.getSheet("Penalties");
        // team 1 from column 1, team 2 from column 16; code on the skater's row, jam number below it
        assertEquals("X", text(pen, 3, 1));
        assertEquals("1", text(pen, 4, 1));
        assertEquals("P", text(pen, 3, 2));
        assertEquals("2", text(pen, 4, 2));
        assertEquals("B", text(pen, 3, 16));
        assertEquals("2", text(pen, 4, 16));
        // expulsion in the FO/EXP column
        assertEquals("B", text(pen, 3, 25));
        assertEquals("2", text(pen, 4, 25));
        // the expulsion on Game Clock, in the row of jam 2
        Sheet clock = wb.getSheet("Game Clock");
        assertEquals("EXP", text(clock, 11, 3));
    }

    @Test
    public void testTimeouts() throws Exception {
        t1.set(Team.UNIFORM_COLOR, "Red");
        t2.set(Team.UNIFORM_COLOR, "Blue");
        g.startJam();
        advance(60000);
        g.stopJamTO();
        advance(5000);
        t1.execute(Team.TIMEOUT);
        advance(60000);
        g.stopJamTO();
        g.startJam();
        advance(60000);
        g.stopJamTO();
        advance(5000);
        t2.execute(Team.OFFICIAL_REVIEW);
        advance(60000);
        g.getCurrentTimeout().set(Timeout.RETAINED_REVIEW, true);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet clock = wb.getSheet("Game Clock");
        // timeouts per team, with the period clock at the end of the timeout
        assertEquals("28:55", text(clock, 4, 3));
        assertEquals("", text(clock, 6, 3));
        assertEquals("27:50", text(clock, 6, 6));
        // events in the jam rows
        assertEquals("TO", text(clock, 10, 3));
        assertEquals("Red; 29:00", text(clock, 10, 4)); // the time the jam ended
        assertEquals("OR", text(clock, 11, 3));
        // period 2: team 1's used timeout crossed off
        assertEquals("X", text(clock, 55, 3));
        assertEquals("", text(clock, 55, 4));
        Sheet reviews = wb.getSheet("Official Reviews");
        assertEquals("2", text(reviews, 3, 4));
        assertEquals("YES", text(reviews, 3, 10));
    }

    @Test
    public void testTimesInWholeSeconds() throws Exception {
        t1.set(Team.UNIFORM_COLOR, "Red");
        t2.set(Team.UNIFORM_COLOR, "Blue");
        g.startJam();
        advance(60000);
        g.stopJamTO();
        advance(5300);
        t1.execute(Team.TIMEOUT);
        advance(60000);
        g.stopJamTO();
        g.startJam();
        advance(60000);
        g.stopJamTO();
        advance(2000);
        t2.execute(Team.OFFICIAL_REVIEW);
        advance(61300);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet clock = wb.getSheet("Game Clock");
        // as the period clock showed them: 28:54.7 shows as 28:55
        assertEquals("28:55", text(clock, 4, 3));
        assertEquals("27:53", text(clock, 6, 6));
        assertEquals("Blue; 27:55", text(clock, 11, 4));
        Sheet reviews = wb.getSheet("Official Reviews");
        assertEquals("27:53", text(reviews, 3, 6));
        assertEquals("1:01", text(reviews, 3, 8));
    }

    @Test
    public void testIgrfHead() throws Exception {
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_VENUE, "Sporthal"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_CITY, "Rotterdam"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_GAME_NUMBER, "3"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_TOURNAMENT, "Spring Cup"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_HOST, "Host League"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_DATE, "2027-03-14"));
        g.add(Game.EVENT_INFO, new ValWithId(Game.INFO_START_TIME, "13:30"));

        Sheet igrf = export(A4).getSheet("IGRF");
        assertEquals("Sporthal", text(igrf, 2, 1));
        assertEquals("Rotterdam", text(igrf, 2, 8));
        assertEquals("3", text(igrf, 2, 11));
        assertEquals("Spring Cup", text(igrf, 4, 1));
        assertEquals("Host League", text(igrf, 4, 8));
        assertEquals(LocalDateTime.of(2027, 3, 14, 0, 0), igrf.getRow(6).getCell(1).getLocalDateTimeCellValue());
        assertEquals(LocalDateTime.of(2027, 3, 14, 13, 30), igrf.getRow(6).getCell(8).getLocalDateTimeCellValue());
    }

    @Test
    public void testOfficials() throws Exception {
        Official hnso = official(Game.NSO, Official.ROLE_HNSO, "Head NSO");
        hnso.set(Official.LEAGUE, "NSO League");
        hnso.set(Official.CERT, "2");
        g.set(Game.HEAD_NSO, hnso);
        official(Game.NSO, Official.ROLE_JT, "Timer");
        Official sk = official(Game.NSO, Official.ROLE_SK, "Scorer");
        sk.set(Official.P1_TEAM, t1);
        sk.set(Official.SWAP, true);
        Official lt = official(Game.NSO, Official.ROLE_LT, "Liner");
        lt.set(Official.P1_TEAM, t2);
        official(Game.NSO, Official.ROLE_PT, "Tracker");
        Official hr = official(Game.REF, Official.ROLE_HR, "Head Ref");
        g.set(Game.HEAD_REF, hr);
        Official jr = official(Game.REF, Official.ROLE_JR, "Jammer Ref");
        jr.set(Official.P1_TEAM, t2);
        // a jam in each period, so both period headers are filled
        playPeriod();
        playPeriod();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // head NSO in its own row (the role is printed there already), the other NSOs below it
        assertEquals("Head Non-Skating Official", text(igrf, 59, 0));
        assertEquals("Head NSO", text(igrf, 59, 2));
        assertEquals("NSO League", text(igrf, 59, 7));
        assertEquals("2", text(igrf, 59, 10));
        // sorted by role
        assertEquals(Official.ROLE_PT, text(igrf, 60, 0));
        assertEquals("Tracker", text(igrf, 60, 2));
        assertEquals("Timer", text(igrf, 61, 2));
        assertEquals("Scorer", text(igrf, 62, 2));
        assertEquals("Liner", text(igrf, 63, 2));
        assertEquals("", text(igrf, 64, 2));
        assertEquals("Head Ref", text(igrf, 79, 2));
        assertEquals("Jammer Ref", text(igrf, 80, 2));
        // names in the sheet headers; the SK swaps teams at halftime, the LT doesn't
        Sheet score = wb.getSheet("Score");
        assertEquals("Scorer", text(score, 0, 11));
        assertEquals("", text(score, 0, 30));
        assertEquals("", text(score, 42, 11));
        assertEquals("Scorer", text(score, 42, 30));
        // JRs swap too by default
        assertEquals("Jammer Ref", text(score, 0, 33));
        assertEquals("Jammer Ref", text(score, 42, 14));
        assertEquals("", text(score, 42, 33));
        Sheet lineups = wb.getSheet("Lineups");
        assertEquals("Liner", text(lineups, 0, 41));
        assertEquals("Tracker", text(wb.getSheet("Penalties"), 0, 13));
    }

    @Test
    public void testOsOffset() throws Exception {
        g.startJam();
        advance(30000);
        g.stopJamTO();
        g.getCurrentPeriod().getJam(1).getTeamJam(Team.ID_2).set(TeamJam.OS_OFFSET, 2);
        g.getCurrentPeriod().getJam(1).getTeamJam(Team.ID_2).set(TeamJam.OS_OFFSET_REASON, "points missed");
        advance(30000);
        g.startJam();
        advance(30000);
        g.stopJamTO();
        g.getCurrentPeriod().getJam(2).getTeamJam(Team.ID_1).set(TeamJam.OS_OFFSET, -1);
        g.getCurrentPeriod().getJam(2).getTeamJam(Team.ID_1).set(TeamJam.OS_OFFSET_REASON, "wrong trip");

        Workbook wb = export(A4);
        Sheet os = wb.getSheet("OS Offset");
        assertEquals("2", text(os, 3, 8));
        assertEquals("points missed", text(os, 3, 9));
        assertEquals("-1", text(os, 4, 1));
        assertEquals("wrong trip", text(os, 4, 2));
        Sheet igrf = wb.getSheet("IGRF");
        assertEquals("yes", text(igrf, 38, 3));
        // all reasons, in jam order
        assertEquals("points missed, wrong trip", text(igrf, 38, 8));
    }

    @Test
    public void testPeriod2AndOvertime() throws Exception {
        playPeriod();
        playPeriod();
        g.startOvertime();
        g.startJam();
        advance(20000);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet score = wb.getSheet("Score");
        // period 2 starts at row 43 + 3; the overtime jam is part of period 2
        assertEquals("1", text(score, 3, 0));
        assertEquals("", text(score, 4, 0));
        assertEquals("1", text(score, 45, 0));
        assertEquals("2", text(score, 46, 0));
        assertEquals("Overtime Jam", comment(score, 46, 0).trim());
        assertEquals("", text(score, 47, 0));
        // jam durations on Game Clock
        Sheet clock = wb.getSheet("Game Clock");
        assertEquals("20", text(clock, 62, 1));
    }

    @Test
    public void testManyTrips() throws Exception {
        Skater j = skater(t1, "12");
        t1.field(j, Role.JAMMER);
        g.startJam();
        advance(5000);
        t1.set(Team.LEAD, true);
        // trips 2 to 11, 4 points each
        for (int trip = 2; trip <= 11; trip++) {
            if (trip > 2) { t1.execute(Team.ADD_TRIP); }
            t1.set(Team.TRIP_SCORE, 4);
            advance(5000);
        }
        g.stopJamTO();

        Sheet score = export(A4).getSheet("Score");
        // a column for trips 2 to 9, the rest added up in the last one
        for (int col = 7; col <= 14; col++) { assertEquals("trip " + (col - 5), "4", text(score, 3, col)); }
        assertEquals("=4+4", text(score, 3, 15));
    }

    @Test
    public void testUnknownSkaters() throws Exception {
        Skater jammer = skater(t1, "12");
        t1.field(jammer, Role.JAMMER);
        g.startJam();
        advance(10000);
        g.stopJamTO();
        TeamJam tj = g.getCurrentPeriod().getJam(1).getTeamJam(Team.ID_1);
        tj.getFielding(FloorPosition.BLOCKER1).set(Fielding.NOT_FIELDED, true);

        Sheet lineups = export(A4).getSheet("Lineups");
        // blocker 1 skated short, the pivot is unknown
        assertEquals("", text(lineups, 3, 10));
        assertEquals("Skated short", comment(lineups, 3, 10));
        assertEquals("", text(lineups, 3, 6));
        assertEquals("Missed Skater number", comment(lineups, 3, 6));
    }

    @Test
    public void testAnnotations() throws Exception {
        Skater jammer = skater(t1, "12");
        Skater blocker = skater(t1, "5");
        t1.field(jammer, Role.JAMMER);
        t1.field(blocker, Role.BLOCKER);
        g.startJam();
        advance(5000);
        t1.set(Team.LEAD, true);
        advance(10000);
        t1.set(Team.TRIP_SCORE, 3);
        penalty(blocker, 1, "C");
        g.stopJamTO();
        TeamJam tj = g.getCurrentPeriod().getJam(1).getTeamJam(Team.ID_1);
        tj.set(TeamJam.SK_ANNOTATION, "sk note");
        tj.set(TeamJam.LT_ANNOTATION, "lt note");
        tj.getFirst(TeamJam.SCORING_TRIP).getNext().set(ScoringTrip.ANNOTATION, "trip note");
        tj.getFielding(FloorPosition.BLOCKER1).set(Fielding.ANNOTATION, "fielding note");
        blocker.getPenalty("1").set(Penalty.ANNOTATION, "penalty note");

        Workbook wb = export(A4);
        Sheet score = wb.getSheet("Score");
        assertEquals("sk note", comment(score, 3, 0));
        assertEquals("trip note", comment(score, 3, 7));
        Sheet lineups = wb.getSheet("Lineups");
        assertEquals("lt note", comment(lineups, 3, 0));
        assertEquals("fielding note", comment(lineups, 3, 10));
        // the blocker comes second on the roster: "12" sorts before "5"
        assertEquals("penalty note", comment(wb.getSheet("Penalties"), 5, 1));
    }

    @Test
    public void testInjuryContinuation() throws Exception {
        g.set(com.carolinarollergirls.scoreboard.rules.Rule.INJURY_CONTINUATION, "true");
        t1.set(Team.UNIFORM_COLOR, "Red");
        Skater jammer = skater(t1, "12");
        t1.field(jammer, Role.JAMMER);
        g.startJam();
        advance(5000);
        t1.set(Team.LEAD, true);
        advance(10000);
        t1.set(Team.TRIP_SCORE, 4);
        t1.set(Team.INJURY, true);
        g.stopJamTO();
        advance(30000);
        g.set(Game.INJURY_CONTINUATION_UPCOMING, true);
        g.startJam();
        advance(20000);
        g.stopJamTO();
        advance(30000);
        g.startJam();
        advance(20000);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet score = wb.getSheet("Score");
        // the continuation is written as INJ (with * for the team that kept lead); it still has its own jam number
        // internally, so the next jam is 3 (see #954)
        assertEquals("1", text(score, 3, 0));
        assertEquals("X", text(score, 3, 5));
        assertEquals("INJ*", text(score, 4, 0));
        assertEquals("INJ", text(score, 4, 19));
        assertEquals("3", text(score, 5, 0));
        assertEquals("INJ", text(wb.getSheet("Game Clock"), 10, 3));
    }

    @Test
    public void testLineupsStarPass() throws Exception {
        Skater jammer = skater(t1, "12");
        Skater pivot = skater(t1, "34");
        Skater blocker = skater(t1, "5");
        t1.field(jammer, Role.JAMMER);
        t1.field(pivot, Role.PIVOT);
        t1.field(blocker, Role.BLOCKER);
        g.startJam();
        advance(20000);
        t1.set(Team.STAR_PASS, true);
        advance(20000);
        g.stopJamTO();

        Sheet lineups = export(A4).getSheet("Lineups");
        // jam row as fielded
        assertEquals("", text(lineups, 3, 1));
        assertEquals("34", text(lineups, 3, 6));
        assertEquals("5", text(lineups, 3, 10));
        // star pass row: no pivot any more, the old jammer in the pivot's place, the blockers again
        assertEquals("X", text(lineups, 4, 1));
        assertEquals("12", text(lineups, 4, 6));
        assertEquals("5", text(lineups, 4, 10));
        // the other team has no star pass row of its own
        assertEquals("", text(lineups, 4, 27));
    }

    @Test
    public void testPenaltiesPeriod2() throws Exception {
        Skater s = skater(t1, "7");
        Skater s2 = skater(t2, "8");
        g.startJam();
        advance(10000);
        penalty(s, 1, "X");
        g.getClock(Clock.ID_PERIOD).setTime(0);
        g.stopJamTO();
        g.getClock(Clock.ID_INTERMISSION).setTime(0);
        g.startJam();
        advance(10000);
        penalty(s, 2, "P");
        penalty(s2, 1, "B");
        penalty(s, 10, "C");  // beyond the 9 penalties the sheet has room for
        penalty(s2, 0, "RE"); // removal: not on the statsbook
        g.stopJamTO();

        Sheet pen = export(A4).getSheet("Penalties");
        assertEquals("X", text(pen, 3, 1));
        assertEquals("1", text(pen, 4, 1));
        // period 2 is 28 columns to the right
        assertEquals("", text(pen, 3, 2));
        assertEquals("P", text(pen, 3, 30));
        assertEquals("1", text(pen, 4, 30));
        assertEquals("B", text(pen, 3, 44));
        assertEquals("", text(pen, 3, 38));
        assertEquals("", text(pen, 3, 53));
    }

    @Test
    public void testTimeoutsPeriod2() throws Exception {
        t1.set(Team.UNIFORM_COLOR, "Red");
        g.startJam();
        advance(30000);
        g.stopJamTO();
        t1.execute(Team.TIMEOUT);
        advance(60000);
        g.stopJamTO();
        playPeriod();
        // period 2: an official timeout, then a team timeout
        g.getClock(Clock.ID_INTERMISSION).setTime(0);
        g.startJam();
        advance(60000);
        g.stopJamTO();
        g.execute(Game.OFFICIAL_TIMEOUT);
        advance(60000);
        g.stopJamTO();
        g.startJam();
        advance(60000);
        g.stopJamTO();
        t1.execute(Team.TIMEOUT);
        advance(60000);
        g.stopJamTO();

        Sheet clock = export(A4).getSheet("Game Clock");
        assertEquals("29:30", text(clock, 4, 3));
        // period 2: team 1's timeout from period 1 crossed off, the new one next to it
        assertEquals("X", text(clock, 55, 3));
        assertEquals("28:00", text(clock, 55, 4));
        assertEquals("", text(clock, 55, 5));
        // events in the period 2 jam rows
        assertEquals("OFF", text(clock, 61, 3));
        assertEquals("29:00", text(clock, 61, 4));
        assertEquals("TO", text(clock, 62, 3));
        assertEquals("Red; 28:00", text(clock, 62, 4));
    }

    @Test
    public void testBoxCodes() throws Exception {
        Skater a = skater(t1, "5");
        Skater b = skater(t1, "6");
        Skater c = skater(t1, "7");
        t1.field(a, Role.BLOCKER);
        t1.field(b, Role.BLOCKER);
        g.startJam();
        advance(10000);
        a.setPenaltyBox(true); // in and out during the jam
        b.setPenaltyBox(true); // in during the jam, out in the next one
        advance(30000);
        a.setPenaltyBox(false);
        advance(10000);
        g.stopJamTO();
        advance(30000);
        // b is fielded again as they're still in the box; the PLT hasn't moved on yet, so name the jam
        t1.field(c, Role.BLOCKER, t1.getRunningOrUpcomingTeamJam());
        g.startJam();
        advance(10000);
        b.setPenaltyBox(false);
        advance(10000);
        g.stopJamTO();
        // c marked "sit for 3" without an injury call
        c.getFielding(g.getCurrentPeriod().getJam(2).getTeamJam(Team.ID_1)).set(Fielding.SIT_FOR_3, true);

        Workbook wb = export(A4);
        Sheet lineups = wb.getSheet("Lineups");
        assertEquals("5", text(lineups, 3, 10));
        assertEquals("+", text(lineups, 3, 11));
        assertEquals("6", text(lineups, 3, 14));
        assertEquals("-", text(lineups, 3, 15));
        assertEquals("6", text(lineups, 4, 14));
        assertEquals("$", text(lineups, 4, 15));
        assertEquals("7", text(lineups, 4, 10));
        assertEquals("3", text(lineups, 4, 11));
        // a 3 alone isn't an injury: no INJ on Game Clock
        assertEquals("", text(wb.getSheet("Game Clock"), 11, 3));
    }

    @Test
    public void testTrackerHeaders() throws Exception {
        Official plt1 = official(Game.NSO, Official.ROLE_PLT, "Tracker One");
        plt1.set(Official.P1_TEAM, t1);
        Official plt2 = official(Game.NSO, Official.ROLE_PLT, "Tracker Two");
        plt2.set(Official.P1_TEAM, t2);
        Official pbt = official(Game.NSO, Official.ROLE_PBT, "Box Timer");
        pbt.set(Official.P1_TEAM, t2);
        playPeriod();
        playPeriod();

        Workbook wb = export(A4);
        // both PLTs track penalties, in no particular order
        String pt = text(wb.getSheet("Penalties"), 0, 13);
        assertTrue(pt, "Tracker One / Tracker Two".equals(pt) || "Tracker Two / Tracker One".equals(pt));
        assertEquals(pt, text(wb.getSheet("Penalties"), 0, 41));
        // and each tracks the lineups of their team; they don't swap at halftime
        Sheet lineups = wb.getSheet("Lineups");
        assertEquals("Tracker One", text(lineups, 0, 15));
        assertEquals("Tracker Two", text(lineups, 0, 41));
        assertEquals("Tracker One", text(lineups, 42, 15));
        assertEquals("Tracker Two", text(lineups, 42, 41));
        Sheet box = wb.getSheet("Penalty Box");
        assertEquals("", text(box, 0, 11));
        assertEquals("Box Timer", text(box, 0, 28));
        assertEquals("Box Timer", text(box, 43, 28));
    }

    @Test
    public void testOfficialReviews() throws Exception {
        t1.set(Team.TEAM_NAME, "Home");
        t2.set(Team.TEAM_NAME, "Away");
        g.startJam();
        advance(60000);
        g.stopJamTO();
        // team 1's review is lost
        t1.execute(Team.OFFICIAL_REVIEW);
        advance(45000);
        g.getCurrentTimeout().set(Timeout.OR_REQUEST, "missed points");
        g.getCurrentTimeout().set(Timeout.OR_RESULT, "upheld");
        g.stopJamTO();
        g.startJam();
        advance(60000);
        g.stopJamTO();
        // team 2 retains their review and uses it again; a team can only retain once per period
        t2.execute(Team.OFFICIAL_REVIEW);
        advance(30000);
        g.getCurrentTimeout().set(Timeout.RETAINED_REVIEW, true);
        g.stopJamTO();
        t2.execute(Team.OFFICIAL_REVIEW);
        advance(15000);
        g.getCurrentTimeout().set(Timeout.RETAINED_REVIEW, true);
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet clock = wb.getSheet("Game Clock");
        // a lost review is followed by an X in the second review column
        assertEquals("29:00", text(clock, 4, 6));
        assertEquals("X", text(clock, 4, 7));
        assertEquals("28:00", text(clock, 6, 6));
        assertEquals("28:00", text(clock, 6, 7));
        Sheet reviews = wb.getSheet("Official Reviews");
        assertEquals(t1.get(Team.FULL_NAME), text(reviews, 3, 1));
        assertEquals("1", text(reviews, 3, 4));
        assertEquals("29:00", text(reviews, 3, 6));
        assertEquals("0:45", text(reviews, 3, 8));
        assertEquals("NO", text(reviews, 3, 10));
        assertEquals("missed points", text(reviews, 4, 1));
        assertEquals("upheld", text(reviews, 5, 1));
        assertEquals(t2.get(Team.FULL_NAME), text(reviews, 6, 1));
        assertEquals("2", text(reviews, 6, 4));
        assertEquals("YES", text(reviews, 6, 10));
        assertEquals(t2.get(Team.FULL_NAME), text(reviews, 9, 1));
        assertEquals("0:15", text(reviews, 9, 8));
        assertEquals("NO", text(reviews, 9, 10));
        assertEquals("", text(reviews, 12, 1));
        assertEquals("1:30", text(reviews, 15, 9));
        // period 2 wasn't played
        assertEquals("", text(reviews, 20, 1));
        assertEquals("", text(reviews, 32, 9));
    }

    @Test
    public void testOfficialReviewUnknownLength() throws Exception {
        g.startJam();
        advance(60000);
        g.stopJamTO();
        t1.execute(Team.OFFICIAL_REVIEW);
        advance(30000);
        g.stopJamTO();
        // as when the review was ended late, after the period clock had started again
        g.getCurrentPeriod().getAll(Period.TIMEOUT).iterator().next().set(Timeout.DURATION, 0L);

        Sheet reviews = export(A4).getSheet("Official Reviews");
        assertEquals("unknown", text(reviews, 3, 8));
        assertEquals("unknown", text(reviews, 15, 9));
    }

    @Test
    public void testExpulsionText() throws Exception {
        Skater s = skater(t1, "7");
        Skater coach = skater(t2, "");
        coach.set(Skater.NAME, "Coach");
        coach.set(Skater.FLAGS, "BC");
        g.startJam();
        advance(10000);
        penalty(s, 1, "B");
        penalty(s, 0, "B");
        penalty(coach, 0, "X");
        g.stopJamTO();
        g.get(Game.EXPULSION, s.getPenalty("0").getId()).set(Expulsion.EXTRA_INFO, "to the head");
        g.get(Game.EXPULSION, coach.getPenalty("0").getId()).set(Expulsion.EXTRA_INFO, "unsporting");

        Sheet igrf = export(A4).getSheet("IGRF");
        String skaterText = t1.get(Team.DISPLAY_NAME) + " #7 Period 1 Jam 1 for " + verbalCue("B") + ". to the head";
        String coachText =
            t2.get(Team.DISPLAY_NAME) + " non-skater Coach Period 1 Jam 1 for " + verbalCue("X") + ". unsporting";
        // in no particular order
        if (skaterText.equals(text(igrf, 40, 0))) {
            assertEquals(coachText, text(igrf, 42, 0));
        } else {
            assertEquals(coachText, text(igrf, 40, 0));
            assertEquals(skaterText, text(igrf, 42, 0));
        }
    }

    @Test
    public void testSuspension() throws Exception {
        Skater a = skater(t1, "7");
        Skater b = skater(t2, "8");
        g.startJam();
        advance(10000);
        penalty(a, 1, "B");
        penalty(a, 0, "B");
        penalty(b, 1, "X");
        penalty(b, 0, "X");
        g.stopJamTO();
        g.get(Game.EXPULSION, a.getPenalty("0").getId()).set(Expulsion.SUSPENSION, true);
        g.get(Game.EXPULSION, a.getPenalty("0").getId()).set(Expulsion.EXTRA_INFO, "to the head");
        g.set(Game.SUSPENSIONS_SERVED, "Team 1 #12");

        Sheet igrf = export(A4).getSheet("IGRF");
        assertEquals("YES", text(igrf, 6, 11));
        assertEquals("Team 1 #12", text(igrf, 39, 4));
        // the expulsions in no particular order, each with its own suspension box
        int susp = text(igrf, 40, 0).endsWith(" to the head") ? 40 : 42;
        assertTrue(text(igrf, susp, 0), text(igrf, susp, 0).endsWith(" to the head"));
        assertEquals("YES", text(igrf, susp, 11));
    }

    @Test
    public void testCaptainsOnGameClock() throws Exception {
        Skater c1 = skater(t1, "1");
        c1.set(Skater.NAME, "Captain One");
        c1.set(Skater.FLAGS, "C");
        Skater a1 = skater(t1, "2");
        a1.set(Skater.NAME, "Alt One");
        a1.set(Skater.FLAGS, "A");
        Skater a2 = skater(t2, "3");
        a2.set(Skater.NAME, "Bench Alt");
        a2.set(Skater.FLAGS, "BA");

        Workbook wb = export(A4);
        Sheet clock = wb.getSheet("Game Clock");
        assertEquals("Captain One", text(clock, 4, 1));
        assertEquals("Alt One", text(clock, 5, 1));
        assertEquals("", text(clock, 6, 1));
        assertEquals("Bench Alt", text(clock, 7, 1));
        // period 2 takes them from period 1
        FormulaEvaluator eval = wb.getCreationHelper().createFormulaEvaluator();
        assertEquals("Captain One", eval.evaluate(clock.getRow(55).getCell(1)).getStringValue());
        assertEquals("Alt One", eval.evaluate(clock.getRow(56).getCell(1)).getStringValue());
        assertEquals("Bench Alt", eval.evaluate(clock.getRow(58).getCell(1)).getStringValue());
    }

    @Test
    public void testTooManySkaters() throws Exception {
        g.startJam();
        for (int i = 10; i < 31; i++) { penalty(skater(t1, String.valueOf(i)), 1, "X"); }
        g.stopJamTO();

        Workbook wb = export(A4);
        Sheet igrf = wb.getSheet("IGRF");
        // 20 rows on the roster; the rest is left off
        assertEquals("10", text(igrf, 13, 1));
        assertEquals("29", text(igrf, 32, 1));
        assertEquals("Section 2. SCORE & PENALTIES (Complete DURING or IMMEDIATELY AFTER game)", text(igrf, 33, 0));
        assertEquals("", text(igrf, 33, 1));
        Sheet pen = wb.getSheet("Penalties");
        assertEquals("X", text(pen, 41, 1));
        assertEquals("Non-Skater Expulsions", text(pen, 43, 0));
        assertEquals("", text(pen, 43, 1));
    }

    @Test
    public void testTooManyNsos() throws Exception {
        for (int i = 1; i <= 20; i++) { official(Game.NSO, Official.ROLE_JT, "NSO " + i); }

        Sheet igrf = export(A4).getSheet("IGRF");
        // 19 rows for NSOs; the rest is left off and the head referee's row stays
        assertEquals(Official.ROLE_JT, text(igrf, 78, 0));
        assertEquals(Official.ROLE_HR, text(igrf, 79, 0));
        assertEquals("", text(igrf, 79, 2));
    }

    @Test
    public void testUsLetter() throws Exception {
        t1.set(Team.TEAM_NAME, "Home Team");
        Skater s = skater(t1, "7");
        t1.field(s, Role.JAMMER);
        g.startJam();
        advance(10000);
        t1.set(Team.LEAD, true);
        penalty(s, 1, "X");
        g.stopJamTO();

        Workbook wb = export(LETTER);
        assertEquals("Home Team", text(wb.getSheet("IGRF"), 10, 1));
        assertEquals("7", text(wb.getSheet("IGRF"), 13, 1));
        assertEquals("7", text(wb.getSheet("Score"), 3, 1));
        assertEquals("X", text(wb.getSheet("Score"), 3, 3));
        assertEquals("X", text(wb.getSheet("Penalties"), 3, 1));
        assertEquals("10", text(wb.getSheet("Game Clock"), 10, 1));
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
        sb.close();
        return WorkbookFactory.create(f);
    }

    // a period with one jam, ending at the end of the period
    private void playPeriod() {
        g.getClock(Clock.ID_INTERMISSION).setTime(0);
        g.startJam();
        advance(10000);
        g.getClock(Clock.ID_PERIOD).setTime(0);
        g.stopJamTO();
    }

    private static String comment(Sheet sheet, int row, int col) {
        Cell c = sheet.getRow(row).getCell(col);
        return c == null || c.getCellComment() == null ? "" : c.getCellComment().getString().getString();
    }

    private String verbalCue(String code) { return g.get(Game.PENALTY_CODE, code).getVerbalCues().get(0); }
}
