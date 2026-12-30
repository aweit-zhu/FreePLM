package com.freeplm.storage;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.storage.FileStorage.Space;
import com.freeplm.storage.StorageMapper.Location;
import com.freeplm.storage.StorageMapper.LocationStatus;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 檔案儲存位置的設定。全新系統啟動時，以第一個核准的路徑建立預設位置。 */
@Service
@Order(0)
class StorageLocationService implements ApplicationRunner {

    /** 位置無法使用時，totalBytes 與 usedBytes 為 null。 */
    record LocationView(long id, String name, String path, boolean current, LocationStatus status, int warnPercent,
            boolean available, Long totalBytes, Long usedBytes, boolean nearlyFull, long fileCount, int version) {
    }

    /** selectablePaths 為已核准且尚未使用的路徑。 */
    record Locations(List<LocationView> locations, List<String> selectablePaths) {
    }

    private static final Logger log = LoggerFactory.getLogger(StorageLocationService.class);
    private static final int DEFAULT_WARN_PERCENT = 80;
    private static final Map<LocationStatus, String> STATUS_LABELS = Map.of(LocationStatus.WRITABLE, "可寫入",
            LocationStatus.READ_ONLY, "唯讀", LocationStatus.DISABLED, "停用");

    private final StorageMapper mapper;
    private final FileStorage storage;
    private final StorageProperties properties;
    private final StorageMonitor monitor;
    private final AuditService audit;

    StorageLocationService(StorageMapper mapper, FileStorage storage, StorageProperties properties,
            StorageMonitor monitor, AuditService audit) {
        this.mapper = mapper;
        this.storage = storage;
        this.properties = properties;
        this.monitor = monitor;
        this.audit = audit;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!mapper.findLocations().isEmpty()) {
            return;
        }
        if (properties.approvedPaths().isEmpty()) {
            log.warn("沒有設定 FREEPLM_STORAGE_PATHS，無法上傳檔案");
            return;
        }
        String path = properties.approvedPaths().get(0);
        try {
            storage.prepare(path, true);
        } catch (IOException e) {
            log.error("無法使用檔案儲存位置 {}，請確認資料夾的寫入權限", path, e);
            return;
        }
        long id = mapper.insertLocation("預設位置", path, true, DEFAULT_WARN_PERCENT, null);
        audit.record(null, AuditAction.CREATE, target(id, "預設位置"), null, snapshot(mapper.findLocation(id)), null);
    }

    @Transactional(readOnly = true)
    public Locations find() {
        List<Location> locations = mapper.findLocations();
        List<String> used = locations.stream().map(Location::path).toList();
        return new Locations(locations.stream().map(this::view).toList(),
                properties.approvedPaths().stream().filter(p -> !used.contains(p)).toList());
    }

    @Transactional
    public void create(String name, String path, int warnPercent, long actorId) {
        if (!properties.approvedPaths().contains(path)) {
            throw ApiException.invalid("path", "path_not_approved", "這個路徑未經部署設定核准，請從清單選擇");
        }
        requireUniqueName(name, null);
        if (mapper.findLocations().stream().anyMatch(l -> l.path().equals(path))) {
            throw ApiException.invalid("path", "path_in_use", "這個路徑已經是儲存位置");
        }
        try {
            storage.prepare(path, false);
        } catch (IOException e) {
            log.warn("無法使用儲存路徑 {}：{}", path, e.toString());
            throw ApiException.invalid("path", "path_unavailable", "這個路徑不存在或無法寫入，請確認硬碟已掛載");
        }
        long id = mapper.insertLocation(name.strip(), path, false, warnPercent, actorId);
        Location created = mapper.findLocation(id);
        audit.record(actorId, AuditAction.CREATE, target(id, created.name()), null, snapshot(created), null);
        monitor.check(created);
    }

    @Transactional
    public void update(long id, String name, LocationStatus status, int warnPercent, int version, long actorId) {
        Location before = require(id);
        if (before.current() && status != LocationStatus.WRITABLE) {
            throw ApiException.invalid("status", "is_current", "這是新檔案的存放處，請先改用其他位置");
        }
        requireUniqueName(name, id);
        OptimisticLock.check(mapper.updateLocation(id, name.strip(), status, warnPercent, version, actorId));
        Location after = require(id);
        audit.recordUpdate(actorId, target(id, before.name()), snapshot(before), snapshot(after));
        if (status != LocationStatus.DISABLED) {
            monitor.check(after);
        }
    }

    /** 之後上傳的檔案存到這個位置，既有檔案不搬移。 */
    @Transactional
    public void makeCurrent(long id, long actorId) {
        Location location = require(id);
        if (location.current()) {
            return;
        }
        if (location.status() != LocationStatus.WRITABLE) {
            throw ApiException.conflict("not_writable", "「" + location.name() + "」不是可寫入的位置");
        }
        if (!storage.available(location.path())) {
            throw ApiException.conflict("location_unavailable", "「" + location.name() + "」目前無法使用，不能存放新檔案");
        }
        mapper.clearCurrent();
        mapper.setCurrent(id, actorId);
        audit.recordUpdate(actorId, target(id, location.name()), snapshot(location), snapshot(require(id)));
    }

    @Transactional
    public void delete(long id, int version, long actorId) {
        Location location = require(id);
        if (location.current()) {
            throw ApiException.conflict("is_current", "這是新檔案的存放處，請先改用其他位置");
        }
        if (location.fileCount() > 0) {
            throw ApiException.conflict("in_use", "「" + location.name() + "」仍有 " + location.fileCount() + " 個檔案，不能刪除");
        }
        OptimisticLock.check(mapper.deleteLocation(id, version));
        audit.record(actorId, AuditAction.DELETE, target(id, location.name()), snapshot(location), null, null);
    }

    private LocationView view(Location l) {
        Space space = null;
        if (l.status() != LocationStatus.DISABLED) {
            try {
                space = storage.space(l.path());
            } catch (IOException e) {
                log.warn("儲存位置「{}」無法使用：{}", l.name(), e.getMessage());
            }
        }
        return new LocationView(l.id(), l.name(), l.path(), l.current(), l.status(), l.warnPercent(), space != null,
                space == null ? null : space.total(), space == null ? null : space.used(),
                space != null && StorageMonitor.reached(space, l.warnPercent()), l.fileCount(), l.version());
    }

    private void requireUniqueName(String name, Long exceptId) {
        if (mapper.nameExists(name.strip(), exceptId)) {
            throw ApiException.invalid("name", "duplicate_name", "已有相同名稱的儲存位置");
        }
    }

    private Location require(long id) {
        Location location = mapper.findLocation(id);
        if (location == null) {
            throw ApiException.notFound("儲存位置");
        }
        return location;
    }

    private static AuditService.Target target(long id, String name) {
        return new AuditService.Target(AuditSubject.STORAGE_LOCATION, id, name);
    }

    private static Map<String, Object> snapshot(Location l) {
        return Map.of("name", l.name(), "path", l.path(), "current", l.current(), "status", STATUS_LABELS.get(l.status()),
                "warnPercent", l.warnPercent());
    }
}
