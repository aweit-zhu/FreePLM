package com.freeplm.excel;

import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

/** 產生匯入範本與匯出檔。所有文字都以文字格式寫入，因此「=」開頭的內容不會成為公式。 */
public final class ExcelWriter {

    /** 匯出檔的一欄，width 為字元數。 */
    public record Heading(String label, int width) {
    }

    /** 範本附帶的代碼表。 */
    public record Codes(String title, List<List<String>> rows) {
    }

    /** 單次匯出的上限，避免佔用過多資源。 */
    public static final int MAX_ROWS = 50_000;

    private static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_CELL = 32_767;
    private static final int MAX_CHOICES = 255;

    private ExcelWriter() {
    }

    public static void requireExportable(long rows) {
        if (rows > MAX_ROWS) {
            throw ApiException.conflict("too_many_rows", "符合的資料有 %,d 筆，單次最多匯出 %,d 筆，請增加條件".formatted(rows, MAX_ROWS));
        }
    }

    /** 第一張為填寫用的工作表，之後是欄位說明與可用的代碼。 */
    public static void template(String name, List<Column> columns, List<Codes> codes, HttpServletResponse response)
            throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Styles styles = new Styles(book);
            Sheet sheet = book.createSheet(name);
            Row header = sheet.createRow(0);
            for (int i = 0; i < columns.size(); i++) {
                Column c = columns.get(i);
                put(header, i, c.header(), c.required() ? styles.required : styles.header);
                sheet.setColumnWidth(i, width(Math.max(14, c.label().length() * 2 + 4)));
                sheet.setDefaultColumnStyle(i, styles.text);
                if (!c.choices().isEmpty() && String.join(",", c.choices()).length() <= MAX_CHOICES
                        && c.choices().stream().noneMatch(o -> o.contains(","))) {
                    var helper = sheet.getDataValidationHelper();
                    sheet.addValidationData(helper.createValidation(
                            helper.createExplicitListConstraint(c.choices().toArray(String[]::new)),
                            new CellRangeAddressList(1, ImportFile.MAX_ROWS, i, i)));
                }
            }
            sheet.createFreezePane(0, 1);

            Sheet help = book.createSheet("說明");
            table(help, 0, List.of(new Heading("欄位", 24), new Heading("必填", 8), new Heading("說明", 80), new Heading("範例", 30)),
                    columns.stream().map(c -> List.<Object>of(c.label(), c.required() ? "是" : "", c.help(), c.example())).toList(),
                    styles);
            for (Codes c : codes) {
                table(book.createSheet(c.title()), 0, List.of(new Heading("代碼", 20), new Heading("名稱", 40)), c.rows(), styles);
            }
            send(book, name + "匯入範本.xlsx", response);
        }
    }

    /** 依序為標題、條件說明與匯出時間，空一列後為資料。數字以數值寫入，其他以文字寫入。 */
    public static void export(String title, List<String> notes, List<Heading> headings, List<? extends List<?>> rows,
            HttpServletResponse response) throws IOException {
        try (SXSSFWorkbook book = new SXSSFWorkbook()) {
            Styles styles = new Styles(book);
            Sheet sheet = book.createSheet("匯出");
            int line = 0;
            put(sheet.createRow(line++), 0, title, styles.title);
            for (String note : notes) {
                put(sheet.createRow(line++), 0, note, styles.text);
            }
            put(sheet.createRow(line++), 0, "匯出時間：" + TIME.format(ZonedDateTime.now(ZoneId.of("Asia/Taipei"))) + "（台北時間）", styles.text);
            sheet.createFreezePane(0, line + 2);
            table(sheet, line + 1, headings, rows, styles);
            send(book, title.replaceAll("[\\\\/:*?\"<>|]", "_") + "_" + BusinessDate.today().format(DateTimeFormatter.BASIC_ISO_DATE)
                    + ".xlsx", response);
        }
    }

    private static void table(Sheet sheet, int start, List<Heading> headings, List<? extends List<?>> rows, Styles styles) {
        Row header = sheet.createRow(start);
        for (int i = 0; i < headings.size(); i++) {
            put(header, i, headings.get(i).label(), styles.header);
            sheet.setColumnWidth(i, width(headings.get(i).width()));
        }
        int line = start;
        for (List<?> values : rows) {
            Row row = sheet.createRow(++line);
            for (int i = 0; i < values.size(); i++) {
                put(row, i, values.get(i), styles.text);
            }
        }
    }

    private static void put(Row row, int column, Object value, CellStyle style) {
        if (value == null || value.equals("")) {
            return;
        }
        Cell cell = row.createCell(column);
        if (value instanceof BigDecimal || value instanceof Integer) {
            cell.setCellValue(((Number) value).doubleValue());
            return;
        }
        String text = value.toString();
        cell.setCellValue(text.length() > MAX_CELL ? text.substring(0, MAX_CELL - 1) + "…" : text);
        cell.setCellStyle(style);
    }

    private static int width(int characters) {
        return Math.min(characters, 200) * 256;
    }

    private static void send(Workbook book, String fileName, HttpServletResponse response) throws IOException {
        response.setContentType(CONTENT_TYPE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString());
        book.write(response.getOutputStream());
    }

    private static final class Styles {

        private final CellStyle text;
        private final CellStyle title;
        private final CellStyle header;
        private final CellStyle required;

        Styles(Workbook book) {
            Font bold = book.createFont();
            bold.setBold(true);
            text = text(book);
            title = text(book);
            title.setFont(bold);
            header = filled(book, bold, IndexedColors.GREY_25_PERCENT);
            required = filled(book, bold, IndexedColors.LIGHT_ORANGE);
        }

        /** 「@」為文字格式；加上前置引號後，在 Excel 中編輯也不會變成公式。 */
        private static CellStyle text(Workbook book) {
            CellStyle style = book.createCellStyle();
            style.setDataFormat(book.createDataFormat().getFormat("@"));
            style.setQuotePrefixed(true);
            return style;
        }

        private static CellStyle filled(Workbook book, Font font, IndexedColors color) {
            CellStyle style = text(book);
            style.setFont(font);
            style.setFillForegroundColor(color.getIndex());
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            return style;
        }
    }
}
