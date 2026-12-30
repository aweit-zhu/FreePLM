package com.freeplm.storage;

import com.freeplm.storage.FileStorage.Space;
import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/** 磁碟容量，獨立出來以便測試空間不足的情況。 */
@Component
class DiskSpace {

    Space of(Path path) throws IOException {
        FileStore store = Files.getFileStore(path);
        return new Space(store.getTotalSpace(), store.getUsableSpace());
    }
}
