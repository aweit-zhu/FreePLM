package com.freeplm.change;

import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.version.Comparison;
import com.freeplm.version.VersionService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 項目與前一個已發行版次的差異。草稿刪除後改用當時保存的內容。 */
@Component
class ChangeDiffs {

    /** previous 為前一個已發行版次，首次發行時為 null。 */
    record Diff(String previous, String version, Comparison comparison) {
    }

    private final VersionService versions;
    private final JsonMapper json;

    ChangeDiffs(VersionService versions, JsonMapper json) {
        this.versions = versions;
        this.json = json;
    }

    /** 停用的項目沒有差異，回傳 null。 */
    Diff find(Item item) {
        if (item.diffSnapshot() != null) {
            return json.treeToValue(item.diffSnapshot(), Diff.class);
        }
        return item.revisionId() == null ? null : compute(item);
    }

    Diff compute(Item item) {
        return new Diff(versions.previousRev(item.kind(), item.revisionId()), versions.label(item.kind(), item.revisionId()),
                versions.compareWithPrevious(item.kind(), item.revisionId()));
    }
}
