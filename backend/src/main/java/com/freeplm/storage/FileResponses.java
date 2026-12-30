package com.freeplm.storage;

import com.freeplm.storage.StoredFiles.Content;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** 將檔案寫入回應。不支援部分下載，因此一次下載只有一筆稽核紀錄。 */
public final class FileResponses {

    private FileResponses() {
    }

    /** @param preview 在瀏覽器顯示；否則以附件形式下載 */
    public static void write(Content file, boolean preview, HttpServletResponse response) throws IOException {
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
