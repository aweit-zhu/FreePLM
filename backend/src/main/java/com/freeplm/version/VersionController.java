package com.freeplm.version;

import com.freeplm.access.CurrentUser;
import com.freeplm.version.VersionMapper.Iteration;
import com.freeplm.version.VersionService.CheckinResult;
import com.freeplm.version.VersionService.IterationComparison;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 零件、BOM 與文件共用的出庫與入庫。工作副本的格式各不相同，由各模組的端點儲存。 */
@RestController
@RequestMapping("/api/versions/{kind}")
class VersionController {

    record Checkin(@Size(max = 500) String note) {
    }

    record ForceCancel(@NotBlank @Size(max = 500) String reason) {
    }

    record Restore(@NotNull Long iterationId) {
    }

    private final VersionService service;

    VersionController(VersionService service) {
        this.service = service;
    }

    @PostMapping("/{revisionId}/checkout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void checkout(@PathVariable VersionKind kind, @PathVariable long revisionId, @AuthenticationPrincipal CurrentUser me) {
        service.checkout(kind, revisionId, me);
    }

    @PostMapping("/{revisionId}/checkin")
    CheckinResult checkin(@PathVariable VersionKind kind, @PathVariable long revisionId, @Valid @RequestBody Checkin r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.checkin(kind, revisionId, r.note(), me);
    }

    @PostMapping("/{revisionId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable VersionKind kind, @PathVariable long revisionId, @AuthenticationPrincipal CurrentUser me) {
        service.cancel(kind, revisionId, me);
    }

    @PostMapping("/{revisionId}/force-cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('checkout.force_cancel')")
    void forceCancel(@PathVariable VersionKind kind, @PathVariable long revisionId, @Valid @RequestBody ForceCancel r,
            @AuthenticationPrincipal CurrentUser me) {
        service.forceCancel(kind, revisionId, r.reason(), me);
    }

    @PostMapping("/{revisionId}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@PathVariable VersionKind kind, @PathVariable long revisionId, @Valid @RequestBody Restore r,
            @AuthenticationPrincipal CurrentUser me) {
        service.restore(kind, revisionId, r.iterationId(), me);
    }

    /** subjectId 為零件、BOM 或文件的編號，列出所有大版次的小版本。 */
    @GetMapping("/iterations")
    List<Iteration> iterations(@PathVariable VersionKind kind, @RequestParam long subjectId) {
        return service.iterations(kind, subjectId);
    }

    @GetMapping("/compare")
    IterationComparison compare(@PathVariable VersionKind kind, @RequestParam long left, @RequestParam long right) {
        return service.compare(kind, left, right);
    }
}
