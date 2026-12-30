package com.freeplm.change;

import com.freeplm.access.CurrentUser;
import com.freeplm.change.AdoptionMapper.PendingRow;
import com.freeplm.change.AdoptionService.AdoptionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** BOM 採用確認。assigneeId 為原本的確認人，由代理人處理時與登入者不同。 */
@RestController
@RequestMapping("/api")
class AdoptionController {

    /** 不同意時必須填寫 comment。 */
    record Decide(@NotNull Long assigneeId, @NotNull Boolean agree, @Size(max = 2000) String comment) {
    }

    record Reassign(@NotNull Long assigneeId, @NotNull Long userId, @NotBlank @Size(max = 500) String reason) {
    }

    private final AdoptionService service;

    AdoptionController(AdoptionService service) {
        this.service = service;
    }

    @GetMapping("/adoptions")
    List<PendingRow> inbox(@AuthenticationPrincipal CurrentUser me) {
        return service.inbox(me);
    }

    @GetMapping("/forms/{formId}/adoption")
    AdoptionView view(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        return service.view(formId, me);
    }

    @PostMapping("/forms/{formId}/adoption/decide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@PathVariable long formId, @Valid @RequestBody Decide r, @AuthenticationPrincipal CurrentUser me) {
        service.decide(formId, r.assigneeId(), r.agree(), r.comment(), me);
    }

    @PostMapping("/forms/{formId}/adoption/reassign")
    @PreAuthorize("hasAuthority('setting.workflow')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reassign(@PathVariable long formId, @Valid @RequestBody Reassign r, @AuthenticationPrincipal CurrentUser me) {
        service.reassign(formId, r.assigneeId(), r.userId(), r.reason(), me);
    }
}
