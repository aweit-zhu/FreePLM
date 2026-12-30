package com.freeplm.form;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.form.FormMapper.Comment;
import com.freeplm.form.FormMapper.FormFilter;
import com.freeplm.form.FormService.Attachment;
import com.freeplm.form.FormService.FormDetail;
import com.freeplm.form.FormService.FormInput;
import com.freeplm.form.FormService.FormListRow;
import com.freeplm.storage.FileResponses;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.Map;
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
import org.springframework.web.multipart.MultipartFile;

/** 所有單據共用的端點。檢視與留言開放給所有登入者，編輯只限申請人。 */
@RestController
@RequestMapping("/api/forms")
class FormController {

    /** productId 與 projectId 恰填一個。attributes 以屬性代碼為鍵，空白代表清除。 */
    record CreateForm(@NotNull Long typeId, @NotBlank @Size(max = 200) String title, Long productId, Long projectId,
            Map<String, String> attributes) {
    }

    record UpdateForm(@NotBlank @Size(max = 200) String title, Long productId, Long projectId, Map<String, String> attributes,
            @NotNull Integer version) {
    }

    record Reason(@NotBlank @Size(max = 500) String reason) {
    }

    record ChangeState(@NotBlank String state) {
    }

    record Transfer(@NotNull Long userId, @NotBlank @Size(max = 500) String reason) {
    }

    record NewComment(@NotBlank @Size(max = 2000) String body) {
    }

    private final FormService service;

    FormController(FormService service) {
        this.service = service;
    }

    @GetMapping
    PageResult<FormListRow> forms(FormFilter filter, @Valid PageQuery page) {
        return service.find(filter, page);
    }

    @GetMapping("/{id}")
    FormDetail form(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return service.get(id, me);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    FormDetail create(@Valid @RequestBody CreateForm r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.typeId(), new FormInput(r.title(), r.productId(), r.projectId(), r.attributes()), me);
    }

    @PutMapping("/{id}")
    FormDetail update(@PathVariable long id, @Valid @RequestBody UpdateForm r, @AuthenticationPrincipal CurrentUser me) {
        return service.update(id, new FormInput(r.title(), r.productId(), r.projectId(), r.attributes()), r.version(), me);
    }

    @PostMapping("/{id}/cancel")
    FormDetail cancel(@PathVariable long id, @Valid @RequestBody Reason r, @AuthenticationPrincipal CurrentUser me) {
        return service.cancel(id, r.reason(), me);
    }

    /** 設定為手動的狀態切換。 */
    @PostMapping("/{id}/state")
    FormDetail changeState(@PathVariable long id, @Valid @RequestBody ChangeState r, @AuthenticationPrincipal CurrentUser me) {
        return service.changeState(id, r.state(), me);
    }

    @PostMapping("/{id}/transfer")
    @PreAuthorize("hasAuthority('setting.workflow')")
    FormDetail transfer(@PathVariable long id, @Valid @RequestBody Transfer r, @AuthenticationPrincipal CurrentUser me) {
        return service.transfer(id, r.userId(), r.reason(), me);
    }

    @PostMapping("/{id}/attachments")
    List<Attachment> upload(@PathVariable long id, @RequestParam MultipartFile file,
            @RequestParam(required = false) String fieldKey, @AuthenticationPrincipal CurrentUser me) {
        return service.addAttachment(id, fieldKey, file, me);
    }

    @DeleteMapping("/{id}/attachments/{fileId}")
    List<Attachment> removeAttachment(@PathVariable long id, @PathVariable long fileId,
            @AuthenticationPrincipal CurrentUser me) {
        return service.removeAttachment(id, fileId, me);
    }

    @GetMapping("/{id}/attachments/{fileId}")
    void download(@PathVariable long id, @PathVariable long fileId, @RequestParam(defaultValue = "false") boolean preview,
            @AuthenticationPrincipal CurrentUser me, HttpServletResponse response) throws IOException {
        FileResponses.write(service.open(id, fileId, preview, me), preview, response);
    }

    @GetMapping("/{id}/comments")
    List<Comment> comments(@PathVariable long id) {
        return service.comments(id);
    }

    @PostMapping("/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    List<Comment> comment(@PathVariable long id, @Valid @RequestBody NewComment r, @AuthenticationPrincipal CurrentUser me) {
        return service.comment(id, r.body(), me);
    }
}
