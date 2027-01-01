package edu.campus.activity.view;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.Comparator;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import static edu.campus.activity.model.Campus.*;
import edu.campus.activity.model.Geofence;

public final class Pages {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter PRECISE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private final String context;
    private final User user;
    private final String csrf;
    private final String message;
    private final LocalDateTime previewTime;

    public Pages(String context, User user, String csrf, String message, LocalDateTime previewTime) {
        this.previewTime = previewTime;
        this.context = escape(context);
        this.user = user;
        this.csrf = escape(csrf);
        this.message = message;
    }

    private String icon(String name) {
        return "<svg width='18' height='18' aria-hidden='true' fill='none' stroke='currentColor' "
                + "stroke-width='1.8' stroke-linecap='round' stroke-linejoin='round'><use href='"
                + context + "/assets/icons.svg#" + name + "'></use></svg>";
    }

    public String home(List<Activity> popular, LocalDateTime now) {
        String hero = """
                <section class="hero" aria-label="校园风景轮播">
                    <img class="photo0 shown" alt="" src="%1$s/assets/campus3.jpg">
                    <img class="photo1" alt="" src="%1$s/assets/campus6.jpg">
                    <img class="photo2" alt="" src="%1$s/assets/campus4.jpg">
                    <div class="shade"></div>
                    <div class="heroMsg">
                        <h1><span>发现校园，遇见同好</span>
                            <svg width="175" height="20" viewBox="0 0 175 20" aria-hidden="true">
                                <path d="M4 14 Q75 -1 169 7Q171 7 170 9Q92 7 5 18Z" fill="#ffd064"/>
                            </svg>
                            <svg class="rays" width="47" height="47" aria-hidden="true">
                                <path d="M8 22l5-15M20 29l18-15M25 40l15-1" fill="none" stroke="#ffda74"
                                      stroke-width="5" stroke-linecap="round"/>
                            </svg>
                        </h1>
                        <p>从一场活动开始，找到志同道合的伙伴。</p>
                        <form class="search inline" action="%1$s/app/">
                            <svg width="21" height="21" stroke="currentColor" stroke-width="2" fill="none">
                                <circle cx="9" cy="9" r="7"/><path d="M14 14l6 6"/>
                            </svg>
                            <input name="q" type="search" maxlength="100" aria-label="活动名称" placeholder="搜索感兴趣的活动">
                            <button class="btn">搜索</button>
                        </form>
                    </div>
                    <div class="dots">
                        <button class="on" aria-label="切换到中心草坪" aria-pressed="true"></button>
                        <button aria-label="切换到樱花大道" aria-pressed="false"></button>
                        <button aria-label="切换到红砖小楼" aria-pressed="false"></button>
                    </div>
                    <button class="pauseSlide" aria-label="暂停轮播">%2$s</button>
                    <div class="caption">%3$s<span>中心草坪</span></div>
                </section>
                """.formatted(context, icon("Pause"), icon("MapPin"));
        String heading = "<div class='section inline'><h2>热门活动</h2><a class='more' href='" + context
                + "/app/'>查看全部" + icon("ArrowRight") + "</a></div>";
        return page("首页", hero + heading + events(popular, now, "暂无开放报名的活动，可在活动大厅查看其他活动。"));
    }

    private String events(List<Activity> activities, LocalDateTime now, String empty) {
        if (activities.isEmpty()) return "<p class='notice'>" + empty + "</p>";
        StringBuilder body = new StringBuilder("<div class='eventgrid'>");
        for (Activity activity : activities) {
            Draft d = activity.details();
            String url = context + "/app/detail?activityId=" + activity.id();
            boolean booked = activity.enrollment() == Enrollment.REGISTERED;
            boolean waiting = activity.queue() == QueueState.WAITING;
            boolean open = !now.isBefore(d.registrationStart()) && now.isBefore(d.registrationEnd());
            String action = "<a class='btn pale' href='" + url + "'>查看详情</a>";
            if (previewTime == null && open && !booked && !waiting && user != null && user.role() == Role.STUDENT) {
                boolean full = activity.registered() >= d.capacity();
                action = form(full ? "/join" : "/register", "") + activityField(activity.id())
                        + (full ? "<button class='btn pale'>加入候补" : "<button class='btn'>立即报名") + "</button></form>";
            }
            if (previewTime == null && needsCheckIn(activity, now)) action = "<a class='btn' href='" + url + "'>去签到</a>";
            String fence = d.fence() == null ? "" : "<p>" + icon("LocateFixed") + "签到码 + 定位 · 半径 "
                    + d.fence().radius() + " 米</p>";
            body.append("""
                    <article class="event" data-activity-id="%d">
                        <a href="%s" class="cover">%s
                            <div class="info">
                                <div class="eyebrow">%s <b>·</b> <em>%s</em></div>
                                <h3>%s</h3>
                                <p>%s%s</p><p>%s%s</p>%s
                            </div>
                        </a>
                        <div class="line inline"><div class="capacity"><strong>%d</strong> / %d 人%s</div>%s</div>
                    </article>
                    """.formatted(activity.id(), url, poster(activity), escape(d.category()), state(activity, now),
                    escape(d.title()), icon("CalendarDays"), span(d), icon("MapPin"), escape(d.location()),
                    fence, activity.registered(), d.capacity(), progress(activity), action));
        }
        return body.append("</div>").toString();
    }

    private static String state(Activity a, LocalDateTime now) {
        Draft d = a.details();
        if (a.checkedInAt() != null) return "已签到";
        if (!now.isBefore(d.eventEnd())) return "已结束";
        if (a.enrollment() == Enrollment.REGISTERED)
            return now.isBefore(d.eventStart()) ? "已报名" : "待签到";
        if (!now.isBefore(d.eventStart())) return "进行中";
        if (!now.isBefore(d.registrationEnd())) return "报名截止";
        if (a.queue() == QueueState.WAITING) return "候补中";
        if (now.isBefore(d.registrationStart())) return "即将报名";
        return a.registered() >= d.capacity() ? "可候补" : "报名中";
    }

    private static String span(Draft d) {
        return d.eventStart().format(DateTimeFormatter.ofPattern("MM月dd日（E）HH:mm", Locale.CHINA))
                + " – " + (d.eventStart().toLocalDate().equals(d.eventEnd().toLocalDate())
                ? d.eventEnd().format(HOUR) : time(d.eventEnd()));
    }

    private static String progress(Activity a) {
        return "<progress aria-label='名额使用情况' value='" + a.registered() + "' max='"
                + a.details().capacity() + "'></progress>";
    }

    private String poster(Activity a) {
        String cover = a.content().cover();
        if (cover == null || !cover.matches("campus[1-6]|poster[0-2]")) cover = "campus" + (1 + a.id() % 6);
        boolean art = cover.startsWith("poster");
        return "<div class='poster " + (art ? "art" + cover.charAt(6) : "") + "'><img alt='' src='"
                + context + "/assets/" + cover + (art ? ".svg" : ".jpg") + "'></div>";
    }

    private String fact(String symbol, String label, String value) {
        return "<div><dt>" + icon(symbol) + label + "</dt><dd>" + escape(value) + "</dd></div>";
    }

    private static String guide(Content c) {
        StringBuilder html = new StringBuilder();
        if (c.agenda() != null && !c.agenda().isBlank()) {
            html.append("<h3>活动流程</h3><ol class='timeline'>");
            for (String line : c.agenda().lines().filter(s -> !s.isBlank()).toList()) {
                String[] parts = line.strip().split(" +", 3);
                boolean timed = parts.length >= 2 && parts[0].matches("([01]?[0-9]|2[0-3]):[0-5][0-9]");
                html.append("<li><time>").append(timed ? parts[0] : "·").append("</time><div><b>")
                        .append(escape(timed ? parts[1] : line)).append("</b>");
                if (timed && parts.length == 3) html.append("<p>").append(escape(parts[2])).append("</p>");
                html.append("</div></li>");
            }
            html.append("</ol>");
        }
        if (c.notes() != null && !c.notes().isBlank())
            html.append("<h3>参加须知</h3><p class='prose'>").append(escape(c.notes())).append("</p>");
        return html.toString();
    }

    public String detail(Activity a, LocalDateTime now) {
        Draft d = a.details();
        String rule = d.fence() == null ? "现场签到码" : "签到码 + 定位 · 半径 " + d.fence().radius() + " 米";
        int spot = a.content().spot();
        String photo = spot == 0 ? "" : "<div class='panel spot'><img alt='' src='" + context + "/assets/campus"
                + spot + ".jpg'><div class='inline'>" + icon("MapPin") + escape(d.location())
                + "<small class='right'>校园风光</small></div></div>";
        return page("活动详情", """
                <div class="inline crumb"><a class="inline" href="%s/app/">%s返回活动大厅</a><i class="divider"></i>活动详情</div>
                <div class="detailGrid">
                    <section class="detailCopy panel">%s<div class="reading">
                        <h3>活动介绍</h3><p class="prose">%s</p>%s
                    </div></section>
                    <aside class="detailAside"><section class="booking panel">
                        <div class="inline"><span class="chip done">%s</span><span class="chip green">%s</span></div>
                        <h2>%s</h2><dl>%s</dl>
                        <div class="quota">已报名 <strong>%d</strong> / %d 人%s</div>
                        %s
                    </section>%s</aside>
                </div>
                """.formatted(context, icon("ArrowLeft"), poster(a), escape(d.description()), guide(a.content()),
                escape(d.category()), state(a, now), escape(d.title()),
                fact("CalendarDays", "活动时间", time(d.eventStart()) + " 至 " + time(d.eventEnd()))
                + fact("MapPin", "活动地点", d.location()) + fact("Users", "主办单位", a.content().host())
                + fact("Clock3", "报名时间", time(d.registrationStart()) + " 至 " + time(d.registrationEnd()))
                + fact("LocateFixed", "签到方式", rule), a.registered(), d.capacity(), progress(a),
                studentActions(a, now), photo));
    }

    public String calendar(java.util.Map<LocalDate, List<Activity>> dates, LocalDateTime now, LocalDate selected) {
        var first = selected.withDayOfMonth(1);
        var start = first.minusDays(first.getDayOfWeek().getValue() - 1);
        var next = first.plusMonths(1);
        StringBuilder html = new StringBuilder("""
                <div class="ct inline"><h2>个人活动日历</h2>
                <div class="right legend"><span><b class="dot-green"></b>已报名</span>
                <span><b class="dot-gold"></b>候补中</span><span><b class="dot-gray"></b>已结束</span></div></div>
                <div class="calArea"><section class="panel"><div class="calhd inline"><h3>
                """);
        html.append(first.getYear()).append(" 年 ").append(first.getMonthValue()).append(" 月</h3>")
                .append(dayLink(first.minusMonths(1), "outline", "上月", icon("ChevronLeft")))
                .append(dayLink(next, "outline", "下月", icon("ChevronRight")))
                .append(dayLink(now.toLocalDate(), "outline right", "今天", "今天"))
                .append("</div><div class='month'>");
        for (String day : List.of("一", "二", "三", "四", "五", "六", "日"))
            html.append("<b>周").append(day).append("</b>");
        for (var day = start; day.isBefore(next) || day.getDayOfWeek().getValue() != 1; day = day.plusDays(1)) {
            var entries = dates.getOrDefault(day, List.of());
            String classes = "day" + (day.getMonth() != first.getMonth() ? " outside" : "")
                    + (day.equals(selected) ? " chosen" : "");
            String items = "<span class='" + (day.equals(now.toLocalDate()) ? "today" : "") + "'>"
                    + day.getDayOfMonth() + "</span>";
            for (Activity a : entries.stream().limit(entries.size() > 2 ? 1 : 2).toList()) {
                String color = !now.isBefore(a.details().eventEnd()) ? "done"
                        : a.queue() == QueueState.WAITING ? "amber" : "green";
                items += "<i class='calitem " + color + "'>" + escape(a.details().title()) + "</i>";
            }
            if (entries.size() > 2) items += "<small>+" + (entries.size() - 1) + "</small>";
            html.append(dayLink(day, classes, day + " 共 " + entries.size() + " 场", items));
        }
        html.append("</div></section><aside class='agenda panel'><div class='calphoto'><img alt='' src='")
                .append(context).append("/assets/campus4.jpg'><div><small>当日日程</small><h2>")
                .append(selected.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)))
                .append("</h2></div></div><div class='agendaList'>");
        if (!dates.containsKey(selected)) html.append("<p class='empty'>当天暂无活动</p>");
        for (Activity a : dates.getOrDefault(selected, List.of())) {
            Draft d = a.details();
            html.append("<div class='appointment'><div class='inline'><strong>")
                    .append(d.eventStart().toLocalDate().equals(selected) ? d.eventStart().format(HOUR) : "跨日活动")
                    .append("</strong><span class='right chip ").append(a.queue() == QueueState.WAITING ? "amber" : "green")
                    .append("'>").append(state(a, now)).append("</span></div><h3>").append(escape(d.title()))
                    .append("</h3><p>").append(icon("MapPin")).append(escape(d.location()))
                    .append("</p><a class='btn' href='").append(context).append("/app/detail?activityId=")
                    .append(a.id()).append("'>").append(previewTime == null && needsCheckIn(a, now) ? "去签到" : "查看详情")
                    .append("</a></div>");
        }
        return page("活动日历", html + "</div><a class='alllink' href='" + context + "/app/'>发现更多活动 →</a></aside></div>");
    }

    private String dayLink(LocalDate day, String classes, String label, String body) {
        if (day.getYear() < 1 || day.getYear() > 9999) return "<span class='" + classes + "'></span>";
        return "<a class='" + classes + "' aria-label='" + label + "' href='" + context + "/app/calendar?date="
                + day + "'>" + body + "</a>";
    }

    public String catalog(List<Activity> activities, LocalDateTime now, List<Category> categories,
                   String search, String category) {
        StringBuilder options = new StringBuilder();
        for (Category item : categories) {
            options.append(item.name().equals(category) ? "<option selected>" : "<option>")
                    .append(escape(item.name())).append("</option>");
        }
        String filters = """
                <form class="filters" method="get" action="%s/app/">
                    <label>活动名称<input name="q" type="search" maxlength="100" placeholder="输入关键词" value="%s"></label>
                    <label>分类<select name="category"><option value="">全部分类</option>%s</select></label>
                    <button>搜索</button><a href="%s/app/">重置</a>
                </form>
                """.formatted(context, escape(search), options, context);
        return page("活动大厅", filters + events(activities, now, "没有符合条件的活动，请调整筛选条件。"));
    }

    public String login(String destination) {
        String path = previewTime == null ? "/login" : "/preview";
        if (!destination.equals("/")) path += "?next=" + destination.substring(1).replace("?", "&amp;");
        if (previewTime != null) {
            return page("角色预览", form(path, "stack form-panel") + """
                    <p>选择一个视角，无需账号和密码。</p>
                    <button name="role" value="student">学生 · 查看报名、候补与日历</button>
                    <button name="role" value="organizer">组织者 · 查看签到名单与评价</button>
                    <button name="role" value="admin">管理员 · 查看统计与实验验证</button>
                    </form>
                    """);
        }
        return page("登录", form(path, "stack form-panel") + """
                <label>账号 <input name="username" autocomplete="username" maxlength="40" required></label>
                <label>密码 <input type="password" name="password" autocomplete="current-password"
                       maxlength="128" required></label>
                <div><button type="submit">登录</button></div>
                </form>
                """);
    }

    public String organizer(List<Activity> activities, List<Category> available) {
        StringBuilder categories = new StringBuilder();
        for (Category category : available) {
            if (category.enabled()) categories.append("<option>").append(escape(category.name())).append("</option>");
        }
        String submission = """
                <section aria-labelledby="create-title">
                    <h2 id="create-title">提交活动</h2>
                    <p>日期和时间均按北京时间填写。</p>
                """ + form("/submit", "stack form-panel") + """
                    <div class="form-grid">
                        <label>活动名称 <input name="title" maxlength="100" required></label>
                        <label>类别 <select name="category" required>
                                <option value="">请选择</option>%s
                        </select></label>
                        <label>地点 <input name="location" maxlength="100" required></label>
                        <label>报名名额 <input type="number" name="capacity" min="1" max="10000" required></label>
                        <label>报名开始 <input type="datetime-local" name="registrationStart" required></label>
                        <label>报名截止 <input type="datetime-local" name="registrationEnd" required></label>
                        <label>活动开始 <input type="datetime-local" name="eventStart" required></label>
                        <label>活动结束 <input type="datetime-local" name="eventEnd" required></label>
                    </div>
                    <fieldset class="fence stack">
                        <legend>电子围栏签到（可选）</legend>
                        <p>三项都留空时只验证签到码。启用后，学生还需授权定位。请使用活动现场的浏览器坐标，建议半径 100 米。</p>
                        <div class="actions">
                            <button type="button" class="secondary" data-center>用当前位置填入中心</button>
                            <button type="button" class="secondary" data-clear>清除围栏</button>
                        </div>
                        <div class="form-grid">
                            <label>中心纬度<input name="centerLat" type="number" min="-90" max="90" step="any"></label>
                            <label>中心经度<input name="centerLon" type="number" min="-180" max="180" step="any"></label>
                            <label>半径（米）<input name="radius" type="number" min="1" max="%d" step="1" placeholder="100"></label>
                        </div>
                        <div role="status" class="geo-status"></div>
                    </fieldset>
                    <label>活动介绍 <textarea name="description" rows="4" maxlength="1500" required></textarea></label>
                    <div class="form-grid">
                        <label>主办单位<input name="host" maxlength="60" placeholder="默认使用组织者名称"></label>
                        <label>校园封面<select name="cover">
                            <option value="campus2">教学楼</option><option value="campus1">老图书馆</option>
                            <option value="campus3">中心草坪</option><option value="campus4">红砖小楼</option>
                            <option value="campus5">夜色长廊</option><option value="campus6">樱花大道</option>
                        </select></label>
                    </div>
                    <label>活动流程（选填，每行一个环节）<textarea name="agenda" maxlength="1200" rows="3"
                           placeholder="14:00 集合 在图书馆门前签到"></textarea></label>
                    <label>参加须知（选填）<textarea name="notes" maxlength="500" rows="2"></textarea></label>
                    <div><button type="submit">提交审核</button></div>
                    </form>
                </section>
                """.formatted(categories, Geofence.MAX_RADIUS);
        StringBuilder cards = new StringBuilder();
        if (previewTime != null) {
            var published = activities.stream().filter(a -> a.status() == Status.APPROVED).toList();
            StringBuilder shortcuts = new StringBuilder();
            published.stream().filter(this::livePreview).findFirst().ifPresent(a ->
                    shortcuts.append(link("/roster?activityId=" + a.id(), "进行中 · 查看签到名单")));
            published.stream().filter(a -> !a.details().eventEnd().isAfter(previewTime))
                    .max(Comparator.comparing(a -> a.details().eventEnd())).ifPresent(a ->
                            shortcuts.append(link("/roster?activityId=" + a.id(), "最近结束 · 查看到场与评价")));
            activities = activities.stream().sorted(Comparator.comparing(a -> !livePreview(a))).toList();
            submission = "<div class='preview-links'>" + shortcuts + "</div>"
                    + "<details class='preview-draft'><summary>查看活动提交表单（只读）</summary>" + submission + "</details>";
        }
        for (Activity activity : activities) {
            String roster = previewTime != null && activity.status() != Status.APPROVED ? ""
                    : link("/roster?activityId=" + activity.id(), "签到与报名名单");
            cards.append(card(activity, activity.status().label, roster, true));
        }
        return page("活动组织工作台", submission + "<h2 id='submitted'>我提交的活动</h2>" + grid(cards, "暂无提交的活动。"));
    }

    private boolean livePreview(Activity activity) {
        return activity.status() == Status.APPROVED && !previewTime.isBefore(activity.details().eventStart())
                && previewTime.isBefore(activity.details().eventEnd());
    }

    public String admin(List<Activity> activities) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            String actions = form("/review", "actions") + activityField(activity.id())
                    + "<button name='decision' value='approve'>通过并发布</button>"
                    + "<button class='secondary' name='decision' value='reject'>驳回</button></form>";
            cards.append(card(activity, activity.status().label, actions, true));
        }
        return page("活动审核工作台", grid(cards, "暂无待审核的活动。"));
    }

    public String activities(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            Draft d = activity.details();
            String edit = "";
            if (now.isBefore(d.eventStart()) && activity.status() != Status.REJECTED) {
                edit = "<details><summary>修改活动信息</summary>" + form("/edit", "stack")
                        + activityField(activity.id()) + """
                        <label>活动名称<input name="title" required maxlength="100" value="%s"></label>
                        <label>活动介绍<textarea name="description" required maxlength="1500" rows="4">%s</textarea></label>
                        <button>保存修改</button></form></details>
                        """.formatted(escape(d.title()), escape(d.description()));
            }
            cards.append(card(activity, activity.status().label, edit, true));
        }
        return page("全部活动", grid(cards, "暂无活动。"));
    }

    public String management(List<Account> accounts, List<Category> categories) {
        StringBuilder body = new StringBuilder("<h2>活动分类</h2>")
                .append(form("/category", "actions"))
                .append("<label>新分类<input name='category' required maxlength='20'></label>")
                .append("<button name='operation' value='add'>添加分类</button></form>")
                .append("<p>停用后不能再用此分类提交新活动，既有活动仍可检索。</p><div class='actions'>");
        for (Category category : categories) {
            body.append(form("/category", "setting")).append("<input type='hidden' name='category' value='")
                    .append(escape(category.name())).append("'>").append(escape(category.name()))
                    .append(toggle(category.enabled())).append("</form>");
        }
        body.append("</div><h2>账号管理</h2><p>停用后原会话失效，已报名记录保留。管理员账号受保护。</p>")
                .append("<div class='scroll'><table><thead><tr><th>姓名</th><th>账号</th><th>角色</th>")
                .append("<th>状态</th><th>操作</th></tr></thead><tbody>");
        for (Account account : accounts) {
            body.append("<tr><td>").append(escape(account.name())).append("</td><td>")
                    .append(escape(account.username())).append("</td><td>").append(account.role().label)
                    .append("</td><td>").append(account.enabled() ? "正常" : "已停用").append("</td><td>");
            if (account.role() != Role.ADMIN) {
                body.append(form("/account", "inline")).append("<input type='hidden' name='userId' value='")
                        .append(account.id()).append("'>").append(toggle(account.enabled())).append("</form>");
            }
            body.append("</td></tr>");
        }
        return page("账号与分类", body.append("</tbody></table></div>").toString());
    }

    private static String toggle(boolean enabled) {
        return enabled ? "<button class='secondary' name='operation' value='disable'>停用</button>"
                : "<button name='operation' value='enable'>启用</button>";
    }

    public String registrations(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        var history = new java.util.ArrayDeque<String>();
        var ordered = activities.stream().sorted(Comparator
                .comparing((Activity a) -> !needsCheckIn(a, now))
                .thenComparing(a -> a.details().eventStart())).toList();
        for (Activity activity : ordered) {
            boolean ended = !now.isBefore(activity.details().eventEnd());
            String status = activity.enrollment() == null ? "" : activity.enrollment().label;
            if (activity.queue() == QueueState.WAITING)
                status = now.isBefore(activity.details().registrationEnd()) ? "候补中" : "候补已截止";
            if (activity.queue() == QueueState.PROMOTED) status = "已报名 · 候补成功";
            if (activity.queue() == QueueState.CONFLICT || activity.queue() == QueueState.DISABLED) status = "未递补";
            if (needsCheckIn(activity, now)) status += " · 待签到";
            String item = registrationCard(activity, status, now);
            if (ended) history.addFirst(item);
            else cards.append(item);
        }
        return page("我的报名", "<h2>近期活动</h2>" + personalList(cards, "暂无近期记录。")
                + "<h2>历史活动</h2>" + personalList(String.join("", history), "暂无历史记录。") + "<p>" + link("/", "浏览校园活动") + "</p>");
    }

    public String roster(Roster roster, LocalDateTime now) {
        StringBuilder rows = new StringBuilder();
        int present = 0;
        for (Attendee attendee : roster.attendees()) {
            if (attendee.checkedInAt() != null) present++;
            rows.append("<tr><td>").append(escape(attendee.name())).append("</td><td>")
                    .append(escape(attendee.username())).append("</td><td>")
                    .append(time(attendee.registeredAt())).append("</td><td>")
                    .append(attendee.checkedInAt() == null ? "未签到" : PRECISE.format(attendee.checkedInAt()))
                    .append("</td></tr>");
        }
        int total = roster.attendees().size();
        String rate = total == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", present * 100.0 / total);
        String stats = "<p class='notice'>已签到 " + present + " / " + total + " · 未签到 " + (total - present)
                + " · 到场率 " + rate + "</p>";
        String content = rows.isEmpty() ? "<p class='notice'>暂无有效报名。</p>" : """
                <div class="scroll"><table><thead><tr><th scope="col">学生</th><th scope="col">账号</th>
                <th scope="col">报名时间</th><th scope="col">签到时间</th></tr></thead><tbody>%s</tbody></table></div>
                """.formatted(rows);
        String feedback = feedbackSummary(roster.feedback());
        String actions = previewTime == null ? "<p class='actions'>" + link("/roster?activityId=" + roster.id(), "刷新到场统计")
                + link("/export?activityId=" + roster.id(), "导出 Excel 名单") + "</p>"
                : "<p>" + link("/organizer", "返回组织工作台") + "</p>";
        return page("签到与报名名单", "<h2>" + escape(roster.title()) + "</h2>" + checkInPanel(roster, now)
                + stats + actions + (previewTime == null ? content + feedback : feedback + content)
                + "<p>" + link("/organizer", "返回组织工作台") + "</p>");
    }

    private static String feedbackSummary(List<Feedback> entries) {
        if (entries.isEmpty()) return "<h2>活动评价</h2><p>暂无评价。</p>";
        double average = entries.stream().mapToInt(Feedback::stars).average().orElseThrow();
        StringBuilder result = new StringBuilder("<h2>活动评价</h2><p>平均 ")
                .append(String.format(Locale.ROOT, "%.1f", average)).append(" / 5 · ").append(entries.size())
                .append(" 人评价</p>");
        for (Feedback entry : entries) {
            result.append("<p class='card'>").append(entry.stars()).append(" 星 · ")
                    .append(escape(entry.comment())).append("</p>");
        }
        return result.toString();
    }

    private String checkInPanel(Roster roster, LocalDateTime now) {
        if (previewTime != null && roster.status() == Status.APPROVED && !now.isBefore(roster.start())
                && now.isBefore(roster.end())) return "<p>签到进行中 · 预览不生成真实签到码。</p>";
        if (roster.status() != Status.APPROVED) return "<p>活动尚未通过审核。</p>";
        if (now.isBefore(roster.start())) return "<p>可在 " + time(roster.start()) + " 活动开始后生成签到码。</p>";
        if (!now.isBefore(roster.end())) return "<p>活动已结束，签到已关闭。</p>";
        boolean valid = roster.code() != null && now.isBefore(roster.expiresAt());
        String hint = valid ? "<strong class='checkin-code'>" + escape(roster.code()) + "</strong>有效至 "
                + PRECISE.format(roster.expiresAt()) + "（北京时间），换码后原码立即失效。"
                : "签到码最长有效 " + CODE_MINUTES + " 分钟，活动结束时自动失效。";
        return form("/open-checkin", "stack form-panel") + activityField(roster.id()) + "<div>" + hint + "</div>"
                + "<button>" + (valid ? "更换签到码" : "生成签到码") + "</button></form>";
    }

    public String problem(String detail, String back) {
        return page("暂时无法完成", "<p class='notice'>" + escape(detail) + "</p><p>"
                + link(back, "返回并重试") + "</p>");
    }

    private String studentActions(Activity activity, LocalDateTime now) {
        boolean registered = activity.enrollment() == Enrollment.REGISTERED;
        boolean before = now.isBefore(activity.details().registrationStart());
        boolean after = !now.isBefore(activity.details().registrationEnd());
        if (previewTime != null && user != null && user.role() == Role.STUDENT && !after) {
            String hint = activity.queue() == null ? (registered ? "已报名，活动当天请按时到场。" : "")
                    : switch (activity.queue()) {
                case PROMOTED -> "有人取消报名，系统已按候补顺序为你补上名额。";
                case CONFLICT -> "递补时与已报名活动时间冲突，已退出候补，原日程保留。";
                case WAITING -> "候补第 " + activity.position() + " 位 · 空位按顺序自动递补。";
                case DISABLED -> "递补时账号已停用，已退出候补。";
            };
            if (!hint.isEmpty()) return "<p>" + hint + "</p>"
                    + link("/calendar?date=" + activity.details().eventStart().toLocalDate(), "查看当日日程");
        }
        if (registered) {
            if (activity.checkedInAt() != null) {
                String checked = "<p class='notice'>已签到 · " + PRECISE.format(activity.checkedInAt()) + "</p>";
                if (now.isBefore(activity.details().eventEnd())) return checked + "<p>活动结束后可评价。</p>";
                if (activity.stars() > 0) return checked + "<p>已评价 · " + activity.stars() + " 星</p>";
                return checked + form("/rate", "stack") + activityField(activity.id()) + """
                        <label>评分<select name="stars" required>
                            <option value="">请选择</option><option value="5">★★★★★ · 5 星</option>
                            <option value="4">★★★★ · 4 星</option><option value="3">★★★ · 3 星</option>
                            <option value="2">★★ · 2 星</option><option value="1">★ · 1 星</option>
                        </select></label>
                        <label>活动评价<textarea name="comment" rows="3" maxlength="500" required></textarea></label>
                        <small>仅可提交一次，组织者可查看评分和文字。</small><button>提交评价</button></form>
                        """;
            }
            if (!now.isBefore(activity.details().eventEnd())) return "<p>活动已结束 · 未签到</p>";
            if (!now.isBefore(activity.details().eventStart())) {
                boolean fenced = activity.details().fence() != null;
                if (previewTime != null) return "<p class='notice'>待签到 · "
                        + (fenced ? "本场需核对签到码和位置。预览不会请求定位。" : "本场需核对签到码。") + "</p>";
                String action = fenced ? """
                        <p>点击后获取一次位置，将坐标与精度提交给活动系统，仅用于本次判定，不保存个人坐标。</p>
                        <div class="geo-status" role="status"></div>
                        <noscript>需要启用 JavaScript 才能定位签到。</noscript>
                        <button>定位并签到</button>
                        """ : "<button>确认签到</button>";
                return form("/check-in", fenced ? "stack geo-checkin" : "stack") + activityField(activity.id()) + """
                        <label>现场签到码<input name="code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6"
                            autocomplete="off" placeholder="请输入六位数字" required></label>
                        """ + action + "</form>";
            }
            return after ? "<p>已报名 · 报名已截止</p>" : form("/cancel", "")
                    + activityField(activity.id()) + "<button class='secondary'>取消报名</button></form>";
        }
        if (activity.queue() == QueueState.WAITING) {
            if (after) return "<p>报名已截止，未获得名额。</p>";
            return "<p class='notice'>候补第 " + activity.position() + " 位 · 空位按顺序自动递补</p>"
                    + form("/leave", "") + activityField(activity.id())
                    + "<button class='secondary'>退出候补</button></form>";
        }
        String skipped = activity.queue() == QueueState.CONFLICT ? "<p>递补时与已报名活动时间冲突，已退出候补。</p>"
                : activity.queue() == QueueState.DISABLED ? "<p>递补时账号已停用，已退出候补。</p>" : "";
        if (before) return "<p>报名尚未开始</p>";
        if (after) return skipped + "<p>报名已截止</p>";
        if (user == null) return link("/login?next=detail&amp;activityId=" + activity.id(),
                previewTime == null ? "登录后报名" : "选择预览角色");
        if (user.role() != Role.STUDENT) return "";
        if (activity.registered() >= activity.details().capacity()) {
            return skipped + "<p>报名名额已满。候补不占名额，递补时会再次检查时间冲突。</p>"
                    + form("/join", "") + activityField(activity.id()) + "<button>加入候补</button></form>";
        }
        return skipped + form("/register", "") + activityField(activity.id()) + "<button>报名</button></form>";
    }

    private static boolean needsCheckIn(Activity a, LocalDateTime now) {
        return a.enrollment() == Enrollment.REGISTERED && a.checkedInAt() == null
                && !now.isBefore(a.details().eventStart()) && now.isBefore(a.details().eventEnd());
    }

    private static String personalList(CharSequence items, String empty) {
        return items.isEmpty() ? "<p class='notice'>" + empty + "</p>" : "<div class='personal'>" + items + "</div>";
    }

    private String registrationCard(Activity a, String status, LocalDateTime now) {
        Draft d = a.details();
        String rule = d.fence() == null ? "现场签到码" : "签到码 + 定位 · 半径 " + d.fence().radius() + " 米";
        String color = a.queue() == QueueState.WAITING ? "amber"
                : a.enrollment() == Enrollment.REGISTERED ? "green" : "done";
        return """
                <article class="card" data-activity-id="%d">
                    <a class="thumbnail" href="%s/app/detail?activityId=%d" aria-label="查看%s详情">%s</a>
                    <div class="summary">
                        <span class="chip %s">%s</span>
                        <h3>%s</h3>
                        <p>%s %s</p><p>%s %s · %s</p>%s
                    </div>
                    <div class="operation">%s</div>
                </article>
                """.formatted(a.id(), context, a.id(), escape(d.title()), poster(a), color, escape(status),
                escape(d.title()), icon("CalendarDays"), span(d), icon("MapPin"), escape(d.location()), rule,
                link("/detail?activityId=" + a.id(), "查看活动详情"), studentActions(a, now));
    }

    private String card(Activity activity, String status, String actions, boolean showCenter) {
        Draft draft = activity.details();
        Geofence fence = draft.fence();
        String rule = fence == null ? "现场签到码" : "签到码 + 定位 · 半径 " + fence.radius() + " 米";
        if (fence != null && showCenter) {
            rule += "（中心 " + fence.latitude() + ", " + fence.longitude() + "）";
        }
        String state = status.isEmpty() ? "" : " <span class='status'>" + escape(status) + "</span>";
        return """
                <article class="card" data-activity-id="%d">
                    <p class="category">%s%s</p>
                    <h3>%s</h3>
                    <p class="prose">%s</p>
                    %s
                    <dl class="meta">
                        <dt>地点</dt><dd>%s</dd>
                        <dt>举办</dt><dd>%s 至 %s</dd>
                        <dt>报名</dt><dd>%s 至 %s</dd>
                        <dt>名额</dt><dd>%d / %d</dd>
                        <dt>签到</dt><dd>%s</dd>
                    </dl>
                    %s
                </article>
                """.formatted(activity.id(), escape(draft.category()), state, escape(draft.title()),
                escape(draft.description()), "<p>主办单位 · " + escape(activity.content().host())
                        + "</p>" + guide(activity.content()),
                escape(draft.location()), time(draft.eventStart()),
                time(draft.eventEnd()), time(draft.registrationStart()), time(draft.registrationEnd()),
                activity.registered(), draft.capacity(), escape(rule), actions);
    }

    private String nav(String title, String current, String path, String name, String symbol) {
        String active = current.equals(title) ? " class='active' aria-current='page'" : "";
        return "<a" + active + " href='" + context + "/app" + path + "'>"
                + (symbol.isEmpty() ? "" : icon(symbol)) + name + "</a>";
    }

    public String experiments(edu.campus.activity.model.ExperimentReport report, String tab) {
        return page("实验验证中心", ExperimentView.render(report, tab, context));
    }

    public String dashboard(edu.campus.activity.model.Dashboard data) {
        boolean admin = user.role() == Role.ADMIN;
        String shortcuts = previewTime != null && admin ? "<div class='preview-links'>"
                + link("/experiments", "电子围栏模拟器") + link("/experiments?tab=load", "并发优化对比")
                + link("/experiments?tab=access", "权限验证") + link("/admin", "查看待审核活动") + "</div>" : "";
        return page("数据概览", shortcuts + DashboardView.render(data, admin, context));
    }

    private String previewBar(String title) {
        String stamp = previewTime.format(DateTimeFormatter.ofPattern("MM月dd日 HH:mm"));
        String note = "<span>只读预览 · 模拟数据 · " + stamp + " 快照</span>";
        if (!title.equals("角色预览")) {
            note += form("/preview", "preview-switch");
            for (Role role : List.of(Role.STUDENT, Role.ORGANIZER, Role.ADMIN)) {
                String label = switch (role) {
                    case STUDENT -> "学生";
                    case ORGANIZER -> "组织者";
                    case ADMIN -> "管理员";
                };
                note += "<button class='btn' name='role' value='" + role.name().toLowerCase(Locale.ROOT) + "'"
                        + (user != null && user.role() == role ? " aria-current='true'" : "") + ">" + label + "</button>";
            }
            note += "</form>";
        }
        return "<div class='preview-note'>" + note + "</div>";
    }

    private String page(String title, String content) {
        String brand = "<a class='logo' href='" + context + "/app/home'><img src='" + context
                + "/assets/brand.svg' alt=''>集趣校园</a>";
        String account = "<div class='user right'>" + (user == null
                ? "<a class='btn' href='" + context + "/app/login'>" + (previewTime == null ? "登录" : "角色预览") + "</a>"
                : "<img alt='' src='" + context + "/assets/avatar.svg'><span>" + escape(user.name()) + "</span>"
                + form("/logout", "inline") + "<button>退出</button></form>") + "</div>";
        boolean staff = user != null && user.role() != Role.STUDENT;
        boolean admin = staff && user.role() == Role.ADMIN;
        String notification = message == null ? "" : "<p class='notice' role='status'>" + escape(message) + "</p>";
        String body;
        if (previewTime != null) {
            notification = previewBar(title) + notification;
        }
        if (staff && !List.of("首页", "活动大厅", "活动详情", "登录", "角色预览").contains(title)) {
            String menu = nav(title, "数据概览", "/dashboard", "数据概览", "LayoutDashboard");
            if (admin) {
                menu += nav(title, "全部活动", "/activities", "活动管理", "CalendarDays")
                        + nav(title, "活动审核工作台", "/admin", "活动审核", "ListChecks")
                        + nav(title, "账号与分类", "/management", "账号与分类", "Shapes")
                        + nav(title, "实验验证中心", "/experiments", "实验验证中心", "ShieldCheck");
            } else {
                menu += nav(title, "活动组织工作台", "/organizer", "组织工作台", "ClipboardList")
                        + nav(title, "签到与报名名单", "/organizer#submitted", "签到与名单", "UserRoundCheck");
            }
            body = "<div class='backend'><aside class='side'>" + brand + "<small>管理工作台</small>" + menu
                    + "<div class='sidebottom'>" + nav(title, "首页", "/home", "返回首页", "ArrowRightLeft")
                    + "</div></aside><div class='adminMain'><div class='topbar inline'><span>"
                    + (admin ? "管理后台" : "组织者后台") + "</span>" + icon("ChevronRight") + title + account
                    + "</div><main class='work'><div class='worktitle inline'><h2>" + title + "</h2></div>"
                    + notification + content + "</main></div></div>";
        } else {
            String current = title.equals("活动详情") ? "活动大厅" : title;
            String menu = nav(current, "首页", "/home", "首页", "")
                    + nav(current, "活动大厅", "/", "活动大厅", "");
            if (staff) {
                menu += link("/dashboard", "数据概览") + (admin ? link("/admin", "审核工作台") : link("/organizer", "组织工作台"));
            } else {
                menu += nav(current, "我的报名", user == null ? "/login?next=registrations" : "/registrations", "我的活动", "")
                        + nav(current, "活动日历", user == null ? "/login?next=calendar" : "/calendar", "活动日历", "");
            }
            String heading = List.of("首页", "活动详情", "活动日历").contains(title) ? "" : "<h2>" + title + "</h2>";
            String section = switch (title) {
                case "活动详情" -> "detailPage";
                case "登录", "角色预览" -> "student login";
                default -> "student";
            };
            body = "<header><div class='wrap inline'>" + brand + "<nav aria-label='主导航'>" + menu
                    + "</nav>" + account + "</div></header><main class='wrap " + section + "'>"
                    + heading + notification + content + "</main><footer class='wrap'>集趣校园 · 校园活动报名与签到"
                    + (previewTime == null ? "<a href='" + context + "/location.html'>手机定位试验</a>" : "") + "</footer>";
        }
        return """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                    <meta charset="utf-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1">
                    <title>%1$s · 集趣校园</title>
                    <link rel="icon" href="%2$s/assets/brand.svg">
                    <link rel="stylesheet" href="%2$s/assets/campus.css">
                    <link rel="stylesheet" href="%2$s/assets/site.css">
                    <script defer src="%2$s/assets/campus.js"></script>
                    <script defer src="%2$s/assets/geofence.js"></script>
                    %4$s
                </head>
                <body>%3$s</body></html>
                """.formatted(title, context, body, title.equals("实验验证中心")
                ? "<link rel='stylesheet' href='" + context + "/assets/experiments.css'>"
                + "<script defer src='" + context + "/assets/experiments.js'></script>" : "");
    }

    private String form(String action, String classes) {
        boolean disabled = previewTime != null && !action.equals("/logout")
                && !action.equals("/preview") && !action.startsWith("/preview?");
        return "<form " + (disabled ? "inert aria-disabled='true' " : "")
                + "method='post' action='" + context + "/app" + action + "' class='" + classes
                + "'><input type='hidden' name='csrf' value='" + csrf + "'>";
    }

    private String link(String path, String label) {
        return "<a href='" + context + "/app" + path + "'>" + escape(label) + "</a>";
    }

    private static String activityField(long id) {
        return "<input type='hidden' name='activityId' value='" + id + "'>";
    }

    private static String grid(StringBuilder cards, String empty) {
        return cards.isEmpty() ? "<p class='notice'>" + escape(empty) + "</p>"
                : "<div class='activity-grid'>" + cards + "</div>";
    }

    private static String time(LocalDateTime value) {
        return TIME.format(value);
    }

    static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
