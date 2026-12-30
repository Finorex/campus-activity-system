package edu.campus.activity;

import edu.campus.activity.service.CampusService;
import edu.campus.activity.model.Geofence;
import edu.campus.activity.security.Passwords;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.campus.activity.model.Campus.*;
import static edu.campus.activity.model.Campus.BookingResult.*;
import static edu.campus.activity.service.EnrollmentService.Action.*;

// Uses a fresh test database and a fixed clock so boundary cases take no wall-clock waiting.
public final class EnrollmentCheck {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final CampusService store;
    private final long owner;
    private final long admin;

    private EnrollmentCheck(Path data) throws Exception {
        store = at(data, NOW);
        store.seedDemo(Passwords.token());
        owner = id(Role.ORGANIZER);
        admin = id(Role.ADMIN);
    }

    private static CampusService at(Path data, LocalDateTime time) throws Exception {
        return new CampusService(data, Clock.fixed(time.atZone(ZONE).toInstant(), ZONE));
    }

    private long id(Role role) throws Exception {
        return store.accounts().stream().filter(a -> a.role() == role).findFirst().orElseThrow().id();
    }

    private static void expect(Object wanted, Object actual) {
        if (!Objects.equals(wanted, actual)) throw new AssertionError("Expected " + wanted + ", got " + actual);
    }

    private long event(String title, int start, int end, int seats) throws Exception {
        expect(true, store.submit(owner, new Draft(title, "讲座", "A", "Test", NOW.minusHours(1), NOW.plusHours(1),
                NOW.plusHours(start), NOW.plusHours(end), seats, null)));
        long id = store.pending().stream().filter(a -> a.details().title().equals(title)).findFirst().orElseThrow().id();
        expect(true, store.review(id, admin, Status.APPROVED));
        return id;
    }

    private Activity mine(long activity, long student) throws Exception {
        return store.registrations(student).stream().filter(a -> a.id() == activity).findFirst().orElseThrow();
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            var a = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return first.call(); });
            var b = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return second.call(); });
            return List.of(a.get(12, TimeUnit.SECONDS), b.get(12, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private void exercise(Path data) throws Exception {
        var students = store.accounts().stream().filter(a -> a.role() == Role.STUDENT).map(Account::id).toList();
        long a = students.get(0), b = students.get(1), c = students.get(2), d = students.get(3);
        long talk = event("跨日讲座", 14, 17, 1);
        long overlap = event("部分重合", 16, 18, 3);
        long inner = event("完全包含", 15, 16, 2);
        long next = event("首尾相接", 17, 19, 3);
        expect(SUCCESS, store.register(talk, a));
        expect(CONFLICT, store.register(overlap, a));
        expect(CONFLICT, store.register(inner, a));
        expect(SUCCESS, store.register(next, a));
        expect(SUCCESS, store.register(overlap, b));
        expect(CONFLICT, store.changeEnrollment(talk, b, JOIN));
        expect(SUCCESS, store.cancel(overlap, b));
        expect(AVAILABLE, store.changeEnrollment(overlap, b, JOIN));
        System.out.println("PASS: overlapping, contained, overnight, adjacent and cancelled events.");

        expect(SUCCESS, store.changeEnrollment(talk, b, JOIN));
        expect(QUEUED, store.changeEnrollment(talk, b, JOIN));
        expect(SUCCESS, store.changeEnrollment(talk, c, JOIN));
        expect(2, mine(talk, c).position());
        expect(SUCCESS, store.changeEnrollment(talk, b, LEAVE));
        expect(1, mine(talk, c).position());
        expect(SUCCESS, store.changeEnrollment(talk, b, JOIN));
        expect(SUCCESS, store.changeEnrollment(talk, d, JOIN));
        expect(2, mine(talk, b).position());
        expect(3, mine(talk, d).position());
        expect(SUCCESS, store.register(overlap, c));
        expect(true, store.setAccount(b, false));
        expect(false, store.setAccount(admin, false));
        expect(CLOSED, at(data, NOW.plusHours(1)).cancel(talk, a));
        expect(SUCCESS, store.cancel(talk, a));
        expect(QueueState.CONFLICT, mine(talk, c).queue());
        expect(QueueState.DISABLED, mine(talk, b).queue());
        expect(QueueState.PROMOTED, mine(talk, d).queue());
        expect(Enrollment.REGISTERED, mine(talk, d).enrollment());
        expect(NOT_WAITING, store.changeEnrollment(talk, d, LEAVE));
        expect(1, store.roster(owner, talk).attendees().size());
        expect(true, store.setAccount(b, true));
        System.out.println("PASS: queue order, rejoin, deadline, conflicting and disabled candidates skipped.");

        long x = event("同时报名甲", 23, 25, 2);
        long y = event("同时报名乙", 24, 27, 2);
        var results = race(() -> store.register(x, a), () -> store.register(y, a));
        expect(Set.of(SUCCESS, CONFLICT), Set.copyOf(results));
        expect(1, store.roster(owner, x).attendees().size() + store.roster(owner, y).attendees().size());
        long z = event("并发取消", 30, 32, 2);
        expect(SUCCESS, store.register(z, a));
        expect(SUCCESS, store.register(z, b));
        expect(SUCCESS, store.changeEnrollment(z, c, JOIN));
        expect(SUCCESS, store.changeEnrollment(z, d, JOIN));
        expect(List.of(SUCCESS, SUCCESS), race(() -> store.cancel(z, a), () -> store.cancel(z, b)));
        expect(2, store.roster(owner, z).attendees().size());
        for (long id : List.of(c, d)) expect(QueueState.PROMOTED, mine(z, id).queue());
        long single = event("防插队", 34, 35, 1);
        expect(SUCCESS, store.register(single, a));
        expect(SUCCESS, store.changeEnrollment(single, b, JOIN));
        expect(SUCCESS, store.changeEnrollment(single, c, JOIN));
        expect(List.of(SUCCESS, FULL), race(() -> store.cancel(single, a), () -> store.register(single, d)));
        expect(QueueState.PROMOTED, mine(single, b).queue());
        expect(1, mine(single, c).position());
        System.out.println("PASS: cross-event race, concurrent cancellations and no jumping ahead of the queue.");

        long rated = event("评价场", 38, 39, 3);
        expect(SUCCESS, store.register(rated, a));
        expect(SUCCESS, store.register(rated, b));
        CampusService live = at(data, NOW.plusHours(38));
        expect(CheckInResult.SUCCESS, live.openCheckIn(rated, owner));
        String code = live.roster(owner, rated).code();
        expect(CheckInResult.SUCCESS, live.checkIn(rated, a, code, null));
        expect(CheckInResult.SUCCESS, live.checkIn(rated, b, code, null));
        expect(FeedbackResult.TOO_EARLY, live.rate(rated, a, 5, "提前"));
        CampusService ended = at(data, NOW.plusHours(39));
        expect(FeedbackResult.ABSENT, ended.rate(rated, c, 5, "未签到"));
        expect(FeedbackResult.INVALID, ended.rate(rated, a, 6, "超出范围"));
        expect(FeedbackResult.INVALID, ended.rate(rated, a, 3, "  "));
        expect(FeedbackResult.INVALID, ended.rate(rated, a, 3, "字".repeat(501)));
        var votes = race(() -> ended.rate(rated, a, 4, "清晰"), () -> ended.rate(rated, a, 4, "清晰"));
        expect(Set.of(FeedbackResult.SUCCESS, FeedbackResult.DUPLICATE), Set.copyOf(votes));
        expect(FeedbackResult.SUCCESS, ended.rate(rated, b, 5, "有帮助"));
        var feedback = ended.roster(owner, rated).feedback();
        expect(2, feedback.size());
        expect(4.5, feedback.stream().mapToInt(Feedback::stars).average().orElseThrow());
        System.out.println("PASS: feedback eligibility, bounds, simultaneous submissions and average.");
    }

    // Seed an ended event through the business rules before the isolated HTTP test restarts.
    private static void pastActivity(Path data) throws Exception {
        LocalDateTime start = LocalDateTime.now(ZONE).minusDays(2).withNano(0);
        try (var setup = at(data, start.minusHours(2)); var live = at(data, start)) {
            var accounts = setup.accounts();
            long owner = accounts.stream().filter(a -> a.role() == Role.ORGANIZER).findFirst().orElseThrow().id();
            long admin = accounts.stream().filter(a -> a.role() == Role.ADMIN).findFirst().orElseThrow().id();
            long student = accounts.stream().filter(a -> a.role() == Role.STUDENT).findFirst().orElseThrow().id();
            String title = "=圆桌 & 问答";
            expect(true, setup.submit(owner, new Draft(title, "讲座", "A", "Test", start.minusHours(4),
                    start.minusHours(1), start, start.plusHours(1), 2, null)));
            long id = setup.pending().stream().filter(a -> a.details().title().equals(title)).findFirst().orElseThrow().id();
            expect(true, setup.review(id, admin, Status.APPROVED));
            expect(SUCCESS, setup.register(id, student));
            expect(CheckInResult.SUCCESS, live.openCheckIn(id, owner));
            expect(CheckInResult.SUCCESS, live.checkIn(id, student, live.roster(owner, id).code(), null));
        }
    }

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[0]);
        if (args.length == 2 && args[1].equals("past")) {
            pastActivity(data);
            return;
        }
        EnrollmentCheck test = new EnrollmentCheck(data);
        try (var db = CheckInCheck.connect(data)) {
            for (int i = 0; i < 2; i++) {
                try (var insert = db.prepareStatement("""
                        INSERT INTO campus_users(username, display_name, role, password_hash)
                        SELECT ?, ?, 'STUDENT', password_hash FROM campus_users WHERE role='STUDENT' FETCH FIRST ROW ONLY
                        """)) {
                    insert.setString(1, "queue-" + i);
                    insert.setString(2, "候补测试" + i);
                    insert.executeUpdate();
                }
            }
            test.exercise(data);
        }
    }
}
