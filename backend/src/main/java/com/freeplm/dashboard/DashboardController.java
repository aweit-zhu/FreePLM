package com.freeplm.dashboard;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.dashboard.WorkSource.WorkItem;
import com.freeplm.form.FormStats;
import com.freeplm.form.FormStats.Stats;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 首頁的個人待辦與變更案件統計，所有登入者都能使用。 */
@RestController
@RequestMapping("/api/dashboard")
class DashboardController {

    /** productId 與 projectId 最多指定一個。from 與 to 為計算平均簽核天數的期間，以核准日為準，省略時為近 12 個月。 */
    record StatsQuery(Long productId, Long projectId, LocalDate from, LocalDate to) {
    }

    private static final Comparator<WorkItem> URGENCY = Comparator.comparing((WorkItem w) -> !w.overdue())
            .thenComparing(WorkItem::dueDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WorkItem::since, Comparator.<Instant>naturalOrder());

    private final List<WorkSource> sources;
    private final FormStats stats;

    DashboardController(List<WorkSource> sources, FormStats stats) {
        this.sources = sources;
        this.stats = stats;
    }

    /** 逾期的在最前面，其次依期限；沒有期限的依開始時間排在最後。 */
    @GetMapping("/work")
    List<WorkItem> work(@AuthenticationPrincipal CurrentUser me) {
        LocalDate today = BusinessDate.today();
        return sources.stream().flatMap(s -> s.findWork(me.id(), today).stream()).sorted(URGENCY).toList();
    }

    @GetMapping("/stats")
    Stats stats(StatsQuery q) {
        LocalDate today = BusinessDate.today();
        LocalDate to = q.to() == null ? today : q.to();
        LocalDate from = q.from() == null ? to.withDayOfMonth(1).minusMonths(11) : q.from();
        if (from.isAfter(to)) {
            throw ApiException.invalid("to", "invalid_period", "結束日不能早於開始日");
        }
        if (q.productId() != null && q.projectId() != null) {
            throw ApiException.invalid("projectId", "single_scope", "產品與專案只能選擇一個");
        }
        return stats.find(q.productId(), q.projectId(), from, to, today);
    }
}
