package com.freeplm.part;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.Texts;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.part.MasterDataMapper.Category;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 零件分類與計量單位。 */
@Service
class MasterDataService {

    private final MasterDataMapper mapper;
    private final TransactionLock locks;
    private final AuditService audit;

    MasterDataService(MasterDataMapper mapper, TransactionLock locks, AuditService audit) {
        this.mapper = mapper;
        this.locks = locks;
        this.audit = audit;
    }

    // ---- 分類 ----

    List<Category> categories() {
        return mapper.findCategories();
    }

    @Transactional
    public Category createCategory(Long parentId, String code, String name, long actorId) {
        String normalized = Texts.code(code);
        requireFreeCategoryCode(normalized, null);
        requireParent(parentId);
        Category created = mapper.findCategory(mapper.insertCategory(parentId, normalized, name.strip(), actorId));
        audit.record(actorId, AuditAction.CREATE, target(created), null, snapshot(created), null);
        return created;
    }

    @Transactional
    public Category updateCategory(long id, Long parentId, String code, String name, boolean active, int version,
            long actorId) {
        locks.exclusive(Scope.CATEGORY_TREE);
        mapper.lockCategory(id);
        Category before = requireCategory(id);
        Map<String, Object> old = snapshot(before);
        String normalized = Texts.code(code);
        if (!normalized.equals(before.code())) {
            if (before.inUse()) {
                throw ApiException.invalid("code", "category_in_use", "分類已被零件或自訂屬性使用，不能變更代碼");
            }
            requireFreeCategoryCode(normalized, id);
        }
        requireParent(parentId);
        if (parentId != null && mapper.isWithin(parentId, id)) {
            throw ApiException.invalid("parentId", "category_cycle", "上層分類不能是自己或自己的下層分類");
        }
        OptimisticLock.check(mapper.updateCategory(id, parentId, normalized, name.strip(), active, version, actorId));
        Category after = mapper.findCategory(id);
        audit.recordUpdate(actorId, target(after), old, snapshot(after));
        return after;
    }

    @Transactional
    public void deleteCategory(long id, int version, long actorId) {
        Category category = requireCategory(id);
        Map<String, Object> old = snapshot(category);
        delete(() -> mapper.deleteCategory(id, version), "分類已被零件、自訂屬性或下層分類使用，不能刪除，可以改為停用");
        audit.record(actorId, AuditAction.DELETE, target(category), old, null, null);
    }

    /** 供零件選用。currentId 為零件目前的分類，停用後仍可沿用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Category categoryForPart(long id, Long currentId) {
        Category category = mapper.holdCategory(id) == null ? null : mapper.findCategory(id);
        if (category == null || (!category.active() && !Long.valueOf(id).equals(currentId))) {
            throw ApiException.invalid("categoryId", "category_unavailable", "這個分類不存在或已停用");
        }
        return category;
    }

    private void requireParent(Long parentId) {
        if (parentId != null && mapper.findCategory(parentId) == null) {
            throw ApiException.invalid("parentId", "category_not_found", "上層分類不存在");
        }
    }

    private void requireFreeCategoryCode(String code, Long exceptId) {
        if (mapper.categoryCodeTaken(code, exceptId)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的分類");
        }
    }

    private Category requireCategory(long id) {
        Category c = mapper.findCategory(id);
        if (c == null) {
            throw ApiException.notFound("分類");
        }
        return c;
    }

    private Map<String, Object> snapshot(Category c) {
        Map<String, Object> values = new HashMap<>(Map.of("code", c.code(), "name", c.name(), "active", c.active()));
        values.put("parent", c.parentId() == null ? null : mapper.findCategory(c.parentId()).code());
        return values;
    }

    private static AuditService.Target target(Category c) {
        return new AuditService.Target(AuditSubject.PART_CATEGORY, c.id(), c.code());
    }

    // ---- 計量單位 ----

    List<Uom> uoms() {
        return mapper.findUoms();
    }

    @Transactional
    public Uom createUom(String code, String name, int decimalPlaces, long actorId) {
        requireFreeUomCode(code.strip(), null);
        Uom created = mapper.findUom(mapper.insertUom(code.strip(), name.strip(), decimalPlaces, actorId));
        audit.record(actorId, AuditAction.CREATE, target(created), null, snapshot(created), null);
        return created;
    }

    @Transactional
    public Uom updateUom(long id, String code, String name, int decimalPlaces, boolean active, int version,
            long actorId) {
        Uom before = requireUom(id);
        requireFreeUomCode(code.strip(), id);
        OptimisticLock.check(mapper.updateUom(id, code.strip(), name.strip(), decimalPlaces, active, version, actorId));
        Uom after = mapper.findUom(id);
        audit.recordUpdate(actorId, target(after), snapshot(before), snapshot(after));
        return after;
    }

    @Transactional
    public void deleteUom(long id, int version, long actorId) {
        Uom uom = requireUom(id);
        delete(() -> mapper.deleteUom(id, version), "單位已被零件使用，不能刪除，可以改為停用");
        audit.record(actorId, AuditAction.DELETE, target(uom), snapshot(uom), null, null);
    }

    /** 供零件選用。currentId 為零件目前的單位，停用後仍可沿用。 */
    Uom uomForPart(long id, Long currentId) {
        Uom uom = mapper.findUom(id);
        if (uom == null || (!uom.active() && !Long.valueOf(id).equals(currentId))) {
            throw ApiException.invalid("uomId", "uom_unavailable", "這個單位不存在或已停用");
        }
        return uom;
    }

    private void requireFreeUomCode(String code, Long exceptId) {
        if (mapper.uomCodeTaken(code, exceptId)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的單位");
        }
    }

    private Uom requireUom(long id) {
        Uom u = mapper.findUom(id);
        if (u == null) {
            throw ApiException.notFound("計量單位");
        }
        return u;
    }

    private static Map<String, Object> snapshot(Uom u) {
        return Map.of("code", u.code(), "name", u.name(), "decimalPlaces", u.decimalPlaces(), "active", u.active());
    }

    private static AuditService.Target target(Uom u) {
        return new AuditService.Target(AuditSubject.UOM, u.id(), u.code());
    }

    /** 是否使用中由外鍵判斷，並行新增時也不會漏掉。 */
    private static void delete(IntSupplier statement, String inUseMessage) {
        try {
            OptimisticLock.check(statement.getAsInt());
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("in_use", inUseMessage);
        }
    }
}
