package com.freeplm.storage;

import com.freeplm.access.Permission;
import com.freeplm.access.PermissionHolders;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import com.freeplm.storage.FileStorage.Space;
import com.freeplm.storage.StorageMapper.Location;
import com.freeplm.storage.StorageMapper.LocationStatus;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 儲存位置的容量提醒。達到比例時通知一次，回到比例以下後才會再次通知。 */
@Component
class StorageMonitor {

    private static final Logger log = LoggerFactory.getLogger(StorageMonitor.class);

    private final StorageMapper mapper;
    private final FileStorage storage;
    private final PermissionHolders holders;
    private final NotificationService notifications;

    StorageMonitor(StorageMapper mapper, FileStorage storage, PermissionHolders holders, NotificationService notifications) {
        this.mapper = mapper;
        this.storage = storage;
        this.holders = holders;
        this.notifications = notifications;
    }

    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void checkAll() {
        mapper.findLocations().stream().filter(l -> l.status() != LocationStatus.DISABLED).forEach(this::check);
    }

    @Transactional
    public void check(Location location) {
        Space space;
        try {
            space = storage.space(location.path());
        } catch (IOException e) {
            log.warn("無法讀取儲存位置「{}」的容量：{}", location.name(), e.getMessage());
            return;
        }
        if (!reached(space, location.warnPercent())) {
            mapper.clearWarned(location.id());
        } else if (mapper.markWarned(location.id()) == 1) {
            notifications.send(holders.find(Permission.SETTING_STORAGE), NotificationType.STORAGE_NEARLY_FULL,
                    "STORAGE_LOCATION", location.id(), "儲存位置「" + location.name() + "」已使用 "
                            + space.used() * 100 / space.total() + "%，請增加空間或改用其他位置存放新檔案");
        }
    }

    static boolean reached(Space space, int percent) {
        return space.total() > 0 && space.used() * 100 >= space.total() * percent;
    }
}
