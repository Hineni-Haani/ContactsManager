package com.sarit.contactsmanager;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Every file format the app can export to. PDF is drawn by PdfMaker (it needs Android). */
public class Exporter {
    public static final String[] IDS = {"vcf", "csv", "xlsx", "google", "outlook", "sim", "pdf", "txt"};
    public static final String[] NAMES = {
            "vCard ‏(.vcf) – לטלפון, לגוגל ולכל תוכנה",
            "CSV מלא – נפתח באקסל",
            "אקסל ‏(.xlsx)",
            "CSV בתבנית גוגל – לייבוא באנשי הקשר של גוגל",
            "CSV בתבנית אאוטלוק",
            "CSV לסים – שם ומספר בלבד",
            "PDF – רשימה להדפסה",
            "טקסט פשוט ‏(.txt)"};
    public static final String[] EXT = {".vcf", ".csv", ".xlsx", "_google.csv", "_outlook.csv", "_sim.csv", ".pdf", ".txt"};
    public static final String[] MIME = {"text/x-vcard", "text/csv",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "text/csv", "text/csv",
            "application/pdf", "text/plain"};

    public static int index(String id) { for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i; return 0; }

    private static byte[] utf8(String s) { return s.getBytes(Charset.forName("UTF-8")); }

    /** All formats except PDF. */
    public static byte[] render(String id, List<Contact> list, Map<String, String> labels, int simLen) throws Exception {
        switch (id) {
            case "vcf": return utf8(Files.toVcf(list, labels));
            case "csv": return utf8(Files.toCsv(list, labels));
            case "xlsx": return xlsx(table(list, labels));
            case "google": return utf8(csv(google(list)));
            case "outlook": return utf8(csv(outlook(list)));
            case "sim": return utf8(csv(sim(list, simLen)));
            case "txt": return utf8(txt(list, labels));
        }
        throw new Exception("סוג קובץ לא מוכר");
    }

    static String join(Iterable<String> items, String sep) {
        StringBuilder b = new StringBuilder();
        for (String s : items) { if (b.length() > 0) b.append(sep); b.append(s); }
        return b.toString();
    }

    static String csv(List<List<String>> rows) {
        StringBuilder b = new StringBuilder("﻿");
        for (List<String> r : rows) {
            for (int i = 0; i < r.size(); i++) {
                if (i > 0) b.append(',');
                String v = r.get(i) == null ? "" : r.get(i);
                if (v.contains(",") || v.contains("\"") || v.contains("\n")) v = "\"" + v.replace("\"", "\"\"") + "\"";
                b.append(v);
            }
            b.append("\r\n");
        }
        return b.toString();
    }

    private static List<String> row(String... v) {
        List<String> r = new ArrayList<>();
        for (String s : v) r.add(s == null ? "" : s);
        return r;
    }

    private static String at(List<String> l, int i) { return i < l.size() ? l.get(i) : ""; }

    /** Simple full table, used for Excel. */
    static List<List<String>> table(List<Contact> list, Map<String, String> labels) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(row("שם", "טלפון 1", "טלפון 2", "טלפון 3", "דוא\"ל 1", "דוא\"ל 2", "ארגון", "תפקיד", "כתובת", "הערות", "תוויות", "מועדף", "מקור"));
        for (Contact c : list) {
            String src = labels == null ? null : labels.get(c.sourceKey);
            List<String> extra = c.phones.size() > 3 ? c.phones.subList(2, c.phones.size()) : null;
            rows.add(row(c.name, at(c.phones, 0), at(c.phones, 1), extra != null ? join(extra, ", ") : at(c.phones, 2),
                    at(c.emails, 0), c.emails.size() > 2 ? join(c.emails.subList(1, c.emails.size()), ", ") : at(c.emails, 1),
                    c.org, c.title, c.address, c.note, join(c.groups, ", "), c.starred ? "כן" : "", src));
        }
        return rows;
    }

    static List<List<String>> google(List<Contact> list) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(row("First Name", "Last Name", "Phone 1 - Label", "Phone 1 - Value", "Phone 2 - Label", "Phone 2 - Value",
                "E-mail 1 - Label", "E-mail 1 - Value", "Organization Name", "Organization Title", "Address 1 - Formatted", "Notes", "Labels"));
        for (Contact c : list) {
            List<String> lab = new ArrayList<>(c.groups);
            if (c.starred) lab.add("* starred");
            rows.add(row(c.name, "", c.phones.isEmpty() ? "" : "Mobile", at(c.phones, 0),
                    c.phones.size() > 1 ? "Mobile" : "", c.phones.size() > 1 ? join(c.phones.subList(1, c.phones.size()), " ::: ") : "",
                    c.emails.isEmpty() ? "" : "Other", join(c.emails, " ::: "), c.org, c.title, c.address, c.note, join(lab, " ::: ")));
        }
        return rows;
    }

    static List<List<String>> outlook(List<Contact> list) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(row("First Name", "Last Name", "Mobile Phone", "Home Phone", "Business Phone", "E-mail Address",
                "E-mail 2 Address", "Company", "Job Title", "Home Street", "Notes", "Categories"));
        for (Contact c : list)
            rows.add(row(c.name, "", at(c.phones, 0), at(c.phones, 1), at(c.phones, 2), at(c.emails, 0), at(c.emails, 1),
                    c.org, c.title, c.address, c.note, join(c.groups, ";")));
        return rows;
    }

    static List<List<String>> sim(List<Contact> list, int maxLen) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(row("Name", "Number"));
        for (Contact c : list) {
            if (c.phones.isEmpty()) continue;
            String n = c.name.length() > maxLen ? c.name.substring(0, maxLen).trim() : c.name;
            rows.add(row(n, c.phones.get(0).replaceAll("[^0-9+*#]", "")));
        }
        return rows;
    }

    static String txt(List<Contact> list, Map<String, String> labels) {
        StringBuilder b = new StringBuilder();
        for (Contact c : list) {
            b.append(c.starred ? "★ " : "").append(c.name).append("\r\n");
            for (String p : c.phones) b.append("   טלפון: ").append(p).append("\r\n");
            for (String e : c.emails) b.append("   דוא\"ל: ").append(e).append("\r\n");
            if (!c.org.isEmpty() || !c.title.isEmpty()) b.append("   ").append((c.title + " " + c.org).trim()).append("\r\n");
            if (!c.address.isEmpty()) b.append("   כתובת: ").append(c.address).append("\r\n");
            if (!c.note.isEmpty()) b.append("   הערה: ").append(c.note).append("\r\n");
            if (!c.groups.isEmpty()) b.append("   תוויות: ").append(join(c.groups, ", ")).append("\r\n");
            String src = labels == null ? null : labels.get(c.sourceKey);
            if (src != null) b.append("   מקור: ").append(src).append("\r\n");
            b.append("\r\n");
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- minimal xlsx writer

    private static String x(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default: if (ch >= 0x20 || ch == '\n' || ch == '\t') b.append(ch);
            }
        }
        return b.toString();
    }

    private static String col(int i) {
        String s = "";
        i++;
        while (i > 0) { int m = (i - 1) % 26; s = (char) ('A' + m) + s; i = (i - 1) / 26; }
        return s;
    }

    static byte[] xlsx(List<List<String>> rows) throws Exception {
        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                .append("<sheetViews><sheetView workbookViewId=\"0\" rightToLeft=\"1\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>")
                .append("<cols><col min=\"1\" max=\"1\" width=\"24\" customWidth=\"1\"/><col min=\"2\" max=\"13\" width=\"16\" customWidth=\"1\"/></cols>")
                .append("<sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                String v = row.get(c);
                if (v == null || v.isEmpty()) continue;
                sheet.append("<c r=\"").append(col(c)).append(r + 1).append("\" t=\"inlineStr\"")
                        .append(r == 0 ? " s=\"1\"" : "").append("><is><t xml:space=\"preserve\">")
                        .append(x(v)).append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");

        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(bo);
        put(z, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>");
        put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>");
        put(z, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"אנשי קשר\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        put(z, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>");
        put(z, "xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Arial\"/></font><font><b/><sz val=\"11\"/><name val=\"Arial\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>");
        put(z, "xl/worksheets/sheet1.xml", sheet.toString());
        z.close();
        return bo.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, String content) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes(Charset.forName("UTF-8")));
        z.closeEntry();
    }
}
