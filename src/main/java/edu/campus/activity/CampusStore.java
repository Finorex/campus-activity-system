package edu.campus.activity;

import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.RunScript;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class CampusStore {
    enum Role {
        STUDENT("学生"), ORGANIZER("活动组织者"), ADMIN("系统管理员");
        final String label;
        Role(String label) { this.label = label; }
    }

    enum Status {
        PENDING("待审核"), APPROVED("已通过"), REJECTED("已驳回");
        final String label;
        Status(String label) { this.label = label; }
    }

    enum Enrollment {
        REGISTERED("已报名"), CANCELLED("已取消");
        final String label;
        Enrollment(String label) { this.label = label; }
    }

    enum BookingResult { SUCCESS, MISSING, CLOSED, DUPLICATE, FULL, NOT_REGISTERED }

    record User(long id, String name, Role role) implements java.io.Serializable {}
    record Draft(String title, String category, String location, String description,
                 LocalDateTime registrationStart, LocalDateTime registrationEnd,
                 LocalDateTime eventStart, LocalDateTime eventEnd, int capacity, Geofence fence) {}
    enum CheckInResult {
        SUCCESS, MISSING, OUTSIDE_EVENT, NOT_REGISTERED, DUPLICATE, EXPIRED, WRONG_CODE,
        LOCATION_REQUIRED, OUTSIDE_FENCE, RETRY_LOCATION
    }

    record Activity(long id, Draft details, Status status, int registered, Enrollment enrollment,
                    LocalDateTime checkedInAt) {}
    record Attendee(String name, String username, LocalDateTime registeredAt, LocalDateTime checkedInAt) {}
    record Roster(long id, String title, Status status, LocalDateTime start, LocalDateTime end,
                  String code, LocalDateTime expiresAt, List<Attendee> attendees) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    static final int CODE_MINUTES = 5;

    private static final String LIST = """
            SELECT a.*, (SELECT COUNT(*) FROM registrations r
              WHERE r.activity_id = a.id AND r.status = 'REGISTERED') AS registered,
              mine.status AS enrollment, att.checked_in_at, f.center_lat, f.center_lon, f.radius_m
            FROM activities a
            LEFT JOIN activity_fences f ON f.activity_id = a.id
            LEFT JOIN registrations mine ON mine.activity_id = a.id AND mine.student_id = ?
            LEFT JOIN attendance att ON att.activity_id = a.id AND att.student_id = mine.student_id
            """;

    private final JdbcDataSource source = new JdbcDataSource();
    private final Clock clock;

    CampusStore(Path directory, Clock clock) throws IOException, SQLException {
        this.clock = clock;
        Path file = Files.createDirectories(directory).resolve("campus").toAbsolutePath();
        source.setURL("jdbc:h2:file:" + file.toString().replace('\\', '/'));
        source.setUser("campus");
        try (Connection connection = source.getConnection();
             var sql = CampusStore.class.getResourceAsStream("/db/schema.sql")) {
            if (sql == null) throw new IOException("Database schema is missing");
            try (var reader = new InputStreamReader(sql, StandardCharsets.UTF_8)) {
                RunScript.execute(connection, reader);
            }
        }
    }

    void seedDemo(String password) throws SQLException {
        if (password == null || password.isBlank()) return;
        if (password.length() < 12 || password.length() > 128) {
            throw new IllegalArgumentException("CAMPUS_DEMO_PASSWORD must contain 12 to 128 characters");
        }
        transact(connection -> {
            seedUser(connection, "demo-student", "演示学生一", Role.STUDENT, password);
            seedUser(connection, "demo-student2", "演示学生二", Role.STUDENT, password);
            boolean newOrganizer = seedUser(connection, "demo-organizer", "演示组织者", Role.ORGANIZER, password);
            boolean newSecondOrganizer = seedUser(connection, "demo-organizer2", "演示组织者二", Role.ORGANIZER, password);
            seedUser(connection, "demo-admin", "演示管理员", Role.ADMIN, password);
            if (newOrganizer) {
                long organizer = userId(connection, "demo-organizer");
                long reviewer = userId(connection, "demo-admin");
                LocalDateTime now = now().withSecond(0).withNano(0);
                Draft example = new Draft("校园摄影交流会", "文体活动", "学生活动中心 201",
                        "交流校园摄影作品并分享拍摄经验。", now.minusDays(1), now.plusDays(6),
                        now.plusDays(7), now.plusDays(7).plusHours(2), 20, null);
                review(connection, insertActivity(connection, organizer, example), reviewer, Status.APPROVED);
            }
            if (newSecondOrganizer) {
                LocalDateTime now = now().withSecond(0).withNano(0);
                Draft onsite = new Draft("现场签到体验课", "讲座", "图书馆报告厅",
                        "请在现场向组织者获取六位签到码。", now.minusDays(2), now.minusHours(1),
                        now.minusMinutes(10), now.plusHours(3), 20, null);
                long id = insertActivity(connection, userId(connection, "demo-organizer"), onsite);
                review(connection, id, userId(connection, "demo-admin"), Status.APPROVED);
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO registrations (activity_id, student_id, status, changed_at)
                        VALUES (?, ?, 'REGISTERED', ?)
                        """)) {
                    insert.setLong(1, id);
                    insert.setLong(2, userId(connection, "demo-student"));
                    insert.setObject(3, now.minusHours(2));
                    insert.executeUpdate();
                }
            }
            return null;
        });
    }

    User authenticate(String username, String password) throws SQLException {
        try (Connection connection = source.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT id, display_name, role, password_hash FROM campus_users WHERE username = ?")) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) {
                    Passwords.matches(password, null);
                    return null;
                }
                if (!Passwords.matches(password, rows.getString("password_hash"))) return null;
                return new User(rows.getLong("id"), rows.getString("display_name"), Role.valueOf(rows.getString("role")));
            }
        }
    }

    List<Activity> catalog(long student) throws SQLException {
        return list(student, "WHERE a.status = 'APPROVED' ORDER BY a.event_start, a.id");
    }

    List<Activity> organized(long organizer) throws SQLException {
        return list(0, "WHERE a.organizer_id = ? ORDER BY a.id DESC", organizer);
    }

    List<Activity> pending() throws SQLException {
        return list(0, "WHERE a.status = 'PENDING' ORDER BY a.id");
    }

    List<Activity> registrations(long student) throws SQLException {
        return list(student, "WHERE mine.student_id IS NOT NULL ORDER BY mine.changed_at DESC, a.id DESC");
    }

    Roster roster(long organizer, long activity) throws SQLException {
        try (Connection connection = source.getConnection();
             PreparedStatement title = connection.prepareStatement(
                     """
                     SELECT a.title, a.status, a.event_start, a.event_end, w.checkin_code, w.expires_at
                     FROM activities a LEFT JOIN checkin_windows w ON w.activity_id = a.id
                     WHERE a.organizer_id = ? AND a.id = ?
                     """)) {
            title.setLong(1, organizer);
            title.setLong(2, activity);
            List<Attendee> attendees = new ArrayList<>();
            Roster roster;
            try (ResultSet rows = title.executeQuery()) {
                if (!rows.next()) return null;
                roster = new Roster(activity, rows.getString("title"), Status.valueOf(rows.getString("status")),
                        rows.getObject("event_start", LocalDateTime.class), rows.getObject("event_end", LocalDateTime.class),
                        rows.getString("checkin_code"), rows.getObject("expires_at", LocalDateTime.class), attendees);
            }
            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT u.display_name, u.username, r.changed_at, att.checked_in_at
                    FROM registrations r JOIN campus_users u ON u.id = r.student_id
                    LEFT JOIN attendance att ON att.activity_id = r.activity_id AND att.student_id = r.student_id
                    WHERE r.activity_id = ? AND r.status = 'REGISTERED' ORDER BY r.changed_at, u.id
                    """)) {
                query.setLong(1, activity);
                try (ResultSet rows = query.executeQuery()) {
                    while (rows.next()) {
                        attendees.add(new Attendee(rows.getString(1), rows.getString(2),
                                rows.getObject(3, LocalDateTime.class), rows.getObject(4, LocalDateTime.class)));
                    }
                }
                return roster;
            }
        }
    }

    void submit(long organizer, Draft draft) throws SQLException {
        transact(connection -> insertActivity(connection, organizer, draft));
    }

    boolean review(long activity, long reviewer, Status decision) throws SQLException {
        try (Connection connection = source.getConnection()) {
            return review(connection, activity, reviewer, decision);
        }
    }

    BookingResult register(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, true);
    }

    BookingResult cancel(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, false);
    }

    private BookingResult changeEnrollment(long activity, long student, boolean shouldRegister) throws SQLException {
        return transact(connection -> {
            // The same activity lock serializes all changes to its remaining seats.
            try (PreparedStatement lock = connection.prepareStatement("""
                    SELECT registration_start, registration_end
                    FROM activities WHERE id = ? AND status = 'APPROVED' FOR UPDATE
                    """)) {
                lock.setLong(1, activity);
                try (ResultSet rows = lock.executeQuery()) {
                    if (!rows.next()) return BookingResult.MISSING;
                    LocalDateTime now = now();
                    if (now.isBefore(rows.getObject(1, LocalDateTime.class))
                            || !now.isBefore(rows.getObject(2, LocalDateTime.class))) return BookingResult.CLOSED;
                }
            }

            Enrollment current = enrollment(connection, activity, student);
            if (shouldRegister && current == Enrollment.REGISTERED) return BookingResult.DUPLICATE;
            if (!shouldRegister && current != Enrollment.REGISTERED) return BookingResult.NOT_REGISTERED;
            if (shouldRegister && !hasRoom(connection, activity)) return BookingResult.FULL;
            try (PreparedStatement save = connection.prepareStatement("""
                    MERGE INTO registrations (activity_id, student_id, status, changed_at)
                    KEY (activity_id, student_id) VALUES (?, ?, ?, ?)
                    """)) {
                save.setLong(1, activity);
                save.setLong(2, student);
                save.setString(3, shouldRegister ? "REGISTERED" : "CANCELLED");
                save.setObject(4, now());
                save.executeUpdate();
            }
            return BookingResult.SUCCESS;
        });
    }

    private record Event(long owner, LocalDateTime start, LocalDateTime end) {
        boolean ongoing(LocalDateTime time) {
            return !time.isBefore(start) && time.isBefore(end);
        }
    }

    // Registration, code rotation and attendance all lock the same activity first.
    private static Event lockEvent(Connection connection, long activity) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("""
                SELECT organizer_id, event_start, event_end FROM activities
                WHERE id = ? AND status = 'APPROVED' FOR UPDATE
                """)) {
            query.setLong(1, activity);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? new Event(rows.getLong(1), rows.getObject(2, LocalDateTime.class),
                        rows.getObject(3, LocalDateTime.class)) : null;
            }
        }
    }

    private record Window(String code, LocalDateTime expiresAt) {}

    private static Window window(Connection connection, long activity) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT checkin_code, expires_at FROM checkin_windows WHERE activity_id = ?")) {
            query.setLong(1, activity);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? new Window(rows.getString(1), rows.getObject(2, LocalDateTime.class)) : null;
            }
        }
    }

    CheckInResult openCheckIn(long activity, long organizer) throws SQLException {
        return transact(connection -> {
            Event event = lockEvent(connection, activity);
            if (event == null || event.owner() != organizer) return CheckInResult.MISSING;
            LocalDateTime now = now();
            if (!event.ongoing(now)) return CheckInResult.OUTSIDE_EVENT;
            Window previous = window(connection, activity);
            String code;
            do {
                code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            } while (previous != null && previous.code().equals(code));
            LocalDateTime expires = now.withNano(0).plusMinutes(CODE_MINUTES);
            try (PreparedStatement save = connection.prepareStatement("""
                    MERGE INTO checkin_windows (activity_id, checkin_code, expires_at)
                    KEY (activity_id) VALUES (?, ?, ?)
                    """)) {
                save.setLong(1, activity);
                save.setString(2, code);
                save.setObject(3, expires.isAfter(event.end()) ? event.end() : expires);
                save.executeUpdate();
            }
            return CheckInResult.SUCCESS;
        });
    }

    private static Geofence readFence(ResultSet rows) throws SQLException {
        Integer radius = rows.getObject("radius_m", Integer.class);
        return radius == null ? null : new Geofence(rows.getDouble("center_lat"), rows.getDouble("center_lon"), radius);
    }

    private static Geofence fence(Connection connection, long activity) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT center_lat, center_lon, radius_m FROM activity_fences WHERE activity_id = ?")) {
            query.setLong(1, activity);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? readFence(rows) : null;
            }
        }
    }

    CheckInResult checkIn(long activity, long student, String code, Geofence.Fix fix) throws SQLException {
        return transact(connection -> {
            Event event = lockEvent(connection, activity);
            if (event == null) return CheckInResult.MISSING;
            LocalDateTime now = now();
            if (!event.ongoing(now)) return CheckInResult.OUTSIDE_EVENT;
            if (enrollment(connection, activity, student) != Enrollment.REGISTERED) return CheckInResult.NOT_REGISTERED;
            Window current = window(connection, activity);
            if (current == null || !now.isBefore(current.expiresAt())) return CheckInResult.EXPIRED;
            if (!current.code().equals(code)) return CheckInResult.WRONG_CODE;
            Geofence fence = fence(connection, activity);
            if (fence != null) {
                switch (fence.decide(fix)) {
                    case NO_FIX -> { return CheckInResult.LOCATION_REQUIRED; }
                    case RETRY -> { return CheckInResult.RETRY_LOCATION; }
                    case OUTSIDE -> { return CheckInResult.OUTSIDE_FENCE; }
                    case ALLOW -> { } // Only the attendance time is persisted.
                }
            }
            try (PreparedStatement save = connection.prepareStatement("""
                    INSERT INTO attendance (activity_id, student_id, checked_in_at)
                    SELECT ?, ?, ? WHERE NOT EXISTS
                      (SELECT 1 FROM attendance WHERE activity_id = ? AND student_id = ?)
                    """)) {
                save.setLong(1, activity);
                save.setLong(2, student);
                save.setObject(3, now);
                save.setLong(4, activity);
                save.setLong(5, student);
                return save.executeUpdate() == 1 ? CheckInResult.SUCCESS : CheckInResult.DUPLICATE;
            }
        });
    }

    private static Enrollment enrollment(Connection connection, long activity, long student) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT status FROM registrations WHERE activity_id = ? AND student_id = ?")) {
            query.setLong(1, activity);
            query.setLong(2, student);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? Enrollment.valueOf(rows.getString(1)) : null;
            }
        }
    }

    private static boolean hasRoom(Connection connection, long activity) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("""
                SELECT a.capacity - (SELECT COUNT(*) FROM registrations r
                    WHERE r.activity_id = a.id AND r.status = 'REGISTERED')
                FROM activities a WHERE a.id = ?
                """)) {
            query.setLong(1, activity);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() && rows.getInt(1) > 0;
            }
        }
    }

    private List<Activity> list(long student, String clause, long... parameters) throws SQLException {
        try (Connection connection = source.getConnection();
             PreparedStatement query = connection.prepareStatement(LIST + clause)) {
            query.setLong(1, student);
            for (int i = 0; i < parameters.length; i++) query.setLong(i + 2, parameters[i]);
            List<Activity> result = new ArrayList<>();
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Draft draft = new Draft(rows.getString("title"), rows.getString("category"),
                            rows.getString("location"), rows.getString("description"),
                            rows.getObject("registration_start", LocalDateTime.class),
                            rows.getObject("registration_end", LocalDateTime.class),
                            rows.getObject("event_start", LocalDateTime.class), rows.getObject("event_end", LocalDateTime.class),
                            rows.getInt("capacity"), readFence(rows));
                    String state = rows.getString("enrollment");
                    result.add(new Activity(rows.getLong("id"), draft, Status.valueOf(rows.getString("status")),
                            rows.getInt("registered"), state == null ? null : Enrollment.valueOf(state),
                            rows.getObject("checked_in_at", LocalDateTime.class)));
                }
            }
            return result;
        }
    }

    private boolean review(Connection connection, long activity, long reviewer, Status decision) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("""
                UPDATE activities SET status = ?, reviewer_id = ?, reviewed_at = ?
                WHERE id = ? AND status = 'PENDING'
                """)) {
            update.setString(1, decision.name());
            update.setLong(2, reviewer);
            update.setObject(3, now());
            update.setLong(4, activity);
            return update.executeUpdate() == 1;
        }
    }

    private static long insertActivity(Connection connection, long organizer, Draft draft) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO activities (organizer_id, title, category, location, description, registration_start,
                    registration_end, event_start, event_end, capacity) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, Statement.RETURN_GENERATED_KEYS)) {
            insert.setLong(1, organizer);
            insert.setString(2, draft.title());
            insert.setString(3, draft.category());
            insert.setString(4, draft.location());
            insert.setString(5, draft.description());
            insert.setObject(6, draft.registrationStart());
            insert.setObject(7, draft.registrationEnd());
            insert.setObject(8, draft.eventStart());
            insert.setObject(9, draft.eventEnd());
            insert.setInt(10, draft.capacity());
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("Missing activity identifier");
                long id = keys.getLong(1);
                Geofence fence = draft.fence();
                if (fence != null) {
                    try (PreparedStatement save = connection.prepareStatement("""
                            INSERT INTO activity_fences (activity_id, center_lat, center_lon, radius_m)
                            VALUES (?, ?, ?, ?)
                            """)) {
                        save.setLong(1, id);
                        save.setDouble(2, fence.latitude());
                        save.setDouble(3, fence.longitude());
                        save.setInt(4, fence.radius());
                        save.executeUpdate();
                    }
                }
                return id;
            }
        }
    }

    private static boolean seedUser(Connection connection, String username, String name, Role role, String password)
            throws SQLException {
        if (userId(connection, username) != 0) return false;
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO campus_users (username, display_name, role, password_hash) VALUES (?, ?, ?, ?)")) {
            insert.setString(1, username);
            insert.setString(2, name);
            insert.setString(3, role.name());
            insert.setString(4, Passwords.hash(password));
            insert.executeUpdate();
            return true;
        }
    }

    private static long userId(Connection connection, String username) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT id FROM campus_users WHERE username = ?")) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private <T> T transact(Work<T> work) throws SQLException {
        try (Connection connection = source.getConnection()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }
}
