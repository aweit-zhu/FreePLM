package com.freeplm.access;

import com.freeplm.access.AccessService.Deactivation;
import com.freeplm.access.AccessService.IssuedPassword;
import com.freeplm.access.AccessService.RoleView;
import com.freeplm.access.AccessService.UserView;
import com.freeplm.common.NoNullElements;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
@RequestMapping("/api/settings")
@PreAuthorize("hasAuthority('access.manage')")
class AccessController {

    record CreateUser(
            @NotBlank @Pattern(regexp = "\\s*[A-Za-z0-9._-]{2,50}\\s*", message = "帳號為 2～50 個英數字、點、底線或連字號") String username,
            @NotBlank @Size(max = 100) String displayName, @NotNull @NoNullElements Set<Long> roleIds) {
    }

    record UpdateUser(@NotBlank @Size(max = 100) String displayName, @NotNull @NoNullElements Set<Long> roleIds,
            @NotNull Integer version) {
    }

    record VersionOnly(@NotNull Integer version) {
    }

    record CreateRole(@NotBlank @Size(max = 50) String name, @NotNull @NoNullElements Set<String> permissions) {
    }

    record UpdateRole(@NotBlank @Size(max = 50) String name, @NotNull Boolean active,
            @NotNull @NoNullElements Set<String> permissions, @NotNull Integer version) {
    }

    record PermissionView(String code, String group, String label) {
    }

    private final AccessService service;

    AccessController(AccessService service) {
        this.service = service;
    }

    @GetMapping("/users")
    PageResult<UserView> users(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean active, @Valid PageQuery page) {
        return service.findUsers(keyword, active, page);
    }

    @GetMapping("/users/{id}")
    UserView user(@PathVariable long id) {
        return service.getUser(id);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    IssuedPassword createUser(@Valid @RequestBody CreateUser r, @AuthenticationPrincipal CurrentUser me) {
        return service.createUser(r.username(), r.displayName(), r.roleIds(), me.id());
    }

    @PutMapping("/users/{id}")
    UserView updateUser(@PathVariable long id, @Valid @RequestBody UpdateUser r, @AuthenticationPrincipal CurrentUser me) {
        return service.updateUser(id, r.displayName(), r.roleIds(), r.version(), me.id());
    }

    @PostMapping("/users/{id}/deactivate")
    Deactivation deactivate(@PathVariable long id, @Valid @RequestBody VersionOnly r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.deactivateUser(id, r.version(), me.id());
    }

    @PostMapping("/users/{id}/activate")
    UserView activate(@PathVariable long id, @Valid @RequestBody VersionOnly r, @AuthenticationPrincipal CurrentUser me) {
        return service.activateUser(id, r.version(), me.id());
    }

    @PostMapping("/users/{id}/reset-password")
    IssuedPassword resetPassword(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.resetPassword(id, me.id());
    }

    @GetMapping("/permissions")
    List<PermissionView> permissions() {
        return Arrays.stream(Permission.values()).map(p -> new PermissionView(p.code(), p.group(), p.label())).toList();
    }

    @GetMapping("/roles")
    List<RoleView> roles() {
        return service.findRoles();
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    RoleView createRole(@Valid @RequestBody CreateRole r, @AuthenticationPrincipal CurrentUser me) {
        return service.createRole(r.name(), r.permissions(), me.id());
    }

    @PutMapping("/roles/{id}")
    RoleView updateRole(@PathVariable long id, @Valid @RequestBody UpdateRole r, @AuthenticationPrincipal CurrentUser me) {
        return service.updateRole(id, r.name(), r.active(), r.permissions(), r.version(), me.id());
    }
}
