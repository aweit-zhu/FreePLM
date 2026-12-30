package com.freeplm.lifecycle;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 產品與專案的階段。建立後只能經由階段審查單改變。 */
@Service
public class LifecycleService {

    public record Phase(long id, String code, String label, String category, boolean requiresEc) {
    }

    /** formId 與 formNumber 為依據的階段審查單，初始階段為空。 */
    public record PhaseEntry(long id, String label, Instant enteredAt, Long formId, String formNumber) {
    }

    /** phases 為建立時所套用設定的全部階段，依順序排列。 */
    public record PhaseProgress(long currentId, List<Phase> phases, List<PhaseEntry> history) {
    }

    private final LifecycleMapper mapper;

    LifecycleService(LifecycleMapper mapper) {
        this.mapper = mapper;
    }

    /** 供清單篩選的階段：使用中的設定，加上既有產品或專案仍停留、但新設定已沒有的階段。 */
    public List<Phase> filterPhases(TeamSubject.Kind kind) {
        Map<String, Phase> phases = new LinkedHashMap<>();
        mapper.findActivePhases(kind).forEach(p -> phases.put(p.code(), p));
        mapper.findOccupiedPhases(kind).forEach(p -> phases.putIfAbsent(p.code(), p));
        return List.copyOf(phases.values());
    }

    /** 新建立的產品或專案所在的階段。 */
    public long initialPhase(TeamSubject.Kind kind) {
        return mapper.findActivePhases(kind).get(0).id();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enter(TeamSubject subject, long phaseId) {
        mapper.insertHistory(subject, phaseId, null);
    }

    /** 依核准的階段審查單改變階段。closed 為專案結案。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void advance(TeamSubject subject, long phaseId, boolean closed, long formId, Long actorId) {
        if (subject.kind() == TeamSubject.Kind.PRODUCT) {
            mapper.updateProductPhase(subject.id(), phaseId, actorId);
        } else {
            mapper.updateProjectPhase(subject.id(), phaseId, closed, actorId);
        }
        mapper.insertHistory(subject, phaseId, formId);
    }

    /** 與指定階段屬於同一份設定的所有階段，依順序排列。 */
    public List<Phase> phasesWith(long phaseId) {
        return mapper.findSiblings(phaseId);
    }

    /** 已結案或已取消的專案；產品一律為 false。 */
    public boolean isClosed(TeamSubject subject) {
        return subject.kind() == TeamSubject.Kind.PROJECT && mapper.isProjectClosed(subject.id());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteHistory(TeamSubject subject) {
        mapper.deleteHistory(subject);
    }

    public PhaseProgress progress(TeamSubject subject, long currentPhaseId) {
        return new PhaseProgress(currentPhaseId, mapper.findSiblings(currentPhaseId), mapper.findHistory(subject));
    }
}
