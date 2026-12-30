package com.freeplm.approval;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 簽核代理人。代理權在操作當下判斷，不改寫任務的簽核人，因此不會轉移給代理人的代理人。 */
@Service
public class DelegationService {

    record Delegation(long id, long delegatorId, String delegatorName, long delegateId, String delegateName, LocalDate startDate,
            LocalDate endDate) {
    }

    /** mine 為自己指定的代理人，forMe 為由自己代理的人。只包含尚未結束的設定。 */
    record Delegations(List<Delegation> mine, List<Delegation> forMe) {
    }

    @Mapper
    interface DelegationMapper {

        String SELECT = """
                SELECT d.id, d.delegator_id, a.display_name AS delegator_name, d.delegate_id, b.display_name AS delegate_name,
                       d.start_date, d.end_date
                FROM approval_delegation d JOIN app_user a ON a.id = d.delegator_id JOIN app_user b ON b.id = d.delegate_id
                """;

        @Select(SELECT + "WHERE (d.delegator_id = #{id} OR d.delegate_id = #{id}) AND d.end_date >= #{today} ORDER BY d.start_date, d.id")
        List<Delegation> findOf(@Param("id") long userId, @Param("today") LocalDate today);

        @Select(SELECT + "WHERE d.id = #{id}")
        Delegation find(@Param("id") long id);

        /** 同一人的代理設定依序新增，避免期間重疊。 */
        @Select("SELECT id FROM app_user WHERE id = #{id} FOR UPDATE")
        Long lockUser(@Param("id") long id);

        @Select("SELECT active FROM app_user WHERE id = #{id}")
        Boolean findActive(@Param("id") long id);

        @Select(affectData = true, value = """
                INSERT INTO approval_delegation (delegator_id, delegate_id, start_date, end_date)
                VALUES (#{delegatorId}, #{delegateId}, #{start}, #{end}) RETURNING id
                """)
        @Options(flushCache = FlushCachePolicy.TRUE)
        long insert(@Param("delegatorId") long delegatorId, @Param("delegateId") long delegateId, @Param("start") LocalDate start,
                @Param("end") LocalDate end);

        @Delete("DELETE FROM approval_delegation WHERE id = #{id}")
        void delete(@Param("id") long id);

        @Select("""
                <script>
                SELECT DISTINCT d.delegate_id FROM approval_delegation d JOIN app_user u ON u.id = d.delegate_id AND u.active
                WHERE #{today} BETWEEN d.start_date AND d.end_date AND d.delegator_id IN
                <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
                </script>
                """)
        List<Long> findDelegates(@Param("ids") Collection<Long> delegatorIds, @Param("today") LocalDate today);
    }

    private final DelegationMapper mapper;
    private final AuditService audit;

    DelegationService(DelegationMapper mapper, AuditService audit) {
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Delegations find(long userId) {
        List<Delegation> all = mapper.findOf(userId, BusinessDate.today());
        return new Delegations(all.stream().filter(d -> d.delegatorId() == userId).toList(),
                all.stream().filter(d -> d.delegateId() == userId).toList());
    }

    @Transactional
    public Delegations create(long userId, long delegateId, LocalDate start, LocalDate end) {
        LocalDate today = BusinessDate.today();
        if (delegateId == userId) {
            throw ApiException.invalid("delegateId", "self_delegation", "不能指定自己為代理人");
        }
        if (!Boolean.TRUE.equals(mapper.findActive(delegateId))) {
            throw ApiException.invalid("delegateId", "user_unavailable", "這位人員不存在或已停用");
        }
        if (end.isBefore(start) || end.isBefore(today)) {
            throw ApiException.invalid("endDate", "invalid_period", "結束日期不能早於開始日期或今天");
        }
        mapper.lockUser(userId);
        if (mapper.findOf(userId, today).stream().anyMatch(d -> d.delegatorId() == userId && !start.isAfter(d.endDate())
                && !end.isBefore(d.startDate()))) {
            throw ApiException.invalid("startDate", "overlapping", "這段期間已經有代理人，請先移除原本的設定");
        }
        Delegation created = mapper.find(mapper.insert(userId, delegateId, start, end));
        audit.record(userId, AuditAction.CREATE, target(created), null, snapshot(created), null);
        return find(userId);
    }

    @Transactional
    public Delegations delete(long id, long userId) {
        Delegation d = mapper.find(id);
        if (d == null || d.delegatorId() != userId) {
            throw ApiException.notFound("代理設定");
        }
        mapper.delete(id);
        audit.record(userId, AuditAction.DELETE, target(d), snapshot(d), null, null);
        return find(userId);
    }

    /** 目前是否為指定人員的代理人。 */
    public boolean active(long delegateId, long delegatorId) {
        return mapper.findDelegates(List.of(delegatorId), BusinessDate.today()).contains(delegateId);
    }

    public List<Long> delegatesOf(Collection<Long> delegatorIds) {
        return delegatorIds.isEmpty() ? List.of() : mapper.findDelegates(delegatorIds, BusinessDate.today());
    }

    private static AuditService.Target target(Delegation d) {
        return new AuditService.Target(AuditSubject.APPROVAL_DELEGATION, d.id(), d.delegatorName());
    }

    private static Map<String, Object> snapshot(Delegation d) {
        return Map.of("delegate", d.delegateName(), "startDate", d.startDate().toString(), "endDate", d.endDate().toString());
    }
}
