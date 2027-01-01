package com.carolinarollergirls.scoreboard.utils;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ooxml.POIXMLProperties.CustomProperties;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellCopyPolicy;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.RichTextString;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.carolinarollergirls.scoreboard.core.game.GameImpl;
import com.carolinarollergirls.scoreboard.core.interfaces.Clock;
import com.carolinarollergirls.scoreboard.core.interfaces.Expulsion;
import com.carolinarollergirls.scoreboard.core.interfaces.Fielding;
import com.carolinarollergirls.scoreboard.core.interfaces.FloorPosition;
import com.carolinarollergirls.scoreboard.core.interfaces.Game;
import com.carolinarollergirls.scoreboard.core.interfaces.Jam;
import com.carolinarollergirls.scoreboard.core.interfaces.Official;
import com.carolinarollergirls.scoreboard.core.interfaces.Penalty;
import com.carolinarollergirls.scoreboard.core.interfaces.Period;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoreBoard;
import com.carolinarollergirls.scoreboard.core.interfaces.ScoringTrip;
import com.carolinarollergirls.scoreboard.core.interfaces.Skater;
import com.carolinarollergirls.scoreboard.core.interfaces.Team;
import com.carolinarollergirls.scoreboard.core.interfaces.TeamJam;
import com.carolinarollergirls.scoreboard.core.interfaces.Timeout;

public final class StatsbookExporter extends Thread {
    public StatsbookExporter(Game g) {
        game = g;
        coreLock = GameImpl.getCoreLock();
        start();
    }

    public static void preload(String blankStatsbookPath, ScoreBoard sb) {
        if ("".equals(blankStatsbookPath)) { return; }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    sb.set(ScoreBoard.BLANK_STATSBOOK_FOUND, "checking");
                    FileInputStream in = new FileInputStream(Paths.get(blankStatsbookPath).toFile());
                    Workbook wb = WorkbookFactory.create(in);
                    in.close();

                    Sheet igrf = wb.getSheet("IGRF");
                    Font strikeFont = wb.createFont();
                    strikeFont.setStrikeout(true);
                    CellStyle strikedNum = wb.createCellStyle();
                    strikedNum.cloneStyleFrom(igrf.getRow(13).getCell(1).getCellStyle());
                    strikedNum.setFont(strikeFont);

                    Cell cell = igrf.getRow(13).getCell(2);
                    cell.setCellValue("Name");
                    setComment(cell, "Comment");

                    cell = wb.getSheet("Score").getRow(4).getCell(10);
                    List<Integer> values = Arrays.asList(4, 4, 4);
                    cell.setCellFormula(values.stream().map(String::valueOf).collect(Collectors.joining("+")));

                    Path tmpPath = Paths.get("config/~tmp.xlsx");
                    FileOutputStream out = new FileOutputStream(tmpPath.toFile());
                    wb.write(out);
                    out.close();
                    wb.close();

                    Files.delete(tmpPath);
                    sb.set(ScoreBoard.BLANK_STATSBOOK_FOUND, "true");
                } catch (Exception e) {
                    sb.set(ScoreBoard.BLANK_STATSBOOK_FOUND, "broken");
                    Logger.printStackTrace("tesing blank statsbook", e);
                }
            }
        }).start();
    }

    @Override
    public void run() {
        boolean success = false;
        try {
            String blankStatsbookPath = game.getScoreBoard().getSettings().get(ScoreBoard.SETTING_STATSBOOK_INPUT);
            if (!"".equals(blankStatsbookPath)) {
                Path tmpPath = BasePath.get().toPath().resolve("html/game-data/xlsx/~" + game.getFilename() + ".xlsx");
                Path fullPath = BasePath.get().toPath().resolve("html/game-data/xlsx/" + game.getFilename() + ".xlsx");
                Files.copy(Paths.get(blankStatsbookPath), tmpPath, REPLACE_EXISTING);
                FileInputStream in = new FileInputStream(tmpPath.toFile());
                wb = WorkbookFactory.create(in);
                in.close();

                countJamRows();
                synchronized (coreLock) { addJamRows(); }

                synchronized (coreLock) { fillIgrfAndPenalties(); }
                synchronized (coreLock) {
                    fillScoreLineupsAndClock();
                    if (hadOsOffset) { fillIgrfOsOffsetInfo(); }
                }
                synchronized (coreLock) { addExpulsionRows(); }
                wb.setForceFormulaRecalculation(true);
                setVersionProperty(wb, Version.get());

                FileOutputStream out = new FileOutputStream(tmpPath.toFile());
                wb.write(out);
                out.close();
                wb.close();

                Files.move(tmpPath, fullPath, REPLACE_EXISTING);
            }
            success = true;
        } catch (Exception e) { Logger.printStackTrace("exporting statsbook", e); } finally {
            game.exportDone(success, failureText);
        }
    }

    private void countJamRows() {
        Sheet score = wb.getSheet("Score");
        int row = 3;
        for (int period = 0; period < 2; period++) {
            int startRow = row;
            while (score.getRow(row).getCell(0).getCellType() != CellType.FORMULA) { row++; }
            jamRows[period] = row - startRow;
            row += 4;
        }
    }

    // a period with more jams and star passes than the blank statsbook has rows for gets more rows, as WFTDA's
    // instructions add them: inserted above the period's last row, so the formulas' ranges over the period grow with
    // them, and an even number of them, so the rows' shading keeps alternating
    private void addJamRows() {
        int firstRow = 3;
        for (int pn = 0; pn < 2 && pn < game.getCurrentPeriodNumber(); pn++) {
            int extra = rowsNeeded(game.get(Game.PERIOD, pn + 1)) - jamRows[pn];
            if (extra > 0) {
                extra += extra % 2;
                int lastRow = firstRow + jamRows[pn] - 1;
                insertJamRows(wb, lastRow, extra, pn + 1);
                Logger.printMessage("Statsbook export: added " + extra + " row(s) to period " + (pn + 1));
                jamRows[pn] += extra;
            }
            firstRow += jamRows[pn] + 4;
        }
    }

    /**
     * Inserts rows above the given row (a period's last jam row) on the Score, Lineups and OS Offset sheets, and a jam
     * for each of them on the SK sheet.
     */
    static void insertJamRows(Workbook wb, int lastRow, int extra, int period) {
        String[] names = {"Score", "Lineups", "OS Offset"};
        // the sheets refer to each other row by row - move them all before filling the new rows
        for (String name : names) {
            Sheet sheet = wb.getSheet(name);
            sheet.shiftRows(lastRow, sheet.getLastRowNum(), extra, true, false);
        }
        for (String name : names) { fillInsertedRows((XSSFSheet) wb.getSheet(name), lastRow, extra, 1); }

        // the SK sheet has 2 rows per jam, numbered down from the period's first jam, and its totals below the last
        XSSFSheet sk = (XSSFSheet) wb.getSheet("SK");
        if (sk == null) { return; }
        int totals = -1;
        for (Row row : sk) {
            Cell cell = row.getCell(0);
            if (cell != null && cell.getCellType() == CellType.STRING &&
                ("Per " + period + " Total").equals(cell.getStringCellValue())) {
                totals = row.getRowNum();
            }
        }
        if (totals < 0) { return; }
        sk.shiftRows(totals - 2, sk.getLastRowNum(), 2 * extra, true, false);
        fillInsertedRows(sk, totals - 2, 2 * extra, 2);
    }

    // fills the rows inserted above the given row with copies of the rows above them, in the same order as their
    // shading alternates, and copies the formulas of the moved rows below them again
    private static void fillInsertedRows(XSSFSheet sheet, int firstNew, int count, int rowsPerJam) {
        int pattern = 2 * rowsPerJam;
        for (int i = 0; i < count; i++) {
            sheet.createRow(firstNew + i)
                .copyRowFrom(sheet.getRow(firstNew - pattern + i % pattern), new CellCopyPolicy());
        }
        // the moved last jam still refers to the rows that used to be above it - copy the formulas again
        // (copying replaces the cells, so keep its styles)
        for (int r = firstNew + count; r < firstNew + count + rowsPerJam; r++) {
            XSSFRow moved = sheet.getRow(r);
            Map<Integer, CellStyle> styles = new HashMap<>();
            for (Cell cell : moved) { styles.put(cell.getColumnIndex(), cell.getCellStyle()); }
            moved.copyRowFrom(sheet.getRow(r - rowsPerJam), new CellCopyPolicy.Builder().mergedRegions(false).build());
            for (Cell cell : moved) {
                if (styles.containsKey(cell.getColumnIndex())) { cell.setCellStyle(styles.get(cell.getColumnIndex())); }
            }
        }
        for (int r = firstNew; r < firstNew + count + rowsPerJam; r++) {
            for (Cell cell : sheet.getRow(r)) {
                // copies get the value 0 - drop it as the blank has none, or a program that doesn't
                // recalculate on load (LibreOffice) shows 0
                if (cell.getCellType() == CellType.FORMULA && ((XSSFCell) cell).getCTCell().isSetV()) {
                    ((XSSFCell) cell).getCTCell().unsetV();
                }
            }
        }
    }

    private int rowsNeeded(Period p) {
        int rows = 0;
        if (p.getCurrentJam().getPeriod() != p) { return 0; } // period has no jams
        for (int jn = 1; jn <= p.getCurrentJamNumber(); jn++) {
            Jam jam = p.getJam(jn);
            if (jam != null) { rows += jam.get(Jam.STAR_PASS) ? 2 : 1; }
        }
        return rows;
    }

    private void fillIgrfAndPenalties() {
        Sheet igrf = wb.getSheet("IGRF");

        createCellStyles(igrf);

        fillIgrfHead(igrf);
        fillExpulsionSuspensionInfo(igrf);
        fillNsos(igrf);
        fillRefs(igrf);

        Sheet penalties = wb.getSheet("Penalties");
        Sheet clock = wb.getSheet("Game Clock");
        Sheet box = wb.getSheet("Penalty Box");

        fillTeamData(igrf, clock, Team.ID_1);
        fillTeamData(igrf, clock, Team.ID_2);
        fillPenaltiesHead(penalties);
        fillBoxHead(box);

        for (Team t : game.getAll(Game.TEAM)) {
            List<Skater> skaters = new ArrayList<>(t.getAll(Team.SKATER));
            Collections.sort(skaters, new Comparator<Skater>() {
                @Override
                public int compare(Skater s1, Skater s2) {
                    if (s1 == s2) { return 0; }
                    if (s1 == null) { return 1; }
                    return s1.compareTo(s2);
                }
            });
            int igrfRowId = 13;
            int penRowId = 3;
            for (Skater s : skaters) {
                fillSkater(igrf.getRow(igrfRowId), s, clock);
                fillPenalties(penalties.getRow(penRowId), penalties.getRow(penRowId + 1), s);
                if (!s.getFlags().startsWith("B")) {
                    igrfRowId++;
                    penRowId += 2;
                }
                if (igrfRowId > 32) { break; } // no more space
            }
        }
    }

    private void fillIgrfHead(Sheet igrf) {
        Row row = igrf.getRow(2);
        setEventInfoCell(row, 1, Game.INFO_VENUE);
        setEventInfoCell(row, 8, Game.INFO_CITY);
        setEventInfoCell(row, 10, Game.INFO_STATE);
        setEventInfoCell(row, 11, Game.INFO_GAME_NUMBER);
        row = igrf.getRow(4);
        setEventInfoCell(row, 1, Game.INFO_TOURNAMENT);
        setEventInfoCell(row, 8, Game.INFO_HOST);
        row = igrf.getRow(6);
        try {
            LocalDate date = LocalDate.parse(game.get(Game.EVENT_INFO, Game.INFO_DATE).getValue());
            row.getCell(1).setCellValue(date);
            LocalTime time = LocalTime.parse(game.get(Game.EVENT_INFO, Game.INFO_START_TIME).getValue());
            row.getCell(8).setCellValue(LocalDateTime.of(date, time));
        } catch (Exception e) {} // when parsing fails just leave them empty
    }

    private void fillExpulsionSuspensionInfo(Sheet igrf) {
        int lastExpRow = 45;
        boolean hasOrExpIndicators = false;

        // older statsbooks spell it "Offical"
        String orLabel = igrf.getRow(44).getCell(0).getStringCellValue();
        if ("Official Reviews".equals(orLabel) || "Offical Reviews".equals(orLabel)) {
            lastExpRow = 43;
            hasOrExpIndicators = true;
        }

        boolean hasSuspension = !"".equals(game.get(Game.SUSPENSIONS_SERVED));
        Row row = igrf.getRow(39);
        if (hasSuspension) { row.getCell(4).setCellValue(game.get(Game.SUSPENSIONS_SERVED)); }
        int rowId = 40;

        boolean hasExpulsion = false;
        for (Expulsion e : game.getAll(Game.EXPULSION)) {
            hasExpulsion = true;
            hasSuspension = hasSuspension || e.get(Expulsion.SUSPENSION);
            if (rowId > lastExpRow) {
                // the current IGRF has room for 2 - more get rows of their own at the end
                if (hasOrExpIndicators) { moreExpulsions.add(e); }
                continue;
            }
            fillExpulsion(igrf.getRow(rowId), e);
            rowId += 2;
        }
        // left untouched without any expulsion or suspension, as the StatsBook Manual says
        if (hasSuspension || hasExpulsion) { igrf.getRow(6).getCell(11).setCellValue(hasSuspension ? "YES" : "NO"); }

        if (hasOrExpIndicators) {
            row = igrf.getRow(44);
            row.getCell(10).setCellValue(hasExpulsion ? "YES" : "NO");
            for (Period p : game.getAll(Game.PERIOD)) {
                for (Timeout t : p.getAll(Period.TIMEOUT)) {
                    if (t.isReview()) {
                        row.getCell(3).setCellValue("YES");
                        return;
                    }
                }
            }
            row.getCell(3).setCellValue("NO");
        }
    }

    private void fillExpulsion(Row row, Expulsion e) {
        row.getCell(0).setCellValue(e.get(Expulsion.INFO) + " " + e.get(Expulsion.EXTRA_INFO));
        row.getCell(11).setCellValue(e.get(Expulsion.SUSPENSION) ? "YES" : "NO");
    }

    // copies of the last expulsion's 2 rows for the expulsions the IGRF has no room for, above the "Official Reviews"
    // row (WFTDA sanctioning allows this in the exported statsbook) - added after everything else is filled in, as the
    // rest of the IGRF is filled in by fixed rows
    private void addExpulsionRows() {
        if (moreExpulsions.isEmpty()) { return; }
        XSSFSheet igrf = (XSSFSheet) wb.getSheet("IGRF");
        int count = 2 * moreExpulsions.size();
        List<CellRangeAddress> merged = new ArrayList<>();
        for (CellRangeAddress m : igrf.getMergedRegions()) {
            if (m.getFirstRow() >= 42 && m.getLastRow() <= 43) { merged.add(m); }
        }
        igrf.shiftRows(44, igrf.getLastRowNum(), count, true, false);
        for (int i = 0; i < count; i++) {
            XSSFRow template = igrf.getRow(42 + i % 2);
            XSSFRow row = igrf.createRow(44 + i);
            row.copyRowFrom(template, new CellCopyPolicy.Builder().mergedRegions(false).build());
            row.setHeight(template.getHeight());
        }
        for (int i = 2; i <= count; i += 2) {
            for (CellRangeAddress m : merged) {
                igrf.addMergedRegion(new CellRangeAddress(m.getFirstRow() + i, m.getLastRow() + i, m.getFirstColumn(),
                                                          m.getLastColumn()));
            }
        }
        // the page break above the officials' roster moves with it
        for (int b : igrf.getRowBreaks()) {
            if (b >= 44) {
                igrf.removeRowBreak(b);
                igrf.setRowBreak(b + count);
            }
        }
        int rowId = 44;
        for (Expulsion e : moreExpulsions) {
            fillExpulsion(igrf.getRow(rowId), e);
            rowId += 2;
        }
    }

    private void fillIgrfOsOffsetInfo() {
        if (hadOsOffset) {
            Row row = wb.getSheet("IGRF").getRow(38);
            row.getCell(3).setCellValue("yes");
            row.getCell(8).setCellValue(String.join(", ", osOffsetReasons));
        }
    }

    private void fillNsos(Sheet igrf) {
        if (game.get(Game.HEAD_NSO) != null) { fillOfficialRow(igrf.getRow(59), game.get(Game.HEAD_NSO), true); }

        List<Official> nsos = new ArrayList<>(game.getAll(Game.NSO));
        Collections.sort(nsos, new Comparator<Official>() {
            @Override
            public int compare(Official o1, Official o2) {
                if (o1 == o2) { return 0; }
                if (o1 == null) { return 1; }
                return o1.compareTo(o2);
            }
        });
        int rowId = 60;
        for (Official o : nsos) {
            if (o != game.get(Game.HEAD_NSO) && !Official.ROLE_HNSO.equals(o.get(Official.ROLE))) {
                fillOfficialRow(igrf.getRow(rowId), o);
            }
            String name = o.get(Official.NAME);
            int tId = -1;
            Team t = o.get(Official.P1_TEAM);
            if (t != null) { tId = Integer.parseInt(t.getProviderId()) - 1; }
            switch (o.get(Official.ROLE)) {
            case Official.ROLE_PLT:
                pt = ("".equals(pt) ? "" : pt + " / ") + name;
                if (tId >= 0) {
                    lt[0][tId] = name;
                    lt[1][o.get(Official.SWAP) ? 1 - tId : tId] = name;
                }
                break;
            case Official.ROLE_PT: pt = o.get(Official.NAME); break;
            case Official.ROLE_SK:
                if (tId >= 0) {
                    sk[0][tId] = name;
                    sk[1][o.get(Official.SWAP) ? 1 - tId : tId] = name;
                }
                break;
            case Official.ROLE_LT:
                if (tId >= 0) {
                    lt[0][tId] = name;
                    lt[1][o.get(Official.SWAP) ? 1 - tId : tId] = name;
                }
                break;
            case Official.ROLE_PBT:
                if (tId >= 0) {
                    pbt[0][tId] = name;
                    pbt[1][o.get(Official.SWAP) ? 1 - tId : tId] = name;
                }
                break;
            default: break;
            }

            if (++rowId > 78) { break; } // we ran over the end of the table space
        }
        firstFreeNsoRow = rowId;
    }

    private void fillRefs(Sheet igrf) {
        List<Official> refs = new ArrayList<>(game.getAll(Game.REF));
        Collections.sort(refs, new Comparator<Official>() {
            @Override
            public int compare(Official o1, Official o2) {
                if (o1 == o2) { return 0; }
                if (o1 == null) { return 1; }
                return o1.compareTo(o2);
            }
        });
        int others = refs.size() - (refs.contains(game.get(Game.HEAD_REF)) ? 1 : 0);
        // 7 rows below the head referee; further referees go into the empty rows right above it
        int aboveRow = 79 - Math.min(Math.max(others - 7, 0), 79 - firstFreeNsoRow);
        int rowId = 79;
        for (Official o : refs) {
            if (o == game.get(Game.HEAD_REF)) {
                fillOfficialRow(igrf.getRow(79), o);
            } else if (rowId < 86) {
                fillOfficialRow(igrf.getRow(++rowId), o);
            } else if (aboveRow < 79) {
                fillOfficialRow(igrf.getRow(aboveRow++), o);
            } else {
                Logger.printMessage("Statsbook export: no room on the IGRF for referee " + o.get(Official.NAME));
            }

            if (Official.ROLE_JR.equals(o.get(Official.ROLE))) {
                Team t = o.get(Official.P1_TEAM);
                if (t != null) {
                    int tId = Integer.parseInt(t.getProviderId()) - 1;
                    jr[0][tId] = o.get(Official.NAME);
                    jr[1][o.get(Official.SWAP) ? 1 - tId : tId] = o.get(Official.NAME);
                }
            }
        }
    }

    private void fillOfficialRow(Row row, Official o) { fillOfficialRow(row, o, false); }
    private void fillOfficialRow(Row row, Official o, boolean skipRole) {
        if (!skipRole) { setCell(row, 0, o.get(Official.ROLE)); }
        setCell(row, 2, o.get(Official.NAME));
        setCell(row, 7, o.get(Official.LEAGUE));
        setCell(row, 10, o.get(Official.CERT));
    }

    private void fillTeamData(Sheet igrf, Sheet clock, String teamId) {
        Team t = game.getTeam(teamId);
        int col = Team.ID_1.equals(teamId) ? 1 : 8;
        setCell(igrf.getRow(9), col, t.get(Team.LEAGUE_NAME));
        setCell(igrf.getRow(10), col, t.get(Team.TEAM_NAME));
        setCell(igrf.getRow(11), col, t.get(Team.UNIFORM_COLOR));
        String captain = t.get(Team.CAPTAIN) == null ? "" : t.get(Team.CAPTAIN).get(Skater.NAME);
        setCell(igrf.getRow(48), col, captain);
        setCell(clock.getRow(Team.ID_1.equals(teamId) ? 4 : 6), 1, captain);
        setCell(clock.getRow(Team.ID_1.equals(teamId) ? 55 : 57), 1, captain);
    }

    private void fillPenaltiesHead(Sheet penalties) {
        Row row = penalties.getRow(0);
        setCell(row, 13, pt);
        setCell(row, 41, pt);
    }

    private void fillBoxHead(Sheet box) {
        Row row = box.getRow(0);
        setCell(row, 11, pbt[0][0]);
        setCell(row, 28, pbt[0][1]);
        row = box.getRow(43);
        setCell(row, 11, pbt[1][0]);
        setCell(row, 28, pbt[1][1]);
    }

    private void fillSkater(Row row, Skater s, Sheet clock) {
        String teamId = s.getTeam().getProviderId();
        String flags = s.getFlags();
        if ("A".equals(flags) || "BA".equals(flags)) {
            setCell(clock.getRow(Team.ID_1.equals(teamId) ? 5 : 7), 1, s.getName());
            setCell(clock.getRow(Team.ID_1.equals(teamId) ? 56 : 58), 1, s.getName());
        }
        if ("ALT".equals(flags)) {
            setCell(row, Team.ID_1.equals(teamId) ? 1 : 8, s.getRosterNumber() + "*", strikedNum);
            setCell(row, Team.ID_1.equals(teamId) ? 2 : 9, s.getName(), strikedName);
        } else if (!flags.startsWith("B")) {
            setCell(row, Team.ID_1.equals(teamId) ? 1 : 8, s.getRosterNumber());
            setCell(row, Team.ID_1.equals(teamId) ? 2 : 9, s.getName());
        }
    }

    private void fillPenalties(Row penRow, Row jamRow, Skater s) {
        for (Penalty p : s.getAll(Skater.PENALTY)) {
            int num = p.getNumber();
            int period = p.getPeriodNumber();
            if (num > 9 || period < 1 || period > 2) { continue; }            // out of range covered in statsbook
            if (num == 0 && "RE".equals(p.get(Penalty.CODE))) { continue; } // removal is not part of statsbook
            int col = num == 0 ? 10 : num;
            if (period == 2) { col += 28; }
            if (Team.ID_2.equals(s.getTeam().getProviderId())) { col += 15; }
            setCell(penRow, col, p.get(Penalty.CODE), p.get(Penalty.ANNOTATION));
            setCell(jamRow, col, p.getJamNumber());
        }
    }

    private void fillScoreLineupsAndClock() {
        Sheet score = wb.getSheet("Score");
        Sheet osOffset = wb.getSheet("OS Offset");
        Sheet lineups = wb.getSheet("Lineups");
        Sheet clock = wb.getSheet("Game Clock");
        Sheet reviews = wb.getSheet("Official Reviews");
        int[] toCols = {3, 3};
        int[] startRowIndex = {0, jamRows[0] + 4};

        for (int pn = 0; pn < game.getCurrentPeriodNumber() && pn < 2; pn++) {
            fillScoreHead(score.getRow(startRowIndex[pn]), pn);
            fillLineupsHead(lineups.getRow(startRowIndex[pn]), pn);

            Period p = game.get(Game.PERIOD, pn + 1);
            toCols = fillTimeouts(clock, reviews, toCols, p);

            if (p.getCurrentJam().getPeriod() != p) {
                // period has no jams
                continue;
            }

            int rowIndex = startRowIndex[pn] + 3;
            for (int jn = 1; jn <= p.getCurrentJamNumber(); jn++) {
                Jam jam = p.getJam(jn);
                if (jam == null) {
                    // gaps in the jam numbers shouldn't happen - skip the jam instead of failing the whole export
                    Logger.printMessage("Statsbook export: period " + p.getNumber() + " has no jam " + jn +
                                        ", skipping it");
                    continue;
                }
                int numRows = jam.get(Jam.STAR_PASS) ? 2 : 1;
                if (rowIndex + numRows - startRowIndex[pn] - 3 > jamRows[pn]) {
                    // sheet too short
                    int rowsNeeded = 0;
                    for (Jam j : p.getAll(Period.JAM)) { rowsNeeded += j.get(Jam.STAR_PASS) ? 2 : 1; }
                    failureText =
                        "Statsbook needs " + (rowsNeeded - jamRows[pn]) + " more row(s) in Period " + (pn + 1);
                    throw new RuntimeException(failureText);
                }
                fillJam(score.getRow(rowIndex), score.getRow(rowIndex + 1), osOffset.getRow(rowIndex),
                        lineups.getRow(rowIndex), lineups.getRow(rowIndex + 1), clock.getRow(pn * 51 + jn + 9), jam);
                rowIndex += numRows;
            }
        }
    }

    private void fillScoreHead(Row row, int period) {
        setCell(row, 11, sk[period][0]);
        setCell(row, 30, sk[period][1]);
        setCell(row, 14, jr[period][0]);
        setCell(row, 33, jr[period][1]);
    }

    private void fillLineupsHead(Row row, int period) {
        setCell(row, 15, lt[period][0]);
        setCell(row, 41, lt[period][1]);
    }

    private int[] fillTimeouts(Sheet clockSheet, Sheet reviewSheet, int[] toCol, Period p) {
        int[] orCol = {6, 6};
        int baseRow = p.getNumber() == 1 ? 0 : 51;
        Row[] toRows = {clockSheet.getRow(baseRow + 4), clockSheet.getRow(baseRow + 6)};
        int reviewRow = p.getNumber() == 1 ? 3 : 20;
        Cell reviewTotalCell = reviewSheet.getRow(reviewRow + 12).getCell(9);
        long reviewTotalTime = 0L;
        boolean reviewTotalTimeKnown = true;

        List<Timeout> timeouts = new ArrayList<>(p.getAll(Period.TIMEOUT));
        Collections.sort(timeouts, new Comparator<Timeout>() {
            @Override
            public int compare(Timeout t1, Timeout t2) {
                if (t1 == t2) { return 0; }
                if (t1 == null) { return 1; }
                return t1.compareTo(t2);
            }
        });

        for (Timeout t : timeouts) {
            String endTime = periodClockShown(t.get(Timeout.PERIOD_CLOCK_END));
            if (t.getOwner() instanceof Team) {
                int i = (t.getOwner() == game.get(Game.TEAM, Team.ID_1) ? 0 : 1);
                Row toRow = toRows[i];
                if (t.isReview()) {
                    if (orCol[i] <= 7) {
                        setCell(toRow, orCol[i], endTime);
                        if (orCol[i] == 6 && !t.isRetained()) {
                            orCol[i]++;
                            setCell(toRow, orCol[i], "X");
                        }
                        orCol[i]++;
                    }

                    // the timeout clock as shown when the review ended
                    long duration = t.get(Timeout.DURATION) / 1000 * 1000;
                    Row statsRow = reviewSheet.getRow(reviewRow);
                    setCell(statsRow, 1, ((Team) t.getOwner()).get(Team.FULL_NAME));
                    setCell(statsRow, 4, t.get(Timeout.PRECEDING_JAM_NUMBER));
                    setCell(statsRow, 6, endTime);
                    setCell(statsRow, 8, duration > 0L ? ClockConversion.toHumanReadable(duration) : "unknown");
                    setCell(statsRow, 10, orCol[i] <= 7 && t.isRetained() ? "YES" : "NO");
                    setCell(reviewSheet.getRow(reviewRow + 1), 1, t.get(Timeout.OR_REQUEST));
                    setCell(reviewSheet.getRow(reviewRow + 2), 1, t.get(Timeout.OR_RESULT));

                    if (duration > 0L) {
                        reviewTotalTime += duration;
                    } else {
                        reviewTotalTimeKnown = false;
                    }
                    reviewRow += 3;

                } else {
                    if (toCol[i] <= 5) {
                        setCell(toRow, toCol[i], endTime);
                        toCol[i]++;
                    }
                }
            }
        }

        reviewTotalCell.setCellValue(reviewTotalTimeKnown ? ClockConversion.toHumanReadable(reviewTotalTime)
                                                          : "unknown");

        if (p.getNumber() == 1) { // cross off timeouts for P2
            for (int i = 1; i <= 2; i++) {
                Row row = clockSheet.getRow(53 + i * 2);
                for (int col = 3; col < toCol[i - 1]; col++) { setCell(row, col, "X"); }
            }
        }

        return toCol;
    }

    private void fillJam(Row scoreRow, Row scoreSpRow, Row osOffsetRow, Row lineupsRow, Row lineupsSpRow, Row clockRow,
                         Jam j) {
        injuries = new ArrayList<>();

        TeamJam tj = j.getTeamJam(Team.ID_1);
        fillScoreTeamJam(scoreRow, scoreSpRow, 0, tj);
        fillOsOffsetTeamJam(osOffsetRow, 0, tj);
        fillLineupsTeamJam(lineupsRow, lineupsSpRow, 0, tj);

        tj = j.getTeamJam(Team.ID_2);
        fillScoreTeamJam(scoreRow, scoreSpRow, 19, tj);
        fillOsOffsetTeamJam(osOffsetRow, 7, tj);
        fillLineupsTeamJam(lineupsRow, lineupsSpRow, 26, tj);

        fillClockJam(clockRow, j);
    }

    private void fillScoreTeamJam(Row baseRow, Row spRow, int baseCol, TeamJam tj) {
        if (tj.getJam().isInjuryContinuation()) {
            setCell(baseRow, baseCol, "INJ" + (tj.isLead() ? "*" : ""), tj.get(TeamJam.SK_ANNOTATION));
        } else {
            setCell(baseRow, baseCol, tj.getJam().getNumber(),
                    tj.get(TeamJam.SK_ANNOTATION) + (tj.getJam().isOvertimeJam() ? " Overtime Jam" : ""));
        }
        if (tj.getJam().get(Jam.STAR_PASS)) { setCell(spRow, baseCol, tj.isStarPass() ? "SP" : "SP*"); }
        setCell(baseRow, baseCol + 1, tj.getFielding(FloorPosition.JAMMER).get(Fielding.SKATER_NUMBER));
        if (tj.get(TeamJam.STAR_PASS)) {
            setCell(spRow, baseCol + 1, tj.getFielding(FloorPosition.PIVOT).get(Fielding.SKATER_NUMBER));
        }

        setCell(baseRow, baseCol + 2, tj.isLost() ? "X" : "");
        setCell(baseRow, baseCol + 3, tj.isLead() ? "X" : "");
        setCell(baseRow, baseCol + 4, tj.isCalloff() ? "X" : "");
        setCell(baseRow, baseCol + 5, tj.isInjury() ? "X" : "");
        ScoringTrip processedTrip = fillInitialTrip(baseRow, spRow, baseCol + 6, tj.getFirst(TeamJam.SCORING_TRIP));
        while (processedTrip.hasNext() && processedTrip.getNumber() < 9) {
            processedTrip = fillTrip(baseRow, spRow, baseCol + 6 + processedTrip.getNumber(), processedTrip.getNext());
        }
        if (processedTrip.hasNext()) {
            processedTrip = fillLastTrips(baseRow, baseCol + 15, processedTrip, false);
            fillLastTrips(spRow, baseCol + 15, processedTrip, true);
        }
    }

    private ScoringTrip fillInitialTrip(Row baseRow, Row spRow, int initialCol, ScoringTrip initialTrip) {
        Row initialRow = baseRow;
        if (initialTrip.getNumber() > 1) {
            // injury continuation jam
            return fillTrip(baseRow, spRow, initialCol + initialTrip.getNumber() - 1, initialTrip);
        }
        if (initialTrip.isAfterSP()) {
            setCell(baseRow, initialCol, "X");
            initialRow = spRow;
        }
        setCell(initialRow, initialCol, initialTrip.hasNext() ? "" : "X", initialTrip.getAnnotation());

        if (initialTrip.getScore() == 0) {
            return initialTrip;
        } else if (!initialTrip.hasNext()) {
            // the comment keeps NI from being unmarked as an oversight
            setCell(initialRow, initialCol + 1, initialTrip.getScore(), initialTrip.getScore() + " + NI");
            // the blank's jam total ignores the trips when NI is marked
            setCell(initialRow, initialCol + 10, initialTrip.getScore());
            return initialTrip;
        } else {
            ScoringTrip firstScoringTrip = initialTrip.getNext();
            if (initialTrip.isAfterSP() != firstScoringTrip.isAfterSP()) {
                // the comment shows the trip was the initial one, as with NI
                setCell(initialRow, initialCol + 1, initialTrip.getScore(), initialTrip.getScore() + " + SP");
                return initialTrip;
            } else {
                List<Integer> points = Arrays.asList(initialTrip.getScore(), firstScoringTrip.getScore());
                List<String> comments = new ArrayList<>();
                if (!"".equals(firstScoringTrip.getAnnotation())) { comments.add(firstScoringTrip.getAnnotation()); }
                setCell(initialRow, initialCol + 1, points, comments);
                return firstScoringTrip;
            }
        }
    }

    private ScoringTrip fillTrip(Row baseRow, Row spRow, int col, ScoringTrip trip) {
        setCell(trip.isAfterSP() ? spRow : baseRow, col, trip.getScore(), trip.getAnnotation());
        return trip;
    }

    private ScoringTrip fillLastTrips(Row row, int col, ScoringTrip trip, boolean afterSp) {
        List<Integer> points = new ArrayList<>();
        List<String> comments = new ArrayList<>();

        while (trip.hasNext() && trip.getNext().isAfterSP() == afterSp) {
            trip = trip.getNext();
            points.add(trip.getScore());
            if (!"".equals(trip.getAnnotation())) {
                comments.add("T" + trip.getNumber() + ": " + trip.getAnnotation());
            }
        }

        setCell(row, col, points, comments);
        return trip;
    }

    private void fillOsOffsetTeamJam(Row osOffsetRow, int startCol, TeamJam tj) {
        if (tj.getOsOffset() != 0) {
            setCell(osOffsetRow, startCol + 1, tj.getOsOffset());
            setCell(osOffsetRow, startCol + 2, tj.get(TeamJam.OS_OFFSET_REASON));
            hadOsOffset = true;
            osOffsetReasons.add(tj.get(TeamJam.OS_OFFSET_REASON));
        }
    }

    private void fillLineupsTeamJam(Row baseRow, Row spRow, int c, TeamJam tj) {
        setComment(baseRow.getCell(c), tj.get(TeamJam.LT_ANNOTATION));
        if (!tj.getJam().isInjuryContinuation() || !tj.isLead()) {
            setCell(baseRow, c + 1, tj.hasNoPivot() ? "X" : "");
            fillFielding(baseRow, c + 2, tj.getFielding(FloorPosition.JAMMER), false, true);
            fillFielding(baseRow, c + 6, tj.getFielding(FloorPosition.PIVOT), false);
            fillFielding(baseRow, c + 10, tj.getFielding(FloorPosition.BLOCKER1), false);
            fillFielding(baseRow, c + 14, tj.getFielding(FloorPosition.BLOCKER2), false);
            fillFielding(baseRow, c + 18, tj.getFielding(FloorPosition.BLOCKER3), false);
        }
        if (tj.isStarPass()) {
            spRow.getCell(c + 1).setCellValue("X");
            fillFielding(spRow, c + 2, tj.getFielding(FloorPosition.PIVOT), true, true);
            fillFielding(spRow, c + 6, tj.getFielding(FloorPosition.JAMMER), true);
            fillFielding(spRow, c + 10, tj.getFielding(FloorPosition.BLOCKER1), true);
            fillFielding(spRow, c + 14, tj.getFielding(FloorPosition.BLOCKER2), true);
            fillFielding(spRow, c + 18, tj.getFielding(FloorPosition.BLOCKER3), true);
        }
    }

    private void fillFielding(Row row, int startCol, Fielding f, boolean afterSp) {
        fillFielding(row, startCol, f, afterSp, false);
    }
    private void fillFielding(Row row, int startCol, Fielding f, boolean afterSp, boolean skipNumber) {
        if (!skipNumber) {
            String number = f.get(Fielding.SKATER_NUMBER);
            String annotation = f.get(Fielding.ANNOTATION);
            if ("n/a".equals(number)) {
                number = "";
                annotation = "Skated short" + ("".equals(annotation) ? "" : ("; " + annotation));
            }
            if ("?".equals(number)) {
                number = "";
                annotation = "Missed Skater number" + ("".equals(annotation) ? "" : ("; " + annotation));
            }
            setCell(row, startCol, number, annotation);
        }
        String[] boxSyms =
            f.get(afterSp ? Fielding.BOX_TRIP_SYMBOLS_AFTER_S_P : Fielding.BOX_TRIP_SYMBOLS_BEFORE_S_P).split(" ");
        for (int i = 0; i < boxSyms.length; i++) {
            setCell(row, startCol + i + 1, boxSyms[i]);
            if ("3".equals(boxSyms[i])) {
                injuries.add(f.getPosition().getTeam().get(Team.UNIFORM_COLOR) + " " + f.get(Fielding.SKATER_NUMBER));
            }
        }
    }

    private void fillClockJam(Row row, Jam j) {
        List<String> events = new ArrayList<>();
        List<String> eventDetails = new ArrayList<>();
        boolean bAddTimeToDetails = false;
        String endTime = periodClockShown(j.get(Jam.PERIOD_CLOCK_DISPLAY_END));

        if (jamRows[j.get(Jam.PERIOD_NUMBER) - 1] != 38) {
            // extending has broken jam numbers - fix them
            setCell(row, 0, j.getNumber());
        }
        setCell(row, 1, j.getDuration() / 1000);
        for (Penalty pen : j.getAll(Jam.PENALTY)) {
            if (Skater.FO_EXP_ID.equals(pen.getProviderId()) && !"FO".equals(pen.getCode()) &&
                !"RE".equals(pen.getCode())) { // expulsion
                events.add("EXP");
                eventDetails.add(pen.getParent().getParent().get(Team.UNIFORM_COLOR) + " " +
                                 pen.getParent().get(Skater.ROSTER_NUMBER));
            }
        }
        if (j.getTeamJam(Team.ID_1).isInjury()) { // flag is set for both or neither team
            events.add("INJ");
            eventDetails.add(String.join(", ", injuries));
        }
        for (Timeout t : j.getAll(Jam.TIMEOUTS_AFTER)) {
            if (t.getParent() != j.getParent()) { continue; } // at the start of the next period
            if (t.getOwner() instanceof Team) {
                events.add(t.isReview() ? "OR" : "TO");
                eventDetails.add(((Team) t.getOwner()).get(Team.UNIFORM_COLOR));
            } else {
                events.add("OFF");
            }
            bAddTimeToDetails = true;
        }
        if (bAddTimeToDetails) { eventDetails.add(endTime); }
        if (!events.isEmpty()) {
            setCell(row, 3, String.join("; ", events));
            setCell(row, 4, String.join("; ", eventDetails));
        }
    }

    private void setEventInfoCell(Row row, int col, String key) {
        ValWithId kv = game.get(Game.EVENT_INFO, key);
        setCell(row, col, kv == null ? "" : kv.getValue());
    }

    private void setCell(Row row, int col, String value) { setCell(row, col, value, ""); }
    private void setCell(Row row, int col, String value, CellStyle style) {
        setCell(row, col, value, "");
        row.getCell(col).setCellStyle(style);
    }
    private void setCell(Row row, int col, String value, String comment) {
        Cell cell = row.getCell(col);
        if (!"".equals(value)) {
            cell.setCellValue(value);
        } else {
            cell.setBlank();
        }
        setComment(cell, comment);
    }
    private void setCell(Row row, int col, double value) { setCell(row, col, value, ""); }
    private void setCell(Row row, int col, double value, String comment) {
        Cell cell = row.getCell(col);
        // a value on a formula cell only replaces the cached result - drop the formula
        if (cell.getCellType() == CellType.FORMULA) { cell.removeFormula(); }
        cell.setCellValue(value);
        setComment(cell, comment);
    }
    private void setCell(Row row, int col, List<Integer> values, List<String> comments) {
        Cell cell = row.getCell(col);
        if (values.size() > 1) {
            cell.setCellFormula(values.stream().map(String::valueOf).collect(Collectors.joining("+")));
            // the cell is left with a stored result of 0, which a program that doesn't recalculate on load
            // (LibreOffice) shows - drop it, so the formula is calculated when the file is opened
            if (((XSSFCell) cell).getCTCell().isSetV()) { ((XSSFCell) cell).getCTCell().unsetV(); }
        } else if (values.size() == 1) {
            cell.setCellValue(values.get(0));
        }
        setComment(cell, String.join("; ", comments));
    }

    static void setVersionProperty(Workbook wb, String version) {
        if (!(wb instanceof XSSFWorkbook)) { return; }
        CustomProperties props = ((XSSFWorkbook) wb).getProperties().getCustomProperties();
        if (props.contains(VERSION_PROPERTY)) {
            props.getProperty(VERSION_PROPERTY).setLpwstr(version);
        } else {
            props.addProperty(VERSION_PROPERTY, version);
        }
    }

    private static void setComment(Cell cell, String text) {
        if ("".equals(text)) { return; }

        Row row = cell.getRow();
        Sheet sheet = row.getSheet();
        CreationHelper factory = sheet.getWorkbook().getCreationHelper();

        Comment comment = cell.getCellComment();

        if (comment == null) {
            Drawing<?> drawing = sheet.createDrawingPatriarch();

            ClientAnchor anchor = factory.createClientAnchor();
            anchor.setCol1(cell.getColumnIndex());
            anchor.setCol2(cell.getColumnIndex() + 2);
            anchor.setRow1(row.getRowNum());
            anchor.setRow2(row.getRowNum() + 3);
            comment = drawing.createCellComment(anchor);
        }

        RichTextString str = factory.createRichTextString(text);
        comment.setString(str);
        comment.setAuthor("CRG");

        cell.setCellComment(comment);
    }

    private void createCellStyles(Sheet igrf) {
        Font strikeFont = wb.createFont();
        strikeFont.setStrikeout(true);
        strikedNum = wb.createCellStyle();
        strikedNum.cloneStyleFrom(igrf.getRow(13).getCell(1).getCellStyle());
        strikedNum.setFont(strikeFont);
        strikedName = wb.createCellStyle();
        strikedName.cloneStyleFrom(igrf.getRow(13).getCell(2).getCellStyle());
        strikedName.setFont(strikeFont);
    }

    static final String VERSION_PROPERTY = "CRG ScoreBoard Version";

    // the period clock in whole seconds, as the scoreboard showed it - counting down rounds up
    private String periodClockShown(long ms) {
        boolean down = game.getClock(Clock.ID_PERIOD).isCountDirectionDown();
        return ClockConversion.toHumanReadable(down ? (ms + 999) / 1000 * 1000 : ms / 1000 * 1000);
    }

    private Game game;
    private Workbook wb;
    private CellStyle strikedNum;
    private CellStyle strikedName;
    private Object coreLock;
    private String failureText = "";

    // Officials names for filling sheet headers
    private String pt = "";
    private List<Expulsion> moreExpulsions = new ArrayList<>();
    private int firstFreeNsoRow = 60;
    private String[][] sk = {{"", ""}, {"", ""}};
    private String[][] jr = {{"", ""}, {"", ""}};
    private String[][] lt = {{"", ""}, {"", ""}};
    private String[][] pbt = {{"", ""}, {"", ""}};

    private List<String> injuries;

    private Boolean hadOsOffset = false;
    private List<String> osOffsetReasons = new ArrayList<>();

    private int[] jamRows = {38, 38};
}
