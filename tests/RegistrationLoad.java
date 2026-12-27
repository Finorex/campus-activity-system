package edu.campus.activity;

import java.io.IOException;
import java.io.PrintWriter;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class RegistrationLoad {
    private static final Pattern CSRF = Pattern.compile("name='csrf' value='([^']+)'");
    private record Student(int id, HttpClient http, String csrf) {}

    static Map<Integer, Integer> plan(int maxStudents) {
        List<Integer> levels = List.of(50, 100, 200, 300, 400, 500);
        if (!levels.contains(maxStudents)) throw new IllegalArgumentException("Invalid load level");
        Map<Integer, Integer> rounds = new LinkedHashMap<>();
        int activity = 201;
        for (int level : levels) {
            if (level > maxStudents) break;
            for (int i = 0; i < 3; i++) rounds.put(activity++, level);
            if (level == 50) rounds.put(activity++, 50); // 204 repeats one session.
        }
        return rounds;
    }

    private static HttpRequest post(URI uri, String fields, int seconds) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(seconds))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(fields)).build();
    }

    private static String token(HttpClient http, URI uri) throws Exception {
        var response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString(UTF_8));
        var matcher = CSRF.matcher(response.body());
        if (response.statusCode() != 200 || !matcher.find()) throw new IOException("Missing form");
        return URLEncoder.encode(matcher.group(1), UTF_8);
    }

    private static Student login(URI base, int id, java.util.concurrent.Executor executor) throws Exception {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .executor(executor)
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        URI login = base.resolve("login");
        String fields = "username=test-" + id + "&password=" + URLEncoder.encode(System.getenv("BASELINE_PASSWORD"), UTF_8)
                + "&csrf=" + token(http, login);
        var reply = http.send(post(login, fields, 60), HttpResponse.BodyHandlers.discarding());
        if (reply.statusCode() != 303) throw new IOException("Login failed for test student " + id);
        return new Student(id, http, token(http, base));
    }

    private static String submit(int activity, int index, Student s, HttpRequest request, long release) throws Exception {
        long start = System.nanoTime();
        String result;
        int status = 0;
        try {
            var reply = s.http.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
            status = reply.statusCode();
            result = switch (status) {
                case 303 -> reply.headers().firstValue("Location").orElse("").endsWith("/app/registrations")
                        ? "success" : "unexpected";
                case 409 -> reply.body().contains("报名名额已满") ? "full"
                        : reply.body().contains("已经报名") ? "duplicate" : "unexpected";
                default -> status >= 500 ? "server_error" : "unexpected";
            };
        } catch (HttpTimeoutException e) {
            result = "timeout";
        } catch (IOException e) {
            result = "io_error";
        }
        long end = System.nanoTime();
        return String.format(Locale.ROOT, "%d,%d,%d,%d,%s,%.3f,%.3f", activity, index, s.id, status, result,
                (start - release) / 1e6, (end - start) / 1e6);
    }

    private static void round(URI base, int activity, List<Student> students, PrintWriter out) throws Exception {
        int n = students.size();
        var workers = Executors.newFixedThreadPool(n);
        var ready = new CountDownLatch(n);
        var start = new java.util.concurrent.CompletableFuture<Long>();
        var results = new ArrayList<java.util.concurrent.Future<String>>();
        try {
            for (int i = 0; i < n; i++) {
                int index = i + 1;
                Student s = students.get(activity == 204 ? 0 : i);
                var request = post(base.resolve("register"), "activityId=" + activity + "&csrf=" + s.csrf, 15);
                results.add(workers.submit(() -> {
                    ready.countDown();
                    return submit(activity, index, s, request, start.get());
                }));
            }
            if (!ready.await(30, TimeUnit.SECONDS)) throw new IOException("Workers not ready");
            start.complete(System.nanoTime());
            for (var response : results) out.println(response.get(30, TimeUnit.SECONDS));
            if (out.checkError()) throw new IOException("Could not save requests");
            System.out.println("Saved " + n + " registration responses for activity " + activity);
        } finally {
            workers.shutdownNow();
        }
    }

    public static void main(String[] args) throws Exception {
        URI base = URI.create("http://127.0.0.1:" + Integer.parseInt(args[0]) + "/campus-activity-system/app/");
        int max = Integer.parseInt(args[2]);
        var rounds = plan(max);
        List<Student> students = new ArrayList<>();
        var loginPool = Executors.newFixedThreadPool(3);
        var io = Executors.newFixedThreadPool(24);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1], "requests.csv")))) {
            out.println("activity,request,student,http,result,start_offset_ms,latency_ms");
            for (var entry : rounds.entrySet()) {
                int count = entry.getValue();
                var logins = new ArrayList<java.util.concurrent.Future<Student>>();
                for (int i = students.size(); i < count; i++) {
                    int id = 101 + i;
                    logins.add(loginPool.submit(() -> login(base, id, io)));
                }
                for (var login : logins) {
                    students.add(login.get());
                    if (students.size() % 25 == 0) System.out.println("Authenticated " + students.size() + "/" + max);
                }
                round(base, entry.getKey(), students, out);
            }
        } finally {
            loginPool.shutdownNow();
            io.shutdownNow();
        }
    }
}
