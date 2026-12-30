package com.freeplm.excel;

import com.freeplm.common.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JRuntimeException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** 逐列讀取第一張工作表，不需要載入整份活頁簿。數字採用儲存的內容，不受顯示格式影響；公式採用上次計算的結果。 */
final class ExcelReader {

    /** cells 以欄的順序（由 0 開始）為鍵，只包含有內容的儲存格；errors 為公式錯誤的欄。 */
    record RawRow(int number, Map<Integer, String> cells, List<Integer> errors) {
    }

    private static final Logger log = LoggerFactory.getLogger(ExcelReader.class);
    /** 避免壓縮炸彈：單一內容解壓縮後的上限。 */
    private static final long MAX_ENTRY_BYTES = 100L * 1024 * 1024;
    /** 儲存格的二進位小數最多有 15 位有效數字。 */
    private static final MathContext PRECISION = new MathContext(15);
    private static final Pattern DATE_1904 = Pattern.compile("date1904=\"(1|true)\"");

    static {
        ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
    }

    private ExcelReader() {
    }

    /** 不含空白列。包含標題超過 maxRows 列時拒絕。 */
    static List<RawRow> read(InputStream in, int maxRows) {
        try (OPCPackage file = OPCPackage.open(in)) {
            XSSFReader reader = new XSSFReader(file);
            boolean date1904;
            try (InputStream workbook = reader.getWorkbookData()) {
                date1904 = DATE_1904.matcher(new String(workbook.readAllBytes(), StandardCharsets.UTF_8)).find();
            }
            SheetHandler handler = new SheetHandler(new ReadOnlySharedStringsTable(file, false), reader.getStylesTable(), date1904,
                    maxRows);
            try (InputStream sheet = reader.getSheetsData().next()) {
                XMLReader parser = XMLHelper.newXMLReader();
                parser.setContentHandler(handler);
                parser.parse(new InputSource(sheet));
            }
            return handler.rows;
        } catch (IOException | OpenXML4JException | OpenXML4JRuntimeException | POIXMLException | SAXException
                | ParserConfigurationException | IllegalArgumentException | IllegalStateException e) {
            log.info("無法讀取匯入檔：{}", e.toString());
            throw ApiException.invalid("file", "unreadable_file", "無法讀取這個 Excel 檔。請確認沒有設定密碼，並以 Excel 另存為 .xlsx 後再試");
        }
    }

    private static final class SheetHandler extends DefaultHandler {

        private final List<RawRow> rows = new ArrayList<>();
        private final ReadOnlySharedStringsTable strings;
        private final StylesTable styles;
        private final boolean date1904;
        private final int maxRows;
        private final StringBuilder text = new StringBuilder();
        private RawRow row;
        private int rowNumber;
        private int column = -1;
        private String type;
        private String style;
        private boolean reading;
        private boolean phonetic;

        SheetHandler(ReadOnlySharedStringsTable strings, StylesTable styles, boolean date1904, int maxRows) {
            this.strings = strings;
            this.styles = styles;
            this.date1904 = date1904;
            this.maxRows = maxRows;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes a) {
            switch (localName) {
                case "row" -> {
                    rowNumber = a.getValue("r") == null ? rowNumber + 1 : Integer.parseInt(a.getValue("r"));
                    row = new RawRow(rowNumber, new TreeMap<>(), new ArrayList<>());
                    column = -1;
                }
                case "c" -> {
                    column = a.getValue("r") == null ? column + 1 : new CellReference(a.getValue("r")).getCol();
                    type = a.getValue("t");
                    style = a.getValue("s");
                    text.setLength(0);
                }
                case "rPh" -> phonetic = true;
                case "v", "t" -> reading = !phonetic;
                default -> { }
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (reading) {
                text.append(ch, start, length);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            switch (localName) {
                case "v", "t" -> reading = false;
                case "rPh" -> phonetic = false;
                case "c" -> {
                    String value = value();
                    if (!value.isEmpty()) {
                        row.cells().put(column, value);
                        if ("e".equals(type)) {
                            row.errors().add(column);
                        }
                    }
                }
                case "row" -> {
                    if (!row.cells().isEmpty()) {
                        if (rows.size() >= maxRows) {
                            throw ApiException.invalid("file", "too_many_rows", "單檔最多 %,d 列，請分成多個檔案".formatted(maxRows - 1));
                        }
                        rows.add(row);
                    }
                }
                default -> { }
            }
        }

        private String value() {
            String raw = text.toString().strip();
            if (raw.isEmpty()) {
                return "";
            }
            if ("s".equals(type)) {
                return strings.getItemAt(Integer.parseInt(raw)).getString().strip();
            }
            if (type != null && !"n".equals(type)) {
                return raw;
            }
            BigDecimal number = new BigDecimal(raw);
            if (style != null) {
                XSSFCellStyle format = styles.getStyleAt(Integer.parseInt(style));
                if (format != null && DateUtil.isADateFormat(format.getDataFormat(), format.getDataFormatString())
                        && DateUtil.isValidExcelDate(number.doubleValue())) {
                    return DateUtil.getLocalDateTime(number.doubleValue(), date1904).toLocalDate().toString();
                }
            }
            BigDecimal rounded = number.round(PRECISION).stripTrailingZeros();
            return rounded.precision() - rounded.scale() > 100 ? raw : rounded.toPlainString();
        }
    }
}
