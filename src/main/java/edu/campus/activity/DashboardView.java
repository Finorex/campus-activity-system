package edu.campus.activity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static edu.campus.activity.CampusStore.Participation;
import static edu.campus.activity.Pages.escape;

final class DashboardView {
    private static final String[] COLORS = {"#0a926a", "#77cc99", "#f5b650", "#819ee7", "#b09cde"};
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd");

    private static final class Event {
        final Participation info;
        int booked;
        int present;

        Event(Participation info) {
            this.info = info;
        }
    }

    static String render(List<Participation> rows, LocalDateTime now, boolean admin, String context) {
        Map<Long, Event> events = new LinkedHashMap<>();
        Map<String, Integer> categories = new LinkedHashMap<>();
        int[] bookings = new int[7], arrivals = new int[7];
        LocalDate start = now.toLocalDate().minusDays(6);
        int booked = 0, present = 0, ended = 0, attended = 0;
        for (Participation p : rows) {
            Event event = events.computeIfAbsent(p.id(), key -> new Event(p));
            event.booked += p.count();
            booked += p.count();
            addDay(bookings, start, p.registered(), p.count());
            if (p.attended() != null) {
                present += p.count();
                event.present += p.count();
                addDay(arrivals, start, p.attended(), p.count());
            }
        }
        for (Event event : events.values()) {
            categories.merge(event.info.category(), 1, Integer::sum);
            if (!now.isBefore(event.info.end())) {
                ended += event.booked;
                attended += event.present;
            }
        }
        String cards = metric("已发布活动", events.size(), admin ? "全校活动" : "我发布的活动", "green", "CalendarDays", context)
                + metric("报名人次", booked, "不含取消与候补", "blue", "Users", context)
                + metric("签到人次", present, "已完成签到", "violet", "UserRoundCheck", context)
                + metric("到场率", rate(attended, ended), "仅统计已结束活动", "amber", "ChartPie", context);
        StringBuilder rank = new StringBuilder();
        int i = 0;
        for (Event e : events.values().stream().sorted(Comparator.comparingInt((Event v) -> v.booked).reversed())
                .limit(5).toList()) {
            var p = e.info;
            rank.append("<tr><td class='rank'>").append(++i).append("</td><td><a href='")
                    .append(context).append("/app/detail?activityId=").append(p.id()).append("'>")
                    .append(escape(p.title())).append("</a></td><td>").append(escape(p.category()))
                    .append("</td><td>").append(e.booked).append("</td><td>").append(e.present)
                    .append("</td><td>").append(now.isBefore(p.end()) ? "未结束" : rate(e.present, e.booked))
                    .append("</td></tr>");
        }
        if (rank.isEmpty()) rank.append("<tr><td colspan='6'>暂无已发布活动</td></tr>");
        return """
                <div class="stats">%s</div>
                <div class="charts">
                    <section class="panel box">
                        <div class="inline"><h3>近七日参与趋势</h3>
                            <div class="legend right"><span><b class="dot-green"></b>有效报名</span>
                            <span><b class="dot-gold"></b>签到</span></div>
                        </div>
                        %s
                    </section>
                    <section class="panel box"><h3>活动分类占比</h3>%s</section>
                </div>
                <section class="panel box"><h3>活动报名排行 · 前五名</h3><div class="scroll">
                    <table><thead><tr><th>排名</th><th>活动名称</th><th>分类</th><th>报名人次</th>
                    <th>签到人次</th><th>到场率</th></tr></thead><tbody>%s</tbody></table>
                </div></section>
                """.formatted(cards, trend(start, bookings, arrivals), donut(categories, events.size()), rank);
    }

    private static String metric(String name, Object value, String hint, String color, String icon, String context) {
        return """
                <section class="stat panel"><div class="inline"><i class="%s">
                <svg width="19" height="19" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
                <use href="%s/assets/icons.svg#%s"></use></svg></i>%s</div><strong>%s</strong><small>%s</small></section>
                """.formatted(color, context, icon, name, value, hint);
    }

    private static String rate(int present, int total) {
        return total == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", present * 100.0 / total);
    }

    private static void addDay(int[] series, LocalDate start, LocalDate day, int count) {
        if (day == null) return;
        long index = day.toEpochDay() - start.toEpochDay();
        if (index >= 0 && index < series.length) series[(int) index] += count;
    }

    private static String trend(LocalDate start, int[] bookings, int[] arrivals) {
        int peak = Math.max(Arrays.stream(bookings).max().orElse(0), Arrays.stream(arrivals).max().orElse(0));
        int step = Math.max(1, (peak + 3) / 4);
        StringBuilder svg = new StringBuilder("<svg class='trend' viewBox='0 0 560 228' fill='#687972'>");
        for (int i = 0; i <= 4; i++) {
            int y = 190 - 40 * i;
            svg.append("<path stroke='#dce6e0' stroke-dasharray='4 5' d='M46 ").append(y)
                    .append("h492'/><text x='40' text-anchor='end' y='").append(y + 5).append("'>")
                    .append(i * step).append("</text>");
        }
        for (int i = 0; i < 7; i++) {
            svg.append("<text text-anchor='middle' x='").append(52 + 80 * i).append("' y='216'>")
                    .append(DAY.format(start.plusDays(i))).append("</text>");
        }
        for (int[] series : List.of(bookings, arrivals)) {
            String color = series == bookings ? "#078966" : "#ed972a";
            StringBuilder points = new StringBuilder(), markers = new StringBuilder();
            for (int i = 0; i < 7; i++) {
                int x = 52 + 80 * i;
                int y = 190 - (int) Math.round(series[i] * 40.0 / step);
                points.append(x).append(",").append(y).append(" ");
                markers.append("<circle cx='").append(x).append("' cy='").append(y)
                        .append("' r='").append(series == bookings ? 5 : 3).append("' fill='white'><title>")
                        .append(start.plusDays(i)).append(" 报名 ").append(bookings[i]).append(" · 签到 ")
                        .append(arrivals[i]).append("</title></circle>");
            }
            svg.append("<polygon fill='").append(color).append("' opacity='.07' points='52,190 ")
                    .append(points).append("532,190'/><g stroke='").append(color).append("' stroke-width='2.5'>")
                    .append("<polyline fill='none' points='").append(points).append("'/>").append(markers).append("</g>");
        }
        return svg.append("</svg>").toString();
    }

    private static String donut(Map<String, Integer> categories, int total) {
        if (total == 0) return "<p class='empty'>暂无分类数据</p>";
        var sorted = categories.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).toList();
        StringBuilder rings = new StringBuilder(), key = new StringBuilder();
        int offset = 0;
        for (int i = 0; i < Math.min(sorted.size(), COLORS.length); i++) {
            boolean rest = i == COLORS.length - 1 && sorted.size() > COLORS.length;
            int count = rest ? total - offset : sorted.get(i).getValue();
            String name = rest ? "其余分类" : escape(sorted.get(i).getKey());
            rings.append("<circle cx='60' cy='60' r='50' fill='none' stroke-width='15' pathLength='")
                    .append(total).append("' stroke='").append(COLORS[i]).append("' stroke-dasharray='")
                    .append(count).append(" ").append(total).append("' stroke-dashoffset='").append(-offset)
                    .append("' transform='rotate(-90 60 60)'/>");
            key.append("<div class='inline'><svg width='10' height='10'><rect width='10' height='10' rx='2' fill='")
                    .append(COLORS[i]).append("'/></svg>").append(name).append("<strong class='right'>")
                    .append(count).append(" 场</strong></div>");
            offset += count;
        }
        return "<div class='donutbox'><div class='donut'><svg viewBox='0 0 120 120'>" + rings
                + "</svg><div><strong>" + total + "</strong><small>活动总数</small></div></div><div class='key'>"
                + key + "</div></div>";
    }
}
