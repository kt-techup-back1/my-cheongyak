package kr.co.mycheongyak.housing.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CorrectionIncidentOutboxRepository {
    private final JdbcTemplate jdbc;

    public CorrectionIncidentOutboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean insert(String key, Payload event) {
        return jdbc.update("""
                insert into correction_incident_outbox (incident_key, announcement_id, announcement_revision,
                    evidence_authority, evidence_reference, lineage_linked, schedule_changed, change_categories, change_summary)
                values (?, ?, ?, ?, ?, ?, ?, string_to_array(?, ','), ?)
                on conflict (incident_key) do nothing
                """, key, event.announcementId(), event.announcementRevision(), event.authority(), event.reference(),
                event.lineageLinked(), event.scheduleChanged(), categoryText(event), event.summary()) == 1;
    }

    public Entry lockByKey(String key) {
        return jdbc.queryForObject("select * from correction_incident_outbox where incident_key = ? for update",
                CorrectionIncidentOutboxRepository::entry, key);
    }

    public Optional<Entry> lockById(long id) {
        return jdbc.query("select * from correction_incident_outbox where id = ? for update",
                CorrectionIncidentOutboxRepository::entry, id).stream().findFirst();
    }

    public void replace(Entry row, Payload enriched) {
        jdbc.update("""
                update correction_incident_outbox
                set announcement_revision = ?, lineage_linked = ?, schedule_changed = ?,
                    change_categories = string_to_array(?, ','), change_summary = ?, status = 'PENDING',
                    revision_seq = revision_seq + 1, lease_token = null, lease_until = null
                where id = ?
                """, enriched.announcementRevision(), enriched.lineageLinked(), enriched.scheduleChanged(),
                categoryText(enriched), enriched.summary(), row.id());
    }

    public void markConflict(long id) {
        jdbc.update("""
                update correction_incident_outbox
                set status = 'CONFLICT', revision_seq = revision_seq + 1, lease_token = null, lease_until = null
                where id = ?
                """, id);
    }

    public Optional<Entry> claim(UUID token, long leaseMillis) {
        return jdbc.query("""
                update correction_incident_outbox
                set status = 'PROCESSING', lease_token = ?,
                    lease_until = clock_timestamp() + ? * interval '1 millisecond'
                where id = (
                    select id from correction_incident_outbox
                    where status = 'PENDING' or (status = 'PROCESSING' and lease_until <= clock_timestamp())
                    order by id limit 1 for update skip locked
                )
                returning *
                """, CorrectionIncidentOutboxRepository::entry, token, leaseMillis).stream().findFirst();
    }

    public OffsetDateTime databaseNow() {
        return jdbc.queryForObject("select clock_timestamp()", (rs, rowNum) -> rs.getObject(1, OffsetDateTime.class));
    }

    public void markProcessed(long id) {
        jdbc.update("""
                update correction_incident_outbox
                set status = 'PROCESSED', lease_token = null, lease_until = null
                where id = ?
                """, id);
    }

    private static String categoryText(Payload event) {
        return event.categories() == null ? null : String.join(",", event.categories());
    }

    private static Entry entry(ResultSet row, int index) throws SQLException {
        var array = row.getArray("change_categories");
        List<String> categories = null;
        if (array != null) {
            try {
                categories = List.copyOf(Arrays.asList((String[]) array.getArray()));
            } finally {
                array.free();
            }
        }
        var payload = new Payload(row.getLong("announcement_id"), row.getLong("announcement_revision"),
                row.getString("evidence_authority"), row.getString("evidence_reference"), row.getBoolean("lineage_linked"),
                row.getBoolean("schedule_changed"), categories, row.getString("change_summary"));
        return new Entry(row.getLong("id"), row.getLong("revision_seq"), State.valueOf(row.getString("status")),
                row.getObject("lease_token", UUID.class), row.getObject("lease_until", OffsetDateTime.class), payload);
    }

    public enum State { PENDING, PROCESSING, PROCESSED, CONFLICT }

    public record Entry(long id, long revisionSeq, State state, UUID leaseToken, OffsetDateTime leaseUntil, Payload payload) {
    }

    public record Payload(long announcementId, long announcementRevision, String authority, String reference,
                          boolean lineageLinked, boolean scheduleChanged, List<String> categories, String summary) {
    }
}
