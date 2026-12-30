package com.freeplm.version;

import com.freeplm.version.VersionedData.Description;
import com.freeplm.version.VersionedData.Item;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 兩份內容的逐項比對，包含相同的項目，由畫面決定是否只顯示差異。 */
public record Comparison(List<FieldChange> fields, List<ItemChange> items, boolean same) {

    public enum Change {
        SAME, ADDED, REMOVED, CHANGED
    }

    /** 沒有內容時為 null。 */
    public record FieldChange(String label, String left, String right, boolean changed) {
    }

    public record ItemChange(String label, Change change, List<FieldChange> fields) {
    }

    /** 任一方為 null 代表不存在。 */
    public static Comparison of(Description left, Description right) {
        List<FieldChange> fields = fields(left == null ? Map.of() : left.fields(), right == null ? Map.of() : right.fields());
        Map<String, Item> before = byKey(left);
        Map<String, Item> after = byKey(right);
        Set<String> keys = new LinkedHashSet<>(after.keySet());
        keys.addAll(before.keySet());
        List<ItemChange> items = new ArrayList<>();
        for (String key : keys) {
            Item a = before.get(key);
            Item b = after.get(key);
            List<FieldChange> changes = fields(a == null ? Map.of() : a.fields(), b == null ? Map.of() : b.fields());
            Change change = a == null ? Change.ADDED : b == null ? Change.REMOVED
                    : changes.stream().anyMatch(FieldChange::changed) ? Change.CHANGED : Change.SAME;
            items.add(new ItemChange((b == null ? a : b).label(), change, changes));
        }
        boolean same = fields.stream().noneMatch(FieldChange::changed)
                && items.stream().allMatch(i -> i.change() == Change.SAME);
        return new Comparison(fields, items, same);
    }

    private static Map<String, Item> byKey(Description d) {
        return d == null ? Map.of()
                : d.items().stream().collect(Collectors.toMap(Item::key, Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    private static List<FieldChange> fields(Map<String, String> left, Map<String, String> right) {
        Set<String> labels = new LinkedHashSet<>(left.size() >= right.size() ? left.keySet() : right.keySet());
        labels.addAll(left.keySet());
        labels.addAll(right.keySet());
        return labels.stream()
                .map(l -> new FieldChange(l, left.get(l), right.get(l), !Objects.equals(left.get(l), right.get(l)))).toList();
    }
}
