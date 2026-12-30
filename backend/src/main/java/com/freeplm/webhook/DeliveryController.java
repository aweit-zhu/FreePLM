package com.freeplm.webhook;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.webhook.DeliveryMapper.DeliveryFilter;
import com.freeplm.webhook.DeliveryMapper.DeliveryRow;
import com.freeplm.webhook.DeliveryService.DeliveryView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 外部呼叫的紀錄與重送。 */
@RestController
@RequestMapping("/api/settings/program-deliveries")
@PreAuthorize("hasAuthority('setting.program')")
class DeliveryController {

    record Resend(@NotBlank @Size(max = 500) String reason) {
    }

    private final DeliveryService service;

    DeliveryController(DeliveryService service) {
        this.service = service;
    }

    @GetMapping
    PageResult<DeliveryRow> search(DeliveryFilter filter, @Valid PageQuery page) {
        return service.search(filter, page);
    }

    @GetMapping("/{id}")
    DeliveryView get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/{id}/resend")
    DeliveryView resend(@PathVariable long id, @Valid @RequestBody Resend r, @AuthenticationPrincipal CurrentUser me) {
        return service.resend(id, r.reason(), me.id());
    }
}
