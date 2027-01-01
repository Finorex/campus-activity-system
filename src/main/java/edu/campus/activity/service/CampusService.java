package edu.campus.activity.service;

import edu.campus.activity.repository.CampusStore;
import edu.campus.activity.security.Passwords;
import static edu.campus.activity.model.Campus.*;
import edu.campus.activity.model.Geofence;

import edu.campus.activity.model.Dashboard;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Locale;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class CampusService implements AutoCloseable {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final CampusStore store;
    private final Clock clock;
    private final Map<Role, User> previewUsers;

    public CampusService(Path directory, Clock clock) throws IOException, SQLException {
        this(new CampusStore(directory, clock), clock, Map.of());
    }

    private CampusService(CampusStore store, Clock clock, Map<Role, User> previewUsers) {
        this.clock = clock;
        this.store = store;
        this.previewUsers = previewUsers;
    }

    public static CampusService preview(Clock clock) throws IOException, SQLException {
        String temporary = Passwords.token();
        CampusStore store = CampusStore.preview(clock, temporary);
        try {
            return new CampusService(store, clock, Map.of(
                    Role.STUDENT, store.authenticate("demo-student", temporary),
                    Role.ORGANIZER, store.authenticate("demo-organizer", temporary),
                    Role.ADMIN, store.authenticate("demo-admin", temporary)));
        } catch (SQLException | RuntimeException failure) {
            store.close();
            throw failure;
        }
    }

    public User previewUser(Role role) {
        return previewUsers.get(role);
    }

    @Override
    public void close() {
        store.close();
    }

    private boolean validSchedule(Draft d) {
        return d.registrationStart().isBefore(d.registrationEnd()) && !d.registrationEnd().isAfter(d.eventStart())
                && d.eventStart().isBefore(d.eventEnd()) && d.registrationEnd().isAfter(LocalDateTime.now(clock));
    }

    public List<Activity> popular(long student, LocalDateTime now) throws SQLException {
        List<Activity> activities = store.catalog(student);
        return activities.stream().filter(a -> now.isBefore(a.details().registrationEnd())
                && !now.isBefore(a.details().registrationStart()))
                .sorted(Comparator.comparingInt(Activity::registered).reversed()).limit(3).toList();
    }

    public Map<LocalDate, List<Activity>> calendar(long student, LocalDateTime now, LocalDate selected)
            throws SQLException {
        var first = selected.withDayOfMonth(1);
        var start = first.minusDays(first.getDayOfWeek().getValue() - 1);
        var next = first.plusMonths(1);
        var activities = store.registrations(student);
        var dates = new java.util.HashMap<LocalDate, List<Activity>>();
        for (Activity a : activities.stream().sorted(Comparator.comparing(x -> x.details().eventStart())).toList()) {
            boolean registered = a.enrollment() == Enrollment.REGISTERED;
            boolean waiting = a.queue() == QueueState.WAITING && now.isBefore(a.details().registrationEnd());
            if (!registered && !waiting) continue;
            var day = a.details().eventStart().toLocalDate();
            if (day.isBefore(start)) day = start;
            while (day.isBefore(next.plusDays(6)) && day.atStartOfDay().isBefore(a.details().eventEnd())) {
                dates.computeIfAbsent(day, key -> new java.util.ArrayList<>()).add(a);
                day = day.plusDays(1);
            }
        }
        return dates;
    }

    public BookingResult register(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, EnrollmentService.Action.REGISTER);
    }

    public BookingResult cancel(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, EnrollmentService.Action.CANCEL);
    }

    public BookingResult changeEnrollment(long activity, long student, EnrollmentService.Action action)
            throws SQLException {
        return store.inEnrollmentTransaction(repo -> EnrollmentService.change(repo, clock, activity, student, action));
    }

    public void seedDemo(String password) throws SQLException {
        store.seedDemo(password);
    }

    public User authenticate(String username, String password) throws SQLException {
        return store.authenticate(username, password);
    }

    public boolean active(User user) throws SQLException {
        return store.active(user);
    }

    public List<Account> accounts() throws SQLException {
        return store.accounts();
    }

    public boolean setAccount(long id, boolean enabled) throws SQLException {
        return store.setAccount(id, enabled);
    }

    public List<Category> categories() throws SQLException {
        return store.categories();
    }

    public boolean addCategory(String name) throws SQLException {
        return store.addCategory(name);
    }

    public boolean setCategory(String name, boolean enabled) throws SQLException {
        return store.setCategory(name, enabled);
    }

    public List<Activity> allActivities() throws SQLException {
        return store.allActivities();
    }

    public boolean editActivity(long id, String title, String description) throws SQLException {
        return store.editActivity(id, title, description);
    }

    public FeedbackResult rate(long activity, long student, int stars, String comment) throws SQLException {
        return store.rate(activity, student, stars, comment);
    }

    public List<Activity> catalog(long student) throws SQLException {
        return store.catalog(student);
    }

    public List<Activity> catalog(long student, String search, String category) throws SQLException {
        return store.catalog(student, search, category);
    }

    public Activity published(long student, long id) throws SQLException {
        return store.published(student, id);
    }

    public Dashboard dashboard(User viewer, LocalDateTime now) throws SQLException {
        return DashboardService.summarize(store.participation(viewer), now);
    }

    public List<Activity> organized(long organizer) throws SQLException {
        return store.organized(organizer);
    }

    public List<Activity> pending() throws SQLException {
        return store.pending();
    }

    public List<Activity> registrations(long student) throws SQLException {
        return store.registrations(student);
    }

    public Roster roster(long organizer, long activity) throws SQLException {
        return store.roster(organizer, activity);
    }

    public boolean submit(long organizer, Draft draft) throws SQLException {
        return submit(organizer, draft, null) == Submission.ACCEPTED;
    }

    public enum Submission { ACCEPTED, INVALID_TIME, CATEGORY_UNAVAILABLE }

    public Submission submit(long organizer, Draft draft, Content content) throws SQLException {
        if (!validSchedule(draft)) return Submission.INVALID_TIME;
        return store.submit(organizer, draft, content) ? Submission.ACCEPTED : Submission.CATEGORY_UNAVAILABLE;
    }

    public boolean review(long activity, long reviewer, Status decision) throws SQLException {
        return store.review(activity, reviewer, decision);
    }

    public CheckInResult openCheckIn(long activity, long organizer) throws SQLException {
        return store.inCheckInTransaction(activity, db -> {
            var event = db.lock();
            if (event == null || event.owner() != organizer) return CheckInResult.MISSING;
            LocalDateTime now = LocalDateTime.now(clock);
            if (!event.ongoing(now)) return CheckInResult.OUTSIDE_EVENT;
            var previous = db.current();
            String code;
            do {
                code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            } while (previous != null && previous.code().equals(code));
            LocalDateTime expires = now.withNano(0).plusMinutes(CODE_MINUTES);
            db.rotate(code, expires.isAfter(event.end()) ? event.end() : expires);
            return CheckInResult.SUCCESS;
        });
    }

    public CheckInResult checkIn(long activity, long student, String code, Geofence.Fix fix) throws SQLException {
        return store.inCheckInTransaction(activity, db -> {
            var event = db.lock();
            if (event == null) return CheckInResult.MISSING;
            LocalDateTime now = LocalDateTime.now(clock);
            if (!event.ongoing(now)) return CheckInResult.OUTSIDE_EVENT;
            if (db.enrollmentOf(student) != Enrollment.REGISTERED) return CheckInResult.NOT_REGISTERED;
            var current = db.current();
            if (current == null || !now.isBefore(current.expiresAt())) return CheckInResult.EXPIRED;
            if (!current.code().equals(code)) return CheckInResult.WRONG_CODE;
            Geofence fence = db.boundary();
            if (fence != null) {
                switch (fence.decide(fix)) {
                    case NO_FIX -> { return CheckInResult.LOCATION_REQUIRED; }
                    case RETRY -> { return CheckInResult.RETRY_LOCATION; }
                    case OUTSIDE -> { return CheckInResult.OUTSIDE_FENCE; }
                    case ALLOW -> { } // Only the attendance time is persisted.
                }
            }
            return db.recordAttendance(student, now) ? CheckInResult.SUCCESS : CheckInResult.DUPLICATE;
        });
    }
}
