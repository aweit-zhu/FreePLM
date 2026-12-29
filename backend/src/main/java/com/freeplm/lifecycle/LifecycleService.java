package com.freeplm.lifecycle;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 產品與專案的階段。建立後只能經由階段審查單改變。 */
@Service
public class LifecycleService {

    public record Phase(long id, String code, String label, String category, boolean requiresEc) {
    }

    public record PhaseEntry(long id, String label, Instant enteredAt) {
    }

    /** phases 為建立時所套用設定的全部階段，依順序排列。 */
    public record PhaseProgress(long currentId, List<Phase> phases, List<PhaseEntry> history) {
    }

    private final LifecycleMapper mapper;

    LifecycleService(LifecycleMapper mapper) {
        this.mapper = mapper;
    }

    /** 目前使用中設定的階段，供清單篩選。 */
    public List<Phase> activePhases(TeamSubject.Kind kind) {
        return mapper.findActivePhases(kind);
    }

    /** 新建立的產品或專案所在的階段。 */
    public long initialPhase(TeamSubject.Kind kind) {
        return mapper.findActivePhases(kind).get(0).id();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enter(TeamSubject subject, long phaseId) {
        mapper.insertHistory(subject, phaseId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteHistory(TeamSubject subject) {
        mapper.deleteHistory(subject);
    }

    public PhaseProgress progress(TeamSubject subject, long currentPhaseId) {
        return new PhaseProgress(currentPhaseId, mapper.findSiblings(currentPhaseId), mapper.findHistory(subject));
    }
}
