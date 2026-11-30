package ownwise;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A deleted asset can be restored for a limited time. After the retention period (90 days by default)
 * the asset and everything recorded under it are removed permanently.
 */
@Component
class DeletedAssetPurge {
    static final int DEFAULT_DAYS = 90;
    private static final Logger LOG = LoggerFactory.getLogger(DeletedAssetPurge.class);

    @Configuration
    @EnableScheduling
    static class Schedule {}

    private final JdbcClient db;
    private final int days;

    DeletedAssetPurge(JdbcClient db, @Value("${ownwise.deleted-asset-retention-days:" + DEFAULT_DAYS + "}") int days) {
        this.db = db;
        this.days = Math.max(1, days);
    }

    /** Runs shortly after startup and then every six hours. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 6 * 60 * 60 * 1000)
    void scheduled() {
        try {
            int removed = purge();
            if (removed > 0) LOG.info("Permanently removed {} assets deleted more than {} days ago", removed, days);
        } catch (RuntimeException error) {
            LOG.warn("Deleted-asset cleanup failed ({})", error.getClass().getSimpleName());
        }
    }

    /** Permanently removes assets deleted longer ago than the retention period. Returns how many were removed. */
    @Transactional
    public int purge() {
        var expired = db.sql("""
                SELECT id FROM asset
                WHERE deleted_at IS NOT NULL AND deleted_at < now() - make_interval(days => :days)
                FOR UPDATE
                """).param("days", days).query(java.util.UUID.class).list();
        if (expired.isEmpty()) return 0;
        // Children first: part work refers to visits and parts, and parts refer to the part they replaced.
        for (String table : new String[] {"part_action", "warranty", "service_event", "asset_image", "asset_part"}) {
            db.sql("DELETE FROM " + table + " WHERE asset_id IN (:ids)").param("ids", expired).update();
        }
        return db.sql("DELETE FROM asset WHERE id IN (:ids)").param("ids", expired).update();
    }
}
