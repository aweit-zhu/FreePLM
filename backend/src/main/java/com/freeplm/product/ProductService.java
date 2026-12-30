package com.freeplm.product;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.lifecycle.LifecycleService;
import com.freeplm.lifecycle.LifecycleService.PhaseProgress;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.product.ProductMapper.Product;
import com.freeplm.product.ProductMapper.Project;
import com.freeplm.product.ProductMapper.ProjectProductRow;
import com.freeplm.product.ProductMapper.Ref;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 產品與專案的基本資料及對應關係。 */
@Service
class ProductService {

    record ProductDetail(Product product, PhaseProgress progress, List<Ref> projects, boolean canEdit,
            boolean canDelete) {
    }

    record ProjectView(Project project, List<Ref> products) {
    }

    /** runStates 為專案經理可以改變的狀態。 */
    record ProjectDetail(Project project, PhaseProgress progress, List<Ref> products, boolean canEdit, List<RunState> runStates) {
    }

    private final ProductMapper mapper;
    private final LifecycleService lifecycle;
    private final TeamService teams;
    private final AuditService audit;
    private final SearchIndex search;

    ProductService(ProductMapper mapper, LifecycleService lifecycle, TeamService teams, AuditService audit,
            SearchIndex search) {
        this.mapper = mapper;
        this.lifecycle = lifecycle;
        this.teams = teams;
        this.audit = audit;
        this.search = search;
    }

    // ---- 產品 ----

    @Transactional(readOnly = true)
    public PageResult<Product> findProducts(String keyword, String phase, PageQuery page) {
        String text = Texts.orNull(keyword);
        String code = Texts.orNull(phase);
        return PageResult.of(mapper.findProducts(text, code, page.size(), page.offset()),
                mapper.countProducts(text, code), page);
    }

    @Transactional(readOnly = true)
    public ProductDetail getProduct(long id, CurrentUser me) {
        Product p = requireProduct(id);
        TeamSubject subject = TeamSubject.product(id);
        return new ProductDetail(p, lifecycle.progress(subject, p.phaseId()), mapper.findProjectsOfProduct(id),
                canEdit(subject, me), me.has(Permission.PRODUCT_MANAGE));
    }

    @Transactional
    public ProductDetail createProduct(String code, String name, String description, long managerId, CurrentUser me) {
        String normalized = Texts.code(code);
        if (mapper.productCodeExists(normalized)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的產品");
        }
        long phaseId = lifecycle.initialPhase(TeamSubject.Kind.PRODUCT);
        long id = mapper.insertProduct(normalized, name.strip(), Texts.orEmpty(description), phaseId, me.id());
        Product created = requireProduct(id);
        audit.record(me.id(), AuditAction.CREATE, target(created), null, snapshot(created), null);
        TeamSubject subject = TeamSubject.product(id);
        lifecycle.enter(subject, phaseId);
        teams.assignFirstManager(subject, managerId, me.id());
        search.refresh(SearchKind.PRODUCT, id);
        return getProduct(id, me);
    }

    @Transactional
    public ProductDetail updateProduct(long id, String name, String description, Long phaseId, int version,
            CurrentUser me) {
        Product before = requireProduct(id);
        requireEdit(TeamSubject.product(id), me);
        requireSamePhase(phaseId, before.phaseId());
        OptimisticLock.check(mapper.updateProduct(id, name.strip(), Texts.orEmpty(description), version, me.id()));
        Product after = requireProduct(id);
        audit.recordUpdate(me.id(), target(after), snapshot(before), snapshot(after));
        search.refresh(SearchKind.PRODUCT, id);
        return getProduct(id, me);
    }

    /** 專案、零件等資料以外鍵引用產品，被引用時由資料庫拒絕刪除。 */
    @Transactional
    public void deleteProduct(long id, int version, CurrentUser me) {
        Product product = requireProduct(id);
        TeamSubject subject = TeamSubject.product(id);
        lifecycle.deleteHistory(subject);
        teams.deleteTeam(subject);
        try {
            OptimisticLock.check(mapper.deleteProduct(id, version));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("in_use", "這個產品已被專案、零件或其他資料使用，不能刪除");
        }
        audit.record(me.id(), AuditAction.DELETE, target(product), snapshot(product), null, null);
        search.refresh(SearchKind.PRODUCT, id);
    }

    // ---- 專案 ----

    @Transactional(readOnly = true)
    public PageResult<ProjectView> findProjects(String keyword, String phase, PageQuery page) {
        String text = Texts.orNull(keyword);
        String code = Texts.orNull(phase);
        List<Project> rows = mapper.findProjects(text, code, page.size(), page.offset());
        Map<Long, List<Ref>> products = rows.isEmpty() ? Map.of()
                : mapper.findProductsOfProjects(rows.stream().map(Project::id).toList()).stream()
                        .collect(Collectors.groupingBy(ProjectProductRow::projectId,
                                Collectors.mapping(ProductService::ref, Collectors.toList())));
        return PageResult.of(
                rows.stream().map(r -> new ProjectView(r, products.getOrDefault(r.id(), List.of()))).toList(),
                mapper.countProjects(text, code), page);
    }

    @Transactional(readOnly = true)
    public ProjectDetail getProject(long id, CurrentUser me) {
        Project p = requireProject(id);
        TeamSubject subject = TeamSubject.project(id);
        return new ProjectDetail(p, lifecycle.progress(subject, p.phaseId()), productsOf(id), canEdit(subject, me),
                teams.isManager(subject, me) ? Stream.of(RunState.values()).filter(p.runState()::canChangeTo).toList() : List.of());
    }

    @Transactional
    public ProjectDetail createProject(String code, String name, LocalDate start, LocalDate end, Set<Long> productIds,
            long managerId, CurrentUser me) {
        requirePeriod(start, end);
        String normalized = Texts.code(code);
        if (mapper.projectCodeExists(normalized)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的專案");
        }
        long phaseId = lifecycle.initialPhase(TeamSubject.Kind.PROJECT);
        long id = mapper.insertProject(normalized, name.strip(), start, end, phaseId, me.id());
        saveProducts(id, productIds);
        Project created = requireProject(id);
        audit.record(me.id(), AuditAction.CREATE, target(created), null, snapshot(created, productsOf(id)), null);
        TeamSubject subject = TeamSubject.project(id);
        lifecycle.enter(subject, phaseId);
        teams.assignFirstManager(subject, managerId, me.id());
        search.refresh(SearchKind.PROJECT, id);
        return getProject(id, me);
    }

    @Transactional
    public ProjectDetail updateProject(long id, String name, LocalDate start, LocalDate end, Set<Long> productIds,
            Long phaseId, int version, CurrentUser me) {
        Project before = requireProject(id);
        List<Ref> productsBefore = productsOf(id);
        requireEdit(TeamSubject.project(id), me);
        requireSamePhase(phaseId, before.phaseId());
        requirePeriod(start, end);
        OptimisticLock.check(mapper.updateProject(id, name.strip(), start, end, version, me.id()));
        mapper.deleteProjectProducts(id);
        saveProducts(id, productIds);
        Project after = requireProject(id);
        audit.recordUpdate(me.id(), target(after), snapshot(before, productsBefore), snapshot(after, productsOf(id)));
        search.refresh(SearchKind.PROJECT, id);
        return getProject(id, me);
    }

    /** 由專案經理暫停、恢復或取消。結案須經由階段審查。 */
    @Transactional
    public ProjectDetail changeRunState(long id, RunState target, String reason, CurrentUser me) {
        mapper.lockProject(id);
        Project project = requireProject(id);
        if (!teams.isManager(TeamSubject.project(id), me)) {
            throw ApiException.forbidden("manager_required", "只有專案經理可以暫停、恢復或取消專案");
        }
        if (!project.runState().canChangeTo(target)) {
            throw ApiException.conflict("invalid_run_state", "「" + project.runState().label + "」的專案不能改為「" + target.label + "」"
                    + (target == RunState.CLOSED ? "，結案須經由階段審查" : ""));
        }
        if (target == RunState.CANCELLED) {
            List<FieldError> open = mapper.findOpenForms(id).stream().map(f -> new FieldError(null, "open_form", f)).toList();
            if (!open.isEmpty()) {
                throw new ApiException(HttpStatus.CONFLICT, "open_forms", "專案還有進行中的單據，請先完成或取消", open);
            }
        }
        mapper.updateRunState(id, target, me.id());
        audit.record(me.id(), AuditAction.STATE_CHANGED, target(project), Map.of("runState", project.runState().label),
                Map.of("runState", target.label), reason.strip());
        return getProject(id, me);
    }

    private void saveProducts(long projectId, Set<Long> productIds) {
        if (productIds.isEmpty()) {
            throw ApiException.invalid("productIds", "product_required", "至少需要對應一個產品");
        }
        for (long productId : new TreeSet<>(productIds)) {
            if (mapper.insertProjectProduct(projectId, productId) == 0) {
                throw ApiException.invalid("productIds", "product_not_found", "選擇的產品不存在");
            }
        }
    }

    private List<Ref> productsOf(long projectId) {
        return mapper.findProductsOfProjects(List.of(projectId)).stream().map(ProductService::ref).toList();
    }

    // ---- 共用 ----

    private boolean canEdit(TeamSubject subject, CurrentUser me) {
        return me.has(Permission.PRODUCT_MANAGE) || teams.isManager(subject, me);
    }

    private void requireEdit(TeamSubject subject, CurrentUser me) {
        if (!canEdit(subject, me)) {
            throw new AccessDeniedException("不是研發主管或團隊經理");
        }
    }

    private static void requireSamePhase(Long requested, long current) {
        if (requested != null && requested != current) {
            throw ApiException.conflict("phase_review_required", "階段不能直接修改，請建立階段審查單");
        }
    }

    private static void requirePeriod(LocalDate start, LocalDate end) {
        if (end.isBefore(start)) {
            throw ApiException.invalid("endDate", "invalid_period", "結束日期不能早於開始日期");
        }
    }

    private Product requireProduct(long id) {
        Product p = mapper.findProduct(id);
        if (p == null) {
            throw ApiException.notFound("產品");
        }
        return p;
    }

    private Project requireProject(long id) {
        Project p = mapper.findProject(id);
        if (p == null) {
            throw ApiException.notFound("專案");
        }
        return p;
    }

    private static Ref ref(ProjectProductRow r) {
        return new Ref(r.id(), r.code(), r.name());
    }

    private static AuditService.Target target(Product p) {
        return new AuditService.Target(AuditSubject.PRODUCT, p.id(), p.code());
    }

    private static AuditService.Target target(Project p) {
        return new AuditService.Target(AuditSubject.PROJECT, p.id(), p.code());
    }

    private static Map<String, Object> snapshot(Product p) {
        return Map.of("code", p.code(), "name", p.name(), "description", p.description(), "phase", p.phaseLabel());
    }

    private static Map<String, Object> snapshot(Project p, List<Ref> products) {
        return Map.of("code", p.code(), "name", p.name(), "startDate", p.startDate().toString(), "endDate",
                p.endDate().toString(), "phase", p.phaseLabel(), "products", products.stream().map(Ref::code).toList());
    }
}
