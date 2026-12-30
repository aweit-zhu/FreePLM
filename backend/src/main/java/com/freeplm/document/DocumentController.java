package com.freeplm.document;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.document.DocumentMapper.DocumentFilter;
import com.freeplm.document.DocumentMapper.DocumentRow;
import com.freeplm.document.DocumentMapper.PartDocument;
import com.freeplm.document.DocumentService.DocumentDetail;
import com.freeplm.document.DocumentService.SavedFiles;
import com.freeplm.storage.StoredFiles.Content;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

/** 編輯範圍由服務依團隊檢查；檢視與下載開放給所有登入者。出庫與入庫使用共用的端點。 */
@RestController
@RequestMapping("/api")
class DocumentController {

    record CreateDocument(@NotNull DocumentType type, @NotBlank @Size(max = 200) String name) {
    }

    record SaveDocument(@NotNull DocumentType type, @NotBlank @Size(max = 200) String name, Map<Long, String> attributes,
            @NotNull Integer version) {
    }

    /** version 為工作副本的版本，下次儲存時帶回。 */
    record WorkingCopy(int version) {
    }

    private final DocumentService service;

    DocumentController(DocumentService service) {
        this.service = service;
    }

    @GetMapping("/documents")
    PageResult<DocumentRow> documents(DocumentFilter filter, @Valid PageQuery page) {
        return service.find(filter, page);
    }

    @GetMapping("/documents/{id}")
    DocumentDetail document(@PathVariable long id, @RequestParam(required = false) Long revisionId,
            @AuthenticationPrincipal CurrentUser me) {
        return service.get(id, revisionId, me);
    }

    @GetMapping("/parts/{partId}/documents")
    List<PartDocument> ofPart(@PathVariable long partId) {
        return service.findByPart(partId);
    }

    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    DocumentDetail create(@Valid @RequestBody CreateDocument r, @AuthenticationPrincipal CurrentUser me) {
        return service.create(r.type(), r.name(), me);
    }

    /** 儲存出庫中的修改，尚未入庫。 */
    @PutMapping("/documents/{id}/working-copy")
    WorkingCopy save(@PathVariable long id, @Valid @RequestBody SaveDocument r, @AuthenticationPrincipal CurrentUser me) {
        return new WorkingCopy(service.saveWorkingCopy(id, r.type(), r.name(), r.attributes(), r.version(), me));
    }

    @PostMapping("/documents/{id}/files")
    SavedFiles upload(@PathVariable long id, @RequestParam MultipartFile file, @RequestParam int version,
            @AuthenticationPrincipal CurrentUser me) {
        return service.addFile(id, file, version, me);
    }

    @DeleteMapping("/documents/{id}/files/{fileId}")
    SavedFiles removeFile(@PathVariable long id, @PathVariable long fileId, @RequestParam int version,
            @AuthenticationPrincipal CurrentUser me) {
        return service.removeFile(id, fileId, version, me);
    }

    @PutMapping("/documents/{id}/parts/{partId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void linkPart(@PathVariable long id, @PathVariable long partId, @AuthenticationPrincipal CurrentUser me) {
        service.linkPart(id, partId, me);
    }

    @DeleteMapping("/documents/{id}/parts/{partId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlinkPart(@PathVariable long id, @PathVariable long partId, @AuthenticationPrincipal CurrentUser me) {
        service.unlinkPart(id, partId, me);
    }

    /** confirmed 代表使用者已知道這不是現行版次。不支援部分下載，因此一次下載只有一筆稽核紀錄。 */
    @GetMapping("/document-revisions/{revisionId}/files/{fileId}")
    void download(@PathVariable long revisionId, @PathVariable long fileId,
            @RequestParam(defaultValue = "false") boolean preview, @RequestParam(defaultValue = "false") boolean confirmed,
            @AuthenticationPrincipal CurrentUser me, HttpServletResponse response) throws IOException {
        Content file = service.open(revisionId, fileId, preview, confirmed, me);
        try (InputStream in = file.stream()) {
            response.setContentType(file.previewable() ? file.contentType() : MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setContentLengthLong(file.size());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    (preview ? ContentDisposition.inline() : ContentDisposition.attachment())
                            .filename(file.name(), StandardCharsets.UTF_8).build().toString());
            in.transferTo(response.getOutputStream());
        }
    }
}
