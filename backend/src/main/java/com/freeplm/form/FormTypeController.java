package com.freeplm.form;

import com.freeplm.access.CurrentUser;
import com.freeplm.form.FormTypeService.FormTypeOptions;
import com.freeplm.form.FormTypeService.FormTypeSettings;
import com.freeplm.form.FormTypeService.FormTypeView;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 單據類型。內建與自訂的類型都沒有刪除功能，不再使用時改為停用。 */
@RestController
class FormTypeController {

    private static final String ADMIN = "hasAuthority('setting.form_type')";

    record CreateType(
            @NotBlank @Size(max = 20) @Pattern(regexp = "[A-Za-z][A-Za-z0-9]*", message = "須以英文開頭，只能使用英文與數字") String code,
            @NotBlank @Size(max = 100) String name) {
    }

    record SaveDraft(@NotNull @Valid FormConfig config, @NotNull Integer version) {
    }

    record Publish(@NotNull Integer version) {
    }

    record SetActive(@NotNull Boolean active, @NotNull Integer version) {
    }

    private final FormTypeService service;

    FormTypeController(FormTypeService service) {
        this.service = service;
    }

    @GetMapping("/api/form-types")
    List<FormTypeView> available(@AuthenticationPrincipal CurrentUser me) {
        return service.available(me);
    }

    @GetMapping("/api/settings/form-types")
    @PreAuthorize(ADMIN)
    List<FormTypeSettings> settings() {
        return service.settings();
    }

    /** 設定時可以選用的內建動作、團隊角色與外部程式。 */
    @GetMapping("/api/settings/form-types/options")
    @PreAuthorize(ADMIN)
    FormTypeOptions options() {
        return service.options();
    }

    @PostMapping("/api/settings/form-types")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(ADMIN)
    FormTypeSettings create(@Valid @RequestBody CreateType r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.code(), r.name(), me.id());
    }

    @PutMapping("/api/settings/form-types/{id}/draft")
    @PreAuthorize(ADMIN)
    FormTypeSettings saveDraft(@PathVariable long id, @Valid @RequestBody SaveDraft r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.saveDraft(id, r.config(), r.version(), me.id());
    }

    @DeleteMapping("/api/settings/form-types/{id}/draft")
    @PreAuthorize(ADMIN)
    FormTypeSettings discardDraft(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        return service.discardDraft(id, version, me.id());
    }

    @PostMapping("/api/settings/form-types/{id}/publish")
    @PreAuthorize(ADMIN)
    FormTypeSettings publish(@PathVariable long id, @Valid @RequestBody Publish r, @AuthenticationPrincipal CurrentUser me) {
        return service.publish(id, r.version(), me.id());
    }

    @PutMapping("/api/settings/form-types/{id}/active")
    @PreAuthorize(ADMIN)
    FormTypeSettings setActive(@PathVariable long id, @Valid @RequestBody SetActive r, @AuthenticationPrincipal CurrentUser me) {
        return service.setActive(id, r.active(), r.version(), me.id());
    }
}
