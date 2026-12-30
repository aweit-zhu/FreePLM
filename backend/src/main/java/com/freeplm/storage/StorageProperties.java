package com.freeplm.storage;

import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** approvedPaths 為部署時核准的資料夾，管理員只能從中選擇，第一個作為預設位置。 */
@ConfigurationProperties("freeplm.storage")
record StorageProperties(List<String> approvedPaths) {

    StorageProperties {
        approvedPaths = approvedPaths == null ? List.of()
                : approvedPaths.stream().filter(p -> !p.isBlank()).map(StorageProperties::normalize).distinct().toList();
    }

    static String normalize(String path) {
        return Path.of(path.strip()).toAbsolutePath().normalize().toString();
    }
}
