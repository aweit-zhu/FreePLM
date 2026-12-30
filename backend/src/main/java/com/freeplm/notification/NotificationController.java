package com.freeplm.notification;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.notification.NotificationMapper.Item;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 自己的通知。不提供查詢他人通知的方式。 */
@RestController
@RequestMapping("/api/notifications")
class NotificationController {

    record Unread(long count) {
    }

    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping
    PageResult<Item> find(@RequestParam(defaultValue = "false") boolean unread, @Valid PageQuery page,
            @AuthenticationPrincipal CurrentUser me) {
        return service.find(me.id(), unread, page);
    }

    @GetMapping("/unread-count")
    Unread countUnread(@AuthenticationPrincipal CurrentUser me) {
        return new Unread(service.countUnread(me.id()));
    }

    @PutMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        service.markRead(id, me.id());
    }

    /** upTo 為清單中最新一筆的編號。 */
    @PutMapping("/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markAllRead(@RequestParam long upTo, @AuthenticationPrincipal CurrentUser me) {
        service.markAllRead(me.id(), upTo);
    }
}
