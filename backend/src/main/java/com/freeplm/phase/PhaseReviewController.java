package com.freeplm.phase;

import com.freeplm.access.CurrentUser;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.phase.PhaseReviewService.ReviewView;
import com.freeplm.phase.PhaseReviewService.SubjectReview;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 階段審查。單據的編輯、送簽與取消使用單據共用的端點。 */
@RestController
@RequestMapping("/api/phase-reviews")
class PhaseReviewController {

    /** note 為退回前一階段的原因或未完成事項，可以在送簽前補上。 */
    record CreateReview(@NotNull Long targetPhaseId, @Size(max = 5000) String note) {
    }

    record Confirm(@Size(max = 500) String note) {
    }

    record Created(long formId) {
    }

    private final PhaseReviewService service;

    PhaseReviewController(PhaseReviewService service) {
        this.service = service;
    }

    @GetMapping("/subjects/{kind}/{id}")
    SubjectReview subject(@PathVariable TeamSubject.Kind kind, @PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.ofSubject(TeamSubject.of(kind, id), me);
    }

    @PostMapping("/subjects/{kind}/{id}")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@PathVariable TeamSubject.Kind kind, @PathVariable long id, @Valid @RequestBody CreateReview r,
            @AuthenticationPrincipal CurrentUser me) {
        return new Created(service.create(TeamSubject.of(kind, id), r.targetPhaseId(), r.note(), me));
    }

    @GetMapping("/{formId}")
    ReviewView view(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        return service.view(formId, me);
    }

    @PutMapping("/{formId}/checks/{itemId}")
    ReviewView confirm(@PathVariable long formId, @PathVariable long itemId, @Valid @RequestBody Confirm r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.confirm(formId, itemId, r.note(), me);
    }

    @DeleteMapping("/{formId}/checks/{itemId}")
    ReviewView unconfirm(@PathVariable long formId, @PathVariable long itemId, @AuthenticationPrincipal CurrentUser me) {
        return service.unconfirm(formId, itemId, me);
    }
}
