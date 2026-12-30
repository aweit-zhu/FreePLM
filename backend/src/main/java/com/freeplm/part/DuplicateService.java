package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.part.DuplicateMapper.ImportMatch;
import com.freeplm.part.DuplicateMapper.ImportRow;
import com.freeplm.part.DuplicateMapper.Match;
import com.freeplm.part.DuplicateMapper.MatchKind;
import com.freeplm.part.DuplicateMapper.PendingWaiver;
import com.freeplm.part.DuplicateMapper.PersonRow;
import com.freeplm.part.DuplicateMapper.Waiver;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 一料多號檢查。完全相同時阻擋，除非已放行；相似時列出，並須在送簽前填寫理由。
 *
 * <p>完全相同的零件無法先建立再放行，因此放行者在既有零件上指定可以建立的人與原因，該使用者儲存時才成為一組。
 */
@Service
public class DuplicateService {

    /** 比對用的內容。partId 為自己的編號，新零件為 null。 */
    record Content(Long partId, long categoryId, String name, String specification) {
    }

    record MatchView(Match part, List<Waiver> waivers) {
    }

    record DuplicateView(List<MatchView> matches, List<PendingWaiver> pending) {
    }

    private static final int LIMIT = 20;

    private final DuplicateMapper mapper;
    private final double threshold;
    private final JsonMapper json;

    DuplicateService(DuplicateMapper mapper, @Value("${freeplm.part.similarity-threshold}") double threshold,
            JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
        this.threshold = threshold;
    }

    /** 最相似的零件，完全相同者在前。 */
    List<Match> find(Content c) {
        return mapper.findMatches(c.partId(), c.categoryId(), c.name(), c.specification(), threshold,
                BusinessDate.today(), LIMIT);
    }

    /** 匯入檔各列與既有零件及檔案內其他列的比對。已放行的零件仍須由畫面建立。 */
    List<ImportMatch> findForImport(List<ImportRow> rows, boolean similar) {
        if (rows.isEmpty()) {
            return List.of();
        }
        JsonNode input = json.valueToTree(rows);
        List<ImportMatch> matches = new ArrayList<>(mapper.findImportMatches(input, BusinessDate.today()));
        if (similar) {
            Set<Integer> exact = matches.stream().map(ImportMatch::row).collect(Collectors.toSet());
            SimilarParts parts = new SimilarParts(mapper.findPartTrigrams(BusinessDate.today()), threshold);
            mapper.findRowTrigrams(input).stream().filter(r -> !exact.contains(r.row())).forEach(r -> matches.addAll(parts.find(r)));
        }
        return matches;
    }

    /**
     * 完全相同且未放行時拒絕，並回傳儲存後要使用的放行。呼叫前須取得 PART_IDENTITY 鎖。
     *
     * @param creatorId 零件的建立者，不能使用自己核准的放行
     */
    List<Long> requireAllowed(Content content, Long creatorId, long actorId) {
        List<Long> waived = content.partId() == null ? List.of() : waivedParts(content.partId());
        List<Long> toUse = new ArrayList<>();
        List<Match> blocked = new ArrayList<>();
        for (Match m : exact(content)) {
            if (waived.contains(m.id())) {
                continue;
            }
            PendingWaiver pending = mapper.findPendingFor(m.id(), actorId);
            if (pending != null && !Long.valueOf(pending.approvedBy()).equals(creatorId)) {
                toUse.add(pending.id());
            } else {
                blocked.add(m);
            }
        }
        if (!blocked.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "duplicate_part", message(blocked),
                    blocked.stream().map(m -> new FieldError("name", "duplicate_part", m.partNumber())).toList());
        }
        return toUse;
    }

    private static String message(List<Match> blocked) {
        String numbers = blocked.stream().map(Match::partNumber).collect(Collectors.joining("、"));
        String mpns = blocked.stream().map(Match::sharedMpn).filter(Objects::nonNull).distinct().collect(Collectors.joining("、"));
        return (mpns.isEmpty() ? "已有完全相同的零件 " + numbers + "，不能重複建立"
                : "製造商料號 " + mpns + " 已屬於零件 " + numbers + "，不能重複使用") + "。確實需要兩個料號時，請文管到該零件放行";
    }

    /**
     * 製造商料號已屬於其他未停用零件且未放行時拒絕。於寫入製造商料號之後呼叫，呼叫前須取得 PART_IDENTITY 鎖。
     *
     * @param creatorId 零件的建立者，不能使用自己核准的放行
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireMpnAllowed(long partId, Long creatorId, long actorId) {
        // 沒有這個分類，因此只會比對製造商料號
        useWaivers(requireAllowed(new Content(partId, -1, "", ""), creatorId, actorId), partId);
    }

    void useWaivers(List<Long> waiverIds, long partId) {
        waiverIds.forEach(id -> mapper.useWaiver(id, partId));
    }

    DuplicateView view(Content content) {
        List<Waiver> waivers = mapper.findWaivers(content.partId());
        return new DuplicateView(
                find(content).stream()
                        .map(m -> new MatchView(m, waivers.stream().filter(w -> w.otherId() == m.id()).toList())).toList(),
                mapper.findPending(content.partId()));
    }

    /** 送簽時檢查：完全相同但未放行，或相似但沒有理由。 */
    List<FieldError> findProblems(Content content) {
        return view(content).matches().stream().filter(m -> !isExplained(m)).map(m -> {
            boolean exact = m.part().kind() == MatchKind.EXACT;
            return new FieldError(null, exact ? "duplicate_part" : "similar_reason_required",
                    m.part().describe() + (exact ? "，尚未放行" : "，須填寫理由"));
        }).toList();
    }

    static boolean isExplained(MatchView m) {
        return m.waivers().stream().anyMatch(w -> m.part().kind() == MatchKind.SIMILAR || w.kind() == MatchKind.EXACT);
    }

    /** 為目前列出的相似零件填寫理由，回傳對方的料號。 */
    List<String> explain(Content content, Set<Long> otherIds, String reason, long actorId) {
        List<Match> matches = find(content).stream()
                .filter(m -> m.kind() == MatchKind.SIMILAR && otherIds.contains(m.id())).toList();
        if (otherIds.isEmpty() || matches.size() != otherIds.size()) {
            throw ApiException.conflict("not_similar", "相似零件的清單已改變，請重新載入後再試");
        }
        matches.forEach(m -> mapper.saveReason(content.partId(), m.id(), reason, actorId));
        return matches.stream().map(Match::partNumber).toList();
    }

    /** 允許 userId 建立與這個零件完全相同的零件，回傳被放行者的姓名。 */
    String waive(PartMapper.Part part, long userId, String reason, CurrentUser me) {
        if (userId == me.id() || Long.valueOf(me.id()).equals(part.createdBy())) {
            throw ApiException.forbidden("own_part", "不能放行自己建立的零件，請由其他有放行權限的人處理");
        }
        PersonRow person = mapper.findPerson(userId);
        if (person == null || !person.active()) {
            throw ApiException.invalid("userId", "user_unavailable", "這位人員不存在或已停用");
        }
        if (mapper.findPendingFor(part.id(), userId) != null) {
            throw ApiException.invalid("userId", "already_waived", "已經放行給" + person.displayName() + "，尚未使用");
        }
        mapper.insertPending(part.id(), reason, userId, me.id());
        return person.displayName();
    }

    private List<Match> exact(Content content) {
        // 門檻設為不可能達到的值，只取完全相同者，且不受筆數上限影響
        return mapper.findMatches(content.partId(), content.categoryId(), content.name(), content.specification(), 2,
                BusinessDate.today(), Integer.MAX_VALUE);
    }

    private List<Long> waivedParts(long partId) {
        return mapper.findWaivers(partId).stream().filter(w -> w.kind() == MatchKind.EXACT).map(Waiver::otherId).toList();
    }
}
