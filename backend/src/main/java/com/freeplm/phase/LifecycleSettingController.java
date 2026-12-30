package com.freeplm.phase;

import com.freeplm.access.CurrentUser;
import com.freeplm.lifecycle.TeamSubject.Kind;
import com.freeplm.phase.LifecycleSettingService.LifecycleView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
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
import org.springframework.web.bind.annotation.RestController;

/** 生命週期設定。kind 為 PRODUCT 或 PROJECT。 */
@RestController
@RequestMapping("/api/settings/lifecycles")
@PreAuthorize("hasAuthority('setting.lifecycle')")
class LifecycleSettingController {

    record SaveDraft(@NotNull @Valid LifecycleConfig config, @NotNull Integer version) {
    }

    record Publish(@NotNull Integer version) {
    }

    private final LifecycleSettingService service;

    LifecycleSettingController(LifecycleSettingService service) {
        this.service = service;
    }

    @GetMapping
    List<LifecycleView> settings() {
        return service.settings();
    }

    @PutMapping("/{kind}/draft")
    LifecycleView saveDraft(@PathVariable Kind kind, @Valid @RequestBody SaveDraft r, @AuthenticationPrincipal CurrentUser me) {
        return service.saveDraft(kind, r.config(), r.version(), me.id());
    }

    @DeleteMapping("/{kind}/draft")
    LifecycleView discardDraft(@PathVariable Kind kind, @RequestParam int version) {
        return service.discardDraft(kind, version);
    }

    @PostMapping("/{kind}/publish")
    LifecycleView publish(@PathVariable Kind kind, @Valid @RequestBody Publish r, @AuthenticationPrincipal CurrentUser me) {
        return service.publish(kind, r.version(), me.id());
    }
}
