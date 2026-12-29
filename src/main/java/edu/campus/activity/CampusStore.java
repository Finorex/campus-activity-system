package edu.campus.activity;

import org.h2.jdbcx.JdbcConnectionPool;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class CampusStore implements AutoCloseable {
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

    enum BookingResult { SUCCESS, MISSING, CLOSED, DUPLICATE, FULL, NOT_REGISTERED,
                         DISABLED, CONFLICT, AVAILABLE, QUEUED, NOT_WAITING }
    enum QueueState { WAITING, PROMOTED, CONFLICT, DISABLED }
    enum FeedbackResult { SUCCESS, INVALID, MISSING, TOO_EARLY, ABSENT, DUPLICATE }
    record Feedback(int stars, String comment) {}
    record Category(String name, boolean enabled) {}
    record Account(long id, String username, String name, Role role, boolean enabled) {}

    record User(long id, String name, Role role, long version) implements java.io.Serializable {}
    record Draft(String title, String category, String location, String description,
                 LocalDateTime registrationStart, LocalDateTime registrationEnd,
                 LocalDateTime eventStart, LocalDateTime eventEnd, int capacity, Geofence fence) {}
    enum CheckInResult {
        SUCCESS, MISSING, OUTSIDE_EVENT, NOT_REGISTERED, DUPLICATE, EXPIRED, WRONG_CODE,
        LOCATION_REQUIRED, OUTSIDE_FENCE, RETRY_LOCATION
    }

    record Content(String host, String cover, int spot, String agenda, String notes) {}
    record Activity(long id, Draft details, Status status, int registered, Enrollment enrollment,
                    LocalDateTime checkedInAt, QueueState queue, int position, int stars, Content content) {}
    record Attendee(String name, String username, LocalDateTime registeredAt, LocalDateTime checkedInAt) {}
    record Roster(long id, String title, Status status, LocalDateTime start, LocalDateTime end,
                  String code, LocalDateTime expiresAt, List<Attendee> attendees, List<Feedback> feedback) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    static final int CODE_MINUTES = 5;

    private static final String LIST = """
            SELECT a.*, COALESCE(c.host, u.display_name) AS host, c.cover, c.spot, c.agenda, c.notes,
              (SELECT COUNT(*) FROM registrations r
              WHERE r.activity_id = a.id AND r.status = 'REGISTERED') AS registered,
              mine.status AS enrollment, att.checked_in_at, f.center_lat, f.center_lon, f.radius_m,
              q.state AS queue_state, fb.stars,
              CASE WHEN q.state='WAITING' THEN (SELECT COUNT(*) FROM waitlist w
                  WHERE w.activity_id=a.id AND w.state='WAITING' AND w.ticket<=q.ticket) ELSE 0 END AS queue_pos
            FROM activities a
            JOIN campus_users u ON u.id = a.organizer_id
            LEFT JOIN activity_content c ON c.activity_id = a.id
            LEFT JOIN activity_fences f ON f.activity_id = a.id
            LEFT JOIN registrations mine ON mine.activity_id = a.id AND mine.student_id = ?
            LEFT JOIN attendance att ON att.activity_id = a.id AND att.student_id = mine.student_id
            LEFT JOIN waitlist q ON q.activity_id=a.id AND q.student_id=?
            LEFT JOIN feedback fb ON fb.activity_id=a.id AND fb.student_id=mine.student_id
            """;

    private final JdbcConnectionPool source;
    private final Clock clock;

    CampusStore(Path directory, Clock clock) throws IOException, SQLException {
        this.clock = clock;
        Path file = Files.createDirectories(directory).resolve("campus").toAbsolutePath();
        JdbcDataSource config = new JdbcDataSource();
        config.setURL("jdbc:h2:file:" + file.toString().replace('\\', '/') + ";WRITE_DELAY=0");
        config.setUser("campus");
        try (Connection connection = config.getConnection();
             var sql = CampusStore.class.getResourceAsStream("/db/schema.sql")) {
            if (sql == null) throw new IOException("Database schema is missing");
            try (var reader = new InputStreamReader(sql, StandardCharsets.UTF_8)) {
                RunScript.execute(connection, reader);
            }
        }
        source = JdbcConnectionPool.create(config);
        source.setMaxConnections(24);
    }

    @Override
    public void close() {
        source.dispose();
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
                seedShowcase(connection, organizer, reviewer, now);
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

    private void seedShowcase(Connection db, long owner, long reviewer, LocalDateTime now) throws SQLException {
        try (var stream = CampusStore.class.getResourceAsStream("/db/showcase.tsv")) {
            if (stream == null) throw new SQLException("Missing demo activity resource");
            var reader = new java.io.BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 13) throw new SQLException("Invalid demo activity resource");
                LocalDate date = now.toLocalDate().plusDays(Integer.parseInt(fields[0]));
                LocalDateTime start = date.atTime(LocalTime.parse(fields[1]));
                Draft draft = new Draft(fields[3], fields[4], fields[5], fields[10], now.minusDays(1),
                        start, start, date.atTime(LocalTime.parse(fields[2])), Integer.parseInt(fields[6]), null);
                long id = insertActivity(db, owner, draft);
                saveContent(db, id, new Content(fields[7], fields[8], Integer.parseInt(fields[9]),
                        fields[11].replace('|', '\n'), fields[12]));
                review(db, id, reviewer, Status.APPROVED);
            }
        } catch (IOException e) {
            throw new SQLException("Cannot read demo activities", e);
        }
    }

    User authenticate(String username, String password) throws SQLException {
        try (Connection connection = source.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT id, display_name, role, password_hash, session_version FROM campus_users WHERE username = ? AND enabled")) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) {
                    Passwords.matches(password, null);
                    return null;
                }
                if (!Passwords.matches(password, rows.getString("password_hash"))) return null;
                return new User(rows.getLong("id"), rows.getString("display_name"), Role.valueOf(rows.getString("role")),
                        rows.getLong("session_version"));
            }
        }
    }

    boolean active(User user) throws SQLException {
        try (var db = source.getConnection();
             var query = db.prepareStatement("SELECT 1 FROM campus_users WHERE id=? AND enabled AND session_version=?")) {
            query.setLong(1, user.id());
            query.setLong(2, user.version());
            try (var row = query.executeQuery()) { return row.next(); }
        }
    }

    List<Account> accounts() throws SQLException {
        List<Account> accounts = new ArrayList<>();
        try (var db = source.getConnection(); var query = db.createStatement();
             var rows = query.executeQuery("SELECT id, username, display_name, role, enabled FROM campus_users ORDER BY id")) {
            while (rows.next()) accounts.add(new Account(rows.getLong(1), rows.getString(2),
                    rows.getString(3), Role.valueOf(rows.getString(4)), rows.getBoolean(5)));
        }
        return accounts;
    }

    boolean setAccount(long id, boolean enabled) throws SQLException {
        return transact(db -> update(db, """
                UPDATE campus_users SET enabled=?, session_version=session_version+1
                WHERE id=? AND role<>'ADMIN' AND enabled<>?
                """, enabled, id, enabled) == 1);
    }

    List<Category> categories() throws SQLException {
        List<Category> result = new ArrayList<>();
        try (var db = source.getConnection(); var query = db.createStatement();
             var rows = query.executeQuery("SELECT name, enabled FROM categories ORDER BY name")) {
            while (rows.next()) result.add(new Category(rows.getString(1), rows.getBoolean(2)));
        }
        return result;
    }

    boolean addCategory(String name) throws SQLException {
        try {
            return transact(db -> update(db, "INSERT INTO categories(name) VALUES (?)", name) == 1);
        } catch (SQLException failure) {
            if ("23505".equals(failure.getSQLState())) return false;
            throw failure;
        }
    }

    boolean setCategory(String name, boolean enabled) throws SQLException {
        return transact(db -> update(db, "UPDATE categories SET enabled=? WHERE name=? AND enabled<>?",
                enabled, name, enabled) == 1);
    }

    List<Activity> allActivities() throws SQLException {
        return list(0, "ORDER BY a.id DESC");
    }

    boolean editActivity(long id, String title, String description) throws SQLException {
        return transact(db -> update(db, """
                UPDATE activities SET title=?, description=? WHERE id=? AND event_start>? AND status<>'REJECTED'
                """, title, description, id, now()) == 1);
    }

    FeedbackResult rate(long activity, long student, int stars, String comment) throws SQLException {
        if (stars < 1 || stars > 5 || comment == null || comment.isBlank() || comment.length() > 500)
            return FeedbackResult.INVALID;
        return transact(db -> {
            Event event = lockEvent(db, activity);
            if (event == null) return FeedbackResult.MISSING;
            if (now().isBefore(event.end())) return FeedbackResult.TOO_EARLY;
            try (var query = db.prepareStatement("""
                    SELECT f.stars FROM attendance t LEFT JOIN feedback f
                    ON f.activity_id=t.activity_id AND f.student_id=t.student_id
                    WHERE t.activity_id=? AND t.student_id=?
                    """)) {
                query.setLong(1, activity);
                query.setLong(2, student);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) return FeedbackResult.ABSENT;
                    if (rows.getObject(1) != null) return FeedbackResult.DUPLICATE;
                }
            }
            update(db, "INSERT INTO feedback(activity_id, student_id, stars, comment_text) VALUES (?, ?, ?, ?)",
                    activity, student, stars, comment.strip());
            return FeedbackResult.SUCCESS;
        });
    }

    List<Activity> catalog(long student) throws SQLException {
        return catalog(student, "", "");
    }

    List<Activity> catalog(long student, String search, String category) throws SQLException {
        return list(student, """
                WHERE a.status = 'APPROVED' AND LOCATE(LOWER(?), LOWER(a.title)) > 0
                  AND (? = '' OR a.category = ?) ORDER BY a.event_start, a.id
                """, search, category, category);
    }

    Activity published(long student, long id) throws SQLException {
        var matches = list(student, "WHERE a.status='APPROVED' AND a.id=?", id);
        return matches.isEmpty() ? null : matches.get(0);
    }

    record Participation(long id, String title, String category, LocalDateTime end,
                         LocalDate registered, LocalDate attended, int count) {}

    List<Participation> participation(User viewer) throws SQLException {
        String scope = switch (viewer.role()) {
            case ADMIN -> "";
            case ORGANIZER -> "AND a.organizer_id = ?";
            default -> throw new IllegalArgumentException("Staff access required");
        };
        String sql = """
                SELECT a.id, a.title, a.category, a.event_end, CAST(r.changed_at AS DATE),
                       CAST(t.checked_in_at AS DATE), COUNT(r.student_id)
                FROM activities a
                LEFT JOIN registrations r ON a.id=r.activity_id AND r.status='REGISTERED'
                LEFT JOIN attendance t ON a.id=t.activity_id AND t.student_id=r.student_id
                WHERE a.status='APPROVED'
                """ + scope + """

                GROUP BY a.id, a.title, a.category, a.event_end, CAST(r.changed_at AS DATE),
                         CAST(t.checked_in_at AS DATE)
                ORDER BY a.id
                """;
        try (var db = source.getConnection(); var query = db.prepareStatement(sql)) {
            if (viewer.role() == Role.ORGANIZER) query.setLong(1, viewer.id());
            var result = new ArrayList<Participation>();
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    result.add(new Participation(rows.getLong(1), rows.getString(2), rows.getString(3),
                            rows.getObject(4, LocalDateTime.class), rows.getObject(5, LocalDate.class),
                            rows.getObject(6, LocalDate.class), rows.getInt(7)));
                }
            }
            return result;
        }
    }

    List<Activity> organized(long organizer) throws SQLException {
        return list(0, "WHERE a.organizer_id = ? ORDER BY a.id DESC", organizer);
    }

    List<Activity> pending() throws SQLException {
        return list(0, "WHERE a.status = 'PENDING' ORDER BY a.id");
    }

    List<Activity> registrations(long student) throws SQLException {
        return list(student, """
                WHERE mine.student_id IS NOT NULL OR q.ticket IS NOT NULL
                ORDER BY a.event_start DESC, a.id DESC
                """);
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
                        rows.getString("checkin_code"), rows.getObject("expires_at", LocalDateTime.class), attendees,
                        new ArrayList<>());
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
            }
            try (var query = connection.prepareStatement(
                    "SELECT stars, comment_text FROM feedback WHERE activity_id=? ORDER BY student_id")) {
                query.setLong(1, activity);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) roster.feedback().add(new Feedback(rows.getInt(1), rows.getString(2)));
                }
            }
            return roster;
        }
    }

    private static void saveContent(Connection db, long id, Content content) throws SQLException {
        update(db, """
                INSERT INTO activity_content(activity_id, host, cover, spot, agenda, notes)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, content.host(), content.cover(), content.spot(), content.agenda(), content.notes());
    }

    boolean submit(long organizer, Draft draft) throws SQLException {
        return submit(organizer, draft, null);
    }

    boolean submit(long organizer, Draft draft, Content content) throws SQLException {
        return transact(connection -> {
            try (var query = connection.prepareStatement("SELECT enabled FROM categories WHERE name=? FOR UPDATE")) {
                query.setString(1, draft.category());
                try (var row = query.executeQuery()) {
                    if (!row.next() || !row.getBoolean(1)) return false;
                }
            }
            long id = insertActivity(connection, organizer, draft);
            if (content != null) saveContent(connection, id, content);
            return true;
        });
    }

    boolean review(long activity, long reviewer, Status decision) throws SQLException {
        try (Connection connection = source.getConnection()) {
            return review(connection, activity, reviewer, decision);
        }
    }

    BookingResult register(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, EnrollmentService.Action.REGISTER);
    }

    BookingResult cancel(long activity, long student) throws SQLException {
        return changeEnrollment(activity, student, EnrollmentService.Action.CANCEL);
    }

    BookingResult changeEnrollment(long activity, long student, EnrollmentService.Action action) throws SQLException {
        return transact(db -> EnrollmentService.change(db, clock, activity, student, action));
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

    static Enrollment enrollment(Connection connection, long activity, long student) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT status FROM registrations WHERE activity_id = ? AND student_id = ?")) {
            query.setLong(1, activity);
            query.setLong(2, student);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? Enrollment.valueOf(rows.getString(1)) : null;
            }
        }
    }

    static int update(Connection db, String sql, Object... values) throws SQLException {
        try (var query = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) query.setObject(i + 1, values[i]);
            return query.executeUpdate();
        }
    }

    private List<Activity> list(long student, String clause, Object... parameters) throws SQLException {
        try (Connection connection = source.getConnection();
             PreparedStatement query = connection.prepareStatement(LIST + clause)) {
            query.setLong(1, student);
            query.setLong(2, student);
            for (int i = 0; i < parameters.length; i++) query.setObject(i + 3, parameters[i]);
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
                    String queue = rows.getString("queue_state");
                    result.add(new Activity(rows.getLong("id"), draft, Status.valueOf(rows.getString("status")),
                            rows.getInt("registered"), state == null ? null : Enrollment.valueOf(state),
                            rows.getObject("checked_in_at", LocalDateTime.class),
                            queue == null ? null : QueueState.valueOf(queue), rows.getInt("queue_pos"), rows.getInt("stars"),
                            new Content(rows.getString("host"), rows.getString("cover"), rows.getInt("spot"),
                                    rows.getString("agenda"), rows.getString("notes"))));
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
