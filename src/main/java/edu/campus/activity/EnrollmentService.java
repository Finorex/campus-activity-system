package edu.campus.activity;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static edu.campus.activity.CampusStore.*;

final class EnrollmentService {
    enum Action { REGISTER, CANCEL, JOIN, LEAVE }
    private record Schedule(LocalDateTime opens, LocalDateTime closes, LocalDateTime start,
                            LocalDateTime end, int capacity) {}

    private EnrollmentService() {}

    static BookingResult change(Connection db, Clock clock, long activity, long student, Action action)
            throws SQLException {
        Schedule event;
        try (var lock = db.prepareStatement("""
                SELECT registration_start, registration_end, event_start, event_end, capacity
                FROM activities WHERE id = ? AND status = 'APPROVED' FOR UPDATE
                """)) {
            lock.setLong(1, activity);
            try (var row = lock.executeQuery()) {
                if (!row.next()) return BookingResult.MISSING;
                event = new Schedule(row.getObject(1, LocalDateTime.class), row.getObject(2, LocalDateTime.class),
                        row.getObject(3, LocalDateTime.class), row.getObject(4, LocalDateTime.class), row.getInt(5));
            }
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(event.opens()) || !now.isBefore(event.closes())) return BookingResult.CLOSED;
        if (action == Action.LEAVE) {
            return update(db, "DELETE FROM waitlist WHERE activity_id=? AND student_id=? AND state='WAITING'",
                    activity, student) == 1 ? BookingResult.SUCCESS : BookingResult.NOT_WAITING;
        }
        boolean registered = enrollment(db, activity, student) == Enrollment.REGISTERED;
        if (action == Action.CANCEL) {
            if (!registered) return BookingResult.NOT_REGISTERED;
            List<Long> queue = queue(db, activity);
            // Lock students in the same order across activities, but promote in ticket order.
            Set<Long> enabled = lockStudents(db, student, queue);
            save(db, activity, student, Enrollment.CANCELLED, now);
            update(db, "DELETE FROM waitlist WHERE activity_id=? AND student_id=?", activity, student);
            for (long candidate : queue) {
                QueueState state = !enabled.contains(candidate) ? QueueState.DISABLED
                        : overlaps(db, candidate, event) ? QueueState.CONFLICT : QueueState.PROMOTED;
                update(db, "UPDATE waitlist SET state=? WHERE activity_id=? AND student_id=?",
                        state.name(), activity, candidate);
                if (state == QueueState.PROMOTED) {
                    save(db, activity, candidate, Enrollment.REGISTERED, now);
                    break;
                }
            }
            return BookingResult.SUCCESS;
        }
        if (registered) return BookingResult.DUPLICATE;
        boolean full = count(db, "SELECT COUNT(*) FROM registrations WHERE activity_id=? AND status='REGISTERED'",
                activity) >= event.capacity();
        if (action == Action.REGISTER && full) return BookingResult.FULL;
        if (action == Action.JOIN && !full) return BookingResult.AVAILABLE;
        if (action == Action.JOIN && count(db, """
                SELECT COUNT(*) FROM waitlist WHERE activity_id=? AND student_id=? AND state='WAITING'
                """, activity, student) != 0) return BookingResult.QUEUED;

        // A simultaneous signup for a different event must see the first committed schedule.
        if (!lockStudents(db, student, List.of()).contains(student)) return BookingResult.DISABLED;
        if (overlaps(db, student, event)) return BookingResult.CONFLICT;
        update(db, "DELETE FROM waitlist WHERE activity_id=? AND student_id=?", activity, student);
        if (action == Action.JOIN) {
            update(db, "INSERT INTO waitlist (activity_id, student_id, state) VALUES (?, ?, 'WAITING')",
                    activity, student);
        } else {
            save(db, activity, student, Enrollment.REGISTERED, now);
        }
        return BookingResult.SUCCESS;
    }

    private static List<Long> queue(Connection db, long activity) throws SQLException {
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

    private static Set<Long> lockStudents(Connection db, long student, List<Long> queue) throws SQLException {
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

    private static boolean overlaps(Connection db, long student, Schedule event) throws SQLException {
        return count(db, """
                SELECT COUNT(*) FROM registrations r JOIN activities a ON a.id=r.activity_id
                WHERE r.student_id=? AND r.status='REGISTERED' AND a.status='APPROVED'
                  AND a.event_start < ? AND a.event_end > ?
                """, student, event.end(), event.start()) > 0;
    }

    private static void save(Connection db, long activity, long student, Enrollment status, LocalDateTime now)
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
