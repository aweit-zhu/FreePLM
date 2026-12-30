package com.freeplm.notification;

import java.time.LocalDate;
import java.util.List;

/** 提供逾期的工作，由每日排程提醒負責人。 */
public interface ReminderSource {

    /** item 為工作的代碼，同一件工作每天只提醒同一人一次。formId 為點選後開啟的單據。 */
    record Reminder(String item, long recipientId, long formId, String message) {
    }

    List<Reminder> findOverdue(LocalDate today);
}
