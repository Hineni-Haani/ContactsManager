package com.sarit.contactsmanager;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One contact as read from a source (phone account, SIM, Google, file). */
public class Contact {
    public String uid = "";          // unique id inside the app
    public long rawId = -1;          // RawContacts._ID, -1 when not from the contacts DB
    public String accountType, accountName;
    public String sourceKey = "";
    public String name = "";
    public List<String> phones = new ArrayList<>();
    public List<String> emails = new ArrayList<>();
    public String org = "", title = "", address = "", note = "";
    public Set<String> groups = new LinkedHashSet<>();
    /** Source name written in a backup file (X-SOURCE), used to split a restored backup. */
    public String origin = "";
    public boolean starred;
    /** In merged view: the original contacts this row stands for. */
    public List<Contact> members;

    public static String digits(String p) {
        if (p == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : p.toCharArray()) if (Character.isDigit(ch)) b.append(ch);
        return b.toString();
    }

    /** Last 9 digits: matches 050-1234567 with +972501234567. */
    public static String phoneKey(String p) {
        String d = digits(p);
        return d.length() > 9 ? d.substring(d.length() - 9) : d;
    }

    public static String normName(String n) {
        if (n == null) return "";
        return n.trim().replaceAll("\\s+", " ").toLowerCase();
    }

    /** Key used to detect the same person in different sources. */
    public String dupKey() {
        String p = phones.isEmpty() ? "" : phoneKey(phones.get(0));
        if (!p.isEmpty()) return "P" + p;
        if (!emails.isEmpty()) return "E" + emails.get(0).trim().toLowerCase();
        return "N" + normName(name);
    }

    public boolean isEmpty() {
        return name.trim().isEmpty() && phones.isEmpty() && emails.isEmpty();
    }

    public Contact copy() {
        Contact c = new Contact();
        c.uid = uid; c.rawId = rawId; c.accountType = accountType; c.accountName = accountName;
        c.sourceKey = sourceKey; c.name = name;
        c.phones = new ArrayList<>(phones); c.emails = new ArrayList<>(emails);
        c.org = org; c.title = title; c.address = address; c.note = note;
        c.groups = new LinkedHashSet<>(groups);
        c.origin = origin;
        c.starred = starred;
        return c;
    }

    /** Add the details of another contact that this one lacks. */
    public void absorb(Contact o) {
        if (name.trim().isEmpty()) name = o.name;
        Set<String> pk = new LinkedHashSet<>();
        for (String p : phones) pk.add(phoneKey(p));
        for (String p : o.phones) if (pk.add(phoneKey(p))) phones.add(p);
        Set<String> ek = new LinkedHashSet<>();
        for (String e : emails) ek.add(e.toLowerCase());
        for (String e : o.emails) if (ek.add(e.toLowerCase())) emails.add(e);
        if (org.isEmpty()) org = o.org;
        if (title.isEmpty()) title = o.title;
        if (address.isEmpty()) address = o.address;
        if (note.isEmpty()) note = o.note;
        groups.addAll(o.groups);
        starred |= o.starred;
    }
}
