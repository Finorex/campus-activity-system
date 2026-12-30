package edu.campus.activity.view;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static edu.campus.activity.model.Campus.*;

public final class RosterExport {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private RosterExport() {}

    public static void write(Roster roster, OutputStream output) throws IOException {
        try (var zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            part(zip, "[Content_Types].xml", """
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>""");
            relation(zip, "_rels/.rels", "officeDocument", "xl/workbook.xml");
            relation(zip, "xl/_rels/workbook.xml.rels", "worksheet", "worksheets/sheet1.xml");
            part(zip, "xl/workbook.xml", """
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="报名与签到" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>""");
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zip.write("""
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <cols><col min="1" max="1" width="34" customWidth="1"/>
                      <col min="2" max="5" width="24" customWidth="1"/></cols><sheetData>
                    """.getBytes(StandardCharsets.UTF_8));
            row(zip, "活动", "姓名", "账号", "报名时间（北京）", "签到时间（北京）");
            for (Attendee person : roster.attendees()) {
                LocalDateTime checked = person.checkedInAt();
                row(zip, roster.title(), person.name(), person.username(), TIME.format(person.registeredAt()),
                        checked == null ? "未签到" : TIME.format(checked));
            }
            zip.write("</sheetData></worksheet>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static void relation(ZipOutputStream zip, String path, String type, String target) throws IOException {
        part(zip, path, """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/%s" Target="%s"/>
                </Relationships>""".formatted(type, target));
    }

    private static void part(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void row(ZipOutputStream zip, String... values) throws IOException {
        StringBuilder xml = new StringBuilder("<row>");
        for (String value : values) {
            // Explicit text cells preserve leading zeros and never interpret input as formulas.
            xml.append("<c t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    .append(value.replaceAll("[\\p{Cc}&&[^\\t\\r\\n]]|[\\uFFFE\\uFFFF]", "")
                            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                    .append("</t></is></c>");
        }
        zip.write(xml.append("</row>").toString().getBytes(StandardCharsets.UTF_8));
    }
}
