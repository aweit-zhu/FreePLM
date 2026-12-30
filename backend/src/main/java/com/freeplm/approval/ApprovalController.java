package com.freeplm.approval;

import com.freeplm.access.CurrentUser;
import com.freeplm.approval.ApprovalEngine.Decision;
import com.freeplm.approval.ApprovalQueries.ApprovalView;
import com.freeplm.approval.ApprovalQueries.Inbox;
import com.freeplm.approval.DelegationService.Delegations;
import com.freeplm.common.ApiException;
import com.freeplm.integration.ProgramClient;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.Signatures;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 送簽、簽核、改派、程式關卡異常處理、代理設定與外部程式的回呼。 */
@RestController
@RequestMapping("/api")
class ApprovalController {

    private static final String ADMIN = "hasAuthority('setting.workflow')";

    /** 退回與否決必須填寫 comment。 */
    record Decide(@NotNull Decision decision, @Size(max = 2000) String comment) {
    }

    record Reassign(@NotNull Long userId, @NotBlank @Size(max = 500) String reason) {
    }

    record Resolve(@NotNull ProgramResult result, @NotBlank @Size(max = 500) String reason) {
    }

    record CreateDelegation(@NotNull Long delegateId, @NotNull LocalDate startDate, @NotNull LocalDate endDate) {
    }

    private final ApprovalEngine engine;
    private final ApprovalQueries queries;
    private final DelegationService delegations;
    private final ProgramCalls calls;

    ApprovalController(ApprovalEngine engine, ApprovalQueries queries, DelegationService delegations, ProgramCalls calls) {
        this.engine = engine;
        this.queries = queries;
        this.delegations = delegations;
        this.calls = calls;
    }

    @GetMapping("/approvals")
    Inbox inbox(@AuthenticationPrincipal CurrentUser me) {
        return queries.inbox(me);
    }

    @GetMapping("/forms/{id}/approval")
    ApprovalView approval(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return queries.view(id, me);
    }

    @PostMapping("/forms/{id}/submit")
    ApprovalView submit(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        engine.submit(id, me);
        return queries.view(id, me);
    }

    @PostMapping("/forms/{id}/withdraw")
    ApprovalView withdraw(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        engine.withdraw(id, me);
        return queries.view(id, me);
    }

    @PostMapping("/approval-tasks/{id}/decide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@PathVariable long id, @Valid @RequestBody Decide r, @AuthenticationPrincipal CurrentUser me) {
        engine.decide(id, r.decision(), r.comment(), me);
    }

    @PostMapping("/approval-tasks/{id}/reassign")
    @PreAuthorize(ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reassign(@PathVariable long id, @Valid @RequestBody Reassign r, @AuthenticationPrincipal CurrentUser me) {
        engine.reassign(id, r.userId(), r.reason(), me);
    }

    /** 重新呼叫異常的程式關卡。 */
    @PostMapping("/approval-steps/{id}/retry")
    @PreAuthorize(ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retry(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        engine.retry(id, me);
    }

    /** 由人工判定異常的程式關卡。 */
    @PostMapping("/approval-steps/{id}/resolve")
    @PreAuthorize(ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resolve(@PathVariable long id, @Valid @RequestBody Resolve r, @AuthenticationPrincipal CurrentUser me) {
        engine.resolve(id, r.result(), r.reason(), me);
    }

    @GetMapping("/approval-delegations")
    Delegations delegations(@AuthenticationPrincipal CurrentUser me) {
        return delegations.find(me.id());
    }

    @PostMapping("/approval-delegations")
    @ResponseStatus(HttpStatus.CREATED)
    Delegations createDelegation(@Valid @RequestBody CreateDelegation r, @AuthenticationPrincipal CurrentUser me) {
        return delegations.create(me.id(), r.delegateId(), r.startDate(), r.endDate());
    }

    @DeleteMapping("/approval-delegations/{id}")
    Delegations deleteDelegation(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return delegations.delete(id, me.id());
    }

    /** 外部程式回傳結果。不需登入，以簽章驗證；簽章對象為未經處理的原始內容。 */
    @PostMapping("/program-callbacks/{callId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void callback(@PathVariable UUID callId, @RequestHeader(name = Signatures.TIMESTAMP, required = false) String timestamp,
            @RequestHeader(name = Signatures.SIGNATURE, required = false) String signature, HttpServletRequest request)
            throws IOException {
        byte[] body = request.getInputStream().readNBytes(ProgramClient.MAX_BODY + 1);
        if (body.length > ProgramClient.MAX_BODY) {
            throw ApiException.invalid(null, "too_large", "回傳的內容過大");
        }
        calls.callback(callId, timestamp, signature, body);
    }
}
