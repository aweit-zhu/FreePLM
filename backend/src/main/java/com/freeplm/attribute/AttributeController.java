package com.freeplm.attribute;

import com.freeplm.access.CurrentUser;
import com.freeplm.attribute.AttributeService.AttributeField;
import com.freeplm.attribute.AttributeService.AttributeInput;
import com.freeplm.attribute.AttributeService.AttributeView;
import com.freeplm.attribute.AttributeTarget.BuiltinField;
import com.freeplm.common.NoNullElements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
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

@RestController
@RequestMapping("/api")
class AttributeController {

    private static final String MANAGE = "hasAuthority('setting.attribute')";

    record CreateAttribute(@NotNull AttributeTarget target, @NotBlank @Size(max = 100) String label,
            @NotNull AttributeType dataType, @NoNullElements @Size(max = 200) List<String> options,
            @NotNull Boolean required, @NoNullElements Set<Long> categoryIds) {
    }

    record UpdateAttribute(@NotBlank @Size(max = 100) String label, @NotNull AttributeType dataType,
            @NoNullElements @Size(max = 200) List<String> options, @NotNull Boolean required,
            @NoNullElements Set<Long> categoryIds, @NotNull Boolean active, @NotNull Integer version) {
    }

    record Order(@NotNull AttributeTarget target, @NotNull @NoNullElements List<Long> ids) {
    }

    record Definitions(List<BuiltinField> builtin, List<AttributeView> attributes) {
    }

    private final AttributeService service;

    AttributeController(AttributeService service) {
        this.service = service;
    }

    /** 編輯畫面需要填寫的屬性。 */
    @GetMapping("/attributes")
    List<AttributeField> fields(@RequestParam AttributeTarget target, @RequestParam(required = false) Long categoryId) {
        return service.fields(target, categoryId, List.of());
    }

    @GetMapping("/settings/attributes")
    @PreAuthorize(MANAGE)
    Definitions definitions(@RequestParam AttributeTarget target) {
        return new Definitions(target.builtin(), service.definitions(target));
    }

    @PostMapping("/settings/attributes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    AttributeView create(@Valid @RequestBody CreateAttribute r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.target(),
                new AttributeInput(r.label(), r.dataType(), r.options(), r.required(), r.categoryIds()), me.id());
    }

    @PutMapping("/settings/attributes/{id}")
    @PreAuthorize(MANAGE)
    AttributeView update(@PathVariable long id, @Valid @RequestBody UpdateAttribute r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.update(id,
                new AttributeInput(r.label(), r.dataType(), r.options(), r.required(), r.categoryIds()), r.active(),
                r.version(), me.id());
    }

    @PutMapping("/settings/attributes/order")
    @PreAuthorize(MANAGE)
    List<AttributeView> reorder(@Valid @RequestBody Order r, @AuthenticationPrincipal CurrentUser me) {
        return service.reorder(r.target(), r.ids(), me.id());
    }

    @DeleteMapping("/settings/attributes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(MANAGE)
    void delete(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.delete(id, version, me.id());
    }
}
