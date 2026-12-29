package com.freeplm.access;

import java.util.List;

/** 各模組回報某位使用者尚未完成的工作，供停用帳號時列出需要改派或移交的項目。 */
public interface UnfinishedWorkProvider {

    /** kind 為項目種類（例如「出庫中」），label 為編號或名稱。 */
    record UnfinishedWork(String kind, String label) {
    }

    List<UnfinishedWork> findByUser(long userId);
}
