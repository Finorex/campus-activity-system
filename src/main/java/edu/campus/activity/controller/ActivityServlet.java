package edu.campus.activity.controller;

import edu.campus.activity.service.CampusService;
import edu.campus.activity.service.ExperimentService;
import edu.campus.activity.service.EnrollmentService;
import edu.campus.activity.security.Passwords;
import edu.campus.activity.security.LoginThrottle;
import edu.campus.activity.view.Pages;
import edu.campus.activity.view.RosterExport;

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
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import static edu.campus.activity.model.Campus.*;
import edu.campus.activity.model.Geofence;

public final class ActivityServlet extends HttpServlet {
    private static final Clock CAMPUS_TIME = Clock.system(ZoneId.of("Asia/Shanghai"));
    private final LoginThrottle logins = new LoginThrottle(CAMPUS_TIME);
    private Clock clock = CAMPUS_TIME;
    private boolean preview;
    private transient CampusService service;
    private final ExperimentService experiments = new ExperimentService();

    @Override
    public void init() throws ServletException {
        String mode = System.getenv("CAMPUS_MODE");
        if (mode != null && !"local".equals(mode) && !"preview".equals(mode))
            throw new ServletException("CAMPUS_MODE must be local or preview");
        preview = "preview".equals(mode);
        try {
            if (preview) {
                clock = Clock.fixed(CAMPUS_TIME.instant(), CAMPUS_TIME.getZone());
                service = CampusService.preview(clock);
            } else {
                String configured = System.getProperty("campus.dataDir");
                Path directory = configured == null
                        ? Path.of(System.getProperty("catalina.base", "."), "data", "campus-activity")
                        : Path.of(configured);
                service = new CampusService(directory, clock);
                service.seedDemo(System.getenv("CAMPUS_DEMO_PASSWORD"));
            }
        } catch (IOException | SQLException | IllegalArgumentException failure) {
            if (service != null) service.close();
            throw new ServletException("Could not initialize campus activity data", failure);
        }
    }

    @Override
    public void destroy() {
        if (service != null) service.close();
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
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Permissions-Policy", preview ? "geolocation=()" : "geolocation=(self)");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy",
                "default-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'");
        try {
            User loggedIn = currentUser(request);
            if (loggedIn != null && !service.active(loggedIn)) {
                request.getSession().invalidate();
                throw new Problem(401, "账号状态已改变，请重新登录。", "/login");
            }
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
        LocalDateTime now = LocalDateTime.now(clock);
        String route = route(request);
        if (route.equals("/api/geofence")) {
            require(user, Role.ADMIN);
            simulate(request, response);
            return;
        }
        if (route.equals("/export")) {
            if (preview) throw new Problem(403, "只读预览不支持导出名单。", "/");
            Roster roster = ownedRoster(request, user);
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader("Content-Disposition", "attachment; filename=roster-" + roster.id() + ".xlsx");
            RosterExport.write(roster, response.getOutputStream());
            return;
        }
        long student = user != null && user.role() == Role.STUDENT ? user.id() : 0;
        String content = switch (route) {
            case "/experiments" -> {
                require(user, Role.ADMIN);
                String tab = filter(request, "tab", 16);
                if (tab.isBlank()) tab = "fence";
                if (!java.util.Set.of("fence", "load", "access").contains(tab))
                    throw new Problem(404, "未找到该实验。", "/experiments");
                try {
                    yield pages.experiments(experiments.report(), tab);
                } catch (IOException | IllegalArgumentException invalid) {
                    throw new Problem(503, "实验归档缺失或格式错误，请检查部署包。", "/admin");
                }
            }
            case "/home" -> pages.home(service.popular(student, now), now);
            case "/detail" -> {
                Activity activity = service.published(student, positiveNumber(request.getParameter("activityId")));
                if (activity == null) throw new Problem(404, "找不到已发布的活动。", "/");
                yield pages.detail(activity, now);
            }
            case "/calendar" -> {
                require(user, Role.STUDENT);
                String value = filter(request, "date", 10);
                LocalDate day;
                try {
                    day = value.isEmpty() ? now.toLocalDate() : LocalDate.parse(value);
                } catch (DateTimeParseException invalid) {
                    throw new Problem(400, "日期无效。", "/calendar");
                }
                if (day.getYear() < 1 || day.getYear() > 9999)
                    throw new Problem(400, "日期无效。", "/calendar");
                yield pages.calendar(service.calendar(student, now, day), now, day);
            }
            case "/dashboard" -> {
                if (user == null || user.role() != Role.ORGANIZER) require(user, Role.ADMIN);
                yield pages.dashboard(service.dashboard(user, now));
            }
            case "/" -> {
                String search = filter(request, "q", 100);
                String category = filter(request, "category", 20);
                yield pages.catalog(service.catalog(student, search, category), now, service.categories(), search, category);
            }
            case "/login" -> pages.login(studentLanding(request));
            case "/organizer" -> pages.organizer(service.organized(require(user, Role.ORGANIZER).id()), service.categories());
            case "/admin" -> {
                require(user, Role.ADMIN);
                yield pages.admin(service.pending());
            }
            case "/management" -> {
                require(user, Role.ADMIN);
                yield pages.management(service.accounts(), service.categories());
            }
            case "/activities" -> {
                require(user, Role.ADMIN);
                yield pages.activities(service.allActivities(), now);
            }
            case "/registrations" -> pages.registrations(service.registrations(require(user, Role.STUDENT).id()), now);
            case "/roster" -> pages.roster(ownedRoster(request, user), now);
            case "/logout", "/submit", "/review", "/register", "/cancel", "/open-checkin", "/check-in",
                    "/join", "/leave", "/rate", "/account", "/category", "/edit" -> {
                response.setHeader("Allow", "POST");
                throw new Problem(405, "请从页面提交此操作。", "/");
            }
            default -> throw new Problem(404, "找不到此页面。", "/");
        };
        html(response, content);
    }

    private void simulate(HttpServletRequest request, HttpServletResponse response) throws IOException, Problem {
        try {
            int radius = Integer.parseInt(filter(request, "radius", 4));
            double distance = Double.parseDouble(filter(request, "distance", 16));
            double accuracy = Double.parseDouble(filter(request, "accuracy", 16));
            var result = experiments.simulate(radius, distance, accuracy);
            if (result == Geofence.Decision.NO_FIX) throw new NumberFormatException();
            response.setContentType("application/json");
            response.getWriter().write("{\"decision\":\"" + result.name() + "\"}");
        } catch (NumberFormatException invalid) {
            throw new Problem(400, "模拟参数无效。", "/experiments");
        }
    }

    private Roster ownedRoster(HttpServletRequest request, User user) throws SQLException, Problem {
        long owner = require(user, Role.ORGANIZER).id();
        Roster roster = service.roster(owner, positiveNumber(request.getParameter("activityId")));
        if (roster == null) throw new Problem(404, "未找到你管理的活动。", "/organizer");
        return roster;
    }

    private static String studentLanding(HttpServletRequest request) throws Problem {
        return switch (filter(request, "next", 20)) {
            case "calendar" -> "/calendar";
            case "registrations" -> "/registrations";
            case "detail" -> "/detail?activityId=" + positiveNumber(request.getParameter("activityId"));
            default -> "/";
        };
    }

    private static String filter(HttpServletRequest request, String name, int max) throws Problem {
        String value = request.getParameter(name);
        if (value == null) return "";
        if (value.length() > max) throw new Problem(400, "筛选内容过长。", "/");
        return value.strip();
    }

    private void dispatchPost(HttpServletRequest request, HttpServletResponse response) throws SQLException, Problem {
        String route = route(request);
        User user = currentUser(request);
        if (preview && !route.equals("/preview") && !route.equals("/logout"))
            throw new Problem(403, "只读预览不支持此操作。", "/");
        if (!preview && route.equals("/preview"))
            throw new Problem(404, "未找到此操作。", "/");
        verifyCsrf(request);
        switch (route) {
            case "/login", "/preview" -> {
                String destination = studentLanding(request);
                User signedIn;
                if (preview) {
                    Role role = switch (field(request, "role", 12, "/login")) {
                        case "student" -> Role.STUDENT;
                        case "organizer" -> Role.ORGANIZER;
                        case "admin" -> Role.ADMIN;
                        default -> throw new Problem(400, "请选择预览角色。", "/login");
                    };
                    signedIn = service.previewUser(role);
                } else {
                    String username = field(request, "username", 40, "/login").toLowerCase(Locale.ROOT);
                    String password = request.getParameter("password");
                    if (password == null || password.length() > 128)
                        throw new Problem(400, "请填写有效的账号和密码。", "/login");
                    LoginThrottle.Attempt attempt = logins.acquire(username, request.getRemoteAddr());
                    if (attempt == null) {
                        response.setHeader("Retry-After", "60");
                        throw new Problem(429, "登录尝试过于频繁，请在一分钟后重试。", "/login");
                    }
                    signedIn = service.authenticate(username, password);
                    if (signedIn == null) throw new Problem(401, "账号或密码不正确。", "/login");
                    attempt.succeeded();
                }
                request.changeSessionId();
                HttpSession session = request.getSession();
                session.setAttribute(preview ? "previewUser" : "user", signedIn);
                session.setAttribute("csrf", Passwords.token());
                String landing = switch (signedIn.role()) {
                    case STUDENT -> preview && destination.equals("/") ? "/registrations" : destination;
                    case ORGANIZER -> "/organizer";
                    case ADMIN -> preview ? "/dashboard" : "/admin";
                };
                redirect(request, response, landing, "");
            }
            case "/logout" -> {
                request.getSession().invalidate();
                redirect(request, response, "/", "");
            }
            case "/submit" -> {
                long organizer = require(user, Role.ORGANIZER).id();
                String cover = filter(request, "cover", 16);
                if (cover.isEmpty()) cover = "campus2";
                if (!cover.matches("campus[1-6]")) throw new Problem(400, "封面无效。", "/organizer");
                String host = filter(request, "host", 60);
                Content content = new Content(host.isBlank() ? user.name() : host, cover,
                        Character.digit(cover.charAt(6), 10), filter(request, "agenda", 1200),
                        filter(request, "notes", 500));
                var result = service.submit(organizer, draft(request), content);
                if (result == CampusService.Submission.INVALID_TIME)
                    throw new Problem(400, "请检查报名和举办时段。报名须在活动开始前截止，且截止时间尚未到达。", "/organizer");
                if (result == CampusService.Submission.CATEGORY_UNAVAILABLE)
                    throw new Problem(400, "请选择有效的活动分类。", "/organizer");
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
                if (!service.review(positiveNumber(request.getParameter("activityId")), reviewer, status)) {
                    throw new Problem(409, "该活动已审核或无法找到，请刷新待审核列表。", "/admin");
                }
                redirect(request, response, "/admin", "审核结果已保存。");
            }
            case "/account", "/category" -> {
                require(user, Role.ADMIN);
                String back = "/management";
                String operation = field(request, "operation", 10, back);
                boolean enable = operation.equals("enable");
                boolean changed;
                if (route.equals("/category") && operation.equals("add")) {
                    changed = service.addCategory(field(request, "category", 20, back));
                } else {
                    if (!enable && !operation.equals("disable")) throw new Problem(400, "请选择启用或停用。", back);
                    changed = route.equals("/account")
                            ? service.setAccount(positiveNumber(request.getParameter("userId")), enable)
                            : service.setCategory(field(request, "category", 20, back), enable);
                }
                if (!changed) throw new Problem(409, "名称已存在、状态未改变或目标不可修改。", back);
                redirect(request, response, back, "管理设置已更新。");
            }
            case "/edit" -> {
                require(user, Role.ADMIN);
                String back = "/activities";
                if (!service.editActivity(positiveNumber(request.getParameter("activityId")),
                        field(request, "title", 100, back), field(request, "description", 1500, back)))
                    throw new Problem(409, "仅可修改尚未开始且未驳回的活动。", back);
                redirect(request, response, back, "活动信息已更新。");
            }
            case "/rate" -> {
                long student = require(user, Role.STUDENT).id();
                String back = "/registrations";
                String stars = field(request, "stars", 1, back);
                if (!stars.matches("[1-5]")) throw new Problem(400, "请选择 1 至 5 星。", back);
                switch (service.rate(positiveNumber(request.getParameter("activityId")), student,
                        Integer.parseInt(stars), field(request, "comment", 500, back))) {
                    case SUCCESS -> redirect(request, response, back, "评价已提交。");
                    case MISSING -> throw new Problem(404, "找不到此活动。", back);
                    case INVALID -> throw new Problem(400, "请填写有效评价。", back);
                    case TOO_EARLY -> throw new Problem(409, "活动结束后才能评价。", back);
                    case ABSENT -> throw new Problem(403, "只有已签到的学生可以评价。", back);
                    case DUPLICATE -> throw new Problem(409, "你已评价此活动。", back);
                }
            }
            case "/register", "/cancel", "/join", "/leave" -> {
                long student = require(user, Role.STUDENT).id();
                long activity = positiveNumber(request.getParameter("activityId"));
                EnrollmentService.Action action = switch (route) {
                    case "/register" -> EnrollmentService.Action.REGISTER;
                    case "/cancel" -> EnrollmentService.Action.CANCEL;
                    case "/join" -> EnrollmentService.Action.JOIN;
                    case "/leave" -> EnrollmentService.Action.LEAVE;
                    default -> throw new IllegalStateException(route);
                };
                BookingResult result = service.changeEnrollment(activity, student, action);
                switch (result) {
                    case SUCCESS -> redirect(request, response, "/registrations", switch (action) {
                        case REGISTER -> "报名成功。";
                        case CANCEL -> "报名已取消。";
                        case JOIN -> "已加入候补。空位按排队顺序递补，请留意我的报名。";
                        case LEAVE -> "已退出候补。";
                    });
                    case CONFLICT -> throw new Problem(409, "活动举办时间与已报名活动冲突，请先核对我的报名。", "/registrations");
                    case DISABLED -> throw new Problem(403, "账号已停用。", "/login");
                    case AVAILABLE -> throw new Problem(409, "已有空位，请直接报名。", "/");
                    case QUEUED -> throw new Problem(409, "你已在候补队列中。", "/registrations");
                    case NOT_WAITING -> throw new Problem(409, "候补状态已变化，请刷新记录。", "/registrations");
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
                CheckInResult result = opening ? service.openCheckIn(activity, actor)
                        : service.checkIn(activity, actor, code, locationFix(request));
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
        String location = field(request, "location", 100, path);
        String description = field(request, "description", 1500, path);
        long capacity = positiveNumber(request.getParameter("capacity"));
        if (capacity > 10000) throw new Problem(400, "报名名额须在 1 至 10000 之间。", path);
        try {
            LocalDateTime registrationStart = LocalDateTime.parse(field(request, "registrationStart", 16, path));
            LocalDateTime registrationEnd = LocalDateTime.parse(field(request, "registrationEnd", 16, path));
            LocalDateTime eventStart = LocalDateTime.parse(field(request, "eventStart", 16, path));
            LocalDateTime eventEnd = LocalDateTime.parse(field(request, "eventEnd", 16, path));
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

    private User currentUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (User) session.getAttribute(preview ? "previewUser" : "user");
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

    private Pages pages(HttpServletRequest request) {
        HttpSession session = request.getSession();
        String csrf = (String) session.getAttribute("csrf");
        if (csrf == null) {
            csrf = Passwords.token();
            session.setAttribute("csrf", csrf);
        }
        String message = (String) session.getAttribute("message");
        session.removeAttribute("message");
        return new Pages(request.getContextPath(), currentUser(request), csrf, message,
                preview ? LocalDateTime.now(clock) : null);
    }

    private static String route(HttpServletRequest request) {
        if ("/index.html".equals(request.getServletPath())) return "/home";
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
