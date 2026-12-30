package com.freeplm.ecn;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.ApiException;
import com.freeplm.ecn.EcnMapper.EcrRef;
import com.freeplm.ecn.EcnService.EcnView;
import com.freeplm.ecn.EcnService.TaskInput;
import com.freeplm.lifecycle.TeamSubject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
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

/** ECN 的來源 ECR、執行項目與結案。受影響項目使用 /api/changes 的端點。 */
@RestController
@RequestMapping("/api/ecns")
class EcnController {

    /** productId 與 projectId 恰填一個。 */
    record CreateEcn(@NotNull Long ecrId, @NotBlank @Size(max = 200) String title, Long productId, Long projectId,
            Map<String, String> attributes) {
    }

    record Created(long formId) {
    }

    record SaveTask(@NotBlank @Size(max = 500) String description, @NotNull Long assigneeId, @NotNull LocalDate dueDate) {

        TaskInput toInput() {
            return new TaskInput(description, assigneeId, dueDate);
        }
    }

    record Complete(@NotBlank @Size(max = 2000) String result) {
    }

    private final EcnService service;

    EcnController(EcnService service) {
        this.service = service;
    }

    /** 可以納入的 ECR。 */
    @GetMapping("/candidates")
    List<EcrRef> candidates(@RequestParam(required = false) String keyword) {
        return service.candidates(keyword);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@Valid @RequestBody CreateEcn r, @AuthenticationPrincipal CurrentUser me) {
        if ((r.productId() == null) == (r.projectId() == null)) {
            throw ApiException.invalid("team", "team_required", "請選擇一個負責的產品或專案");
        }
        return new Created(service.create(r.ecrId(), r.title(), new TeamSubject(r.productId(), r.projectId()), r.attributes(), me));
    }

    @GetMapping("/{formId}")
    EcnView view(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        return service.view(formId, me);
    }

    @PutMapping("/{formId}/ecrs/{ecrId}")
    EcnView include(@PathVariable long formId, @PathVariable long ecrId, @AuthenticationPrincipal CurrentUser me) {
        return service.include(formId, ecrId, me);
    }

    @DeleteMapping("/{formId}/ecrs/{ecrId}")
    EcnView exclude(@PathVariable long formId, @PathVariable long ecrId, @AuthenticationPrincipal CurrentUser me) {
        return service.exclude(formId, ecrId, me);
    }

    @PostMapping("/{formId}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    EcnView addTask(@PathVariable long formId, @Valid @RequestBody SaveTask r, @AuthenticationPrincipal CurrentUser me) {
        return service.addTask(formId, r.toInput(), me);
    }

    @PutMapping("/{formId}/tasks/{taskId}")
    EcnView updateTask(@PathVariable long formId, @PathVariable long taskId, @Valid @RequestBody SaveTask r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.updateTask(formId, taskId, r.toInput(), me);
    }

    @DeleteMapping("/{formId}/tasks/{taskId}")
    EcnView deleteTask(@PathVariable long formId, @PathVariable long taskId, @AuthenticationPrincipal CurrentUser me) {
        return service.deleteTask(formId, taskId, me);
    }

    @PostMapping("/{formId}/tasks/{taskId}/complete")
    EcnView completeTask(@PathVariable long formId, @PathVariable long taskId, @Valid @RequestBody Complete r,
            @AuthenticationPrincipal CurrentUser me) {
        return service.completeTask(formId, taskId, r.result(), me);
    }

    @PostMapping("/{formId}/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@PathVariable long formId, @AuthenticationPrincipal CurrentUser me) {
        service.close(formId, me);
    }
}
