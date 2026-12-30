package com.freeplm.storage;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface StorageMapper {

    enum LocationStatus {
        WRITABLE, READ_ONLY, DISABLED
    }

    record Location(long id, String name, String path, boolean current, LocationStatus status, int warnPercent,
            Instant warnedAt, long fileCount, int version) {
    }

    record FileRow(long id, String name, String contentType, long size, String sha256, UUID storageKey,
            String locationName, String locationPath, LocationStatus locationStatus, Instant createdAt,
            String createdByName) {
    }

    String LOCATION = """
            SELECT l.id, l.name, l.path, l.is_current AS current, l.status, l.warn_percent, l.warned_at, l.version,
                   (SELECT count(*) FROM stored_file f WHERE f.location_id = l.id) AS file_count
            FROM storage_location l
            """;

    @Select(LOCATION + "ORDER BY l.id")
    List<Location> findLocations();

    @Select(LOCATION + "WHERE l.id = #{id}")
    Location findLocation(@Param("id") long id);

    @Select(LOCATION + "WHERE l.is_current")
    Location findCurrent();

    @Select("SELECT EXISTS (SELECT 1 FROM storage_location WHERE name = #{name} AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})")
    boolean nameExists(@Param("name") String name, @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO storage_location (name, path, is_current, warn_percent, created_by, updated_by)
            VALUES (#{name}, #{path}, #{current}, #{warnPercent}, #{actorId,jdbcType=BIGINT}, #{actorId,jdbcType=BIGINT})
            RETURNING id
            """)
    long insertLocation(@Param("name") String name, @Param("path") String path, @Param("current") boolean current,
            @Param("warnPercent") int warnPercent, @Param("actorId") Long actorId);

    @Update("""
            UPDATE storage_location SET name = #{name}, status = #{status}, warn_percent = #{warnPercent},
                   version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version}
            """)
    int updateLocation(@Param("id") long id, @Param("name") String name, @Param("status") LocationStatus status,
            @Param("warnPercent") int warnPercent, @Param("version") int version, @Param("actorId") long actorId);

    @Update("UPDATE storage_location SET is_current = false, version = version + 1 WHERE is_current")
    void clearCurrent();

    @Update("""
            UPDATE storage_location SET is_current = true, version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id}
            """)
    void setCurrent(@Param("id") long id, @Param("actorId") long actorId);

    @Delete("DELETE FROM storage_location WHERE id = #{id} AND version = #{version}")
    int deleteLocation(@Param("id") long id, @Param("version") int version);

    /** 回傳 1 代表由這次標示，只有這一次需要通知。 */
    @Update("UPDATE storage_location SET warned_at = now() WHERE id = #{id} AND warned_at IS NULL")
    int markWarned(@Param("id") long id);

    @Update("UPDATE storage_location SET warned_at = NULL WHERE id = #{id} AND warned_at IS NOT NULL")
    void clearWarned(@Param("id") long id);

    @Select(affectData = true, value = """
            INSERT INTO stored_file (location_id, storage_key, original_name, content_type, size_bytes, sha256, created_by)
            VALUES (#{locationId}, #{key}, #{name}, #{contentType}, #{size}, #{sha256}, #{actorId}) RETURNING id
            """)
    long insertFile(@Param("locationId") long locationId, @Param("key") UUID key, @Param("name") String name,
            @Param("contentType") String contentType, @Param("size") long size, @Param("sha256") String sha256,
            @Param("actorId") long actorId);

    @Select("""
            <script>
            SELECT f.id, f.original_name AS name, f.content_type, f.size_bytes AS size, f.sha256, f.storage_key,
                   l.name AS location_name, l.path AS location_path, l.status AS location_status, f.created_at,
                   u.display_name AS created_by_name
            FROM stored_file f JOIN storage_location l ON l.id = f.location_id LEFT JOIN app_user u ON u.id = f.created_by
            WHERE f.id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            </script>
            """)
    List<FileRow> findFiles(@Param("ids") Collection<Long> ids);
}
