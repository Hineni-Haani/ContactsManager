package com.sarit.contactsmanager;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;
import android.provider.SimPhonebookContract;
import android.telephony.SubscriptionManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Reads and writes contacts through Android's contacts provider and the SIM provider. */
public class Store {
    public static final Uri ICC = Uri.parse("content://icc/adn");

    public static class Result {
        public List<Source> sources = new ArrayList<>();
        public List<Contact> contacts = new ArrayList<>();
        public List<String> labels = new ArrayList<>();
    }

    public static class UndoItem {
        public static final int RAW = 0, ICC_ENTRY = 1, SIM_RECORD = 2;
        public int kind;
        public Uri uri;
        public String tag, number;
    }

    // ---------------------------------------------------------------- reading

    public static Result load(Context ctx) {
        ContentResolver cr = ctx.getContentResolver();
        Result r = new Result();
        Map<String, Source> sources = new LinkedHashMap<>();
        Map<Long, Contact> byRaw = new LinkedHashMap<>();

        Cursor c = cr.query(RawContacts.CONTENT_URI,
                new String[]{RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME, RawContacts.STARRED},
                RawContacts.DELETED + "=0", null, null);
        if (c != null) {
            try {
                while (c.moveToNext()) {
                    Contact ct = new Contact();
                    ct.rawId = c.getLong(0);
                    ct.accountType = c.getString(1);
                    ct.accountName = c.getString(2);
                    ct.starred = c.getInt(3) != 0;
                    ct.uid = "R" + ct.rawId;
                    ct.sourceKey = sourceFor(sources, ct.accountType, ct.accountName).key;
                    byRaw.put(ct.rawId, ct);
                }
            } finally { c.close(); }
        }

        Map<Long, String> groupTitles = new HashMap<>();
        Cursor g = null;
        try {
            g = cr.query(Groups.CONTENT_URI, new String[]{Groups._ID, Groups.TITLE},
                    Groups.DELETED + "=0", null, null);
            if (g != null) while (g.moveToNext()) {
                String t = g.getString(1);
                if (t != null && !t.startsWith("System Group") && !t.equals("My Contacts")
                        && !t.equals("Starred in Android")) groupTitles.put(g.getLong(0), t);
            }
        } catch (Exception ignored) {
        } finally { if (g != null) g.close(); }

        String[] args = {StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE,
                Organization.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE,
                GroupMembership.CONTENT_ITEM_TYPE};
        Cursor d = cr.query(Data.CONTENT_URI,
                new String[]{Data.RAW_CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA4},
                Data.MIMETYPE + " IN (?,?,?,?,?,?,?)", args, null);
        Set<String> usedLabels = new TreeSet<>();
        if (d != null) {
            try {
                while (d.moveToNext()) {
                    Contact ct = byRaw.get(d.getLong(0));
                    if (ct == null) continue;
                    String mime = d.getString(1);
                    String v = d.getString(2);
                    if (v == null) v = "";
                    v = v.trim();
                    if (StructuredName.CONTENT_ITEM_TYPE.equals(mime)) {
                        if (!v.isEmpty()) ct.name = v;
                    } else if (Phone.CONTENT_ITEM_TYPE.equals(mime)) {
                        if (!v.isEmpty()) ct.phones.add(v);
                    } else if (Email.CONTENT_ITEM_TYPE.equals(mime)) {
                        if (!v.isEmpty()) ct.emails.add(v);
                    } else if (Organization.CONTENT_ITEM_TYPE.equals(mime)) {
                        ct.org = v;
                        String t = d.getString(3);
                        ct.title = t == null ? "" : t.trim();
                    } else if (StructuredPostal.CONTENT_ITEM_TYPE.equals(mime)) {
                        if (ct.address.isEmpty()) ct.address = v.replace('\n', ' ');
                    } else if (Note.CONTENT_ITEM_TYPE.equals(mime)) {
                        ct.note = v;
                    } else if (GroupMembership.CONTENT_ITEM_TYPE.equals(mime)) {
                        try {
                            String title = groupTitles.get(Long.parseLong(v));
                            if (title != null) { ct.groups.add(title); usedLabels.add(title); }
                        } catch (NumberFormatException ignored) { }
                    }
                }
            } finally { d.close(); }
        }

        for (Contact ct : byRaw.values()) {
            if (ct.isEmpty()) continue;
            if (ct.name.trim().isEmpty()) ct.name = !ct.phones.isEmpty() ? ct.phones.get(0) : ct.emails.get(0);
            r.contacts.add(ct);
            sources.get(ct.sourceKey).count++;
        }

        boolean simInDb = false;
        for (Source s : sources.values()) if (s.category == Source.SIM && s.count > 0) simInDb = true;
        if (!simInDb) readIcc(cr, sources, r.contacts);

        for (Iterator<Source> it = sources.values().iterator(); it.hasNext(); )
            if (it.next().count == 0) it.remove();
        r.sources.addAll(sources.values());
        r.labels.addAll(usedLabels);
        return r;
    }

    private static Source sourceFor(Map<String, Source> map, String type, String name) {
        int cat = Source.categorize(type);
        String label;
        switch (cat) {
            case Source.PHONE: label = "טלפון"; break;
            case Source.SIM: label = "סים"; break;
            case Source.GOOGLE: label = "גוגל: " + name; break;
            default: label = (type == null ? "" : type) + (name != null && !name.equals(type) ? " (" + name + ")" : "");
        }
        Source probe = new Source(cat, type, name, label);
        Source s = map.get(probe.key);
        if (s == null) { s = probe; map.put(s.key, s); }
        return s;
    }

    private static void readIcc(ContentResolver cr, Map<String, Source> sources, List<Contact> out) {
        Cursor c = null;
        try {
            c = cr.query(ICC, null, null, null, null);
            if (c == null) return;
            Source s = new Source(Source.SIM, null, null, "סים");
            s.simDirect = true;
            int iName = c.getColumnIndex("name"), iNum = c.getColumnIndex("number"), iMail = c.getColumnIndex("emails");
            int i = 0;
            while (c.moveToNext()) {
                Contact ct = new Contact();
                ct.uid = "I" + (i++);
                ct.sourceKey = s.key;
                ct.name = iName >= 0 && c.getString(iName) != null ? c.getString(iName).trim() : "";
                String num = iNum >= 0 ? c.getString(iNum) : null;
                if (num != null && !num.trim().isEmpty()) ct.phones.add(num.trim());
                String em = iMail >= 0 ? c.getString(iMail) : null;
                if (em != null) for (String e : em.split(",")) if (!e.trim().isEmpty()) ct.emails.add(e.trim());
                if (ct.isEmpty()) continue;
                if (ct.name.isEmpty() && !ct.phones.isEmpty()) ct.name = ct.phones.get(0);
                out.add(ct);
                s.count++;
            }
            if (s.count > 0) sources.put(s.key, s);
        } catch (Exception ignored) {
            // Some devices do not expose the SIM provider; SIM contacts then appear as an account, if at all.
        } finally { if (c != null) c.close(); }
    }

    // ---------------------------------------------------------------- targets

    public static List<Source> targets(Context ctx, Result r) {
        List<Source> t = new ArrayList<>();
        boolean phone = false, sim = false;
        Set<String> google = new HashSet<>();
        for (Source s : r.sources) {
            if (s.category == Source.FILE || Source.readOnlyType(s.accountType)) continue;
            if (s.category == Source.SIM) { if (!sim) { t.add(s); sim = true; } continue; }
            if (s.category == Source.PHONE) phone = true;
            if (s.category == Source.GOOGLE) google.add(s.accountName);
            t.add(s);
        }
        if (!phone) t.add(0, new Source(Source.PHONE, null, null, "טלפון (זיכרון המכשיר)"));
        if (!sim) t.add(new Source(Source.SIM, null, null, "סים"));
        try {
            for (Account a : AccountManager.get(ctx).getAccountsByType("com.google"))
                if (!google.contains(a.name)) t.add(new Source(Source.GOOGLE, "com.google", a.name, "גוגל: " + a.name));
        } catch (Exception ignored) { }
        return t;
    }

    // ---------------------------------------------------------------- writing

    /** Marks or unmarks a contact as favorite. */
    public static boolean setStarred(ContentResolver cr, long rawId, boolean on) {
        try {
            ContentValues v = new ContentValues();
            v.put(RawContacts.STARRED, on ? 1 : 0);
            return cr.update(android.content.ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId), v, null, null) > 0;
        } catch (Exception e) { return false; }
    }

    /** Labels (groups) of one account, as {id, title}. */
    public static List<String[]> groupsFor(ContentResolver cr, Source target) {
        List<String[]> out = new ArrayList<>();
        Cursor g = null;
        try {
            g = cr.query(Groups.CONTENT_URI, new String[]{Groups._ID, Groups.TITLE},
                    Groups.DELETED + "=0 AND " + Groups.ACCOUNT_TYPE + "=? AND " + Groups.ACCOUNT_NAME + "=?",
                    new String[]{target.accountType, target.accountName}, Groups.TITLE);
            if (g != null) while (g.moveToNext()) {
                String t = g.getString(1);
                if (t == null || t.startsWith("System Group") || t.equals("My Contacts") || t.equals("Starred in Android")) continue;
                out.add(new String[]{String.valueOf(g.getLong(0)), t});
            }
        } catch (Exception ignored) {
        } finally { if (g != null) g.close(); }
        return out;
    }

    /** Finds a label by name in the account, or creates it. */
    public static long ensureGroup(ContentResolver cr, Source target, String title) throws Exception {
        for (String[] g : groupsFor(cr, target)) if (g[1].equals(title)) return Long.parseLong(g[0]);
        ContentValues v = new ContentValues();
        v.put(Groups.TITLE, title);
        v.put(Groups.ACCOUNT_TYPE, target.accountType);
        v.put(Groups.ACCOUNT_NAME, target.accountName);
        v.put(Groups.GROUP_VISIBLE, 1);
        Uri u = cr.insert(Groups.CONTENT_URI, v);
        if (u == null) throw new Exception("לא ניתן ליצור את התווית");
        return android.content.ContentUris.parseId(u);
    }

    public static UndoItem insert(Context ctx, Source target, Contact c) throws Exception {
        return insert(ctx, target, c, -1);
    }

    public static UndoItem insert(Context ctx, Source target, Contact c, long groupId) throws Exception {
        if (target.category == Source.SIM) {
            String num = c.phones.isEmpty() ? "" : c.phones.get(0);
            try {
                return insertSim(ctx.getContentResolver(), c.name, num);
            } catch (Exception e) {
                // Some phones keep the SIM as a normal account and sync it themselves.
                if (target.accountType != null) return insertRaw(ctx.getContentResolver(), target, c, groupId);
                throw e;
            }
        }
        return insertRaw(ctx.getContentResolver(), target, c, groupId);
    }

    private static UndoItem insertRaw(ContentResolver cr, Source target, Contact c, long groupId) throws Exception {
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, target.accountType)
                .withValue(RawContacts.ACCOUNT_NAME, target.accountName).build());
        if (c.starred) ops.set(0, ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, target.accountType)
                .withValue(RawContacts.ACCOUNT_NAME, target.accountName)
                .withValue(RawContacts.STARRED, 1).build());
        ops.add(data(StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, c.name).build());
        for (String p : c.phones)
            ops.add(data(Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, p)
                    .withValue(Phone.TYPE, Phone.TYPE_MOBILE).build());
        for (String e : c.emails)
            ops.add(data(Email.CONTENT_ITEM_TYPE).withValue(Email.ADDRESS, e)
                    .withValue(Email.TYPE, Email.TYPE_OTHER).build());
        if (!c.org.isEmpty() || !c.title.isEmpty())
            ops.add(data(Organization.CONTENT_ITEM_TYPE).withValue(Organization.COMPANY, c.org)
                    .withValue(Organization.TITLE, c.title).withValue(Organization.TYPE, Organization.TYPE_WORK).build());
        if (!c.address.isEmpty())
            ops.add(data(StructuredPostal.CONTENT_ITEM_TYPE).withValue(StructuredPostal.FORMATTED_ADDRESS, c.address)
                    .withValue(StructuredPostal.TYPE, StructuredPostal.TYPE_HOME).build());
        if (!c.note.isEmpty())
            ops.add(data(Note.CONTENT_ITEM_TYPE).withValue(Note.NOTE, c.note).build());
        if (groupId >= 0)
            ops.add(data(GroupMembership.CONTENT_ITEM_TYPE).withValue(GroupMembership.GROUP_ROW_ID, groupId).build());
        ContentProviderResult[] res = cr.applyBatch(ContactsContract.AUTHORITY, ops);
        UndoItem u = new UndoItem();
        u.kind = UndoItem.RAW;
        u.uri = res[0].uri;
        return u;
    }

    private static ContentProviderOperation.Builder data(String mime) {
        return ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, mime);
    }

    private static UndoItem insertSim(ContentResolver cr, String name, String number) throws Exception {
        Exception last = null;
        try {
            ContentValues v = new ContentValues();
            v.put("tag", name);
            v.put("number", number);
            Uri u = cr.insert(ICC, v);
            if (u != null) {
                UndoItem item = new UndoItem();
                item.kind = UndoItem.ICC_ENTRY; item.tag = name; item.number = number;
                return item;
            }
        } catch (Exception e) { last = e; }
        if (Build.VERSION.SDK_INT >= 31) {
            int sub = SubscriptionManager.getDefaultSubscriptionId();
            if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                ContentValues v = new ContentValues();
                v.put(SimPhonebookContract.SimRecords.NAME, name);
                v.put(SimPhonebookContract.SimRecords.PHONE_NUMBER, number);
                Uri u = cr.insert(SimPhonebookContract.SimRecords.getContentUri(sub,
                        SimPhonebookContract.ElementaryFiles.EF_ADN), v);
                if (u != null) {
                    UndoItem item = new UndoItem();
                    item.kind = UndoItem.SIM_RECORD; item.uri = u;
                    return item;
                }
            }
        }
        throw last != null ? last : new Exception("הסים סירב לשמור (ייתכן שהוא מלא)");
    }

    public static boolean undo(ContentResolver cr, UndoItem u) {
        try {
            switch (u.kind) {
                case UndoItem.RAW:
                case UndoItem.SIM_RECORD:
                    return cr.delete(u.uri, null, null) > 0;
                case UndoItem.ICC_ENTRY:
                    String where = "tag='" + u.tag.replace("'", "") + "' AND number='" + u.number.replace("'", "") + "'";
                    return cr.delete(ICC, where, null) > 0;
            }
        } catch (Exception ignored) { }
        return false;
    }
}
