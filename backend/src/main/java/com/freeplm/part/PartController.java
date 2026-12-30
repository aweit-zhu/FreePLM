package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.NoNullElements;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.excel.ExcelWriter;
import com.freeplm.excel.ExcelWriter.Heading;
import com.freeplm.excel.ImportPreview;
import com.freeplm.part.DuplicateMapper.Match;
import com.freeplm.part.DuplicateService.Content;
import com.freeplm.part.DuplicateService.DuplicateView;
import com.freeplm.part.PartImport.Imported;
import com.freeplm.part.PartMapper.PartFilter;
import com.freeplm.part.PartMapper.PartRow;
import com.freeplm.part.PartMapper.PartScope;
import com.freeplm.part.PartMapper.PartSource;
import com.freeplm.part.PartMapper.Revision;
import com.freeplm.part.PartService.PartContent;
import com.freeplm.part.PartService.PartDetail;
import com.freeplm.part.PartService.ProductItems;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 零件的編輯範圍由 {@link PartService} 依團隊檢查；檢視開放給所有登入者。 */
@RestController
@RequestMapping("/api")
class PartController {

    record CreatePart(
            @Pattern(regexp = "\\s*|\\s*[A-Za-z0-9][A-Za-z0-9._-]{0,39}\\s*",
                    message = "料號為 1～40 個英數字、點、底線或連字號，並以英數字開頭") String partNumber,
            @NotNull Long categoryId, @NotNull Long uomId, @NotNull PartScope scope,
            @NoNullElements Set<Long> productIds, @NotBlank @Size(max = 200) String name,
            @Size(max = 5000) String specification, @NotNull PartSource source, Map<Long, String> attributes) {
    }

    /** version 為工作副本的版本，下次儲存時帶回。 */
    record WorkingCopy(int version) {
    }

    record UpdatePart(@NotNull Long categoryId, @NotNull Long uomId, @NotNull PartScope scope,
            @NoNullElements Set<Long> productIds, @NotBlank @Size(max = 200) String name,
            @Size(max = 5000) String specification, @NotNull PartSource source, Map<Long, String> attributes,
            @NotNull Integer version) {
    }

    record ChangeScope(@NotNull PartScope scope, @NoNullElements Set<Long> productIds, @NotNull Integer version) {
    }

    record CheckDuplicates(Long partId, @NotNull Long categoryId, @NotBlank @Size(max = 200) String name,
            @Size(max = 5000) String specification) {
    }

    record Explain(@NotNull @NoNullElements Set<Long> partIds, @NotBlank @Size(max = 500) String reason) {
    }

    record Waive(@NotNull Long userId, @NotBlank @Size(max = 500) String reason) {
    }

    record AddItem(@NotNull Long partId) {
    }

    private static final Map<String, String> STATES = Map.of("DRAFT", "草稿", "IN_REVIEW", "審核中", "PENDING", "待生效",
            "CURRENT", "現行", "SUPERSEDED", "已被取代");
    private static final List<Heading> EXPORT = List.of(new Heading("料號", 20), new Heading("名稱", 30), new Heading("規格", 40),
            new Heading("分類", 16), new Heading("單位", 8), new Heading("來源", 8), new Heading("歸屬", 24),
            new Heading("最新版次", 10), new Heading("狀態", 12), new Heading("現行版次", 10), new Heading("出庫者", 14));

    private final PartService service;
    private final PartImport imports;

    PartController(PartService service, PartImport imports) {
        this.service = service;
        this.imports = imports;
    }

    @GetMapping("/parts")
    PageResult<PartRow> parts(PartFilter filter, @Valid PageQuery page) {
        return service.find(filter, page);
    }

    /** 內容與清單相同，並依畫面的條件篩選。 */
    @GetMapping("/parts/export")
    void export(PartFilter filter, HttpServletResponse response) throws IOException {
        List<List<String>> rows = service.findAll(filter).stream().map(p -> Arrays.asList(p.partNumber(), p.name(),
                p.specification(), p.categoryName(), p.uomCode(), p.source() == PartSource.MAKE ? "自製" : "外購",
                p.products() == null ? "共用" : p.products() + " 專用",
                p.state().released() ? p.rev() : p.rev() + "." + p.iterationNo(),
                p.obsolete() ? "已停用" : STATES.get(p.state().name()), p.currentRev(), p.checkedOutByName())).toList();
        ExcelWriter.export("零件清單", List.of("共 " + rows.size() + " 筆"), EXPORT, rows, response);
    }

    // ---- 匯入 ----

    @GetMapping("/parts/import/template")
    void importTemplate(HttpServletResponse response) throws IOException {
        imports.template(response);
    }

    @PostMapping("/parts/import")
    ImportPreview previewImport(@RequestParam MultipartFile file, @AuthenticationPrincipal CurrentUser me) {
        return imports.preview(file, me);
    }

    @PostMapping("/parts/import/{batchId}/confirm")
    Imported confirmImport(@PathVariable long batchId, @AuthenticationPrincipal CurrentUser me) {
        return imports.confirm(batchId, me);
    }

    @GetMapping("/parts/{id}")
    PartDetail part(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.get(id, me);
    }

    /** date 省略時為今天。 */
    @GetMapping("/parts/{id}/current-revision")
    Revision currentRevision(@PathVariable long id, @RequestParam(required = false) LocalDate date) {
        return service.currentRevision(id, date == null ? BusinessDate.today() : date);
    }

    @PostMapping("/parts")
    @ResponseStatus(HttpStatus.CREATED)
    PartDetail create(@Valid @RequestBody CreatePart r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.partNumber(), new PartContent(r.categoryId(), r.uomId(), r.scope(), r.productIds(),
                r.name(), r.specification(), r.source(), r.attributes()), me);
    }

    /** 儲存出庫中的修改，尚未入庫。 */
    @PutMapping("/parts/{id}/working-copy")
    WorkingCopy update(@PathVariable long id, @Valid @RequestBody UpdatePart r, @AuthenticationPrincipal CurrentUser me) {
        return new WorkingCopy(service.saveWorkingCopy(id, new PartContent(r.categoryId(), r.uomId(), r.scope(),
                r.productIds(), r.name(), r.specification(), r.source(), r.attributes()), r.version(), me));
    }

    @DeleteMapping("/parts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.delete(id, version, me);
    }

    @PutMapping("/parts/{id}/scope")
    @PreAuthorize("hasAuthority('part.change_scope')")
    PartDetail changeScope(@PathVariable long id, @Valid @RequestBody ChangeScope r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.changeScope(id, r.scope(), r.productIds() == null ? Set.of() : r.productIds(), r.version(), me);
    }

    // ---- 一料多號 ----

    @PostMapping("/parts/check-duplicates")
    List<Match> checkDuplicates(@Valid @RequestBody CheckDuplicates r) {
        return service.findDuplicates(
                new Content(r.partId(), r.categoryId(), r.name().strip(), Texts.orEmpty(r.specification())));
    }

    @GetMapping("/parts/{id}/duplicates")
    DuplicateView duplicates(@PathVariable long id) {
        return service.duplicates(id);
    }

    @PutMapping("/parts/{id}/duplicates/reason")
    DuplicateView explain(@PathVariable long id, @Valid @RequestBody Explain r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.explainDuplicates(id, r.partIds(), r.reason(), me);
    }

    @PostMapping("/parts/{id}/duplicates/waivers")
    @PreAuthorize("hasAuthority('part.waive_duplicate')")
    DuplicateView waive(@PathVariable long id, @Valid @RequestBody Waive r, @AuthenticationPrincipal CurrentUser me) {
        return service.waiveDuplicate(id, r.userId(), r.reason(), me);
    }

    // ---- 成品料號 ----

    @GetMapping("/products/{productId}/items")
    ProductItems items(@PathVariable long productId, @AuthenticationPrincipal CurrentUser me) {
        return service.items(productId, me);
    }

    @PostMapping("/products/{productId}/items")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('product.manage')")
    void addItem(@PathVariable long productId, @Valid @RequestBody AddItem r, @AuthenticationPrincipal CurrentUser me) {
        service.addItem(productId, r.partId(), me);
    }

    @DeleteMapping("/products/{productId}/items/{partId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('product.manage')")
    void removeItem(@PathVariable long productId, @PathVariable long partId, @AuthenticationPrincipal CurrentUser me) {
        service.removeItem(productId, partId, me);
    }
}
