package com.freeplm.integration;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.NoNullElements;
import com.freeplm.integration.ProgramService.EndpointInput;
import com.freeplm.integration.ProgramService.EndpointView;
import com.freeplm.integration.ProgramService.ProgramSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 外部程式的登記。沒有刪除功能，不再使用時改為停用。 */
@RestController
@RequestMapping("/api/settings/programs")
@PreAuthorize("hasAuthority('setting.program')")
class ProgramController {

    /** secret 於修改時省略代表沿用；version 只用於修改。 */
    record SaveProgram(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String url,
            @Size(min = 16, max = 200) String secret, @NotNull @Min(1) @Max(60) Integer timeoutSeconds,
            @NotNull @Min(1) @Max(10) Integer maxAttempts, @NotNull @Size(max = 20) @NoNullElements @Valid List<ProgramOutput> outputs,
            @NotNull Boolean active, Integer version) {

        EndpointInput input() {
            return new EndpointInput(name, url, secret, timeoutSeconds, maxAttempts, outputs, active);
        }
    }

    private final ProgramService service;

    ProgramController(ProgramService service) {
        this.service = service;
    }

    @GetMapping
    ProgramSettings programs() {
        return service.settings();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    EndpointView create(@Valid @RequestBody SaveProgram r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.input(), me.id());
    }

    @PutMapping("/{id}")
    EndpointView update(@PathVariable long id, @Valid @RequestBody SaveProgram r, @AuthenticationPrincipal CurrentUser me) {
        return service.update(id, r.input(), r.version() == null ? 0 : r.version(), me.id());
    }
}
