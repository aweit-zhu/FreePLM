package com.freeplm.storage;

import com.freeplm.common.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 存放於伺服器磁碟。依檔名前兩碼分資料夾，避免單一資料夾的檔案過多。 */
@Component
class LocalFileStorage implements FileStorage {

    /** 硬碟未掛載時資料夾可能仍存在但沒有內容，因此以標記檔判斷位置是否真的可用。 */
    private static final String MARKER = ".freeplm-storage";

    private final StorageProperties properties;
    private final DiskSpace disk;

    LocalFileStorage(StorageProperties properties, DiskSpace disk) {
        this.properties = properties;
        this.disk = disk;
    }

    @Override
    public void prepare(String location, boolean create) throws IOException {
        Path root = Path.of(location);
        if (create) {
            Files.createDirectories(root);
        }
        Path test = Files.createTempFile(root, "write-test", ".tmp");
        Files.delete(test);
        if (!Files.exists(root.resolve(MARKER))) {
            Files.writeString(root.resolve(MARKER), "FreePLM 檔案儲存位置，請勿刪除此檔案\n");
        }
    }

    @Override
    public boolean available(String location) {
        return properties.approvedPaths().contains(location) && Files.isRegularFile(Path.of(location, MARKER));
    }

    @Override
    public Space space(String location) throws IOException {
        requireAvailable(location);
        return disk.of(Path.of(location));
    }

    @Override
    public String save(String location, UUID key, InputStream content, long size, FileType type) throws IOException {
        requireSpace(location, size);
        Path target = resolve(location, key);
        Path temp = target.resolveSibling(key + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            MessageDigest digest = sha256();
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(temp, StandardOpenOption.CREATE_NEW), digest)) {
                content.transferTo(out);
            }
            byte[] expected = digest.digest();
            if (Files.size(temp) != size || !MessageDigest.isEqual(expected, hash(temp))) {
                throw new IOException("寫入後核對不符：" + temp);
            }
            type.verify(temp);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            return HexFormat.of().formatHex(expected);
        } catch (IOException e) {
            // 寫入途中空間用完時，說明真正的原因
            Files.deleteIfExists(temp);
            requireSpace(location, size);
            throw e;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public InputStream open(String location, UUID key) throws IOException {
        requireAvailable(location);
        return Files.newInputStream(resolve(location, key));
    }

    @Override
    public void delete(String location, UUID key) throws IOException {
        requireAvailable(location);
        Files.deleteIfExists(resolve(location, key));
    }

    private void requireAvailable(String location) throws IOException {
        if (!available(location)) {
            throw new IOException("儲存位置無法使用：" + location);
        }
    }

    private void requireSpace(String location, long size) throws IOException {
        if (space(location).usable() < size) {
            throw new ApiException(HttpStatus.INSUFFICIENT_STORAGE, "storage_full", "儲存空間不足，檔案沒有上傳。請通知系統管理員",
                    List.of());
        }
    }

    private static Path resolve(String location, UUID key) {
        String name = key.toString();
        return Path.of(location, name.substring(0, 2), name);
    }

    private static byte[] hash(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                digest.update(buffer, 0, n);
            }
        }
        return digest.digest();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
