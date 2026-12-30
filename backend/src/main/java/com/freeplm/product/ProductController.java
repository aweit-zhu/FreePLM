package com.freeplm.product;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.NoNullElements;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.product.ProductMapper.Product;
import com.freeplm.product.ProductService.ProductDetail;
import com.freeplm.product.ProductService.ProjectDetail;
import com.freeplm.product.ProductService.ProjectView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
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

/** 編輯權限依團隊判斷，由 {@link ProductService} 檢查；檢視開放給所有登入者。 */
@RestController
@RequestMapping("/api")
class ProductController {

    private static final String CODE = "\\s*[A-Za-z0-9][A-Za-z0-9._-]{0,39}\\s*";
    private static final String CODE_MESSAGE = "代碼為 1～40 個英數字、點、底線或連字號，並以英數字開頭";

    record CreateProduct(@NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 200) String name, @Size(max = 5000) String description, @NotNull Long managerId) {
    }

    /** phaseId 可以省略，填入不同階段時會被拒絕。 */
    record UpdateProduct(@NotBlank @Size(max = 200) String name, @Size(max = 5000) String description, Long phaseId,
            @NotNull Integer version) {
    }

    record CreateProject(@NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 200) String name, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
            @NotNull @NoNullElements Set<Long> productIds, @NotNull Long managerId) {
    }

    record UpdateProject(@NotBlank @Size(max = 200) String name, @NotNull LocalDate startDate,
            @NotNull LocalDate endDate, @NotNull @NoNullElements Set<Long> productIds, Long phaseId,
            @NotNull Integer version) {
    }

    record ChangeRunState(@NotNull RunState state, @NotBlank @Size(max = 500) String reason) {
    }

    private final ProductService service;

    ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping("/products")
    PageResult<Product> products(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String phase, @Valid PageQuery page) {
        return service.findProducts(keyword, phase, page);
    }

    @GetMapping("/products/{id}")
    ProductDetail product(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.getProduct(id, me);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('product.manage')")
    ProductDetail createProduct(@Valid @RequestBody CreateProduct r, @AuthenticationPrincipal CurrentUser me) {
        return service.createProduct(r.code(), r.name(), r.description(), r.managerId(), me);
    }

    @PutMapping("/products/{id}")
    ProductDetail updateProduct(@PathVariable long id, @Valid @RequestBody UpdateProduct r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateProduct(id, r.name(), r.description(), r.phaseId(), r.version(), me);
    }

    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('product.manage')")
    void deleteProduct(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.deleteProduct(id, version, me);
    }

    @GetMapping("/projects")
    PageResult<ProjectView> projects(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String phase, @Valid PageQuery page) {
        return service.findProjects(keyword, phase, page);
    }

    @GetMapping("/projects/{id}")
    ProjectDetail project(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.getProject(id, me);
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('product.manage')")
    ProjectDetail createProject(@Valid @RequestBody CreateProject r, @AuthenticationPrincipal CurrentUser me) {
        return service.createProject(r.code(), r.name(), r.startDate(), r.endDate(), r.productIds(), r.managerId(), me);
    }

    @PutMapping("/projects/{id}")
    ProjectDetail updateProject(@PathVariable long id, @Valid @RequestBody UpdateProject r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateProject(id, r.name(), r.startDate(), r.endDate(), r.productIds(), r.phaseId(), r.version(),
                me);
    }

    /** 暫停（PAUSED）、恢復（ACTIVE）或取消（CANCELLED）專案。 */
    @PostMapping("/projects/{id}/run-state")
    ProjectDetail changeRunState(@PathVariable long id, @Valid @RequestBody ChangeRunState r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.changeRunState(id, r.state(), r.reason(), me);
    }
}
