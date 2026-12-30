package com.freeplm.form;

import com.freeplm.form.FormMapper.FormFilter;
import com.freeplm.form.FormStatsMapper.DurationRow;
import com.freeplm.form.FormStatsMapper.MonthRow;
import com.freeplm.form.FormStatsMapper.StateRow;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 變更案件的件數、趨勢與簽核天數。 */
@Service
public class FormStats {

    public record StateCount(String state, String label, StateCategory category, int count) {
    }

    /** averageDays 為 null 代表期間內沒有核准的單據。 */
    public record TypeStats(long typeId, String typeCode, String typeName, List<StateCount> states, int approved, Double averageDays) {
    }

    public record Month(String month, int created, int closed) {
    }

    /** from 與 to 為計算平均天數的期間；averageDays 為所有類型合計，沒有資料時為 null。 */
    public record Stats(List<TypeStats> types, List<Month> months, LocalDate from, LocalDate to, int approved, Double averageDays) {
    }

    private static final int MONTHS = 12;

    private final FormStatsMapper mapper;

    FormStats(FormStatsMapper mapper) {
        this.mapper = mapper;
    }

    /** 指定產品時計入由它負責或影響它的單據；指定專案時計入專案負責的單據，以及其對應產品的單據。 */
    @Transactional(readOnly = true)
    public Stats find(Long productId, Long projectId, LocalDate from, LocalDate to, LocalDate today) {
        FormFilter filter = new FormFilter(null, null, null, null, null, null, null, null, null, null, null, null, productId,
                projectId, null);
        Map<Long, DurationRow> durations = mapper.averageDays(filter, from, to, today).stream()
                .collect(Collectors.toMap(DurationRow::typeId, d -> d));
        List<TypeStats> types = mapper.countByState(filter, today).stream()
                .collect(Collectors.groupingBy(StateRow::typeId, LinkedHashMap::new, Collectors.toList())).values().stream()
                .map(rows -> type(rows, durations.get(rows.get(0).typeId()))).toList();
        int approved = types.stream().mapToInt(TypeStats::approved).sum();
        return new Stats(types, mapper.countByMonth(filter, today.minusMonths(MONTHS - 1), today).stream()
                .map(m -> new Month(m.month(), m.created(), m.closed())).toList(), from, to, approved,
                approved == 0 ? null : types.stream().filter(t -> t.approved() > 0).mapToDouble(t -> t.averageDays() * t.approved())
                        .sum() / approved);
    }

    private static TypeStats type(List<StateRow> rows, DurationRow duration) {
        StateRow first = rows.get(0);
        return new TypeStats(first.typeId(), first.typeCode(), first.typeName(),
                rows.stream().map(r -> new StateCount(r.state(), r.label(), r.category(), r.count())).toList(),
                duration == null ? 0 : duration.count(), duration == null ? null : duration.averageDays());
    }
}
