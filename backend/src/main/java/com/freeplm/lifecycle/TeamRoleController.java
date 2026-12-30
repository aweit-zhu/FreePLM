package com.freeplm.lifecycle;

import com.freeplm.access.CurrentUser;
import com.freeplm.lifecycle.TeamRoleService.RoleInput;
import com.freeplm.lifecycle.TeamRoleService.RoleSetting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 團隊角色的設定。 */
@RestController
@RequestMapping("/api/settings/team-roles")
@PreAuthorize("hasAuthority('setting.lifecycle')")
class TeamRoleController {

    record CreateRole(@NotBlank @Size(max = 50) String label, @NotNull Boolean canEdit, @NotNull Boolean canManage) {
    }

    record UpdateRole(@NotBlank @Size(max = 50) String label, @NotNull Boolean canEdit, @NotNull Boolean canManage,
            @NotNull Boolean active, @NotNull Integer version) {
    }

    private final TeamRoleService service;

    TeamRoleController(TeamRoleService service) {
        this.service = service;
    }

    @GetMapping
    List<RoleSetting> roles() {
        return service.roles();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RoleSetting create(@Valid @RequestBody CreateRole r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(new RoleInput(r.label(), r.canEdit(), r.canManage()), me.id());
    }

    @PutMapping("/{id}")
    RoleSetting update(@PathVariable long id, @Valid @RequestBody UpdateRole r, @AuthenticationPrincipal CurrentUser me) {
        return service.update(id, new RoleInput(r.label(), r.canEdit(), r.canManage()), r.active(), r.version(), me.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.delete(id, version, me.id());
    }
}
