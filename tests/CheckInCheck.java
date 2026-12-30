package edu.campus.activity;

import edu.campus.activity.service.CampusService;
import edu.campus.activity.model.Geofence;
import edu.campus.activity.security.Passwords;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.campus.activity.model.Campus.*;
import static edu.campus.activity.model.Campus.CheckInResult.*;

public final class CheckInCheck {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static CampusService at(Path data, LocalDateTime now) throws Exception {
        return new CampusService(data, Clock.fixed(now.atZone(ZONE).toInstant(), ZONE));
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    static java.sql.Connection connect(Path data) throws Exception {
        String url = "jdbc:h2:file:" + data.resolve("campus").toAbsolutePath().toString().replace('\\', '/');
        return DriverManager.getConnection(url, "campus", "");
    }

    private static void count(Path data, int expected) throws Exception {
        try (var db = connect(data);
             var query = db.createStatement();
             var rows = query.executeQuery("SELECT COUNT(*) FROM attendance")) {
            rows.next();
            expect(expected, rows.getInt(1));
        }
    }

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[0]);
        CampusService setup = at(data, LocalDateTime.of(2026, 1, 1, 9, 0));
        String password = Passwords.token();
        setup.seedDemo(password);
        long owner = setup.authenticate("demo-organizer", password).id();
        long student = setup.authenticate("demo-student", password).id();
        long cancelled = setup.authenticate("demo-student2", password).id();
        Activity event = setup.catalog(0).stream().filter(a -> a.details().title().equals("校园摄影交流会"))
                .findFirst().orElseThrow();
        long id = event.id();
        LocalDateTime start = event.details().eventStart();
        LocalDateTime end = event.details().eventEnd();
        expect(BookingResult.SUCCESS, setup.register(id, student));
        expect(BookingResult.SUCCESS, setup.register(id, cancelled));
        expect(BookingResult.SUCCESS, setup.cancel(id, cancelled));
        expect(OUTSIDE_EVENT, at(data, start.minusSeconds(1)).openCheckIn(id, owner));
        CampusService live = at(data, start);
        expect(SUCCESS, live.openCheckIn(id, owner));
        Roster first = live.roster(owner, id);
        expect(start.plusMinutes(5), first.expiresAt());
        expect(NOT_REGISTERED, live.checkIn(id, cancelled, first.code(), null));
        expect(EXPIRED, at(data, first.expiresAt()).checkIn(id, student, first.code(), null));
        count(data, 0);
        System.out.println("PASS: start boundary, cancellation and exact expiry, database rows = 0.");

        CampusService last = at(data, end.minusSeconds(1));
        expect(SUCCESS, last.openCheckIn(id, owner));
        Roster renewed = last.roster(owner, id);
        expect(end, renewed.expiresAt());
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<CheckInResult> submit = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return last.checkIn(id, student, renewed.code(), null);
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(submit);
            var two = pool.submit(submit);
            expect(Set.of(SUCCESS, DUPLICATE), Set.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS)));
        } finally {
            pool.shutdownNow();
        }
        CampusService closed = at(data, end);
        expect(OUTSIDE_EVENT, closed.openCheckIn(id, owner));
        expect(OUTSIDE_EVENT, closed.checkIn(id, student, renewed.code(), null));
        expect(end.minusSeconds(1), closed.roster(owner, id).attendees().get(0).checkedInAt());
        count(data, 1);
        System.out.println("PASS: end boundary, two concurrent submissions, one success, one duplicate, database rows = 1.");

        // Distinguish an organizer's actual center and radius from the 100 m experiment at (0,0).
        long admin = setup.authenticate("demo-admin", password).id();
        Geofence fence = new Geofence(31.22, 121.47, 135);
        setup.submit(owner, new Draft("围栏联调", "讲座", "模拟场地", "非零坐标",
                event.details().registrationStart(), event.details().registrationEnd(), start, end, 20, fence));
        long site = setup.pending().stream().filter(a -> a.details().title().equals("围栏联调"))
                .findFirst().orElseThrow().id();
        expect(true, setup.review(site, admin, Status.APPROVED));
        expect(BookingResult.CONFLICT, setup.register(site, student));
        expect(BookingResult.SUCCESS, setup.register(site, cancelled));
        expect(SUCCESS, live.openCheckIn(site, owner));
        String code = live.roster(owner, site).code();
        expect(LOCATION_REQUIRED, live.checkIn(site, cancelled, code, null));
        expect(OUTSIDE_FENCE, live.checkIn(site, cancelled, code, new Geofence.Fix(0, 0, 5)));
        expect(RETRY_LOCATION, live.checkIn(site, cancelled, code, new Geofence.Fix(31.221, 121.47, 30)));
        count(data, 1);
        expect(SUCCESS, live.checkIn(site, cancelled, code, new Geofence.Fix(31.221, 121.47, 5)));
        count(data, 2);
        System.out.println("PASS: organizer-defined 135 m fence, approval, registration, boundary retry and check-in.");
    }
}
