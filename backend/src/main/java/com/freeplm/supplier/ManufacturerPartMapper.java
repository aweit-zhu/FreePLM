package com.freeplm.supplier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface ManufacturerPartMapper {

    /** purchased 為最新版次的來源是外購。 */
    record PartHead(long id, String partNumber, Long createdBy, boolean purchased, boolean obsolete) {
    }

    record Mpn(long id, long partId, long manufacturerId, String manufacturerCode, String manufacturerName, boolean manufacturerActive,
            String mpn, MpnStatus status, int priority, String statusReason, String statusByName, Instant statusAt, int version) {

        String text() {
            return manufacturerName + " " + mpn;
        }
    }

    /** unitPrice 與 minOrderQty 不含尾端的 0。expired 為有效期間已過，upcoming 為尚未開始。 */
    record Quote(long id, long manufacturerPartId, long supplierId, String supplierName, boolean supplierActive, String unitPrice,
            String currency, String minOrderQty, int leadTimeDays, LocalDate validFrom, LocalDate validTo, boolean expired,
            boolean upcoming, int version) {

        String text() {
            return supplierName + " " + currency + " " + unitPrice + "，最小訂購量 " + minOrderQty + "，交期 " + leadTimeDays + " 天，"
                    + validFrom + "～" + (validTo == null ? "" : validTo);
        }
    }

    record QuoteContent(long supplierId, BigDecimal unitPrice, String currency, BigDecimal minOrderQty, int leadTimeDays,
            LocalDate validFrom, LocalDate validTo) {
    }

    String PART = """
            SELECT p.id, p.part_number, p.created_by,
                   (SELECT r.source = 'BUY' FROM part_revision r WHERE r.part_id = p.id ORDER BY r.rev_seq DESC LIMIT 1) AS purchased,
                   COALESCE(p.obsolete_from <= #{today}, false) AS obsolete
            FROM part p WHERE p.id = #{id}
            """;

    @Select(PART)
    PartHead findPart(@Param("id") long id, @Param("today") LocalDate today);

    @Select(affectData = true, value = PART + "FOR UPDATE OF p")
    PartHead lockPart(@Param("id") long id, @Param("today") LocalDate today);

    // ---- 製造商料號 ----

    String MPN = """
            SELECT m.id, m.part_id, m.manufacturer_id, c.code AS manufacturer_code, c.name AS manufacturer_name,
                   c.active AS manufacturer_active, m.mpn, m.status, m.priority, m.status_reason, u.display_name AS status_by_name,
                   m.status_at, m.version
            FROM manufacturer_part m JOIN company c ON c.id = m.manufacturer_id LEFT JOIN app_user u ON u.id = m.status_by
            """;

    @Select(MPN + "WHERE m.part_id = #{partId} ORDER BY m.priority, m.id")
    List<Mpn> findByPart(@Param("partId") long partId);

    @Select(MPN + "WHERE m.id = #{id}")
    Mpn findById(@Param("id") long id);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM manufacturer_part WHERE part_id = #{partId} AND manufacturer_id = #{manufacturerId}
                           AND mpn_normalized = normalize_text(#{mpn}) AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})
            """)
    boolean exists(@Param("partId") long partId, @Param("manufacturerId") long manufacturerId, @Param("mpn") String mpn,
            @Param("exceptId") Long exceptId);

    /** priority 為 null 時排在最後。 */
    @Select(affectData = true, value = """
            INSERT INTO manufacturer_part (part_id, manufacturer_id, mpn, priority, created_by, updated_by)
            VALUES (#{partId}, #{manufacturerId}, #{mpn}, COALESCE(#{priority,jdbcType=INTEGER},
                    (SELECT COALESCE(max(priority), 0) + 1 FROM manufacturer_part WHERE part_id = #{partId})), #{actorId}, #{actorId})
            RETURNING id
            """)
    long insert(@Param("partId") long partId, @Param("manufacturerId") long manufacturerId, @Param("mpn") String mpn,
            @Param("priority") Integer priority, @Param("actorId") long actorId);

    @Update("""
            UPDATE manufacturer_part SET manufacturer_id = #{manufacturerId}, mpn = #{mpn}, priority = #{priority},
                   updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("manufacturerId") long manufacturerId, @Param("mpn") String mpn,
            @Param("priority") int priority, @Param("version") int version, @Param("actorId") long actorId);

    @Update("""
            UPDATE manufacturer_part SET status = #{status}, status_reason = #{reason}, status_by = #{actorId}, status_at = now(),
                   updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateStatus(@Param("id") long id, @Param("status") MpnStatus status, @Param("reason") String reason,
            @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM manufacturer_part WHERE id = #{id} AND version = #{version} AND status = 'EVALUATING'")
    int delete(@Param("id") long id, @Param("version") int version);

    // ---- 報價 ----

    String QUOTE = """
            SELECT q.id, q.manufacturer_part_id, q.supplier_id, c.name AS supplier_name, c.active AS supplier_active,
                   trim_scale(q.unit_price)::text AS unit_price, q.currency, trim_scale(q.min_order_qty)::text AS min_order_qty,
                   q.lead_time_days, q.valid_from, q.valid_to, COALESCE(q.valid_to < #{today}, false) AS expired,
                   q.valid_from > #{today} AS upcoming, q.version
            FROM supplier_quote q JOIN company c ON c.id = q.supplier_id
            """;

    /** 有效的報價在前，同一供應商由新到舊。 */
    @Select(QUOTE + """
            JOIN manufacturer_part m ON m.id = q.manufacturer_part_id WHERE m.part_id = #{partId}
            ORDER BY expired, c.name, q.valid_from DESC, q.id
            """)
    List<Quote> findQuotes(@Param("partId") long partId, @Param("today") LocalDate today);

    @Select(QUOTE + "WHERE q.id = #{id}")
    Quote findQuote(@Param("id") long id, @Param("today") LocalDate today);

    @Select(affectData = true, value = """
            INSERT INTO supplier_quote (manufacturer_part_id, supplier_id, unit_price, currency, min_order_qty, lead_time_days,
                                        valid_from, valid_to, created_by, updated_by)
            VALUES (#{mpnId}, #{q.supplierId}, #{q.unitPrice}, #{q.currency}, #{q.minOrderQty}, #{q.leadTimeDays}, #{q.validFrom},
                    #{q.validTo,jdbcType=DATE}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertQuote(@Param("mpnId") long mpnId, @Param("q") QuoteContent quote, @Param("actorId") long actorId);

    @Update("""
            UPDATE supplier_quote SET supplier_id = #{q.supplierId}, unit_price = #{q.unitPrice}, currency = #{q.currency},
                   min_order_qty = #{q.minOrderQty}, lead_time_days = #{q.leadTimeDays}, valid_from = #{q.validFrom},
                   valid_to = #{q.validTo,jdbcType=DATE}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateQuote(@Param("id") long id, @Param("q") QuoteContent quote, @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM supplier_quote WHERE id = #{id} AND version = #{version}")
    int deleteQuote(@Param("id") long id, @Param("version") int version);
}
