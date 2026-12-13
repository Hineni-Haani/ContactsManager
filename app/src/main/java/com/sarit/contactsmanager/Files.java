package com.sarit.contactsmanager;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** vCard and CSV reading and writing. */
public class Files {

    // ================================================================ vCard

    public static String toVcf(List<Contact> list, Map<String, String> sourceLabels) {
        StringBuilder b = new StringBuilder();
        for (Contact c : list) {
            b.append("BEGIN:VCARD\r\nVERSION:3.0\r\n");
            b.append("FN:").append(esc(c.name)).append("\r\n");
            b.append("N:;").append(esc(c.name)).append(";;;\r\n");
            for (String p : c.phones) b.append("TEL;TYPE=CELL:").append(esc(p)).append("\r\n");
            for (String e : c.emails) b.append("EMAIL:").append(esc(e)).append("\r\n");
            if (!c.org.isEmpty()) b.append("ORG:").append(esc(c.org)).append("\r\n");
            if (!c.title.isEmpty()) b.append("TITLE:").append(esc(c.title)).append("\r\n");
            if (!c.address.isEmpty()) b.append("ADR;TYPE=HOME:;;").append(esc(c.address)).append(";;;;\r\n");
            if (!c.note.isEmpty()) b.append("NOTE:").append(esc(c.note)).append("\r\n");
            if (!c.groups.isEmpty()) {
                StringBuilder g = new StringBuilder();
                for (String s : c.groups) { if (g.length() > 0) g.append(','); g.append(s.replace(",", " ")); }
                b.append("CATEGORIES:").append(g).append("\r\n");
            }
            if (c.starred) b.append("X-STARRED:1\r\n");
            String src = sourceLabels == null ? null : sourceLabels.get(c.sourceKey);
            if (src != null) b.append("X-SOURCE:").append(esc(src)).append("\r\n");
            b.append("END:VCARD\r\n");
        }
        return b.toString();
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;");
    }

    private static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' || n == 'N' ? '\n' : n);
            } else b.append(ch);
        }
        return b.toString();
    }

    public static List<Contact> parseVcf(String text) {
        List<Contact> out = new ArrayList<>();
        String[] raw = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        // join folded lines and quoted-printable soft line breaks
        List<String> lines = new ArrayList<>();
        for (String l : raw) {
            if (!lines.isEmpty()) {
                String prev = lines.get(lines.size() - 1);
                boolean qp = prev.toUpperCase().contains("QUOTED-PRINTABLE") && prev.endsWith("=");
                if (qp) { lines.set(lines.size() - 1, prev.substring(0, prev.length() - 1) + l.trim()); continue; }
                if (l.startsWith(" ") || l.startsWith("\t")) { lines.set(lines.size() - 1, prev + l.substring(1)); continue; }
            }
            lines.add(l);
        }
        Contact c = null;
        String nFallback = "";
        for (String l : lines) {
            int colon = l.indexOf(':');
            if (colon < 0) continue;
            String head = l.substring(0, colon);
            String value = l.substring(colon + 1);
            String[] parts = head.split(";");
            String prop = parts[0].toUpperCase();
            int dot = prop.indexOf('.');
            if (dot >= 0) prop = prop.substring(dot + 1);
            boolean qp = false;
            String charset = "UTF-8";
            for (int i = 1; i < parts.length; i++) {
                String p = parts[i].toUpperCase();
                if (p.contains("QUOTED-PRINTABLE")) qp = true;
                if (p.startsWith("CHARSET=")) charset = parts[i].substring(8);
            }
            if (qp) value = decodeQp(value, charset);
            if (prop.equals("BEGIN")) { c = new Contact(); nFallback = ""; continue; }
            if (c == null) continue;
            switch (prop) {
                case "END":
                    if (c.name.isEmpty()) c.name = nFallback;
                    if (!c.isEmpty()) {
                        if (c.name.isEmpty()) c.name = !c.phones.isEmpty() ? c.phones.get(0) : c.emails.get(0);
                        out.add(c);
                    }
                    c = null;
                    break;
                case "FN": c.name = unesc(value).trim(); break;
                case "N": {
                    String[] n = splitUnescaped(value);
                    // family;given;middle;prefix;suffix -> "prefix given middle family suffix"
                    StringBuilder sb = new StringBuilder();
                    int[] order = {3, 1, 2, 0, 4};
                    for (int i : order) if (i < n.length && !n[i].trim().isEmpty()) sb.append(n[i].trim()).append(' ');
                    nFallback = sb.toString().trim();
                    break;
                }
                case "TEL": { String v = unesc(value).trim(); if (!v.isEmpty()) c.phones.add(v); break; }
                case "EMAIL": { String v = unesc(value).trim(); if (!v.isEmpty()) c.emails.add(v); break; }
                case "ORG": c.org = splitUnescaped(value)[0].trim(); break;
                case "TITLE": c.title = unesc(value).trim(); break;
                case "ADR": {
                    StringBuilder sb = new StringBuilder();
                    for (String a : splitUnescaped(value)) if (!a.trim().isEmpty()) { if (sb.length() > 0) sb.append(", "); sb.append(a.trim()); }
                    if (c.address.isEmpty()) c.address = sb.toString();
                    break;
                }
                case "NOTE": c.note = unesc(value).trim(); break;
                case "X-SOURCE": c.origin = unesc(value).trim(); break;
                case "X-STARRED": c.starred = value.trim().equals("1"); break;
                case "CATEGORIES":
                    for (String g : value.split(",")) if (!g.trim().isEmpty()) c.groups.add(unesc(g).trim());
                    break;
            }
        }
        return out;
    }

    private static String[] splitUnescaped(String v) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == '\\' && i + 1 < v.length()) { cur.append(ch).append(v.charAt(++i)); continue; }
            if (ch == ';') { parts.add(unesc(cur.toString())); cur.setLength(0); } else cur.append(ch);
        }
        parts.add(unesc(cur.toString()));
        return parts.toArray(new String[0]);
    }

    private static String decodeQp(String s, String charset) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '=' && i + 2 < s.length()) {
                try { out.write(Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2; continue; }
                catch (NumberFormatException ignored) { }
            }
            out.write((byte) ch);
        }
        try { return new String(out.toByteArray(), Charset.forName(charset)); }
        catch (Exception e) { return new String(out.toByteArray(), Charset.forName("UTF-8")); }
    }

    // ================================================================ CSV

    public static String toCsv(List<Contact> list, Map<String, String> sourceLabels) {
        int maxP = 1, maxE = 1;
        for (Contact c : list) { maxP = Math.max(maxP, c.phones.size()); maxE = Math.max(maxE, c.emails.size()); }
        StringBuilder b = new StringBuilder("\uFEFF");
        List<String> head = new ArrayList<>();
        head.add("Name");
        for (int i = 1; i <= maxP; i++) head.add("Phone " + i);
        for (int i = 1; i <= maxE; i++) head.add("Email " + i);
        head.add("Organization"); head.add("Title"); head.add("Address"); head.add("Notes"); head.add("Labels"); head.add("Source");
        row(b, head);
        for (Contact c : list) {
            List<String> r = new ArrayList<>();
            r.add(c.name);
            for (int i = 0; i < maxP; i++) r.add(i < c.phones.size() ? c.phones.get(i) : "");
            for (int i = 0; i < maxE; i++) r.add(i < c.emails.size() ? c.emails.get(i) : "");
            r.add(c.org); r.add(c.title); r.add(c.address); r.add(c.note);
            r.add(join(c.groups, " ::: "));
            String src = sourceLabels == null ? null : sourceLabels.get(c.sourceKey);
            r.add(src == null ? "" : src);
            row(b, r);
        }
        return b.toString();
    }

    private static String join(Iterable<String> items, String sep) {
        StringBuilder b = new StringBuilder();
        for (String s : items) { if (b.length() > 0) b.append(sep); b.append(s); }
        return b.toString();
    }

    private static void row(StringBuilder b, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) b.append(',');
            String v = cells.get(i) == null ? "" : cells.get(i);
            if (v.contains(",") || v.contains("\"") || v.contains("\n")) v = "\"" + v.replace("\"", "\"\"") + "\"";
            b.append(v);
        }
        b.append("\r\n");
    }

    public static List<List<String>> readCsv(String text) {
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String first = text.split("\n", 2)[0];
        char sep = ',';
        if (count(first, ';') > count(first, sep)) sep = ';';
        if (count(first, '\t') > count(first, sep)) sep = '\t';
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (q) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; } else q = false;
                } else cell.append(ch);
            } else if (ch == '"') q = true;
            else if (ch == sep) { row.add(cell.toString()); cell.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                rows.add(row); row = new ArrayList<>();
            } else cell.append(ch);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); rows.add(row); }
        return rows;
    }

    private static int count(String s, char c) { int n = 0; for (char x : s.toCharArray()) if (x == c) n++; return n; }

    public static List<Contact> parseCsv(String text) {
        List<List<String>> rows = readCsv(text);
        List<Contact> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        List<String> h = new ArrayList<>();
        for (String s : rows.get(0)) h.add(s.trim().toLowerCase());
        int name = -1, first = -1, middle = -1, last = -1, org = -1, title = -1, note = -1, labels = -1;
        List<Integer> phones = new ArrayList<>(), mails = new ArrayList<>(), addrs = new ArrayList<>(), addrsFormatted = new ArrayList<>();
        for (int i = 0; i < h.size(); i++) {
            String x = h.get(i);
            boolean meta = x.contains("label") || x.contains("type") || x.contains("סוג");
            if (x.equals("name") || x.equals("שם") || x.equals("display name") || x.equals("full name") || x.equals("שם מלא") || x.equals("fn")) name = i;
            else if (x.equals("first name") || x.equals("given name") || x.equals("שם פרטי")) first = i;
            else if (x.equals("middle name") || x.equals("additional name")) middle = i;
            else if (x.equals("last name") || x.equals("family name") || x.equals("שם משפחה")) last = i;
            else if ((x.contains("phone") || x.contains("טלפון") || x.contains("mobile") || x.contains("נייד") || x.equals("number") || x.equals("מספר")) && !meta) phones.add(i);
            else if (x.contains("mail") && !meta) mails.add(i);
            else if (x.contains("title") || x.contains("תפקיד")) { if (title < 0) title = i; }
            else if ((x.contains("organization") || x.contains("company") || x.contains("ארגון") || x.contains("חברה")) && !meta && !x.contains("department")) { if (org < 0) org = i; }
            else if ((x.contains("address") || x.contains("כתובת")) && !meta) { if (x.contains("formatted")) addrsFormatted.add(i); else addrs.add(i); }
            else if (x.equals("notes") || x.equals("note") || x.equals("הערות") || x.equals("הערה")) note = i;
            else if (x.equals("labels") || x.equals("group membership") || x.equals("תוויות") || x.equals("קבוצה") || x.equals("categories")) labels = i;
        }
        if (!addrsFormatted.isEmpty()) addrs = addrsFormatted;
        if (name < 0 && first < 0 && last < 0 && phones.isEmpty()) {
            // no recognizable header: assume name,phone
            name = 0; phones.add(1);
        } else rows = rows.subList(1, rows.size());
        for (List<String> r : rows) {
            Contact c = new Contact();
            if (name >= 0) c.name = cell(r, name);
            if (c.name.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (int i : new int[]{first, middle, last}) if (i >= 0 && !cell(r, i).isEmpty()) sb.append(cell(r, i)).append(' ');
                c.name = sb.toString().trim();
            }
            LinkedHashSet<String> ph = new LinkedHashSet<>();
            for (int i : phones) for (String p : cell(r, i).split(":::")) if (!p.trim().isEmpty()) ph.add(p.trim());
            c.phones.addAll(ph);
            LinkedHashSet<String> em = new LinkedHashSet<>();
            for (int i : mails) for (String p : cell(r, i).split(":::")) if (!p.trim().isEmpty()) em.add(p.trim());
            c.emails.addAll(em);
            if (org >= 0) c.org = cell(r, org);
            if (title >= 0) c.title = cell(r, title);
            for (int i : addrs) if (c.address.isEmpty()) c.address = cell(r, i).replace('\n', ' ');
            if (note >= 0) c.note = cell(r, note);
            if (labels >= 0) for (String g : cell(r, labels).split(":::")) {
                g = g.trim();
                if (g.startsWith("*")) continue; // Google system groups such as "* myContacts"
                if (!g.isEmpty()) c.groups.add(g);
            }
            if (c.isEmpty()) continue;
            if (c.name.isEmpty()) c.name = !c.phones.isEmpty() ? c.phones.get(0) : c.emails.get(0);
            out.add(c);
        }
        return out;
    }

    private static String cell(List<String> r, int i) { return i < r.size() && r.get(i) != null ? r.get(i).trim() : ""; }
}
