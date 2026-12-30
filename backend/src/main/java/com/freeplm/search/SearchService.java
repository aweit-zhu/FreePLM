package com.freeplm.search;

import com.freeplm.common.BusinessDate;
import com.freeplm.common.PageQuery;
import com.freeplm.search.SearchMapper.Criteria;
import com.freeplm.search.SearchMapper.Hit;
import com.freeplm.search.SearchMapper.MpnHit;
import com.freeplm.search.SearchMapper.Word;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 全域搜尋。關鍵字以空白分開，必須全部符合。 */
@Service
class SearchService {

    /** 一至兩個字的關鍵字無法使用索引，也容易找到過多資料，因此只列出排序最前面的筆數。 */
    private static final int SHORT_KEYWORD_LIMIT = 500;
    private static final int MAX_WORDS = 10;

    /** limited 代表符合的資料過多，只列出前 total 筆。 */
    record SearchResult(List<Hit> items, long total, int page, int size, boolean limited, List<MpnHit> mpns) {
    }

    private final SearchMapper mapper;

    SearchService(SearchMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public SearchResult search(String text, SearchKind type, boolean includeOld, PageQuery page) {
        List<Word> words = words(text);
        if (words.isEmpty()) {
            return new SearchResult(List.of(), 0, page.page(), page.size(), false, List.of());
        }
        boolean allShort = words.stream().allMatch(w -> w.text().codePointCount(0, w.text().length()) <= 2);
        String whole = words.stream().map(Word::text).collect(Collectors.joining());
        // 多計算一筆，才知道是否超過上限
        Criteria criteria = new Criteria(whole, words, type, includeOld, allShort ? SHORT_KEYWORD_LIMIT + 1 : null);
        long found = mapper.count(criteria);
        boolean limited = allShort && found > SHORT_KEYWORD_LIMIT;
        long total = limited ? SHORT_KEYWORD_LIMIT : found;
        int size = (int) Math.min(page.size(), Math.max(0, total - page.offset()));
        List<Hit> items = size == 0 ? List.of() : mapper.find(criteria, BusinessDate.today(), size, page.offset());
        List<Long> parts = items.stream().filter(h -> h.type() == SearchKind.PART).map(Hit::objectId).distinct().toList();
        return new SearchResult(items, total, page.page(), page.size(), limited, parts.isEmpty() ? List.of() : mapper.findMpns(parts, words));
    }

    /** 與資料庫的 normalize_text 使用相同規則：忽略大小寫、全形半形與連字號。 */
    private static List<Word> words(String text) {
        String normalized = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC);
        return Stream.of(normalized.split("(?U)\\s+"))
                .map(w -> w.replaceAll("[\\u2010-\\u2015\\u2212-]", "").toLowerCase(Locale.ROOT))
                .filter(w -> !w.isEmpty()).distinct().limit(MAX_WORDS)
                .map(w -> new Word(w, w.replaceAll("[\\\\%_]", "\\\\$0"))).toList();
    }
}
