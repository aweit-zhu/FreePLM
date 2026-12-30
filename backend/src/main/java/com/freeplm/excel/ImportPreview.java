package com.freeplm.excel;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** 預檢結果。valid 為沒有錯誤的列數；有任何錯誤時不能匯入。 */
public record ImportPreview(long batchId, String fileName, int total, int valid, List<Issue> errors, List<Issue> warnings) {

    static ImportPreview of(long batchId, String fileName, ImportFile file) {
        List<Issue> sorted = file.issues().stream().sorted(Comparator.comparingInt(Issue::row)).toList();
        var failed = sorted.stream().filter(Issue::blocking).map(Issue::row).collect(Collectors.toSet());
        return new ImportPreview(batchId, fileName, file.rows().size(),
                (int) file.rows().stream().filter(r -> !failed.contains(r.number())).count(),
                sorted.stream().filter(Issue::blocking).toList(), sorted.stream().filter(i -> !i.blocking()).toList());
    }
}
