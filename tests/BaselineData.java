package edu.campus.activity;

import edu.campus.activity.service.CampusService;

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
import java.util.ArrayList;
import java.util.Map;

// Run only against the fresh, isolated database allocated by Test-Baseline.ps1.
public final class BaselineData {
    private static final Clock TIME = Clock.system(ZoneId.of("Asia/Shanghai"));

    private static void execute(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            statement.executeUpdate();
        }
    }

    private static void prepare(Connection db, String code, int maxStudents) throws SQLException {
        db.setAutoCommit(false);
        for (int i = 101; i <= 100 + maxStudents; i++) {
            execute(db, """
                    INSERT INTO campus_users (id, username, display_name, role, password_hash)
                    SELECT ?, ?, ?, 'STUDENT', password_hash FROM campus_users WHERE username = 'demo-student'
                    """, i, "test-" + i, "Test " + i);
        }
        LocalDateTime now = LocalDateTime.now(TIME).withNano(0);
        var activities = new ArrayList<>(RegistrationLoad.plan(maxStudents).keySet());
        for (int id = 301; id <= 309; id++) activities.add(id);
        for (int id = 401; id <= 412; id++) activities.add(id);
        for (int id : activities) {
            boolean live = id >= 301;
            // Reuse the same accounts without overlapping earlier rounds or live attendance fixtures.
            LocalDateTime start = live ? now.minusMinutes(10) : now.plusHours(6 + id - 201);
            execute(db, """
                    INSERT INTO activities (id, organizer_id, title, category, location, description,
                        registration_start, registration_end, event_start, event_end, capacity, status)
                    SELECT ?, id, ?, '讲座', 'Test', 'Baseline', ?, ?, ?, ?, 20, 'APPROVED'
                    FROM campus_users WHERE username = 'demo-organizer'
                    """, id, "Activity " + id, now.minusDays(1), live ? now.minusHours(1) : now.plusHours(3),
                    start, live ? now.plusHours(5) : start.plusHours(1));
            if (!live) continue;
            if (id >= 401) execute(db, "INSERT INTO activity_fences VALUES (?, 0, 0, 100)", id);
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

    private static void verify(Connection db, Path out, Map<Integer, Integer> rounds) throws Exception {
        try (var seats = new PrintWriter(Files.newBufferedWriter(out.resolve("seats.csv")));
             var permissions = new PrintWriter(Files.newBufferedWriter(out.resolve("state.csv")))) {
            seats.println("activity,initial,capacity,registered,distinct_students,duplicates,students,requests");
            for (int id : rounds.keySet()) {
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
                    seats.printf("%d,%d,%d,%d,%d,%d,%s,%d%n", id, initial, capacity, total, distinct,
                            total - distinct, rows.getString(3) == null ? "" : rows.getString(3), rounds.get(id));
                }
            }
            permissions.println("activity,before_count,after_count,registration_unchanged,window_unchanged,attendance_correct");
            for (int id = 301; id <= 412; id++) {
                if (id > 309 && id < 401) continue;
                String where = " WHERE activity_id = " + id;
                int before = count(db, "SELECT COUNT(*) FROM initial_attendance" + where);
                int after = count(db, "SELECT COUNT(*) FROM attendance" + where);
                boolean success = id == 309 || id == 401 || id == 402 || id == 412;
                boolean valid = success ? before == 0 && after == 1 &&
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
            new CampusService(data, TIME).seedDemo(System.getenv("BASELINE_PASSWORD"));
        }
        String url = "jdbc:h2:file:" + data.resolve("campus").toString().replace('\\', '/') + ";IFEXISTS=TRUE";
        try (Connection db = DriverManager.getConnection(url, "campus", "")) {
            int max = Integer.parseInt(args[3]);
            if (setup) prepare(db, System.getenv("BASELINE_CODE"), max);
            else verify(db, Path.of(args[2]), RegistrationLoad.plan(max));
        }
    }
}
