package edu.campus.activity.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static edu.campus.activity.model.Campus.*;
import static edu.campus.activity.repository.CampusStore.*;

public final class EnrollmentRepository {

    private final Connection db;

    EnrollmentRepository(Connection db) {
        this.db = db;
    }

    public record Schedule(LocalDateTime opens, LocalDateTime closes, LocalDateTime start,
                            LocalDateTime end, int capacity) {}


    public Schedule lockActivity(long activity) throws SQLException {
        Schedule event;
        try (var lock = db.prepareStatement("""
                SELECT registration_start, registration_end, event_start, event_end, capacity
                FROM activities WHERE id = ? AND status = 'APPROVED' FOR UPDATE
                """)) {
            lock.setLong(1, activity);
            try (var row = lock.executeQuery()) {
                if (!row.next()) return null;
                event = new Schedule(row.getObject(1, LocalDateTime.class), row.getObject(2, LocalDateTime.class),
                        row.getObject(3, LocalDateTime.class), row.getObject(4, LocalDateTime.class), row.getInt(5));
            }
        }
        return event;
    }

    public boolean leave(long activity, long student) throws SQLException {
        return update(db, "DELETE FROM waitlist WHERE activity_id=? AND student_id=? AND state='WAITING'",
                activity, student) == 1;
    }

    public boolean registered(long activity, long student) throws SQLException {
        return enrollment(db, activity, student) == Enrollment.REGISTERED;
    }

    public void clear(long activity, long student) throws SQLException {
        update(db, "DELETE FROM waitlist WHERE activity_id=? AND student_id=?", activity, student);
    }

    public void mark(long activity, long student, QueueState state) throws SQLException {
        update(db, "UPDATE waitlist SET state=? WHERE activity_id=? AND student_id=?", state.name(), activity, student);
    }

    public int registeredCount(long activity) throws SQLException {
        return count(db, "SELECT COUNT(*) FROM registrations WHERE activity_id=? AND status='REGISTERED'", activity);
    }

    public boolean waiting(long activity, long student) throws SQLException {
        return count(db, "SELECT COUNT(*) FROM waitlist WHERE activity_id=? AND student_id=? AND state='WAITING'",
                activity, student) > 0;
    }

    public void enqueue(long activity, long student) throws SQLException {
        update(db, "INSERT INTO waitlist (activity_id, student_id, state) VALUES (?, ?, 'WAITING')", activity, student);
    }

    public List<Long> queue(long activity) throws SQLException {
        List<Long> result = new ArrayList<>();
        try (var query = db.prepareStatement("""
                SELECT student_id FROM waitlist WHERE activity_id=? AND state='WAITING' ORDER BY ticket
                """)) {
            query.setLong(1, activity);
            try (var rows = query.executeQuery()) {
                while (rows.next()) result.add(rows.getLong(1));
            }
        }
        return result;
    }

    public Set<Long> lockStudents(long student, List<Long> queue) throws SQLException {
        Set<Long> ids = new TreeSet<>(queue);
        ids.add(student);
        Set<Long> enabled = new HashSet<>();
        try (var lock = db.prepareStatement("SELECT enabled FROM campus_users WHERE id=? AND role='STUDENT' FOR UPDATE")) {
            for (long id : ids) {
                lock.setLong(1, id);
                try (var row = lock.executeQuery()) {
                    if (row.next() && row.getBoolean(1)) enabled.add(id);
                }
            }
        }
        return enabled;
    }

    public boolean overlaps(long student, Schedule event) throws SQLException {
        return count(db, """
                SELECT COUNT(*) FROM registrations r JOIN activities a ON a.id=r.activity_id
                WHERE r.student_id=? AND r.status='REGISTERED' AND a.status='APPROVED'
                  AND a.event_start < ? AND a.event_end > ?
                """, student, event.end(), event.start()) > 0;
    }

    public void save(long activity, long student, Enrollment status, LocalDateTime now)
            throws SQLException {
        update(db, """
                MERGE INTO registrations (activity_id, student_id, status, changed_at)
                KEY (activity_id, student_id) VALUES (?, ?, ?, ?)
                """, activity, student, status.name(), now);
    }

    private static int count(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) query.setObject(i + 1, values[i]);
            try (var row = query.executeQuery()) {
                row.next();
                return row.getInt(1);
            }
        }
    }
}
