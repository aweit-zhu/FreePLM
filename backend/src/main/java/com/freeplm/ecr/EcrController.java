package com.freeplm.ecr;

import com.freeplm.access.CurrentUser;
import com.freeplm.ecr.EcrService.EcrView;
import com.freeplm.version.VersionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** ECR 的受影響項目與影響範圍。建立、編輯、附件與查詢使用單據共用的端點。 */
@RestController
@RequestMapping("/api/ecrs/{formId}")
class EcrController {

    /** id 為零件、BOM 或文件。 */
    record AddItem(@NotNull VersionKind kind, @NotNull Long id, @Size(max = 500) String note) {
    }

    record UpdateItem(@Size(max = 500) String note) {
    }

    private final EcrService service;

    EcrController(EcrService service) {
        this.service = service;
    }

    @GetMapping
    EcrView view(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        return service.view(formId, me);
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    EcrView add(@PathVariable long formId, @Valid @RequestBody AddItem r, @AuthenticationPrincipal CurrentUser me) {
        return service.addItem(formId, r.kind(), r.id(), r.note(), me);
    }

    @PutMapping("/items/{itemId}")
    EcrView update(@PathVariable long formId, @PathVariable long itemId, @Valid @RequestBody UpdateItem r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateNote(formId, itemId, r.note(), me);
    }

    @DeleteMapping("/items/{itemId}")
    EcrView remove(@PathVariable long formId, @PathVariable long itemId, @AuthenticationPrincipal CurrentUser me) {
        return service.removeItem(formId, itemId, me);
    }
}
