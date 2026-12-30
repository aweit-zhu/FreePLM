package com.freeplm.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/** 實體檔案的存取。location 為儲存位置的路徑，key 為實際檔名；檔案只新增、不覆寫。 */
public interface FileStorage {

    /** 位置的總容量與可用容量，單位為位元組。 */
    record Space(long total, long usable) {

        public long used() {
            return total - usable;
        }
    }

    /** 首次使用前的準備。create 為 true 時建立不存在的資料夾。 */
    void prepare(String location, boolean create) throws IOException;

    boolean available(String location);

    Space space(String location) throws IOException;

    /**
     * 寫入並核對後才成為正式檔案；失敗時不留下任何檔案。
     *
     * @return 內容的 SHA-256
     */
    String save(String location, UUID key, InputStream content, long size, FileType type) throws IOException;

    InputStream open(String location, UUID key) throws IOException;

    void delete(String location, UUID key) throws IOException;
}
