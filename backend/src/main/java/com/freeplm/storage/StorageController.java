package com.freeplm.storage;

import com.freeplm.access.CurrentUser;
import com.freeplm.storage.StorageLocationService.Locations;
import com.freeplm.storage.StorageMapper.LocationStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
@RequestMapping("/api/settings/storage-locations")
@PreAuthorize("hasAuthority('setting.storage')")
class StorageController {

    record CreateLocation(@NotBlank @Size(max = 100) String name, @NotBlank String path,
            @NotNull @Min(1) @Max(100) Integer warnPercent) {
    }

    record UpdateLocation(@NotBlank @Size(max = 100) String name, @NotNull LocationStatus status,
            @NotNull @Min(1) @Max(100) Integer warnPercent, @NotNull Integer version) {
    }

    private final StorageLocationService service;

    StorageController(StorageLocationService service) {
        this.service = service;
    }

    @GetMapping
    Locations locations() {
        return service.find();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@Valid @RequestBody CreateLocation r, @AuthenticationPrincipal CurrentUser me) {
        service.create(r.name(), r.path(), r.warnPercent(), me.id());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@PathVariable long id, @Valid @RequestBody UpdateLocation r, @AuthenticationPrincipal CurrentUser me) {
        service.update(id, r.name(), r.status(), r.warnPercent(), r.version(), me.id());
    }

    @PostMapping("/{id}/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void makeCurrent(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        service.makeCurrent(id, me.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        service.delete(id, version, me.id());
    }
}
