package com.freeplm.storage;

import com.freeplm.common.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** 可以上傳的檔案類型。DXF 與 STEP 沒有可靠的特徵，只檢查副檔名。 */
public enum FileType {
    PDF("application/pdf", true, "pdf") {
        @Override
        boolean matches(Path file, byte[] head) {
            // 規格允許標頭之前有少量其他內容
            return new String(head, StandardCharsets.ISO_8859_1).contains("%PDF-");
        }
    },
    PNG("image/png", true, "png") {
        @Override
        boolean matches(Path file, byte[] head) {
            return startsWith(head, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
        }
    },
    JPG("image/jpeg", true, "jpg", "jpeg") {
        @Override
        boolean matches(Path file, byte[] head) {
            return startsWith(head, 0xFF, 0xD8, 0xFF);
        }
    },
    DWG("image/vnd.dwg", false, "dwg") {
        @Override
        boolean matches(Path file, byte[] head) {
            return startsWith(head, 'A', 'C') || startsWith(head, 'M', 'C', '0');
        }
    },
    DXF("image/vnd.dxf", false, "dxf"),
    STEP("model/step", false, "step", "stp"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", false, "docx") {
        @Override
        boolean matches(Path file, byte[] head) throws IOException {
            return zipContains(file, "word/");
        }
    },
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", false, "xlsx") {
        @Override
        boolean matches(Path file, byte[] head) throws IOException {
            return zipContains(file, "xl/");
        }
    },
    ZIP("application/zip", false, "zip") {
        @Override
        boolean matches(Path file, byte[] head) {
            return startsWith(head, 'P', 'K', 3, 4) || startsWith(head, 'P', 'K', 5, 6);
        }
    };

    public static final long MAX_BYTES = 50L * 1024 * 1024;
    public static final String ACCEPTED = "PDF、PNG、JPG、DWG、DXF、STEP、STP、DOCX、XLSX、ZIP";
    private static final int HEAD_BYTES = 1024;

    private final String contentType;
    private final boolean previewable;
    private final String[] extensions;

    FileType(String contentType, boolean previewable, String... extensions) {
        this.contentType = contentType;
        this.previewable = previewable;
        this.extensions = extensions;
    }

    /** 依副檔名判斷，不支援時拒絕。 */
    static FileType of(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String extension = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(t -> Arrays.asList(t.extensions).contains(extension)).findFirst()
                .orElseThrow(() -> ApiException.invalid("file", "unsupported_type",
                        "不支援「" + fileName + "」的檔案類型，可以上傳：" + ACCEPTED));
    }

    static boolean previewable(String contentType) {
        return Arrays.stream(values()).anyMatch(t -> t.previewable && t.contentType.equals(contentType));
    }

    String contentType() {
        return contentType;
    }

    /** 內容與副檔名不符時拒絕。 */
    void verify(Path file) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(HEAD_BYTES);
        }
        if (!matches(file, head)) {
            throw ApiException.invalid("file", "content_mismatch", "檔案內容不是 " + name() + "，請確認檔案沒有損壞，也沒有改過副檔名");
        }
    }

    boolean matches(Path file, byte[] head) throws IOException {
        return true;
    }

    private static boolean startsWith(byte[] head, int... signature) {
        if (head.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((head[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    /** 只讀取目錄，不解壓縮內容。 */
    private static boolean zipContains(Path file, String folder) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry("[Content_Types].xml") != null
                    && zip.stream().anyMatch(e -> e.getName().startsWith(folder));
        } catch (ZipException e) {
            return false;
        }
    }
}
