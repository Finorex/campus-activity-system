package edu.campus.activity.service;

import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static edu.campus.activity.model.Campus.*;
import edu.campus.activity.repository.EnrollmentRepository;

public final class EnrollmentService {
    public enum Action { REGISTER, CANCEL, JOIN, LEAVE }

    static BookingResult change(EnrollmentRepository db, Clock clock, long activity, long student, Action action)
            throws SQLException {
        var event = db.lockActivity(activity);
        if (event == null) return BookingResult.MISSING;
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(event.opens()) || !now.isBefore(event.closes())) return BookingResult.CLOSED;
        if (action == Action.LEAVE) {
            return db.leave(activity, student) ? BookingResult.SUCCESS : BookingResult.NOT_WAITING;
        }
        boolean registered = db.registered(activity, student);
        if (action == Action.CANCEL) {
            if (!registered) return BookingResult.NOT_REGISTERED;
            List<Long> queue = db.queue(activity);
            // Lock students in the same order across activities, but promote in ticket order.
            Set<Long> enabled = db.lockStudents(student, queue);
            db.save(activity, student, Enrollment.CANCELLED, now);
            db.clear(activity, student);
            for (long candidate : queue) {
                QueueState state = !enabled.contains(candidate) ? QueueState.DISABLED
                        : db.overlaps(candidate, event) ? QueueState.CONFLICT : QueueState.PROMOTED;
                db.mark(activity, candidate, state);
                if (state == QueueState.PROMOTED) {
                    db.save(activity, candidate, Enrollment.REGISTERED, now);
                    break;
                }
            }
            return BookingResult.SUCCESS;
        }
        if (registered) return BookingResult.DUPLICATE;
        boolean full = db.registeredCount(activity) >= event.capacity();
        if (action == Action.REGISTER && full) return BookingResult.FULL;
        if (action == Action.JOIN && !full) return BookingResult.AVAILABLE;
        if (action == Action.JOIN && db.waiting(activity, student)) return BookingResult.QUEUED;

        // A simultaneous signup for a different event must see the first committed schedule.
        if (!db.lockStudents(student, List.of()).contains(student)) return BookingResult.DISABLED;
        if (db.overlaps(student, event)) return BookingResult.CONFLICT;
        db.clear(activity, student);
        if (action == Action.JOIN) {
            db.enqueue(activity, student);
        } else {
            db.save(activity, student, Enrollment.REGISTERED, now);
        }
        return BookingResult.SUCCESS;
    }
}
