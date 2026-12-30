package com.freeplm.part;

import com.freeplm.part.DuplicateMapper.ImportMatch;
import com.freeplm.part.DuplicateMapper.PartTrigrams;
import com.freeplm.part.DuplicateMapper.RowTrigrams;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 整批找出相似的零件，每列最多 3 個。
 *
 * <p>逐列以資料庫查詢時，同類零件多的分類（例如電阻）需要數分鐘。這裡由資料庫產生三字詞組，再以詞組反查計分，
 * 相似程度的算法與 pg_trgm 的 similarity 相同。
 */
class SimilarParts {

    private static final int LIMIT = 3;
    private static final Comparator<Scored> BEST_FIRST = Comparator.comparingDouble(Scored::score).reversed()
            .thenComparing(Scored::partNumber);

    private record Scored(String partNumber, float score) {
    }

    /** 一個欄位的索引。相同內容只存一次，並只保留前幾個料號，因為每列只需要列出前幾個。 */
    private static final class Index {

        private final double threshold;
        private final Map<String, Integer> textIds = new HashMap<>();
        private final List<List<String>> parts = new ArrayList<>();
        private final List<Integer> sizes = new ArrayList<>();
        private final Map<String, List<Integer>> textsByTrigram = new HashMap<>();
        private final Map<String, List<Scored>> found = new HashMap<>();

        Index(double threshold) {
            this.threshold = threshold;
        }

        /** 須依料號順序加入。 */
        void add(String joined, String partNumber) {
            if (joined.isEmpty()) {
                return;
            }
            Integer id = textIds.get(joined);
            if (id == null) {
                id = parts.size();
                textIds.put(joined, id);
                parts.add(new ArrayList<>(LIMIT));
                String[] trigrams = split(joined);
                sizes.add(trigrams.length);
                for (String t : trigrams) {
                    textsByTrigram.computeIfAbsent(t, k -> new ArrayList<>()).add(id);
                }
            }
            List<String> numbers = parts.get(id);
            if (numbers.size() < LIMIT && !numbers.contains(partNumber)) {
                numbers.add(partNumber);
            }
        }

        List<Scored> best(String joined) {
            return joined.isEmpty() ? List.of() : found.computeIfAbsent(joined, this::search);
        }

        private List<Scored> search(String joined) {
            String[] trigrams = split(joined);
            int[] common = new int[parts.size()];
            for (String t : trigrams) {
                for (int id : textsByTrigram.getOrDefault(t, List.of())) {
                    common[id]++;
                }
            }
            List<Scored> result = new ArrayList<>();
            for (int id = 0; id < common.length; id++) {
                float score = (float) common[id] / (trigrams.length + sizes.get(id) - common[id]);
                // 分數相同時依料號順序，先加入的料號較前面
                if (common[id] > 0 && score >= threshold
                        && (result.size() < LIMIT || score >= result.get(result.size() - 1).score())) {
                    for (String number : parts.get(id)) {
                        result.add(new Scored(number, score));
                    }
                    result.sort(BEST_FIRST);
                    if (result.size() > LIMIT) {
                        result.subList(LIMIT, result.size()).clear();
                    }
                }
            }
            return result;
        }

        private static String[] split(String joined) {
            return joined.split(DuplicateMapper.SEPARATOR);
        }
    }

    private final Index names;
    private final Index specifications;

    SimilarParts(Collection<PartTrigrams> parts, double threshold) {
        names = new Index(threshold);
        specifications = new Index(threshold);
        for (PartTrigrams p : parts) {
            names.add(p.name(), p.partNumber());
            specifications.add(p.specification(), p.partNumber());
        }
    }

    /** 以名稱與規格中較高的相似程度排序。 */
    List<ImportMatch> find(RowTrigrams row) {
        Map<String, Float> scores = new TreeMap<>();
        names.best(row.name()).forEach(s -> scores.merge(s.partNumber(), s.score(), Math::max));
        specifications.best(row.specification()).forEach(s -> scores.merge(s.partNumber(), s.score(), Math::max));
        return scores.entrySet().stream().map(e -> new Scored(e.getKey(), e.getValue())).sorted(BEST_FIRST).limit(LIMIT)
                .map(s -> new ImportMatch(row.row(), s.partNumber(), false)).toList();
    }
}
