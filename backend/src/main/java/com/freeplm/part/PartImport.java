package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeService.AttributeChange;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.NumberSequence;
import com.freeplm.common.Texts;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.excel.Column;
import com.freeplm.excel.ExcelWriter;
import com.freeplm.excel.ExcelWriter.Codes;
import com.freeplm.excel.ImportBatches;
import com.freeplm.excel.ImportBatches.Type;
import com.freeplm.excel.ImportFile;
import com.freeplm.excel.ImportFile.Row;
import com.freeplm.excel.ImportPreview;
import com.freeplm.excel.Issue;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.part.DuplicateMapper.ImportMatch;
import com.freeplm.part.DuplicateMapper.ImportRow;
import com.freeplm.part.MasterDataMapper.Category;
import com.freeplm.part.PartMapper.NewPart;
import com.freeplm.part.PartMapper.PartScope;
import com.freeplm.part.PartMapper.PartSource;
import com.freeplm.part.PartMapper.ProductRef;
import com.freeplm.part.PartService.PartContent;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 零件的 Excel 匯入。規則與畫面建立零件相同，但一次檢查整個檔案並列出所有問題。 */
@Service
class PartImport {

    record Imported(int count) {
    }

    /** 通過檢查的一列。 */
    private record Checked(int row, String partNumber, PartContent content, JsonNode attributes) {
    }

    private static final String NUMBER = "partNumber";
    private static final String NAME = "name";
    private static final String SPECIFICATION = "specification";
    private static final String CATEGORY = "category";
    private static final String UOM = "uom";
    private static final String SOURCE = "source";
    private static final String SCOPE = "scope";
    private static final String PRODUCTS = "products";
    private static final String ATTRIBUTE = "attributes.";
    private static final Pattern PART_NUMBER = Pattern.compile("[A-Z0-9][A-Z0-9._-]{0,39}");
    private static final Map<String, PartSource> SOURCES = Map.of("自製", PartSource.MAKE, "外購", PartSource.BUY);
    private static final Map<String, PartScope> SCOPES = Map.of("共用", PartScope.COMMON, "產品專用", PartScope.DEDICATED);

    private final PartMapper mapper;
    private final MasterDataMapper masterDataMapper;
    private final MasterDataService masterData;
    private final DuplicateService duplicates;
    private final AttributeService attributes;
    private final EditScopePolicy policy;
    private final TransactionLock locks;
    private final ImportBatches batches;
    private final PartVersionData data;
    private final VersionService versions;
    private final NumberSequence numbers;
    private final AuditService audit;
    private final SearchIndex search;

    PartImport(PartMapper mapper, MasterDataMapper masterDataMapper, MasterDataService masterData,
            DuplicateService duplicates, AttributeService attributes, EditScopePolicy policy, TransactionLock locks,
            ImportBatches batches, PartVersionData data, VersionService versions, NumberSequence numbers, AuditService audit,
            SearchIndex search) {
        this.mapper = mapper;
        this.masterDataMapper = masterDataMapper;
        this.masterData = masterData;
        this.duplicates = duplicates;
        this.attributes = attributes;
        this.policy = policy;
        this.locks = locks;
        this.batches = batches;
        this.data = data;
        this.versions = versions;
        this.numbers = numbers;
        this.audit = audit;
        this.search = search;
    }

    private List<Column> columns() {
        List<Column> columns = new ArrayList<>(List.of(
                Column.of(NUMBER, "料號", false, "1～40 個英數字、點、底線或連字號，並以英數字開頭。空白時依分類自動編號。不能使用已有的料號。", "R-0001"),
                Column.of(NAME, "名稱", true, "最多 200 個字。", "貼片電阻"),
                Column.of(SPECIFICATION, "規格", false, "最多 5,000 個字。名稱、規格與分類都相同時視為同一個零件，不能重複建立。", "10K 1% 0603"),
                Column.of(CATEGORY, "分類代碼", true, "填寫「分類」工作表列出的代碼。", "RES"),
                Column.of(UOM, "單位代碼", true, "填寫「單位」工作表列出的代碼。", "PCS"),
                Column.of(SOURCE, "來源", true, "自製或外購。自製零件才能建立 BOM。", "外購", "自製", "外購"),
                Column.of(SCOPE, "歸屬", true, "共用零件任何產品都能使用；產品專用的零件只能用於指定的產品。", "共用", "共用", "產品專用"),
                Column.of(PRODUCTS, "適用產品代碼", false, "產品專用時必須填寫，多個產品以逗號分隔。你必須是其中一個產品團隊的可編輯成員。", "TC-100, LS-200")));
        attributes.active(AttributeTarget.PART).forEach(a -> columns.add(new Column(ATTRIBUTE + a.id(), "屬性：" + a.label(), false,
                a.dataType().label() + (a.options().isEmpty() ? "" : "，可以填寫：" + String.join("、", a.options()))
                        + (a.required() ? "。送簽前必須填寫" : "") + "。只能填寫適用於該分類的屬性。",
                switch (a.dataType()) {
                    case TEXT -> "";
                    case NUMBER -> "12.5";
                    case DATE -> "2027-01-31";
                    case SELECT -> a.options().get(0);
                }, a.options())));
        return columns;
    }

    @Transactional(readOnly = true)
    public void template(HttpServletResponse response) throws IOException {
        List<Codes> codes = List.of(
                new Codes("分類", masterDataMapper.findCategories().stream().filter(Category::active)
                        .map(c -> List.of(c.code(), c.name())).toList()),
                new Codes("單位", masterDataMapper.findUoms().stream().filter(Uom::active).map(u -> List.of(u.code(), u.name())).toList()),
                new Codes("產品", mapper.findAllProducts().stream().map(p -> List.of(p.code(), p.name())).toList()));
        ExcelWriter.template("零件", columns(), codes, response);
    }

    /** 只檢查並保存檔案，不變更工程資料。 */
    @Transactional
    public ImportPreview preview(MultipartFile upload, CurrentUser me) {
        policy.requireEdit(me, Permission.PART_EDIT, Set.of());
        ImportFile file = batches.read(upload, columns());
        check(file, true, me);
        return batches.save(Type.PART, null, upload, file, me.id());
    }

    /** 以相同的檔案重新檢查後，全部寫入或全部不寫入。 */
    @Transactional
    public Imported confirm(long batchId, CurrentUser me) {
        policy.requireEdit(me, Permission.PART_EDIT, Set.of());
        locks.exclusive(Scope.PART_IDENTITY);
        ImportFile file = batches.claim(batchId, Type.PART, null, columns(), me.id());
        List<Checked> checked = check(file, false, me);
        ImportBatches.requireUnchanged(file);
        Map<Long, Category> categories = checked.stream().map(p -> p.content().categoryId()).distinct().sorted()
                .collect(Collectors.toMap(Function.identity(), id -> masterData.categoryForPart(id, null)));
        insert(checked, categories, me);
        batches.finish(batchId);
        return new Imported(checked.size());
    }

    // ---- 寫入 ----

    /** 整批寫入。逐筆建立時，每筆都要重複查詢並取得鎖，5,000 筆會超過等待時間與鎖的上限。 */
    private void insert(List<Checked> parts, Map<Long, Category> categories, CurrentUser me) {
        Map<String, Checked> byNumber = assignNumbers(parts, categories);
        ArrayNode rows = JsonNodeFactory.instance.arrayNode();
        byNumber.forEach((number, p) -> rows.addObject().put("number", number).put("categoryId", p.content().categoryId())
                .put("uomId", p.content().uomId()).put("scope", p.content().scope().name()));
        Map<Long, PartData> contents = new LinkedHashMap<>();
        Map<Long, String> numbersById = new HashMap<>();
        ArrayNode revisions = JsonNodeFactory.instance.arrayNode();
        ArrayNode products = JsonNodeFactory.instance.arrayNode();
        for (NewPart created : mapper.insertParts(rows, me.id())) {
            Checked p = byNumber.get(created.partNumber());
            PartData content = p.content().toData(p.attributes());
            contents.put(created.id(), content);
            numbersById.put(created.id(), created.partNumber());
            revisions.addObject().put("partId", created.id()).put("name", content.name()).put("specification", content.specification())
                    .put("source", content.source().name()).set("attributes", content.attributes());
            content.productIds().forEach(id -> products.addObject().put("partId", created.id()).put("productId", id));
        }
        Map<Long, JsonNode> snapshots = new LinkedHashMap<>();
        mapper.insertFirstRevisions(revisions, me.id()).forEach(r -> snapshots.put(r.id(), data.toJson(contents.get(r.partId()))));
        mapper.insertProducts(products);
        versions.recordFirst(VersionKind.PART, snapshots, "匯入", me.id());

        Map<Long, String> uoms = masterDataMapper.findUoms().stream().collect(Collectors.toMap(Uom::id, Uom::code));
        Map<Long, String> productCodes = mapper.findAllProducts().stream().collect(Collectors.toMap(ProductRef::id, ProductRef::code));
        Map<AuditService.Target, Map<String, ?>> created = new LinkedHashMap<>();
        contents.forEach((id, c) -> created.put(new AuditService.Target(AuditSubject.PART, id, numbersById.get(id)),
                data.snapshot(numbersById.get(id), c, categories.get(c.categoryId()).name(), uoms.get(c.uomId()),
                        c.productIds().stream().map(productCodes::get).sorted().toList())));
        audit.recordCreated(me.id(), AuditSubject.PART, created);
        search.add(SearchKind.PART, contents.keySet());
    }

    /** 沒有填寫料號的列依檔案順序編號，並避開已使用與檔案中指定的料號。 */
    private Map<String, Checked> assignNumbers(List<Checked> parts, Map<Long, Category> categories) {
        Map<String, Checked> result = new LinkedHashMap<>();
        parts.stream().filter(p -> p.partNumber() != null).forEach(p -> result.put(p.partNumber(), p));
        Map<Long, List<Checked>> unnumbered = parts.stream().filter(p -> p.partNumber() == null)
                .collect(Collectors.groupingBy(p -> p.content().categoryId(), TreeMap::new, Collectors.toList()));
        unnumbered.forEach((categoryId, waiting) -> {
            Category category = categories.get(categoryId);
            Deque<Checked> queue = new ArrayDeque<>(waiting);
            while (!queue.isEmpty()) {
                int count = queue.size();
                long first = numbers.next(PartService.sequence(category), count);
                List<String> candidates = LongStream.range(first, first + count).mapToObj(n -> PartService.number(category, n)).toList();
                Set<String> taken = new HashSet<>(mapper.findExistingNumbers(candidates));
                candidates.stream().filter(n -> !taken.contains(n) && !result.containsKey(n)).toList()
                        .forEach(n -> result.put(n, queue.remove()));
            }
        });
        return result;
    }

    // ---- 檢查 ----

    /** 問題加入 file.issues()，回傳基本內容正確的各列。similar 為 false 時不列出相似零件的提醒。 */
    private List<Checked> check(ImportFile file, boolean similar, CurrentUser me) {
        List<Issue> issues = file.issues();
        Map<String, Category> categories = masterDataMapper.findCategories().stream().filter(Category::active)
                .collect(Collectors.toMap(c -> Texts.code(c.code()), Function.identity()));
        Map<String, Uom> uoms = masterDataMapper.findUoms().stream().filter(Uom::active)
                .collect(Collectors.toMap(u -> Texts.code(u.code()), Function.identity()));
        Map<String, Long> products = mapper.findAllProducts().stream()
                .collect(Collectors.toMap(p -> Texts.code(p.code()), ProductRef::id));
        Map<Set<Long>, String> denied = new HashMap<>();
        Map<Integer, PartContent> contents = new LinkedHashMap<>();
        for (Row r : file.rows()) {
            text(r, NAME, "名稱", 200, issues);
            text(r, SPECIFICATION, "規格", 5000, issues);
            Category category = lookup(r, CATEGORY, "分類代碼", categories, "沒有這個分類，或已停用", issues);
            Uom uom = lookup(r, UOM, "單位代碼", uoms, "沒有這個單位，或已停用", issues);
            PartSource source = lookup(r, SOURCE, "來源", SOURCES, "請填寫「自製」或「外購」", issues);
            PartScope scope = lookup(r, SCOPE, "歸屬", SCOPES, "請填寫「共用」或「產品專用」", issues);
            Set<Long> productIds = products(r, scope, products, issues);
            if (scope == PartScope.DEDICATED && !productIds.isEmpty()) {
                String problem = denied.computeIfAbsent(productIds,
                        ids -> Objects.requireNonNullElse(policy.denied(me, Permission.PART_EDIT, ids), ""));
                if (!problem.isEmpty()) {
                    issues.add(Issue.error(r.number(), "適用產品代碼", problem));
                }
            }
            if (category != null && uom != null && source != null && scope != null && !r.get(NAME).isEmpty()) {
                contents.put(r.number(), new PartContent(category.id(), uom.id(), scope, productIds, r.get(NAME),
                        r.get(SPECIFICATION), source, submitted(r)));
            }
        }
        checkNumbers(file.rows(), issues);
        checkDuplicates(contents, similar, issues);
        Map<Integer, JsonNode> values = checkAttributes(contents, issues);
        return file.rows().stream().filter(r -> contents.containsKey(r.number())).map(r -> new Checked(r.number(),
                r.get(NUMBER).isEmpty() ? null : Texts.code(r.get(NUMBER)), contents.get(r.number()), values.get(r.number()))).toList();
    }

    private static void text(Row r, String key, String label, int max, List<Issue> issues) {
        if (r.get(key).length() > max) {
            issues.add(Issue.error(r.number(), label, "最多 %,d 個字，目前有 %,d 個字".formatted(max, r.get(key).length())));
        }
    }

    /** 空白時由讀取檔案的程式回報必填。 */
    private static <T> T lookup(Row r, String key, String label, Map<String, T> values, String message, List<Issue> issues) {
        String text = r.get(key);
        T found = values.get(Texts.code(text));
        if (found == null && !text.isEmpty()) {
            issues.add(Issue.error(r.number(), label, "「" + text + "」：" + message));
        }
        return found;
    }

    private static Set<Long> products(Row r, PartScope scope, Map<String, Long> products, List<Issue> issues) {
        Set<Long> ids = new HashSet<>();
        for (String code : r.get(PRODUCTS).split("[,，、;；\\n]")) {
            if (!code.isBlank()) {
                Long id = products.get(Texts.code(code));
                if (id == null) {
                    issues.add(Issue.error(r.number(), "適用產品代碼", "沒有代碼為「" + code.strip() + "」的產品"));
                } else {
                    ids.add(id);
                }
            }
        }
        if (scope == PartScope.DEDICATED && r.get(PRODUCTS).isEmpty()) {
            issues.add(Issue.error(r.number(), "適用產品代碼", "產品專用的零件至少需要一個適用產品"));
        } else if (scope == PartScope.COMMON && !r.get(PRODUCTS).isEmpty()) {
            issues.add(Issue.error(r.number(), "適用產品代碼", "共用零件不能指定適用產品"));
        }
        return ids;
    }

    private static Map<Long, String> submitted(Row r) {
        return r.cells().entrySet().stream().filter(e -> e.getKey().startsWith(ATTRIBUTE))
                .collect(Collectors.toMap(e -> Long.valueOf(e.getKey().substring(ATTRIBUTE.length())), Map.Entry::getValue));
    }

    private void checkNumbers(List<Row> rows, List<Issue> issues) {
        Map<String, Integer> first = new HashMap<>();
        for (Row r : rows) {
            String number = Texts.code(r.get(NUMBER));
            if (number.isEmpty()) {
                continue;
            }
            if (!PART_NUMBER.matcher(number).matches()) {
                issues.add(Issue.error(r.number(), "料號", "料號為 1～40 個英數字、點、底線或連字號，並以英數字開頭"));
                continue;
            }
            Integer earlier = first.putIfAbsent(number, r.number());
            if (earlier != null) {
                issues.add(Issue.error(r.number(), "料號", "與第 " + earlier + " 列的料號 " + number + " 重複"));
            }
        }
        if (!first.isEmpty()) {
            mapper.findExistingNumbers(first.keySet()).forEach(
                    n -> issues.add(Issue.error(first.get(n), "料號", "料號 " + n + " 已被使用，匯入不會覆寫既有零件")));
        }
    }

    private void checkDuplicates(Map<Integer, PartContent> contents, boolean similar, List<Issue> issues) {
        List<ImportRow> rows = contents.entrySet().stream().map(e -> new ImportRow(e.getKey(), e.getValue().categoryId(),
                e.getValue().name(), e.getValue().specification())).toList();
        Map<Integer, List<ImportMatch>> matches = duplicates.findForImport(rows, similar).stream()
                .collect(Collectors.groupingBy(ImportMatch::row));
        matches.forEach((row, found) -> {
            List<String> exact = found.stream().filter(ImportMatch::exact).map(ImportMatch::other).distinct().toList();
            if (!exact.isEmpty()) {
                issues.add(Issue.error(row, "名稱", "與 " + String.join("、", exact) + " 完全相同，不能重複建立"));
                return;
            }
            issues.add(Issue.warning(row, "名稱", "與 " + String.join("、", found.stream().map(ImportMatch::other).distinct().toList())
                    + " 相似，匯入後須在送簽前填寫並存的理由"));
        });
    }

    private Map<Integer, JsonNode> checkAttributes(Map<Integer, PartContent> contents, List<Issue> issues) {
        Map<Integer, JsonNode> result = new HashMap<>();
        Map<Long, String> labels = attributes.active(AttributeTarget.PART).stream()
                .collect(Collectors.toMap(a -> a.id(), a -> "屬性：" + a.label()));
        Map<Long, List<Integer>> byCategory = contents.entrySet().stream()
                .collect(Collectors.groupingBy(e -> e.getValue().categoryId(), Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        byCategory.forEach((categoryId, rows) -> {
            List<FieldError> errors = new ArrayList<>();
            List<JsonNode> values = attributes.merge(AttributeTarget.PART, categoryId, rows.stream().map(n -> new AttributeChange(
                    n + ":", contents.get(n).attributes(), JsonNodeFactory.instance.objectNode())).toList(), errors);
            for (int i = 0; i < rows.size(); i++) {
                result.put(rows.get(i), values.get(i));
            }
            // 欄位的格式為「列號:attributes.屬性編號」
            errors.forEach(e -> issues.add(Issue.error(Integer.parseInt(e.field().substring(0, e.field().indexOf(':'))),
                    labels.get(Long.valueOf(e.field().substring(e.field().lastIndexOf('.') + 1))), e.message())));
        });
        return result;
    }
}
