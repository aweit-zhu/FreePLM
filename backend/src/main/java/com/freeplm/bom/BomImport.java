package com.freeplm.bom;

import com.freeplm.access.CurrentUser;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.bom.BomData.Line;
import com.freeplm.bom.BomData.Substitute;
import com.freeplm.bom.BomService.BomInput;
import com.freeplm.bom.BomService.LineInput;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.Texts;
import com.freeplm.excel.Column;
import com.freeplm.excel.ExcelWriter;
import com.freeplm.excel.ImportBatches;
import com.freeplm.excel.ImportBatches.Type;
import com.freeplm.excel.ImportFile;
import com.freeplm.excel.ImportFile.Row;
import com.freeplm.excel.ImportPreview;
import com.freeplm.excel.Issue;
import com.freeplm.version.Comparison;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Status;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.node.JsonNodeFactory;

/** 單階 BOM 的 Excel 匯入：以檔案內容取代工作副本的明細與替代料，入庫後才會寫入 BOM。 */
@Service
class BomImport {

    /** comparison 為與目前明細的差異，檔案有錯誤時為 null；version 為工作副本的版本，確認時帶回。 */
    record BomPreview(ImportPreview file, Comparison comparison, int version) {
    }

    private static final String LINE_NO = "lineNo";
    private static final String KIND = "kind";
    private static final String NUMBER = "partNumber";
    private static final String QUANTITY = "quantity";
    private static final String REFERENCE = "referenceDesignator";
    private static final String REMARK = "remark";
    private static final String ATTRIBUTE = "attributes.";
    private static final String MAIN = "主料";
    private static final String SUBSTITUTE = "替代料";
    private static final Pattern FIELD = Pattern.compile("lines\\[(\\d+)](?:\\.substitutes\\[(\\d+)])?\\.(.+)");
    private static final Map<String, String> LABELS = Map.of(LINE_NO, "項次", "partId", "料號", QUANTITY, "用量");

    /** 檔案中的一個主料，以及使用相同項次的替代料。 */
    private record MainLine(Row row, int lineNo, long partId, List<SubstituteLine> substitutes) {
    }

    private record SubstituteLine(Row row, long partId) {
    }

    private final BomMapper mapper;
    private final BomService boms;
    private final BomVersionData data;
    private final VersionService versions;
    private final AttributeService attributes;
    private final ImportBatches batches;

    BomImport(BomMapper mapper, BomService boms, BomVersionData data, VersionService versions, AttributeService attributes,
            ImportBatches batches) {
        this.mapper = mapper;
        this.boms = boms;
        this.data = data;
        this.versions = versions;
        this.attributes = attributes;
        this.batches = batches;
    }

    private List<Column> columns() {
        List<Column> columns = new ArrayList<>(List.of(
                Column.of(LINE_NO, "項次", true, "大於 0 的整數，主料不可重複。替代料填寫所屬主料的項次。", "10"),
                Column.of(KIND, "類型", false, "主料或替代料，空白時為主料。同一主料的替代料依檔案中的順序決定優先順序。", MAIN, MAIN, SUBSTITUTE),
                Column.of(NUMBER, "料號", true, "已建立的料號。須符合零件歸屬的規則，也不能造成循環。", "R-0001"),
                Column.of(QUANTITY, "用量", true, "大於 0，小數位數須符合該零件的單位。", "2"),
                Column.of(REFERENCE, "位號", false, "只有主料可以填寫。數量與用量不同時會提醒。", "R1, R2"),
                Column.of(REMARK, "備註", false, "只有主料可以填寫，最多 1,000 個字。", "")));
        attributes.active(AttributeTarget.BOM_LINE).forEach(a -> columns.add(new Column(ATTRIBUTE + a.id(), "屬性：" + a.label(), false,
                a.dataType().label() + (a.options().isEmpty() ? "" : "，可以填寫：" + String.join("、", a.options()))
                        + "。只有主料可以填寫。檔案有這個欄位時，空白代表清除內容。", a.options().isEmpty() ? "" : a.options().get(0), a.options())));
        return columns;
    }

    @Transactional(readOnly = true)
    public void template(HttpServletResponse response) throws IOException {
        ExcelWriter.template("BOM", columns(), List.of(), response);
    }

    /** 只檢查並保存檔案，不變更工作副本。 */
    @Transactional
    public BomPreview preview(long bomId, MultipartFile upload, CurrentUser me) {
        long revisionId = latest(bomId);
        Status checkout = versions.status(VersionKind.BOM, revisionId, me);
        if (!checkout.mine()) {
            throw ApiException.conflict("not_checked_out", checkout.denied() != null ? checkout.denied() : "請先將 BOM 出庫，再匯入明細");
        }
        ImportFile file = batches.read(upload, columns());
        BomData current = data.parse(checkout.workingCopy());
        BomData merged = check(revisionId, file, current);
        ImportPreview preview = batches.save(Type.BOM, revisionId, upload, file, me.id());
        return new BomPreview(preview, !preview.errors().isEmpty() ? null
                : Comparison.of(data.describe(checkout.workingCopy()), data.describe(data.toJson(merged))), checkout.version());
    }

    /** 以相同的檔案重新檢查後寫入工作副本。預檢後修改過工作副本時拒絕，避免蓋掉沒有比對過的內容。 */
    @Transactional
    public int confirm(long bomId, long batchId, int version, CurrentUser me) {
        long revisionId = latest(bomId);
        int saved = versions.save(VersionKind.BOM, revisionId, version, me, current -> {
            ImportFile file = batches.claim(batchId, Type.BOM, revisionId, columns(), me.id());
            BomData merged = check(revisionId, file, data.parse(current));
            ImportBatches.requireUnchanged(file);
            return data.toJson(merged);
        });
        batches.finish(batchId);
        return saved;
    }

    private long latest(long bomId) {
        if (mapper.findBom(bomId, BusinessDate.today()) == null) {
            throw ApiException.notFound("BOM");
        }
        return mapper.findRevisions(bomId, BusinessDate.today()).get(0).id();
    }

    // ---- 檢查 ----

    /** 問題加入 file.issues()；沒有錯誤時，回傳值為匯入後的內容。 */
    private BomData check(long revisionId, ImportFile file, BomData current) {
        List<Issue> issues = file.issues();
        Map<String, Long> parts = parts(file.rows());
        Map<Integer, MainLine> byLineNo = new HashMap<>();
        List<MainLine> mains = new ArrayList<>();
        List<Row> substitutes = new ArrayList<>();
        Map<Integer, Boolean> known = new HashMap<>();
        for (Row r : file.rows()) {
            String kind = r.get(KIND);
            if (!kind.isEmpty() && !kind.equals(MAIN) && !kind.equals(SUBSTITUTE)) {
                issues.add(Issue.error(r.number(), "類型", "請填寫「主料」或「替代料」"));
            }
            Integer lineNo = lineNo(r, issues);
            Long partId = parts.get(Texts.code(r.get(NUMBER)));
            if (partId == null && !r.get(NUMBER).isEmpty()) {
                issues.add(Issue.error(r.number(), "料號", "沒有料號為「" + r.get(NUMBER) + "」的零件"));
            }
            if (kind.equals(SUBSTITUTE)) {
                requireBlank(r, issues);
                substitutes.add(r);
                continue;
            }
            length(r, REFERENCE, "位號", 5000, issues);
            length(r, REMARK, "備註", 1000, issues);
            known.put(lineNo, true);
            if (partId != null) {
                // 項次錯誤時仍檢查零件，暫時以不會重複的負數代替
                MainLine main = new MainLine(r, lineNo == null ? -r.number() : lineNo, partId, new ArrayList<>());
                mains.add(main);
                byLineNo.putIfAbsent(main.lineNo(), main);
            }
        }
        List<Row> orphans = new ArrayList<>();
        for (Row r : substitutes) {
            Integer lineNo = lineNo(r, null);
            MainLine main = byLineNo.get(lineNo);
            Long partId = parts.get(Texts.code(r.get(NUMBER)));
            if (main != null && partId != null) {
                main.substitutes().add(new SubstituteLine(r, partId));
                continue;
            }
            if (lineNo != null && !known.containsKey(lineNo)) {
                issues.add(Issue.error(r.number(), "項次", "檔案中沒有項次為 " + lineNo + " 的主料"));
            }
            if (partId != null) {
                orphans.add(r);
            }
        }
        mains.sort(Comparator.comparingInt(MainLine::lineNo));
        // 主料有錯誤的替代料另外檢查，一次列出所有問題
        orphans.forEach(r -> checkLines(revisionId, List.of(new MainLine(r, 1, parts.get(Texts.code(r.get(NUMBER))), List.of())), file, current));
        BomData merged = checkLines(revisionId, mains, file, current);
        for (MainLine m : mains) {
            int count = ReferenceDesignators.count(m.row().get(REFERENCE));
            BigDecimal quantity = quantity(m.row(), null);
            if (count > 0 && quantity != null && quantity.compareTo(BigDecimal.valueOf(count)) != 0) {
                issues.add(Issue.warning(m.row().number(), "位號", "位號有 " + count + " 個，但用量為 " + quantity.toPlainString()));
            }
        }
        return merged;
    }

    private BomData checkLines(long revisionId, List<MainLine> mains, ImportFile file, BomData current) {
        List<FieldError> errors = new ArrayList<>();
        BomData merged = boms.merge(new BomInput(current.description(), current.baseQuantity(), null,
                mains.stream().map(m -> toInput(m, file)).toList()), current, errors);
        errors.addAll(data.findProblems(revisionId, merged));
        errors.forEach(e -> file.issues().add(toIssue(e, mains)));
        checkOtherCycles(revisionId, merged, new ArrayList<>(mains), errors, file.issues());
        return merged;
    }

    /** 一次檢查只會找到一個造成循環的零件，因此移除後再檢查，直到沒有循環。 */
    private void checkOtherCycles(long revisionId, BomData content, List<MainLine> mains, List<FieldError> errors, List<Issue> issues) {
        List<Line> lines = new ArrayList<>(content.lines());
        FieldError cycle = cycle(errors);
        while (cycle != null) {
            Matcher m = FIELD.matcher(cycle.field());
            if (!m.matches()) {
                return;
            }
            int index = Integer.parseInt(m.group(1));
            if (m.group(2) == null) {
                lines.remove(index);
                mains.remove(index);
            } else {
                int position = Integer.parseInt(m.group(2));
                Line line = lines.get(index);
                List<Substitute> rest = new ArrayList<>(line.substitutes());
                rest.remove(position);
                lines.set(index, new Line(line.lineNo(), line.partId(), line.quantity(), line.referenceDesignator(), line.attributes(),
                        line.remark(), rest));
                MainLine main = mains.get(index);
                List<SubstituteLine> kept = new ArrayList<>(main.substitutes());
                kept.remove(position);
                mains.set(index, new MainLine(main.row(), main.lineNo(), main.partId(), kept));
            }
            cycle = cycle(data.findProblems(revisionId, new BomData(content.description(), content.baseQuantity(),
                    JsonNodeFactory.instance.objectNode(), lines)));
            if (cycle != null) {
                issues.add(toIssue(cycle, mains));
            }
        }
    }

    private static FieldError cycle(List<FieldError> errors) {
        return errors.stream().filter(e -> e.code().equals("bom_cycle")).findFirst().orElse(null);
    }

    /** 錯誤的欄位以 lines[順序] 表示，轉換為 Excel 的列號與欄名。 */
    private Issue toIssue(FieldError e, List<MainLine> mains) {
        Matcher m = FIELD.matcher(e.field());
        if (!m.matches()) {
            throw new IllegalStateException("無法對應的錯誤欄位：" + e.field());
        }
        MainLine main = mains.get(Integer.parseInt(m.group(1)));
        Row row = m.group(2) == null ? main.row() : main.substitutes().get(Integer.parseInt(m.group(2))).row();
        String key = m.group(3);
        String label = key.startsWith(ATTRIBUTE) ? columns().stream().filter(c -> c.key().equals(key)).map(Column::label).findFirst()
                .orElse("屬性") : LABELS.get(key);
        return Issue.error(row.number(), label, e.message());
    }

    private Map<String, Long> parts(Collection<Row> rows) {
        List<String> numbers = rows.stream().map(r -> Texts.code(r.get(NUMBER))).filter(n -> !n.isEmpty()).distinct().toList();
        return numbers.isEmpty() ? Map.of() : mapper.findPartNumbers(numbers).stream()
                .collect(Collectors.toMap(p -> p.partNumber(), p -> p.id()));
    }

    private LineInput toInput(MainLine m, ImportFile file) {
        Map<Long, String> values = new LinkedHashMap<>();
        columns().stream().map(Column::key).filter(k -> k.startsWith(ATTRIBUTE) && file.has(k))
                .forEach(k -> values.put(Long.valueOf(k.substring(ATTRIBUTE.length())), m.row().get(k)));
        return new LineInput(m.lineNo(), m.partId(), checkable(m.row(), file.issues()), m.row().get(REFERENCE), values,
                m.row().get(REMARK), m.substitutes().stream().map(s -> new Substitute(s.partId(), checkable(s.row(), file.issues()))).toList());
    }

    /** 用量錯誤時以 1 代替，讓其他檢查可以繼續。 */
    private static BigDecimal checkable(Row r, List<Issue> issues) {
        BigDecimal quantity = quantity(r, issues);
        return quantity == null ? BigDecimal.ONE : quantity;
    }

    private static BigDecimal quantity(Row r, List<Issue> issues) {
        String text = r.get(QUANTITY).replace(",", "");
        try {
            if (!text.isEmpty()) {
                BigDecimal n = new BigDecimal(text).stripTrailingZeros();
                if (n.scale() <= 6 && n.precision() - n.scale() <= 12) {
                    return n;
                }
                add(issues, r, "用量", "最多 12 位整數與 6 位小數");
            }
        } catch (NumberFormatException e) {
            add(issues, r, "用量", "「" + r.get(QUANTITY) + "」不是數字");
        }
        return null;
    }

    private static Integer lineNo(Row r, List<Issue> issues) {
        String text = r.get(LINE_NO);
        if (text.matches("[0-9]{1,9}") && Integer.parseInt(text) > 0) {
            return Integer.valueOf(text);
        }
        if (!text.isEmpty()) {
            add(issues, r, "項次", "須為大於 0 的整數");
        }
        return null;
    }

    private static void add(List<Issue> issues, Row r, String field, String message) {
        if (issues != null) {
            issues.add(Issue.error(r.number(), field, message));
        }
    }

    private static void length(Row r, String key, String label, int max, List<Issue> issues) {
        if (r.get(key).length() > max) {
            issues.add(Issue.error(r.number(), label, "最多 %,d 個字".formatted(max)));
        }
    }

    private void requireBlank(Row r, List<Issue> issues) {
        columns().stream().filter(c -> c.key().equals(REFERENCE) || c.key().equals(REMARK) || c.key().startsWith(ATTRIBUTE))
                .filter(c -> !r.get(c.key()).isEmpty())
                .forEach(c -> issues.add(Issue.error(r.number(), c.label(), "只有主料可以填寫")));
    }
}
