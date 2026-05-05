package com.trader.db.report;

import com.trader.db.entity.TradeRecord;
import com.trader.db.model.ModeYearMonth;
import com.trader.db.service.TradeLogStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

/**
 * Writes the trade journal to an Excel workbook (.xlsx).
 *
 * File layout:
 *   trade_journal.xlsx
 *   ├─ "Paper - Apr 2026"   ← all PAPER trades for April 2026
 *   ├─ "Live  - Apr 2026"   ← all LIVE  trades for April 2026
 *   ├─ "Paper - May 2026"
 *   └─ ...
 *
 * Each sheet is fully rebuilt on every run (fresh data from DB).
 * Row colours: WIN=green  LOSS=red  OPEN=yellow  BREAKEVEN=blue
 *
 * Columns:
 *   #  | Date | Open | Close | Symbol | Mode | Dir | Strategy |
 *   Entry | SL | TP | Exit | P&L(pts) | P&L(USD) | RR |
 *   Outcome | Session | Regime | Reason | Notes
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExcelReportWriter {

    private final TradeLogStore tradeLogger;

    @Value("${report.excel.output-path:./reports/trade_journal.xlsx}")
    private String outputPath;

    // ── Column definitions ────────────────────────────────────────────────────

    private static final String[] HEADERS = {
        "#", "Date", "Open (UTC)", "Close (UTC)", "Symbol", "Mode",
        "Direction", "Strategy", "Entry", "Stop Loss", "Take Profit",
        "Exit Price", "P&L (pts)", "P&L (USD)", "RR", "Outcome",
        "Session", "Regime", "Reason", "Notes"
    };

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Rebuilds all sheets in the workbook from the current DB state.
     * Creates the file if it doesn't exist; updates sheets in-place otherwise.
     */
    public void generateReport() {
        Path filePath = Path.of(outputPath);
        try {
            Files.createDirectories(filePath.getParent() == null ? Path.of(".") : filePath.getParent());

            XSSFWorkbook workbook = loadOrCreate(filePath);
            Styles styles = new Styles(workbook);

            // Get all (mode, year, month) combinations that have trades
            List<ModeYearMonth> groups = tradeLogger.findDistinctModeYearMonths();

            if (groups.isEmpty()) {
                log.info("No trades found — Excel report not generated");
                workbook.close();
                return;
            }

            for (ModeYearMonth g : groups) {
                String sheetName = buildSheetName(g.getMode(), g.getYr(), g.getMo());
                List<TradeRecord> records = tradeLogger.findByModeYearMonth(
                        g.getMode(), g.getYr(), g.getMo());

                // Remove old sheet if present, then recreate
                int existingIdx = workbook.getSheetIndex(sheetName);
                if (existingIdx >= 0) workbook.removeSheetAt(existingIdx);

                XSSFSheet sheet = workbook.createSheet(sheetName);
                writeSheet(sheet, records, styles);
            }

            // Ensure sheets are ordered chronologically (Paper then Live within each month)
            sortSheets(workbook);

            try (FileOutputStream fos = new FileOutputStream(filePath.toFile())) {
                workbook.write(fos);
            }
            workbook.close();

            log.info("Trade journal written → {}", filePath.toAbsolutePath());
            System.out.println("  Report saved: " + filePath.toAbsolutePath());

        } catch (IOException e) {
            log.error("Failed to write Excel report: {}", e.getMessage(), e);
        }
    }

    // ── Sheet writing ─────────────────────────────────────────────────────────

    private void writeSheet(XSSFSheet sheet, List<TradeRecord> records, Styles s) {

        // Header row
        Row header = sheet.createRow(0);
        for (int c = 0; c < HEADERS.length; c++) {
            Cell cell = header.createCell(c);
            cell.setCellValue(HEADERS[c]);
            cell.setCellStyle(s.header);
        }

        // Data rows
        int rowNum = 1;
        for (TradeRecord t : records) {
            Row row = sheet.createRow(rowNum);
            CellStyle rowStyle = rowStyleFor(t.getOutcome(), s);

            int c = 0;
            cell(row, c++, rowNum,          rowStyle);   // #
            cell(row, c++, fmt(t.getTradeDate()),  rowStyle);
            cell(row, c++, fmtTime(t.getOpenTime()),  rowStyle);
            cell(row, c++, fmtTime(t.getCloseTime()), rowStyle);
            cell(row, c++, t.getSymbol(),   rowStyle);
            cell(row, c++, t.getMode(),     rowStyle);
            cell(row, c++, t.getDirection(),rowStyle);
            cell(row, c++, t.getStrategy(), rowStyle);
            cell(row, c++, t.getEntryPrice(),  rowStyle);
            cell(row, c++, t.getStopLoss(),    rowStyle);
            cell(row, c++, t.getTakeProfit(),  rowStyle);
            cell(row, c++, exitOrBlank(t),     rowStyle);
            cell(row, c++, pnlOrBlank(t.getPnlPoints(), t.getOutcome()),  rowStyle);
            cell(row, c++, pnlOrBlank(t.getPnlUsd(),    t.getOutcome()),  rowStyle);
            cell(row, c++, t.getRrRatio(),     rowStyle);
            cell(row, c++, t.getOutcome(),     rowStyle);
            cell(row, c++, nvl(t.getSession()), rowStyle);
            cell(row, c++, nvl(t.getRegime()),  rowStyle);
            cell(row, c++, nvl(t.getReason()),  rowStyle);
            cell(row, c,   nvl(t.getNotes()),   rowStyle);

            rowNum++;
        }

        // Summary row
        writeSummary(sheet, records, rowNum, s);

        // Auto-size all columns (cap reason/notes columns for readability)
        for (int c = 0; c < HEADERS.length; c++) {
            sheet.autoSizeColumn(c);
            if (c >= 18) sheet.setColumnWidth(c, Math.min(sheet.getColumnWidth(c), 15000));
        }

        // Freeze header row
        sheet.createFreezePane(0, 1);
    }

    private void writeSummary(XSSFSheet sheet, List<TradeRecord> records, int rowNum, Styles s) {
        long wins       = records.stream().filter(r -> "WIN".equals(r.getOutcome())).count();
        long losses     = records.stream().filter(r -> "LOSS".equals(r.getOutcome())).count();
        long open       = records.stream().filter(r -> "OPEN".equals(r.getOutcome())).count();
        double totalPnl = records.stream()
                .filter(r -> !"OPEN".equals(r.getOutcome()))
                .mapToDouble(TradeRecord::getPnlPoints)
                .sum();

        rowNum++; // blank gap
        Row row = sheet.createRow(rowNum + 1);
        cell(row, 0, "TOTAL", s.header);
        cell(row, 1, String.format("Trades: %d  |  W:%d  L:%d  Open:%d", records.size(), wins, losses, open), s.header);
        cell(row, 8, String.format("Net P&L: %+.2f pts", totalPnl), s.header);
    }

    // ── Cell helpers ──────────────────────────────────────────────────────────

    private void cell(Row row, int col, int value, CellStyle style) {
        Cell c = row.createCell(col, CellType.NUMERIC);
        c.setCellValue(value);
        c.setCellStyle(style);
    }

    private void cell(Row row, int col, double value, CellStyle style) {
        Cell c = row.createCell(col, CellType.NUMERIC);
        c.setCellValue(value);
        c.setCellStyle(style);
    }

    private void cell(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col, CellType.STRING);
        c.setCellValue(value == null ? "" : value);
        c.setCellStyle(style);
    }

    private String exitOrBlank(TradeRecord t) {
        return "OPEN".equals(t.getOutcome()) ? "" : String.format("%.2f", t.getExitPrice());
    }

    private String pnlOrBlank(double val, String outcome) {
        return "OPEN".equals(outcome) ? "" : String.format("%+.2f", val);
    }

    private String fmt(Object d)      { return d == null ? "" : d.toString(); }
    private String fmtTime(Object dt) { return dt == null ? "" : dt.toString().replace("T", " "); }
    private String nvl(String s)      { return s == null ? "" : s; }

    // ── Styles ────────────────────────────────────────────────────────────────

    private CellStyle rowStyleFor(String outcome, Styles s) {
        return switch (outcome == null ? "OPEN" : outcome) {
            case "WIN"       -> s.win;
            case "LOSS"      -> s.loss;
            case "BREAKEVEN" -> s.breakeven;
            default          -> s.open;
        };
    }

    private static class Styles {
        final CellStyle header;
        final CellStyle win;
        final CellStyle loss;
        final CellStyle open;
        final CellStyle breakeven;

        Styles(XSSFWorkbook wb) {
            XSSFFont boldFont = wb.createFont();
            boldFont.setBold(true);
            boldFont.setFontHeightInPoints((short) 10);

            header = wb.createCellStyle();
            header.setFont(boldFont);
            header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setBorderBottom(BorderStyle.THIN);
            header.setWrapText(false);

            win        = colorStyle(wb, IndexedColors.LIGHT_GREEN.getIndex());
            loss       = colorStyle(wb, IndexedColors.ROSE.getIndex());
            open       = colorStyle(wb, IndexedColors.LIGHT_YELLOW.getIndex());
            breakeven  = colorStyle(wb, IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
        }

        private CellStyle colorStyle(XSSFWorkbook wb, short color) {
            CellStyle style = wb.createCellStyle();
            style.setFillForegroundColor(color);
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            return style;
        }
    }

    // ── Utilities ─────────────────────────────────────────────────────────────

    private XSSFWorkbook loadOrCreate(Path path) throws IOException {
        if (Files.exists(path)) {
            try (FileInputStream fis = new FileInputStream(path.toFile())) {
                return new XSSFWorkbook(fis);
            }
        }
        return new XSSFWorkbook();
    }

    /** Sheet name: "Paper - Apr 2026"  or  "Live  - Apr 2026" */
    private String buildSheetName(String mode, int year, int month) {
        String mon = Month.of(month).getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
        String modeLabel = "PAPER".equals(mode) ? "Paper" : "Live ";
        return String.format("%s - %s %d", modeLabel, mon, year);
    }

    /** Sort sheets: chronological order, Paper before Live within same month */
    private void sortSheets(XSSFWorkbook wb) {
        int count = wb.getNumberOfSheets();
        for (int i = 0; i < count - 1; i++) {
            for (int j = 0; j < count - i - 1; j++) {
                String a = wb.getSheetName(j);
                String b = wb.getSheetName(j + 1);
                if (a.compareToIgnoreCase(b) > 0) {
                    wb.setSheetOrder(b, j);
                }
            }
        }
    }
}
