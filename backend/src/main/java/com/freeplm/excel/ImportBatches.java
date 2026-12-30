package com.freeplm.excel;

import com.freeplm.common.ApiException;
import com.freeplm.storage.StoredFiles;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 匯入批次：預檢時保存檔案與結果，確認時由各模組以相同的檔案重新檢查後寫入。 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ImportBatches {

    public enum Type {
        PART, BOM
    }

    record Batch(long id, Type type, Long targetRevisionId, long storedFileId, String status, long createdBy) {
    }

    @Mapper
    interface BatchMapper {
        @Select(affectData = true, value = """
                INSERT INTO import_batch (type, target_revision_id, stored_file_id, status, errors, created_by)
                VALUES (#{type}, #{revisionId,jdbcType=BIGINT}, #{fileId}, #{status}, #{errors}, #{actorId}) RETURNING id
                """)
        long insert(@Param("type") Type type, @Param("revisionId") Long revisionId, @Param("fileId") long fileId,
                @Param("status") String status, @Param("errors") JsonNode errors, @Param("actorId") long actorId);

        @Select("""
                SELECT id, type, target_revision_id, stored_file_id, status, created_by FROM import_batch
                WHERE id = #{id} FOR UPDATE
                """)
        Batch lock(@Param("id") long id);

        @Update("UPDATE import_batch SET status = 'IMPORTED', imported_at = now() WHERE id = #{id}")
        void finish(@Param("id") long id);
    }

    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final int LISTED = 5;

    private final BatchMapper mapper;
    private final StoredFiles files;
    private final JsonMapper json;

    ImportBatches(BatchMapper mapper, StoredFiles files, JsonMapper json) {
        this.mapper = mapper;
        this.files = files;
        this.json = json;
    }

    public ImportFile read(MultipartFile file, List<Column> columns) {
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw ApiException.invalid("file", "unsupported_type", "請選擇 .xlsx 檔。舊的 .xls 或 .csv 檔可以用 Excel 另存為 .xlsx");
        }
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.invalid("file", "file_too_large", "匯入檔最大 10 MB");
        }
        try (InputStream in = file.getInputStream()) {
            return ImportFile.read(in, columns);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 保存檔案與預檢結果。revisionId 只用於 BOM。 */
    public ImportPreview save(Type type, Long revisionId, MultipartFile upload, ImportFile file, long actorId) {
        var stored = files.upload(upload, actorId);
        List<Issue> errors = file.issues().stream().filter(Issue::blocking).toList();
        long id = mapper.insert(type, revisionId, stored.id(), errors.isEmpty() ? "VALID" : "INVALID", json.valueToTree(errors),
                actorId);
        return ImportPreview.of(id, stored.name(), file);
    }

    /** 取得自己預檢通過的檔案，同一批次只能匯入一次。呼叫者檢查並寫入後呼叫 {@link #finish}。 */
    public ImportFile claim(long id, Type type, Long revisionId, List<Column> columns, long actorId) {
        Batch b = mapper.lock(id);
        if (b == null || b.type() != type || b.createdBy() != actorId) {
            throw ApiException.notFound("預檢結果");
        }
        if (revisionId != null && !revisionId.equals(b.targetRevisionId())) {
            throw ApiException.conflict("target_changed", "預檢後 BOM 已經改版，請重新預檢");
        }
        if (b.status().equals("IMPORTED")) {
            throw ApiException.conflict("already_imported", "這個檔案已經匯入，不需要再次確認");
        }
        if (b.status().equals("INVALID")) {
            throw ApiException.conflict("import_invalid", "檔案有錯誤，修正後請重新預檢");
        }
        try (InputStream in = files.open(b.storedFileId()).stream()) {
            return ImportFile.read(in, columns);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 預檢後資料已變動而產生錯誤時，拒絕整批並指出各列。 */
    public static void requireUnchanged(ImportFile file) {
        List<Issue> errors = file.issues().stream().filter(Issue::blocking).sorted(Comparator.comparingInt(Issue::row)).toList();
        if (!errors.isEmpty()) {
            String listed = String.join("；", errors.stream().limit(LISTED).map(Issue::describe).toList());
            throw new ApiException(HttpStatus.CONFLICT, "data_changed", "預檢後資料已變動，沒有匯入任何內容。" + listed
                    + (errors.size() > LISTED ? "；另有 " + (errors.size() - LISTED) + " 個錯誤" : ""),
                    errors.stream().map(Issue::toFieldError).toList());
        }
    }

    public void finish(long id) {
        mapper.finish(id);
    }
}
