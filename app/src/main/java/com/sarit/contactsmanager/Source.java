package com.sarit.contactsmanager;

/** A place contacts live in: phone storage, SIM, a Google account, another account, or a loaded file. */
public class Source {
    public static final int PHONE = 0, SIM = 1, GOOGLE = 2, OTHER = 3, FILE = 4;

    public final int category;
    public final String accountType, accountName;
    public final String label;
    public final String key;
    public int count;
    /** SIM contacts that were read straight from the SIM card (content://icc/adn). */
    public boolean simDirect;

    public Source(int category, String accountType, String accountName, String label) {
        this.category = category;
        this.accountType = accountType;
        this.accountName = accountName;
        this.label = label;
        this.key = category + "|" + accountType + "|" + accountName + "|" + (category == FILE ? label : "");
    }

    public static int categorize(String type) {
        if (type == null || type.trim().isEmpty()) return PHONE;
        String t = type.toLowerCase();
        if (t.contains("sim") || t.contains("icc")) return SIM;
        if (t.equals("com.google")) return GOOGLE;
        if (t.contains("phone") || t.contains("local") || t.contains("device")) return PHONE;
        return OTHER;
    }

    /** Messaging apps keep their own read-only copies; writing to them makes no sense. */
    public static boolean readOnlyType(String type) {
        if (type == null) return false;
        String t = type.toLowerCase();
        return t.contains("whatsapp") || t.contains("telegram") || t.contains("viber")
                || t.contains("signal") || t.contains("facebook") || t.contains("skype");
    }

    public static String badgeText(int category, String type) {
        switch (category) {
            case PHONE: return "טל";
            case SIM: return "SIM";
            case GOOGLE: return "G";
            case FILE: return "קובץ";
            default:
                if (type == null || type.isEmpty()) return "?";
                String[] parts = type.split("\\.");
                String last = parts[parts.length - 1];
                return last.length() > 4 ? last.substring(0, 4) : last;
        }
    }

    public static int badgeColor(int category) {
        switch (category) {
            case PHONE: return 0xFF1565C0;
            case SIM: return 0xFFEF6C00;
            case GOOGLE: return 0xFF2E7D32;
            case FILE: return 0xFF546E7A;
            default: return 0xFF6A1B9A;
        }
    }
}
