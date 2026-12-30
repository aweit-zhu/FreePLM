package com.freeplm.approval;

import com.freeplm.access.CurrentUser;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.FlowService.FlowView;
import com.freeplm.approval.FlowService.Options;
import com.freeplm.common.NoNullElements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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

/** 每種單據一套簽核流程。 */
@RestController
@RequestMapping("/api/settings/approval-flows")
@PreAuthorize("hasAuthority('setting.workflow')")
class FlowController {

    /** version 為草稿的版本，沒有草稿時為 0。 */
    record SaveDraft(@NotNull @Size(max = 30) @NoNullElements @Valid List<Step> steps, @NotNull Integer version) {
    }

    record Publish(@NotNull Integer version) {
    }

    private final FlowService service;

    FlowController(FlowService service) {
        this.service = service;
    }

    @GetMapping
    List<FlowView> flows() {
        return service.flows();
    }

    /** 可選用的團隊角色與程式。 */
    @GetMapping("/options")
    Options options() {
        return service.options();
    }

    @PutMapping("/{typeId}/draft")
    FlowView saveDraft(@PathVariable long typeId, @Valid @RequestBody SaveDraft r, @AuthenticationPrincipal CurrentUser me) {
        return service.saveDraft(typeId, r.steps(), r.version(), me.id());
    }

    @DeleteMapping("/{typeId}/draft")
    FlowView discardDraft(@PathVariable long typeId, @RequestParam int version) {
        return service.discardDraft(typeId, version);
    }

    @PostMapping("/{typeId}/publish")
    FlowView publish(@PathVariable long typeId, @Valid @RequestBody Publish r, @AuthenticationPrincipal CurrentUser me) {
        return service.publish(typeId, r.version(), me.id());
    }
}
