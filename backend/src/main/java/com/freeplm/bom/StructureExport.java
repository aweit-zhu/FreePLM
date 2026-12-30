package com.freeplm.bom;

import com.freeplm.bom.StructureMapper.ExpandRow;
import com.freeplm.common.BusinessDate;
import com.freeplm.excel.ExcelWriter;
import com.freeplm.excel.ExcelWriter.Heading;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** 多階 BOM 展開結果的匯出檔。 */
final class StructureExport {

    private static final List<Heading> HEADINGS = List.of(new Heading("階層", 8), new Heading("項次", 8), new Heading("料號", 24),
            new Heading("名稱", 30), new Heading("零件版次", 12), new Heading("BOM 版次", 12), new Heading("基準數量", 10),
            new Heading("用量", 10), new Heading("累計用量", 12), new Heading("單位", 8), new Heading("位號", 24),
            new Heading("替代料", 34), new Heading("備註", 24));

    private StructureExport() {
    }

    static void write(List<ExpandRow> rows, LocalDate date, boolean working, HttpServletResponse response) throws IOException {
        LocalDate day = date == null || working ? BusinessDate.today() : date;
        List<String> notes = List.of("零件：" + rows.get(0).partNumber() + " " + rows.get(0).name(),
                "展開模式：" + (working ? "工作版，優先採用最後入庫的草稿" : "依日期，採用該日期的現行版次"), "展開日期：" + day);
        ExcelWriter.export(rows.get(0).partNumber() + " 多階 BOM", notes, HEADINGS, rows.stream().map(StructureExport::cells).toList(),
                response);
    }

    private static List<?> cells(ExpandRow r) {
        String version = r.partVersion() == null ? "無有效版次" : r.partVersion() + (r.partReleased() ? "" : "（未發行）");
        return Arrays.asList(r.level(), r.lineNo(), r.partNumber() + (r.obsolete() ? "（已停用）" : ""), r.name(), version,
                r.bomVersion() == null ? null : r.bomVersion() + (r.bomReleased() ? "" : "（未發行）"), r.baseQuantity(), r.quantity(),
                r.totalQuantity(), r.uomCode(), r.referenceDesignator(), substitutes(r.substitutes()), r.remark());
    }

    private static String substitutes(JsonNode substitutes) {
        List<String> texts = new ArrayList<>();
        if (substitutes != null) {
            substitutes.forEach(s -> texts.add((texts.size() + 1) + ". " + s.path("partNumber").asString() + " × "
                    + s.path("quantity").decimalValue().toPlainString()));
        }
        return String.join("；", texts);
    }
}
