package com.freeplm.storage;

import com.freeplm.common.ApiException;
import com.freeplm.storage.StorageMapper.FileRow;
import com.freeplm.storage.StorageMapper.Location;
import com.freeplm.storage.StorageMapper.LocationStatus;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/** 檔案的上傳與讀取，供文件與單據附件使用。存取權限由呼叫的模組檢查。 */
@Service
public class StoredFiles {

    /** available 為 false 代表所在的儲存位置目前無法使用。 */
    public record StoredFile(long id, String name, long size, String sha256, boolean previewable, boolean available,
            Instant createdAt, String createdByName) {
    }

    /** 使用後須關閉 stream。 */
    public record Content(String name, String contentType, boolean previewable, long size, InputStream stream) {
    }

    private static final Logger log = LoggerFactory.getLogger(StoredFiles.class);
    private static final int MAX_NAME = 255;

    private final StorageMapper mapper;
    private final FileStorage storage;
    private final StorageMonitor monitor;

    StoredFiles(StorageMapper mapper, FileStorage storage, StorageMonitor monitor) {
        this.mapper = mapper;
        this.storage = storage;
        this.monitor = monitor;
    }

    /** 存到目前的存放處。交易回復時一併移除實體檔案。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public StoredFile upload(MultipartFile file, long actorId) {
        String name = fileName(file.getOriginalFilename());
        FileType type = FileType.of(name);
        if (file.isEmpty()) {
            throw ApiException.invalid("file", "empty_file", "「" + name + "」是空的檔案");
        }
        if (file.getSize() > FileType.MAX_BYTES) {
            throw tooLarge();
        }
        Location location = mapper.findCurrent();
        if (location == null) {
            throw unavailable("尚未設定新檔案的存放處，請通知系統管理員");
        }
        UUID key = UUID.randomUUID();
        String sha256;
        try (InputStream in = file.getInputStream()) {
            sha256 = storage.save(location.path(), key, in, file.getSize(), type);
        } catch (IOException e) {
            log.error("無法寫入儲存位置「{}」", location.name(), e);
            throw unavailable("目前無法存放檔案，請稍後再試或通知系統管理員");
        }
        removeOnRollback(location, key);
        long id = mapper.insertFile(location.id(), key, name, type.contentType(), file.getSize(), sha256, actorId);
        monitor.check(location);
        return find(List.of(id)).get(0);
    }

    /** 依 ids 的順序回傳。 */
    @Transactional(readOnly = true)
    public List<StoredFile> find(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, FileRow> rows = mapper.findFiles(ids).stream().collect(Collectors.toMap(FileRow::id, Function.identity()));
        Map<String, Boolean> available = new HashMap<>();
        return ids.stream().map(rows::get).filter(Objects::nonNull)
                .map(f -> new StoredFile(f.id(), f.name(), f.size(), f.sha256(), FileType.previewable(f.contentType()),
                        f.locationStatus() != LocationStatus.DISABLED
                                && available.computeIfAbsent(f.locationPath(), storage::available),
                        f.createdAt(), f.createdByName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Content open(long id) {
        FileRow f = mapper.findFiles(List.of(id)).stream().findFirst().orElseThrow(() -> ApiException.notFound("檔案"));
        if (f.locationStatus() == LocationStatus.DISABLED || !storage.available(f.locationPath())) {
            throw unavailable("儲存位置「" + f.locationName() + "」目前無法使用，檔案暫時不能下載");
        }
        try {
            return new Content(f.name(), f.contentType(), FileType.previewable(f.contentType()), f.size(),
                    storage.open(f.locationPath(), f.storageKey()));
        } catch (IOException e) {
            log.error("無法讀取檔案 {}（{}）", f.id(), f.storageKey(), e);
            throw unavailable("無法讀取「" + f.name() + "」，請通知系統管理員");
        }
    }

    public static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "檔案過大，單檔上限為 50 MB", List.of());
    }

    private static ApiException unavailable(String message) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "storage_unavailable", message, List.of());
    }

    private void removeOnRollback(Location location, UUID key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                // 結果不明時保留檔案，避免刪除資料庫已引用的內容
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    storage.delete(location.path(), key);
                } catch (IOException e) {
                    log.warn("無法移除未使用的檔案 {}", key, e);
                }
            }
        });
    }

    /** 只保留檔名，去除路徑與控制字元。 */
    private static String fileName(String original) {
        String name = Normalizer.normalize(original == null ? "" : original, Normalizer.Form.NFC)
                .replaceAll("^.*[/\\\\]", "").replaceAll("[\\p{Cntrl}\\u202A-\\u202E\\u2066-\\u2069]", "").strip();
        if (name.isEmpty()) {
            throw ApiException.invalid("file", "invalid_name", "檔案沒有名稱");
        }
        if (name.length() > MAX_NAME) {
            throw ApiException.invalid("file", "invalid_name", "檔名最多 " + MAX_NAME + " 個字");
        }
        return name;
    }
}
