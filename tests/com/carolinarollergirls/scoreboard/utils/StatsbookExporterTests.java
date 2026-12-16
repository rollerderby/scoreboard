package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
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
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;

public class StatsbookExporterTests {
    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private File oldBasePath;

    @Before
    public void setUp() throws Exception {
        oldBasePath = BasePath.get();
        new File(dir.getRoot(), "html/game-data/xlsx").mkdirs();
        ScoreBoardClock.getInstance().stop();
        GameImpl.setQuickClockThreshold(0L);
    }

    @After
    public void tearDown() throws Exception {
        ScoreBoardClock.getInstance().start(false);
        GameImpl.setQuickClockThreshold(1000L);
        BasePath.set(oldBasePath);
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

        StatsbookExporter.insertJamRows(wb, 6, 2);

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
            wb.close();
        }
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

    // plays the jams in period 1, each with a star pass by team 1, and exports the game into the blank
    private Workbook export(String blank, int jams) throws Exception {
        ScoreBoard sb = new ScoreBoardImpl(false);
        sb.postAutosaveUpdate();
        sb.getSettings().set(ScoreBoard.SETTING_STATSBOOK_INPUT,
                             new File("tests/statsbooks/" + blank).getAbsolutePath());
        waitForBlankCheck(sb);
        Game g = sb.getCurrentGame().get(CurrentGame.GAME);
        for (int i = 0; i < jams; i++) {
            g.startJam();
            ScoreBoardClock.getInstance().advance(10000);
            g.getTeam(Team.ID_1).set(Team.STAR_PASS, true);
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
