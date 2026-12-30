package com.freeplm.form;

import com.freeplm.form.FormMapper.FormFilter;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 單據統計。篩選條件與單據清單相同，因此點選件數後的清單筆數會一致。 */
@Mapper
interface FormStatsMapper {

    /** label 與 category 取自單據使用過的最新設定。 */
    record StateRow(long typeId, String typeCode, String typeName, String state, String label, StateCategory category, int count) {
    }

    /** month 格式為 2026-01。 */
    record MonthRow(String month, int created, int closed) {
    }

    record DurationRow(long typeId, String typeCode, String typeName, int count, double averageDays) {
    }

    String TYPE_NAME = "(SELECT name FROM form_type_version WHERE form_type_id = t.id ORDER BY version_no DESC LIMIT 1) AS type_name";

    @Select("<script>SELECT t.id AS type_id, t.code AS type_code, " + TYPE_NAME + """
            , f.state_code AS state, (array_agg(s.label ORDER BY v.version_no DESC))[1] AS label,
                   (array_agg(s.category ORDER BY v.version_no DESC))[1] AS category, count(*) AS count
            """ + FormMapper.FROM + FormMapper.FILTER + """
            GROUP BY t.id, f.state_code ORDER BY t.id, min(s.sort_order), f.state_code
            </script>""")
    List<StateRow> countByState(@Param("f") FormFilter filter, @Param("today") LocalDate today);

    /** 自 from 所屬月份到 today 所屬月份，沒有單據的月份為 0。以台北時間分月。 */
    @Select("<script>WITH x AS (SELECT f.created_at, f.closed_at " + FormMapper.FROM + FormMapper.FILTER + """
            ), d AS (
                SELECT date_trunc('month', created_at AT TIME ZONE 'Asia/Taipei') AS month, 1 AS created, 0 AS closed FROM x
                UNION ALL SELECT date_trunc('month', closed_at AT TIME ZONE 'Asia/Taipei'), 0, 1 FROM x WHERE closed_at IS NOT NULL)
            SELECT to_char(m, 'YYYY-MM') AS month, COALESCE(sum(d.created), 0) AS created, COALESCE(sum(d.closed), 0) AS closed
            FROM generate_series(date_trunc('month', #{from}::date::timestamp), date_trunc('month', #{today}::date::timestamp),
                                 interval '1 month') m
            LEFT JOIN d ON d.month = m GROUP BY m ORDER BY m
            </script>""")
    List<MonthRow> countByMonth(@Param("f") FormFilter filter, @Param("from") LocalDate from, @Param("today") LocalDate today);

    /** 由首次送簽到核准的平均天數；退回後重新送簽的時間也計入。只計算在期間內核准的單據。 */
    @Select("<script>WITH x AS (SELECT f.id, t.id AS type_id, t.code AS type_code, " + TYPE_NAME + " " + FormMapper.FROM + FormMapper.FILTER + """
            ), d AS (
                SELECT x.*, a.first_at, a.approved_at FROM x JOIN LATERAL (
                    SELECT min(submitted_at) AS first_at, max(finished_at) FILTER (WHERE status = 'APPROVED') AS approved_at
                    FROM approval_instance WHERE form_id = x.id) a ON true)
            SELECT type_id, type_code, type_name, count(*) AS count,
                   avg(extract(epoch FROM approved_at - first_at) / 86400)::float8 AS average_days
            FROM d WHERE (approved_at AT TIME ZONE 'Asia/Taipei')::date BETWEEN #{from} AND #{to}
            GROUP BY type_id, type_code, type_name ORDER BY type_id
            </script>""")
    List<DurationRow> averageDays(@Param("f") FormFilter filter, @Param("from") LocalDate from, @Param("to") LocalDate to,
            @Param("today") LocalDate today);
}
