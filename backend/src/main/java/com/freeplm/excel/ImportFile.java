package com.freeplm.excel;

import com.freeplm.excel.ExcelReader.RawRow;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 依標題對應欄位後的匯入檔。標題有問題時 rows 為空，只回報標題的問題。 */
public final class ImportFile {

    public static final int MAX_ROWS = 5000;
    private static final String HEADER = "標題";

    /** number 為 Excel 的列號。 */
    public record Row(int number, Map<String, String> cells) {

        /** 空白時為空字串。 */
        public String get(String key) {
            return cells.getOrDefault(key, "");
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();
    private final Set<String> present = new HashSet<>();

    private ImportFile() {
    }

    static ImportFile read(InputStream in, List<Column> columns) {
        ImportFile file = new ImportFile();
        List<RawRow> raw = ExcelReader.read(in, MAX_ROWS + 1);
        if (raw.isEmpty()) {
            file.issues.add(Issue.error(1, HEADER, "第一張工作表沒有內容，請使用範本填寫"));
            return file;
        }
        Map<Integer, Column> positions = file.header(raw.get(0), columns);
        if (file.issues.stream().anyMatch(Issue::blocking)) {
            return file;
        }
        if (raw.size() == 1) {
            file.issues.add(Issue.error(raw.get(0).number() + 1, HEADER, "標題之後沒有資料"));
        }
        for (RawRow r : raw.subList(1, raw.size())) {
            file.add(r, positions);
        }
        return file;
    }

    private Map<Integer, Column> header(RawRow header, List<Column> columns) {
        Map<String, Column> byLabel = new HashMap<>();
        columns.forEach(c -> byLabel.put(c.label(), c));
        Map<Integer, Column> positions = new LinkedHashMap<>();
        header.cells().forEach((position, text) -> {
            String label = text.replaceAll("\\s*[*＊]$", "");
            Column column = byLabel.get(label);
            if (column == null) {
                issues.add(Issue.warning(header.number(), label, "不認得這個欄位，內容不會匯入"));
            } else if (!present.add(column.key())) {
                issues.add(Issue.error(header.number(), label, "欄位重複"));
            } else {
                positions.put(position, column);
            }
        });
        columns.stream().filter(c -> c.required() && !present.contains(c.key())).forEach(
                c -> issues.add(Issue.error(header.number(), c.label(), "缺少這個欄位，請使用範本填寫，並保留第一列的標題")));
        return positions;
    }

    /** 不認得的欄位不影響匯入，因此只有這些欄位有內容的列視為空白。 */
    private void add(RawRow raw, Map<Integer, Column> positions) {
        Map<String, String> cells = new HashMap<>();
        positions.forEach((position, column) -> {
            String value = raw.cells().get(position);
            if (value != null) {
                cells.put(column.key(), value);
                if (raw.errors().contains(position)) {
                    issues.add(Issue.error(raw.number(), column.label(), "儲存格的公式有錯誤（" + value + "）"));
                }
            }
        });
        if (cells.isEmpty()) {
            return;
        }
        rows.add(new Row(raw.number(), cells));
        positions.values().stream().filter(c -> c.required() && !cells.containsKey(c.key()))
                .forEach(c -> issues.add(Issue.error(raw.number(), c.label(), "必須填寫")));
    }

    public List<Row> rows() {
        return rows;
    }

    /** 由檢查的程式繼續加入。 */
    public List<Issue> issues() {
        return issues;
    }

    public boolean has(String key) {
        return present.contains(key);
    }
}
