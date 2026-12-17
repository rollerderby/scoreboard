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
import com.carolinarollergirls.scoreboard.core.interfaces.CurrentGame;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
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

    private Official official(Child<Official> type, String role, String name) {
        Official o = new OfficialImpl(g, UUID.randomUUID().toString(), type);
        g.add(type, o);
        o.set(Official.ROLE, role);
        o.set(Official.NAME, name);
        return o;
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
