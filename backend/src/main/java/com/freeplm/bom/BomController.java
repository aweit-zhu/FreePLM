package com.freeplm.bom;

import com.freeplm.access.CurrentUser;
import com.freeplm.bom.BomData.Substitute;
import com.freeplm.bom.BomMapper.BomFilter;
import com.freeplm.bom.BomMapper.BomRow;
import com.freeplm.bom.BomService.BomDetail;
import com.freeplm.bom.BomService.BomInput;
import com.freeplm.bom.BomService.LineInput;
import com.freeplm.bom.BomService.SavedBom;
import com.freeplm.bom.StructureMapper.ExpandRow;
import com.freeplm.bom.StructureService.PartComparison;
import com.freeplm.bom.StructureService.WhereUsed;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 編輯範圍由服務依團隊檢查；檢視開放給所有登入者。出庫與入庫使用共用的端點。 */
@RestController
@RequestMapping("/api")
class BomController {

    /** baseQuantity 以小數接收，避免 1.5 被自動捨去為 1。明細的錯誤以依項次排序後的順序表示，送出前應先排序。 */
    record SaveBom(@Size(max = 500) String description,
            @NotNull @Min(value = 1, message = "基準數量須為大於 0 的整數")
            @Digits(integer = 9, fraction = 0, message = "基準數量須為 9 位數以內的整數") BigDecimal baseQuantity, Map<Long, String> attributes,
            @NotNull @Valid List<SaveLine> lines, @NotNull Integer version) {
    }

    record SaveLine(@NotNull @Min(value = 1, message = "項次須為大於 0 的整數") Integer lineNo, @NotNull Long partId,
            @NotNull(message = "請填寫用量") @Digits(integer = 12, fraction = 6, message = "用量最多 12 位整數與 6 位小數") BigDecimal quantity,
            @Size(max = 5000) String referenceDesignator, Map<Long, String> attributes, @Size(max = 1000) String remark,
            @Valid List<SaveSubstitute> substitutes) {

        LineInput toInput() {
            return new LineInput(lineNo, partId, quantity, referenceDesignator, attributes, remark,
                    substitutes == null ? List.of()
                            : substitutes.stream().map(s -> new Substitute(s.partId(), s.quantity())).toList());
        }
    }

    /** 依優先順序排列。 */
    record SaveSubstitute(@NotNull Long partId,
            @NotNull(message = "請填寫用量") @Digits(integer = 12, fraction = 6, message = "用量最多 12 位整數與 6 位小數") BigDecimal quantity) {
    }

    private final BomService service;
    private final StructureService structure;

    BomController(BomService service, StructureService structure) {
        this.service = service;
        this.structure = structure;
    }

    @GetMapping("/boms")
    PageResult<BomRow> boms(BomFilter filter, @Valid PageQuery page) {
        return service.find(filter, page);
    }

    @GetMapping("/boms/{id}")
    BomDetail bom(@PathVariable long id, @RequestParam(required = false) Long revisionId,
            @AuthenticationPrincipal CurrentUser me) {
        return service.get(id, revisionId, me);
    }

    @PostMapping("/parts/{partId}/bom")
    @ResponseStatus(HttpStatus.CREATED)
    BomDetail create(@PathVariable long partId, @AuthenticationPrincipal CurrentUser me) {
        return service.create(partId, me);
    }

    /** 儲存出庫中的修改，尚未入庫。 */
    @PutMapping("/boms/{id}/working-copy")
    SavedBom save(@PathVariable long id, @Valid @RequestBody SaveBom r, @AuthenticationPrincipal CurrentUser me) {
        return service.saveWorkingCopy(id, new BomInput(r.description(), r.baseQuantity().intValue(), r.attributes(),
                r.lines().stream().map(SaveLine::toInput).toList()), r.version(), me);
    }

    /** date 省略時為今天。 */
    @GetMapping("/parts/{partId}/structure")
    List<ExpandRow> expand(@PathVariable long partId, @RequestParam(required = false) LocalDate date,
            @RequestParam(defaultValue = "false") boolean working) {
        return structure.expand(partId, date, working);
    }

    @GetMapping("/parts/{partId}/where-used")
    WhereUsed whereUsed(@PathVariable long partId, @RequestParam(defaultValue = "false") boolean multi) {
        return structure.whereUsed(partId, multi);
    }

    @GetMapping("/parts/{partId}/compare")
    PartComparison compare(@PathVariable long partId, @RequestParam long left, @RequestParam long right) {
        return structure.compare(partId, left, right);
    }
}
