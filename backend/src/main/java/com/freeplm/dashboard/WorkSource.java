package com.freeplm.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 提供使用者需要處理的工作，由儀表板合併顯示。 */
public interface WorkSource {

    enum Kind {
        APPROVAL, ADOPTION, TASK, CHECKOUT, FORM
    }

    /**
     * subjectType 與 subjectId 為點選後開啟的資料。note 為關卡、執行項目或狀態等說明。
     * dueDate 為 null 代表沒有期限，since 為開始的時間。
     */
    record WorkItem(Kind kind, String subjectType, long subjectId, String number, String title, String note, LocalDate dueDate,
            boolean overdue, Instant since) {
    }

    List<WorkItem> findWork(long userId, LocalDate today);
}
