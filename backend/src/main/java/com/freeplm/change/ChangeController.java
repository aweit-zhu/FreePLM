package com.freeplm.change;

import com.freeplm.access.CurrentUser;
import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.StockDisposition;
import com.freeplm.change.ChangeService.AddOptions;
import com.freeplm.change.ChangeService.ChangeView;
import com.freeplm.change.ChangeService.CheckoutOptions;
import com.freeplm.common.ApiException;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.version.VersionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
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

/** 發行類單據的受影響項目，以及已發行項目的出庫。內容的編輯使用各資料的端點。 */
@RestController
@RequestMapping("/api/changes")
class ChangeController {

    /** id 為零件、BOM 或文件；BOM 也可以改用 partId 指定上層零件，尚無 BOM 時會建立。 */
    record AddItem(@NotNull VersionKind kind, Long id, Long partId, @NotNull Action action) {
    }

    record UpdateItem(StockDisposition stockDisposition) {
    }

    /** productId 與 projectId 恰填一個。 */
    record Checkout(@NotBlank @Size(max = 200) String title, Long productId, Long projectId, Map<String, String> attributes) {
    }

    record Created(long formId) {
    }

    private final ChangeService service;

    ChangeController(ChangeService service) {
        this.service = service;
    }

    @GetMapping("/{formId}")
    ChangeView view(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        return service.view(formId, me);
    }

    @GetMapping("/{formId}/options")
    AddOptions options(@PathVariable long formId, @RequestParam VersionKind kind, @RequestParam(required = false) Long id,
            @RequestParam(required = false) Long partId, @AuthenticationPrincipal CurrentUser me) {
        return service.options(formId, kind, id, partId, me);
    }

    @PostMapping("/{formId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    ChangeView add(@PathVariable long formId, @Valid @RequestBody AddItem r, @AuthenticationPrincipal CurrentUser me) {
        return service.addItem(formId, r.kind(), r.id(), r.partId(), r.action(), me);
    }

    @PutMapping("/{formId}/items/{itemId}")
    ChangeView update(@PathVariable long formId, @PathVariable long itemId, @Valid @RequestBody UpdateItem r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateStock(formId, itemId, r.stockDisposition(), me);
    }

    @DeleteMapping("/{formId}/items/{itemId}")
    ChangeView remove(@PathVariable long formId, @PathVariable long itemId, @AuthenticationPrincipal CurrentUser me) {
        return service.removeItem(formId, itemId, me);
    }

    /** 這筆資料目前如何出庫。 */
    @GetMapping("/checkout/{kind}/{id}")
    CheckoutOptions checkoutOptions(@PathVariable VersionKind kind, @PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.checkoutOptions(kind, id, me);
    }

    /** 已發行的項目建立變更單據後出庫。 */
    @PostMapping("/checkout/{kind}/{id}")
    @ResponseStatus(HttpStatus.CREATED)
    Created checkout(@PathVariable VersionKind kind, @PathVariable long id, @Valid @RequestBody Checkout r,
            @AuthenticationPrincipal CurrentUser me) {
        if ((r.productId() == null) == (r.projectId() == null)) {
            throw ApiException.invalid("team", "team_required", "請選擇一個負責的產品或專案");
        }
        return new Created(service.checkout(kind, id, r.title(), new TeamSubject(r.productId(), r.projectId()), r.attributes(), me));
    }
}
