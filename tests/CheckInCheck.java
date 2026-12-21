package edu.campus.activity;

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

import static edu.campus.activity.CampusStore.*;
import static edu.campus.activity.CampusStore.CheckInResult.*;

public final class CheckInCheck {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static CampusStore at(Path data, LocalDateTime now) throws Exception {
        return new CampusStore(data, Clock.fixed(now.atZone(ZONE).toInstant(), ZONE));
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void count(Path data, int expected) throws Exception {
        String url = "jdbc:h2:file:" + data.resolve("campus").toAbsolutePath().toString().replace('\\', '/');
        try (var db = DriverManager.getConnection(url, "campus", "");
             var query = db.createStatement();
             var rows = query.executeQuery("SELECT COUNT(*) FROM attendance")) {
            rows.next();
            expect(expected, rows.getInt(1));
        }
    }

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[0]);
        CampusStore setup = at(data, LocalDateTime.of(2026, 1, 1, 9, 0));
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
        CampusStore live = at(data, start);
        expect(SUCCESS, live.openCheckIn(id, owner));
        Roster first = live.roster(owner, id);
        expect(start.plusMinutes(5), first.expiresAt());
        expect(NOT_REGISTERED, live.checkIn(id, cancelled, first.code()));
        expect(EXPIRED, at(data, first.expiresAt()).checkIn(id, student, first.code()));
        count(data, 0);
        System.out.println("PASS: start boundary, cancellation and exact expiry, database rows = 0.");

        CampusStore last = at(data, end.minusSeconds(1));
        expect(SUCCESS, last.openCheckIn(id, owner));
        Roster renewed = last.roster(owner, id);
        expect(end, renewed.expiresAt());
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<CheckInResult> submit = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return last.checkIn(id, student, renewed.code());
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(submit);
            var two = pool.submit(submit);
            expect(Set.of(SUCCESS, DUPLICATE), Set.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS)));
        } finally {
            pool.shutdownNow();
        }
        CampusStore closed = at(data, end);
        expect(OUTSIDE_EVENT, closed.openCheckIn(id, owner));
        expect(OUTSIDE_EVENT, closed.checkIn(id, student, renewed.code()));
        expect(end.minusSeconds(1), closed.roster(owner, id).attendees().get(0).checkedInAt());
        count(data, 1);
        System.out.println("PASS: end boundary, two concurrent submissions, one success, one duplicate, database rows = 1.");
    }
}
