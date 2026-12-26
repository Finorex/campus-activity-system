package edu.campus.activity;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

// Run only against the fresh, isolated database allocated by Test-Baseline.ps1.
public final class BaselineData {
    private static final Clock TIME = Clock.system(ZoneId.of("Asia/Shanghai"));

    private static void execute(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            statement.executeUpdate();
        }
    }

    private static void prepare(Connection db, String code) throws SQLException {
        db.setAutoCommit(false);
        for (int i = 101; i <= 150; i++) {
            execute(db, """
                    INSERT INTO campus_users (id, username, display_name, role, password_hash)
                    SELECT ?, ?, ?, 'STUDENT', password_hash FROM campus_users WHERE username = 'demo-student'
                    """, i, "test-" + i, "Test " + i);
        }
        LocalDateTime now = LocalDateTime.now(TIME).withNano(0);
        for (int id : new int[]{201, 202, 203, 204, 301, 302, 303, 304, 305, 306, 307, 308, 309}) {
            boolean live = id >= 301;
            execute(db, """
                    INSERT INTO activities (id, organizer_id, title, category, location, description,
                        registration_start, registration_end, event_start, event_end, capacity, status)
                    SELECT ?, id, ?, '讲座', 'Test', 'Baseline', ?, ?, ?, ?, 20, 'APPROVED'
                    FROM campus_users WHERE username = 'demo-organizer'
                    """, id, "Activity " + id, now.minusDays(1), live ? now.minusHours(1) : now.plusHours(3),
                    live ? now.minusMinutes(10) : now.plusHours(4), now.plusHours(5));
            if (!live) continue;
            execute(db, "INSERT INTO registrations VALUES (?, 101, 'REGISTERED', ?)", id, now.minusHours(2));
            execute(db, "INSERT INTO checkin_windows VALUES (?, ?, ?)", id, code,
                    id == 304 ? now.minusSeconds(1) : now.plusMinutes(5));
            if (id == 305) execute(db, "INSERT INTO attendance VALUES (?, 101, ?)", id, now.minusMinutes(1));
        }
        // Keep the pre-request state inside the test database, never export codes or account data.
        for (String table : new String[]{"registrations", "attendance", "checkin_windows"}) {
            execute(db, "CREATE TABLE initial_" + table + " AS SELECT * FROM " + table);
        }
        db.commit();
    }

    private static int count(Connection db, String sql) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static boolean unchanged(Connection db, String table, int id) throws SQLException {
        String after = "SELECT * FROM " + table + " WHERE activity_id = " + id;
        String before = "SELECT * FROM initial_" + table + " WHERE activity_id = " + id;
        return count(db, "SELECT COUNT(*) FROM (" + before + " EXCEPT " + after + ")") == 0
                && count(db, "SELECT COUNT(*) FROM (" + after + " EXCEPT " + before + ")") == 0;
    }

    private static void verify(Connection db, Path out) throws Exception {
        try (var seats = new PrintWriter(Files.newBufferedWriter(out.resolve("seats.csv")));
             var permissions = new PrintWriter(Files.newBufferedWriter(out.resolve("state.csv")))) {
            seats.println("activity,initial,capacity,registered,distinct_students,duplicates,students");
            for (int id = 201; id <= 204; id++) {
                String filter = " WHERE activity_id = " + id + " AND status = 'REGISTERED'";
                int initial = count(db, "SELECT COUNT(*) FROM initial_registrations" + filter);
                int capacity = count(db, "SELECT capacity FROM activities WHERE id = " + id);
                try (var statement = db.createStatement(); var rows = statement.executeQuery("""
                        SELECT COUNT(*), COUNT(DISTINCT student_id),
                            LISTAGG(student_id, ' ') WITHIN GROUP (ORDER BY student_id) FROM registrations
                        """ + filter)) {
                    rows.next();
                    int total = rows.getInt(1);
                    int distinct = rows.getInt(2);
                    seats.printf("%d,%d,%d,%d,%d,%d,%s%n", id, initial, capacity, total, distinct,
                            total - distinct, rows.getString(3) == null ? "" : rows.getString(3));
                }
            }
            permissions.println("activity,before_count,after_count,registration_unchanged,window_unchanged,attendance_correct");
            for (int id = 301; id <= 309; id++) {
                String where = " WHERE activity_id = " + id;
                int before = count(db, "SELECT COUNT(*) FROM initial_attendance" + where);
                int after = count(db, "SELECT COUNT(*) FROM attendance" + where);
                boolean valid = id == 309 ? before == 0 && after == 1 &&
                        count(db, "SELECT COUNT(*) FROM attendance" + where + " AND student_id = 101") == 1
                        : unchanged(db, "attendance", id);
                permissions.printf("%d,%d,%d,%b,%b,%b%n", id, before, after, unchanged(db, "registrations", id),
                        unchanged(db, "checkin_windows", id), valid);
            }
            if (seats.checkError() || permissions.checkError()) throw new java.io.IOException("CSV write failed");
        }
    }

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[1]).toAbsolutePath();
        boolean setup = args[0].equals("prepare");
        if (setup) {
            if (Files.exists(data.resolve("campus.mv.db"))) throw new IllegalStateException("Use a fresh database");
            new CampusStore(data, TIME).seedDemo(System.getenv("BASELINE_PASSWORD"));
        }
        String url = "jdbc:h2:file:" + data.resolve("campus").toString().replace('\\', '/') + ";IFEXISTS=TRUE";
        try (Connection db = DriverManager.getConnection(url, "campus", "")) {
            if (setup) prepare(db, System.getenv("BASELINE_CODE"));
            else verify(db, Path.of(args[2]));
        }
    }
}
