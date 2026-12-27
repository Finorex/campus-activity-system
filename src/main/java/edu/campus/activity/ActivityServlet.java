package edu.campus.activity;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

import static edu.campus.activity.CampusStore.*;

public final class ActivityServlet extends HttpServlet {
    static final List<String> CATEGORIES = List.of("讲座", "竞赛", "文体活动", "志愿服务", "其他");
    private static final Clock CAMPUS_TIME = Clock.system(ZoneId.of("Asia/Shanghai"));
    private transient CampusStore store;

    @Override
    public void init() throws ServletException {
        String configured = System.getProperty("campus.dataDir");
        Path directory = configured == null
                ? Path.of(System.getProperty("catalina.base", "."), "data", "campus-activity")
                : Path.of(configured);
        try {
            store = new CampusStore(directory, CAMPUS_TIME);
            store.seedDemo(System.getenv("CAMPUS_DEMO_PASSWORD"));
        } catch (IOException | SQLException | IllegalArgumentException failure) {
            throw new ServletException("Could not initialize campus activity data", failure);
        }
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException {
        handle(request, response, false);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException {
        handle(request, response, true);
    }

    private void handle(HttpServletRequest request, HttpServletResponse response, boolean post)
            throws IOException, ServletException {
        request.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy",
                "default-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'");
        try {
            if (post) dispatchPost(request, response);
            else dispatchGet(request, response);
        } catch (Problem problem) {
            response.setStatus(problem.status);
            Pages pages = pages(request);
            html(response, pages.problem(problem.getMessage(), problem.back));
        } catch (SQLException failure) {
            throw new ServletException("Campus activity database operation failed", failure);
        }
    }

    private void dispatchGet(HttpServletRequest request, HttpServletResponse response)
            throws SQLException, IOException, Problem {
        User user = currentUser(request);
        Pages pages = pages(request);
        LocalDateTime now = LocalDateTime.now(CAMPUS_TIME);
        String content = switch (route(request)) {
            case "/" -> pages.catalog(store.catalog(user != null && user.role() == Role.STUDENT ? user.id() : 0), now);
            case "/login" -> pages.login();
            case "/organizer" -> pages.organizer(store.organized(require(user, Role.ORGANIZER).id()));
            case "/admin" -> {
                require(user, Role.ADMIN);
                yield pages.admin(store.pending());
            }
            case "/registrations" -> pages.registrations(store.registrations(require(user, Role.STUDENT).id()), now);
            case "/roster" -> {
                long owner = require(user, Role.ORGANIZER).id();
                Roster roster = store.roster(owner, positiveNumber(request.getParameter("activityId")));
                if (roster == null) throw new Problem(404, "未找到你管理的活动。", "/organizer");
                yield pages.roster(roster, now);
            }
            case "/logout", "/submit", "/review", "/register", "/cancel", "/open-checkin", "/check-in" -> {
                response.setHeader("Allow", "POST");
                throw new Problem(405, "请从页面提交此操作。", "/");
            }
            default -> throw new Problem(404, "找不到此页面。", "/");
        };
        html(response, content);
    }

    private void dispatchPost(HttpServletRequest request, HttpServletResponse response) throws SQLException, Problem {
        String route = route(request);
        User user = currentUser(request);
        verifyCsrf(request);
        switch (route) {
            case "/login" -> {
                String username = field(request, "username", 40, "/login").toLowerCase(Locale.ROOT);
                String password = request.getParameter("password");
                if (password == null || password.length() > 128) {
                    throw new Problem(400, "请填写有效的账号和密码。", "/login");
                }
                User signedIn = store.authenticate(username, password);
                if (signedIn == null) throw new Problem(401, "账号或密码不正确。", "/login");
                request.changeSessionId();
                HttpSession session = request.getSession();
                session.setAttribute("user", signedIn);
                session.setAttribute("csrf", Passwords.token());
                String landing = switch (signedIn.role()) {
                    case STUDENT -> "/";
                    case ORGANIZER -> "/organizer";
                    case ADMIN -> "/admin";
                };
                redirect(request, response, landing, "");
            }
            case "/logout" -> {
                request.getSession().invalidate();
                redirect(request, response, "/", "");
            }
            case "/submit" -> {
                long organizer = require(user, Role.ORGANIZER).id();
                store.submit(organizer, draft(request));
                redirect(request, response, "/organizer", "活动已提交，等待管理员审核。");
            }
            case "/review" -> {
                long reviewer = require(user, Role.ADMIN).id();
                String decision = field(request, "decision", 16, "/admin");
                Status status = switch (decision) {
                    case "approve" -> Status.APPROVED;
                    case "reject" -> Status.REJECTED;
                    default -> throw new Problem(400, "请选择通过或驳回。", "/admin");
                };
                if (!store.review(positiveNumber(request.getParameter("activityId")), reviewer, status)) {
                    throw new Problem(409, "该活动已审核或无法找到，请刷新待审核列表。", "/admin");
                }
                redirect(request, response, "/admin", "审核结果已保存。");
            }
            case "/register", "/cancel" -> {
                long student = require(user, Role.STUDENT).id();
                long activity = positiveNumber(request.getParameter("activityId"));
                boolean registering = route.equals("/register");
                BookingResult result = registering ? store.register(activity, student) : store.cancel(activity, student);
                switch (result) {
                    case SUCCESS -> redirect(request, response, "/registrations", registering ? "报名成功。" : "报名已取消。");
                    case MISSING -> throw new Problem(404, "找不到已发布的活动。", "/");
                    case CLOSED -> throw new Problem(409, "当前不在活动报名时段。", "/");
                    case DUPLICATE -> throw new Problem(409, "你已经报名此活动。", "/registrations");
                    case FULL -> throw new Problem(409, "报名名额已满。", "/");
                    case NOT_REGISTERED -> throw new Problem(409, "没有可取消的报名。", "/registrations");
                }
            }
            case "/open-checkin", "/check-in" -> {
                boolean opening = route.equals("/open-checkin");
                long actor = require(user, opening ? Role.ORGANIZER : Role.STUDENT).id();
                long activity = positiveNumber(request.getParameter("activityId"));
                String back = opening ? "/roster?activityId=" + activity : "/registrations";
                String code = request.getParameter("code");
                if (!opening && (code == null || !code.matches("[0-9]{6}"))) {
                    throw new Problem(400, "请输入六位数字签到码。", back);
                }
                CheckInResult result = opening ? store.openCheckIn(activity, actor)
                        : store.checkIn(activity, actor, code, locationFix(request));
                switch (result) {
                    case SUCCESS -> redirect(request, response, back, opening ? "签到码已生成。" : "签到成功。");
                    case MISSING -> throw new Problem(404, "找不到可签到的活动。", opening ? "/organizer" : "/");
                    case OUTSIDE_EVENT -> throw new Problem(409, "仅在活动举办期间开放签到。", back);
                    case NOT_REGISTERED -> throw new Problem(403, "只有已报名的学生可以签到。", back);
                    case DUPLICATE -> throw new Problem(409, "你已签到，请勿重复提交。", back);
                    case EXPIRED -> throw new Problem(409, "签到码尚未生成或已过期，请联系组织者。", back);
                    case WRONG_CODE -> throw new Problem(409, "签到码不正确，请确认最新签到码。", back);
                    case LOCATION_REQUIRED -> throw new Problem(400, "该活动需要定位，请允许浏览器获取位置后重试。", back);
                    case OUTSIDE_FENCE -> throw new Problem(403, "当前位置在签到范围外，请到达活动现场后重试。", back);
                    case RETRY_LOCATION -> throw new Problem(409, "定位范围与围栏边界重叠，请移至场地内重新定位。", back);
                }
            }
            default -> throw new Problem(404, "找不到此操作。", "/");
        }
    }

    private static Draft draft(HttpServletRequest request) throws Problem {
        String path = "/organizer";
        String title = field(request, "title", 100, path);
        String category = field(request, "category", 20, path);
        if (!CATEGORIES.contains(category)) throw new Problem(400, "请选择有效的活动分类。", path);
        String location = field(request, "location", 100, path);
        String description = field(request, "description", 1500, path);
        long capacity = positiveNumber(request.getParameter("capacity"));
        if (capacity > 10000) throw new Problem(400, "报名名额须在 1 至 10000 之间。", path);
        try {
            LocalDateTime registrationStart = LocalDateTime.parse(field(request, "registrationStart", 16, path));
            LocalDateTime registrationEnd = LocalDateTime.parse(field(request, "registrationEnd", 16, path));
            LocalDateTime eventStart = LocalDateTime.parse(field(request, "eventStart", 16, path));
            LocalDateTime eventEnd = LocalDateTime.parse(field(request, "eventEnd", 16, path));
            if (!registrationStart.isBefore(registrationEnd) || registrationEnd.isAfter(eventStart)
                    || !eventStart.isBefore(eventEnd) || !registrationEnd.isAfter(LocalDateTime.now(CAMPUS_TIME))) {
                throw new Problem(400, "请检查报名和举办时段。报名须在活动开始前截止，且截止时间尚未到达。", path);
            }
            return new Draft(title, category, location, description, registrationStart, registrationEnd,
                    eventStart, eventEnd, (int) capacity, activityFence(request));
        } catch (DateTimeParseException invalid) {
            throw new Problem(400, "请输入有效的日期和时间。", path);
        }
    }

    private static String optionalNumber(HttpServletRequest request, String name, String back) throws Problem {
        String[] values = request.getParameterValues(name);
        if (values == null) return "";
        if (values.length != 1 || values[0].length() > 32) throw new Problem(400, "定位参数格式错误。", back);
        return values[0].trim();
    }

    private static Geofence activityFence(HttpServletRequest request) throws Problem {
        String lat = optionalNumber(request, "centerLat", "/organizer");
        String lon = optionalNumber(request, "centerLon", "/organizer");
        String radius = optionalNumber(request, "radius", "/organizer");
        if (lat.isEmpty() && lon.isEmpty() && radius.isEmpty()) return null;
        try {
            return new Geofence(Double.parseDouble(lat), Double.parseDouble(lon), Integer.parseInt(radius));
        } catch (IllegalArgumentException invalid) {
            throw new Problem(400, "请完整填写围栏中心和半径。纬度须在 ±90° 内，经度在 ±180° 内，半径为 1 至 "
                    + Geofence.MAX_RADIUS + " 米的整数。", "/organizer");
        }
    }

    private static Geofence.Fix locationFix(HttpServletRequest request) throws Problem {
        String lat = optionalNumber(request, "latitude", "/registrations");
        String lon = optionalNumber(request, "longitude", "/registrations");
        String accuracy = optionalNumber(request, "accuracy", "/registrations");
        if (lat.isEmpty() && lon.isEmpty() && accuracy.isEmpty()) return null;
        try {
            return new Geofence.Fix(Double.parseDouble(lat), Double.parseDouble(lon), Double.parseDouble(accuracy));
        } catch (IllegalArgumentException invalid) {
            throw new Problem(400, "定位数据无效，请重新定位。", "/registrations");
        }
    }

    private static String field(HttpServletRequest request, String name, int limit, String back) throws Problem {
        String value = request.getParameter(name);
        if (value == null || value.trim().isEmpty() || value.trim().length() > limit) {
            throw new Problem(400, "请检查必填项和输入长度。", back);
        }
        return value.trim();
    }

    private static long positiveNumber(String value) throws Problem {
        try {
            long number = Long.parseLong(value);
            if (number > 0) return number;
        } catch (NumberFormatException invalid) {
            // Use the same response for missing, invalid, and overflowing numbers.
        }
        throw new Problem(400, "请输入有效的正整数。", "/");
    }

    private static User require(User user, Role role) throws Problem {
        if (user == null) throw new Problem(401, "请先登录。", "/login");
        if (user.role() != role) throw new Problem(403, "当前账号无权执行此操作。", "/");
        return user;
    }

    private static User currentUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (User) session.getAttribute("user");
    }

    private static void verifyCsrf(HttpServletRequest request) throws Problem {
        HttpSession session = request.getSession(false);
        String expected = session == null ? null : (String) session.getAttribute("csrf");
        String supplied = request.getParameter("csrf");
        if (expected == null || supplied == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new Problem(403, "表单已失效，请重新打开页面后提交。", "/");
        }
    }

    private static Pages pages(HttpServletRequest request) {
        HttpSession session = request.getSession();
        String csrf = (String) session.getAttribute("csrf");
        if (csrf == null) {
            csrf = Passwords.token();
            session.setAttribute("csrf", csrf);
        }
        String message = (String) session.getAttribute("message");
        session.removeAttribute("message");
        return new Pages(request.getContextPath(), currentUser(request), csrf, message);
    }

    private static String route(HttpServletRequest request) {
        String path = request.getPathInfo();
        return path == null ? "/" : path;
    }

    private static void redirect(HttpServletRequest request, HttpServletResponse response, String path, String message) {
        if (!message.isEmpty()) request.getSession().setAttribute("message", message);
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader("Location", request.getContextPath() + "/app" + path);
    }

    private static void html(HttpServletResponse response, String content) throws IOException {
        response.setContentType("text/html");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(content);
    }

    private static final class Problem extends Exception {
        private final int status;
        private final String back;

        private Problem(int status, String message, String back) {
            super(message);
            this.status = status;
            this.back = back;
        }
    }
}
