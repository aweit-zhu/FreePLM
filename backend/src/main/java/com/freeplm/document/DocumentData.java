package com.freeplm.document;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** 文件版次可編輯的完整內容，也是工作副本與小版本的 JSON 格式。files 為 stored_file 的 id。 */
record DocumentData(DocumentType type, String name, JsonNode attributes, List<Long> files) {

    DocumentData {
        name = name.strip();
        files = files == null ? List.of() : List.copyOf(files);
    }

    DocumentData withType(DocumentType value) {
        return new DocumentData(value, name, attributes, files);
    }

    DocumentData withFiles(List<Long> value) {
        return new DocumentData(type, name, attributes, value);
    }
}
