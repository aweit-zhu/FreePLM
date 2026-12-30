package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.part.MasterDataMapper.Category;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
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

/** 分類與計量單位。清單供所有人選用與篩選，維護需要設定權限。 */
@RestController
@RequestMapping("/api")
class MasterDataController {

    private static final String MANAGE = "hasAuthority('setting.master_data')";
    private static final String CATEGORY_CODE = "\\s*[A-Za-z0-9]{1,10}\\s*";
    private static final String CATEGORY_MESSAGE = "代碼為 1～10 個英數字";
    private static final String UOM_CODE = "\\s*\\S{1,10}\\s*";
    private static final String UOM_MESSAGE = "代碼為 1～10 個字元，不可包含空白";

    record CreateCategory(Long parentId,
            @NotBlank @Pattern(regexp = CATEGORY_CODE, message = CATEGORY_MESSAGE) String code,
            @NotBlank @Size(max = 100) String name) {
    }

    record UpdateCategory(Long parentId,
            @NotBlank @Pattern(regexp = CATEGORY_CODE, message = CATEGORY_MESSAGE) String code,
            @NotBlank @Size(max = 100) String name, @NotNull Boolean active, @NotNull Integer version) {
    }

    record CreateUom(@NotBlank @Pattern(regexp = UOM_CODE, message = UOM_MESSAGE) String code,
            @NotBlank @Size(max = 50) String name, @NotNull @Min(0) @Max(6) Integer decimalPlaces) {
    }

    record UpdateUom(@NotBlank @Pattern(regexp = UOM_CODE, message = UOM_MESSAGE) String code,
            @NotBlank @Size(max = 50) String name, @NotNull @Min(0) @Max(6) Integer decimalPlaces,
            @NotNull Boolean active, @NotNull Integer version) {
    }

    private final MasterDataService service;

    MasterDataController(MasterDataService service) {
        this.service = service;
    }

    @GetMapping("/part-categories")
    List<Category> categories() {
        return service.categories();
    }

    @PostMapping("/settings/part-categories")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    Category createCategory(@Valid @RequestBody CreateCategory r, @AuthenticationPrincipal CurrentUser me) {
        return service.createCategory(r.parentId(), r.code(), r.name(), me.id());
    }

    @PutMapping("/settings/part-categories/{id}")
    @PreAuthorize(MANAGE)
    Category updateCategory(@PathVariable long id, @Valid @RequestBody UpdateCategory r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateCategory(id, r.parentId(), r.code(), r.name(), r.active(), r.version(), me.id());
    }

    @DeleteMapping("/settings/part-categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(MANAGE)
    void deleteCategory(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.deleteCategory(id, version, me.id());
    }

    @GetMapping("/uoms")
    List<Uom> uoms() {
        return service.uoms();
    }

    @PostMapping("/settings/uoms")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    Uom createUom(@Valid @RequestBody CreateUom r, @AuthenticationPrincipal CurrentUser me) {
        return service.createUom(r.code(), r.name(), r.decimalPlaces(), me.id());
    }

    @PutMapping("/settings/uoms/{id}")
    @PreAuthorize(MANAGE)
    Uom updateUom(@PathVariable long id, @Valid @RequestBody UpdateUom r, @AuthenticationPrincipal CurrentUser me) {
        return service.updateUom(id, r.code(), r.name(), r.decimalPlaces(), r.active(), r.version(), me.id());
    }

    @DeleteMapping("/settings/uoms/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(MANAGE)
    void deleteUom(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.deleteUom(id, version, me.id());
    }
}
