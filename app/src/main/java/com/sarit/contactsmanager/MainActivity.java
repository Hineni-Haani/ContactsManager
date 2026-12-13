package com.sarit.contactsmanager;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_PERM = 1, REQ_EXPORT = 2, REQ_IMPORT = 3, REQ_BACKUP = 4, REQ_DEVICE_BACKUP = 5;

    private Store.Result data = new Store.Result();
    private final List<Source> fileSources = new ArrayList<>();
    private final List<Contact> fileContacts = new ArrayList<>();
    private final Map<String, Source> sourceByKey = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();      // sources the user unticked
    private final Set<String> selected = new HashSet<>();    // uids of selected rows
    private final List<Contact> shown = new ArrayList<>();
    private String search = "";
    private String label = null;
    private boolean merged = false;

    private final List<Store.UndoItem> lastOp = new ArrayList<>();
    private String lastOpText = "";
    private List<Contact> pendingExport;
    private boolean pendingCsv;

    private SharedPreferences prefs;
    private LinearLayout sourceBar;
    private Spinner labelSpinner;
    private TextView status;
    private RowAdapter adapter;

    // ================================================================ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        buildUi();
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS,
                    Manifest.permission.GET_ACCOUNTS}, REQ_PERM);
        } else reload();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_PERM) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) reload();
            else status.setText("בלי הרשאה לאנשי הקשר אפשר רק לפתוח קבצים (תפריט ← ייבוא קובץ).");
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(dp(8), dp(6), dp(8), 0);

        TextView t = new TextView(this);
        t.setText("מקורות להצגה:");
        t.setTypeface(null, Typeface.BOLD);
        root.addView(t);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        sourceBar = new LinearLayout(this);
        sourceBar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        hs.addView(sourceBar);
        root.addView(hs);

        EditText searchBox = new EditText(this);
        searchBox.setHint("חיפוש לפי שם או מספר");
        searchBox.setSingleLine(true);
        searchBox.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) { search = e.toString().trim().toLowerCase(); refresh(); }
        });
        root.addView(searchBox);

        LinearLayout row2 = new LinearLayout(this);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        labelSpinner = new Spinner(this);
        labelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                label = pos == 0 ? null : (String) p.getItemAtPosition(pos);
                refresh();
            }
            public void onNothingSelected(AdapterView<?> p) { }
        });
        row2.addView(labelSpinner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        CheckBox mergeBox = new CheckBox(this);
        mergeBox.setText("איחוד כפולים");
        mergeBox.setOnCheckedChangeListener((v, on) -> { merged = on; selected.clear(); refresh(); });
        row2.addView(mergeBox);
        root.addView(row2);

        HorizontalScrollView bs = new HorizontalScrollView(this);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        addButton(buttons, "גיבוי סים ומכשיר", v -> startDeviceBackup());
        addButton(buttons, "בחר הכל", v -> { for (Contact c : shown) selected.add(c.uid); refresh(); });
        addButton(buttons, "נקה בחירה", v -> { selected.clear(); refresh(); });
        addButton(buttons, "העתק אל…", v -> startCopy());
        addButton(buttons, "ייצוא", v -> startExport());
        addButton(buttons, "ייבוא קובץ", v -> startImport());
        bs.addView(buttons);
        root.addView(bs);

        status = new TextView(this);
        status.setPadding(0, dp(4), 0, dp(4));
        root.addView(status);

        ListView list = new ListView(this);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            Contact c = shown.get(pos);
            if (!selected.remove(c.uid)) selected.add(c.uid);
            adapter.notifyDataSetChanged();
            updateStatus();
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> { showDetails(shown.get(pos)); return true; });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void addButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        parent.addView(b);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "גיבוי: כל מקור לקובץ נפרד");
        m.add(0, 2, 0, "ביטול הפעולה האחרונה");
        m.add(0, 3, 0, "הגדרות תצוגה וסים");
        m.add(0, 4, 0, "רענון");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1: startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_BACKUP); return true;
            case 2: undoLast(); return true;
            case 3: showSettings(); return true;
            case 4: reload(); return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ================================================================ data

    private void reload() {
        status.setText("טוען אנשי קשר…");
        new Thread(() -> {
            Store.Result r;
            try { r = Store.load(this); } catch (Exception e) { r = new Store.Result(); }
            final Store.Result res = r;
            runOnUiThread(() -> { data = res; rebuildSources(); });
        }).start();
    }

    private List<Source> allSources() {
        List<Source> s = new ArrayList<>(data.sources);
        s.addAll(fileSources);
        return s;
    }

    private List<Contact> allContacts() {
        List<Contact> c = new ArrayList<>(data.contacts);
        c.addAll(fileContacts);
        return c;
    }

    private void rebuildSources() {
        sourceByKey.clear();
        sourceBar.removeAllViews();
        for (Source s : allSources()) {
            sourceByKey.put(s.key, s);
            LinearLayout item = new LinearLayout(this);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(0, 0, dp(10), 0);
            CheckBox cb = new CheckBox(this);
            cb.setChecked(!hidden.contains(s.key));
            cb.setOnCheckedChangeListener((v, on) -> {
                if (on) hidden.remove(s.key); else hidden.add(s.key);
                selected.clear();
                refresh();
            });
            item.addView(cb);
            item.addView(badge(s));
            TextView tv = new TextView(this);
            tv.setText(" " + s.label + " (" + s.count + ")");
            item.addView(tv);
            sourceBar.addView(item);
        }
        Set<String> labels = new java.util.TreeSet<>(data.labels);
        for (Contact c : fileContacts) labels.addAll(c.groups);
        List<String> items = new ArrayList<>();
        items.add("כל התוויות");
        items.addAll(labels);
        labelSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        label = null;
        refresh();
    }

    private TextView badge(Source s) {
        TextView b = new TextView(this);
        b.setText(Source.badgeText(s.category, s.accountType));
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(dp(5), dp(1), dp(5), dp(1));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Source.badgeColor(s.category));
        bg.setCornerRadius(dp(4));
        b.setBackground(bg);
        return b;
    }

    private boolean matches(Contact c) {
        if (hidden.contains(c.sourceKey)) return false;
        if (label != null && !c.groups.contains(label)) return false;
        if (search.isEmpty()) return true;
        if (c.name.toLowerCase().contains(search)) return true;
        String sd = Contact.digits(search);
        for (String p : c.phones) if (!sd.isEmpty() && Contact.digits(p).contains(sd)) return true;
        for (String e : c.emails) if (e.toLowerCase().contains(search)) return true;
        return false;
    }

    private void refresh() {
        shown.clear();
        if (merged) {
            Map<String, Contact> groups = new LinkedHashMap<>();
            for (Contact c : allContacts()) {
                if (!matches(c)) continue;
                String k = c.dupKey();
                Contact g = groups.get(k);
                if (g == null) {
                    g = c.copy();
                    g.uid = "M" + k;
                    g.members = new ArrayList<>();
                    groups.put(k, g);
                } else g.absorb(c);
                g.members.add(c);
            }
            shown.addAll(groups.values());
        } else {
            for (Contact c : allContacts()) if (matches(c)) shown.add(c);
        }
        java.util.Collections.sort(shown, (a, b) -> a.name.compareToIgnoreCase(b.name));
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    private void updateStatus() {
        int sel = 0;
        for (Contact c : shown) if (selected.contains(c.uid)) sel++;
        status.setText("מוצגים " + shown.size() + " · נבחרו " + sel + "   (לחיצה ארוכה: פרטים)");
    }

    private List<Contact> selectedOrShown() {
        List<Contact> r = new ArrayList<>();
        for (Contact c : shown) if (selected.contains(c.uid)) r.add(c);
        return r;
    }

    private Map<String, String> sourceLabels() {
        Map<String, String> m = new HashMap<>();
        for (Source s : allSources()) m.put(s.key, s.label);
        return m;
    }

    private void showDetails(Contact c) {
        StringBuilder b = new StringBuilder();
        List<Contact> members = c.members != null ? c.members : java.util.Collections.singletonList(c);
        b.append("מקורות: ");
        for (Contact m : members) { Source s = sourceByKey.get(m.sourceKey); if (s != null) b.append(s.label).append("; "); }
        b.append("\n\n");
        for (String p : c.phones) b.append("טלפון: ").append(p).append('\n');
        for (String e : c.emails) b.append("דוא\"ל: ").append(e).append('\n');
        if (!c.org.isEmpty()) b.append("ארגון: ").append(c.org).append('\n');
        if (!c.title.isEmpty()) b.append("תפקיד: ").append(c.title).append('\n');
        if (!c.address.isEmpty()) b.append("כתובת: ").append(c.address).append('\n');
        if (!c.note.isEmpty()) b.append("הערה: ").append(c.note).append('\n');
        if (!c.groups.isEmpty()) b.append("תוויות: ").append(android.text.TextUtils.join(", ", c.groups)).append('\n');
        new AlertDialog.Builder(this).setTitle(c.name).setMessage(b.toString()).setPositiveButton("סגור", null).show();
    }

    // ================================================================ list rows

    private class RowAdapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int i) { return shown.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int pos, View convert, ViewGroup parent) {
            Holder h;
            if (convert == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(4), 0, dp(4));
                h = new Holder();
                h.check = new CheckBox(MainActivity.this);
                h.check.setFocusable(false);
                h.check.setClickable(false);
                row.addView(h.check);
                h.badges = new LinearLayout(MainActivity.this);
                row.addView(h.badges);
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(8), 0, dp(8), 0);
                h.name = new TextView(MainActivity.this);
                h.name.setTextSize(16);
                h.name.setTypeface(null, Typeface.BOLD);
                h.detail = new TextView(MainActivity.this);
                h.detail.setTextColor(0xFF666666);
                texts.addView(h.name);
                texts.addView(h.detail);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.setTag(h);
                convert = row;
            } else h = (Holder) convert.getTag();

            Contact c = shown.get(pos);
            h.check.setChecked(selected.contains(c.uid));
            h.badges.removeAllViews();
            Set<String> seen = new HashSet<>();
            List<Contact> members = c.members != null ? c.members : java.util.Collections.singletonList(c);
            for (Contact m : members) {
                if (!seen.add(m.sourceKey)) continue;
                Source s = sourceByKey.get(m.sourceKey);
                if (s == null) continue;
                TextView b = badge(s);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(2));
                h.badges.addView(b, lp);
            }
            h.name.setText(c.name);
            StringBuilder d = new StringBuilder();
            if (prefs.getBoolean("show_phone", true) && !c.phones.isEmpty()) d.append(android.text.TextUtils.join(" · ", c.phones));
            if (prefs.getBoolean("show_email", false) && !c.emails.isEmpty()) sep(d).append(android.text.TextUtils.join(" · ", c.emails));
            if (prefs.getBoolean("show_org", false) && !(c.org + c.title).isEmpty()) sep(d).append((c.title + " " + c.org).trim());
            if (prefs.getBoolean("show_address", false) && !c.address.isEmpty()) sep(d).append(c.address);
            h.detail.setText(d.toString());
            h.detail.setVisibility(d.length() == 0 ? View.GONE : View.VISIBLE);
            return convert;
        }

        private StringBuilder sep(StringBuilder d) { if (d.length() > 0) d.append('\n'); return d; }
    }

    private static class Holder { CheckBox check; LinearLayout badges; TextView name, detail; }

    // ================================================================ settings

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setPadding(dp(20), dp(10), dp(20), 0);
        TextView h1 = new TextView(this);
        h1.setText("מה להציג מתחת לשם:");
        h1.setTypeface(null, Typeface.BOLD);
        box.addView(h1);
        String[][] fields = {{"show_phone", "טלפון", "1"}, {"show_email", "דואר אלקטרוני", "0"},
                {"show_org", "ארגון ותפקיד", "0"}, {"show_address", "כתובת", "0"}};
        List<CheckBox> boxes = new ArrayList<>();
        for (String[] f : fields) {
            CheckBox cb = new CheckBox(this);
            cb.setText(f[1]);
            cb.setChecked(prefs.getBoolean(f[0], f[2].equals("1")));
            boxes.add(cb);
            box.addView(cb);
        }
        TextView h2 = new TextView(this);
        h2.setText("\nהעתקה לסים:");
        h2.setTypeface(null, Typeface.BOLD);
        box.addView(h2);
        TextView l = new TextView(this);
        l.setText("אורך שם מרבי בסים (תווים):");
        box.addView(l);
        EditText len = new EditText(this);
        len.setInputType(InputType.TYPE_CLASS_NUMBER);
        len.setText(String.valueOf(prefs.getInt("sim_len", 14)));
        box.addView(len);
        RadioGroup rg = new RadioGroup(this);
        RadioButton r1 = new RadioButton(this); r1.setText("איש קשר עם כמה מספרים: רק המספר הראשון"); r1.setId(View.generateViewId());
        RadioButton r2 = new RadioButton(this); r2.setText("איש קשר עם כמה מספרים: כל מספר כרשומה נפרדת"); r2.setId(View.generateViewId());
        rg.addView(r1); rg.addView(r2);
        rg.check(prefs.getBoolean("sim_all_numbers", false) ? r2.getId() : r1.getId());
        box.addView(rg);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("הגדרות").setView(sv)
                .setPositiveButton("שמור", (d, w) -> {
                    SharedPreferences.Editor e = prefs.edit();
                    for (int i = 0; i < fields.length; i++) e.putBoolean(fields[i][0], boxes.get(i).isChecked());
                    int n = 14;
                    try { n = Math.max(4, Integer.parseInt(len.getText().toString())); } catch (Exception ignored) { }
                    e.putInt("sim_len", n);
                    e.putBoolean("sim_all_numbers", rg.getCheckedRadioButtonId() == r2.getId());
                    e.apply();
                    refresh();
                })
                .setNegativeButton("ביטול", null).show();
    }

    // ================================================================ copy

    private void startCopy() {
        List<Contact> sel = selectedOrShown();
        if (sel.isEmpty()) { toast("לא נבחרו אנשי קשר. סמני שורות או לחצי \"בחר הכל\"."); return; }
        List<Source> targets = Store.targets(this, data);
        String[] names = new String[targets.size()];
        for (int i = 0; i < names.length; i++) names[i] = targets.get(i).label;
        new AlertDialog.Builder(this).setTitle("להעתיק " + sel.size() + " אנשי קשר אל:")
                .setItems(names, (d, w) -> {
                    Source t = targets.get(w);
                    if (t.category == Source.GOOGLE) chooseLabel(sel, t); else preview(sel, t, null);
                })
                .setNegativeButton("ביטול", null).show();
    }

    private static class Plan {
        List<Contact> items = new ArrayList<>();
        int dup, noNumber, lostFields, sameSource;
    }

    private Plan plan(List<Contact> sel, Source target) {
        Plan p = new Plan();
        boolean sim = target.category == Source.SIM;
        int maxLen = prefs.getInt("sim_len", 14);
        boolean allNumbers = prefs.getBoolean("sim_all_numbers", false);

        // what already exists in the target
        Set<String> existing = new HashSet<>();
        for (Contact c : data.contacts) {
            Source s = sourceByKey.get(c.sourceKey);
            if (s == null) continue;
            boolean inTarget = sim ? s.category == Source.SIM
                    : (s.category == target.category && eq(s.accountType, target.accountType) && eq(s.accountName, target.accountName));
            if (!inTarget) continue;
            if (c.phones.isEmpty()) existing.add("N" + Contact.normName(c.name));
            for (String ph : c.phones) existing.add("P" + Contact.phoneKey(ph));
        }

        for (Contact orig : sel) {
            Contact c = orig.copy();
            if (orig.members != null) for (Contact m : orig.members) c.absorb(m);
            List<Contact> members = orig.members != null ? orig.members : java.util.Collections.singletonList(orig);
            boolean fromTarget = false;
            for (Contact m : members) if (m.sourceKey.equals(target.key)) fromTarget = true;
            if (fromTarget) { p.sameSource++; continue; }

            if (sim) {
                if (c.phones.isEmpty()) { p.noNumber++; continue; }
                if (!c.emails.isEmpty() || !c.address.isEmpty() || !c.org.isEmpty() || !c.note.isEmpty()
                        || (!allNumbers && c.phones.size() > 1)) p.lostFields++;
                List<String> nums = allNumbers ? c.phones : c.phones.subList(0, 1);
                int n = 0;
                for (String num : nums) {
                    if (existing.contains("P" + Contact.phoneKey(num))) { p.dup++; continue; }
                    n++;
                    Contact s = new Contact();
                    String suffix = n > 1 ? " " + n : "";
                    String nm = c.name;
                    if (nm.length() + suffix.length() > maxLen) nm = nm.substring(0, Math.max(1, maxLen - suffix.length())).trim();
                    s.name = nm + suffix;
                    s.phones.add(cleanSimNumber(num));
                    existing.add("P" + Contact.phoneKey(num));
                    p.items.add(s);
                }
            } else {
                boolean dup = false;
                for (String ph : c.phones) if (existing.contains("P" + Contact.phoneKey(ph))) dup = true;
                if (c.phones.isEmpty() && existing.contains("N" + Contact.normName(c.name))) dup = true;
                if (dup) { p.dup++; continue; }
                for (String ph : c.phones) existing.add("P" + Contact.phoneKey(ph));
                if (c.phones.isEmpty()) existing.add("N" + Contact.normName(c.name));
                p.items.add(c);
            }
        }
        return p;
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private static String cleanSimNumber(String n) {
        StringBuilder b = new StringBuilder();
        for (char ch : n.toCharArray()) if (Character.isDigit(ch) || ch == '+' || ch == '*' || ch == '#') b.append(ch);
        return b.toString();
    }

    /** For Google: pick an existing label, a new one, or none. */
    private void chooseLabel(List<Contact> sel, Source target) {
        List<String[]> groups = Store.groupsFor(getContentResolver(), target);
        String[] items = new String[groups.size() + 2];
        items[0] = "בלי תווית";
        items[1] = "תווית חדשה…";
        for (int i = 0; i < groups.size(); i++) items[i + 2] = groups.get(i)[1];
        new AlertDialog.Builder(this).setTitle("לאיזו תווית בגוגל?")
                .setItems(items, (d, w) -> {
                    if (w == 0) preview(sel, target, null);
                    else if (w > 1) preview(sel, target, items[w]);
                    else {
                        EditText et = new EditText(this);
                        et.setText("מהטלפון " + new SimpleDateFormat("dd.MM.yyyy", Locale.US).format(new java.util.Date()));
                        et.setSelectAllOnFocus(true);
                        new AlertDialog.Builder(this).setTitle("שם התווית החדשה").setView(et)
                                .setPositiveButton("המשך", (d2, w2) -> {
                                    String t = et.getText().toString().trim();
                                    preview(sel, target, t.isEmpty() ? null : t);
                                })
                                .setNegativeButton("ביטול", null).show();
                    }
                })
                .setNegativeButton("ביטול", null).show();
    }

    private void preview(List<Contact> sel, Source target, String labelTitle) {
        Plan p = plan(sel, target);
        StringBuilder m = new StringBuilder();
        m.append("יעד: ").append(target.label).append("\n");
        if (labelTitle != null) m.append("תווית: ").append(labelTitle).append("\n");
        m.append("ייווצרו: ").append(p.items.size()).append(" רשומות\n");
        if (p.dup > 0) m.append("ידולגו כי כבר קיימים ביעד: ").append(p.dup).append("\n");
        if (p.sameSource > 0) m.append("ידולגו כי הם כבר ביעד הזה: ").append(p.sameSource).append("\n");
        if (p.noNumber > 0) m.append("ידולגו כי אין להם מספר (הסים שומר רק שם ומספר): ").append(p.noNumber).append("\n");
        if (p.lostFields > 0) m.append("אצל ").append(p.lostFields).append(" יישמרו רק שם ומספר; שאר השדות לא נכנסים לסים\n");
        if (target.category == Source.SIM) m.append("שמות יקוצרו ל־").append(prefs.getInt("sim_len", 14)).append(" תווים (אפשר לשנות בהגדרות)\n");
        m.append("\nדוגמה:\n");
        for (int i = 0; i < Math.min(8, p.items.size()); i++) {
            Contact c = p.items.get(i);
            m.append("• ").append(c.name);
            if (!c.phones.isEmpty()) m.append("  ").append(c.phones.get(0));
            m.append("\n");
        }
        if (p.items.size() > 8) m.append("…\n");
        m.append("\nאפשר לבטל אחר כך דרך התפריט ← ביטול הפעולה האחרונה.");
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("תצוגה מקדימה").setMessage(m.toString())
                .setNegativeButton("ביטול", null);
        if (!p.items.isEmpty()) b.setPositiveButton("בצע", (d, w) -> execute(p.items, target, labelTitle));
        b.show();
    }

    private void execute(List<Contact> items, Source target, String labelTitle) {
        AlertDialog progress = new AlertDialog.Builder(this).setTitle("מעתיק…").setMessage("0 / " + items.size()).setCancelable(false).show();
        new Thread(() -> {
            List<Store.UndoItem> done = new ArrayList<>();
            int fail = 0;
            String firstError = null;
            long groupId = -1;
            if (labelTitle != null) {
                try { groupId = Store.ensureGroup(getContentResolver(), target, labelTitle); }
                catch (Exception e) { firstError = "התווית לא נוצרה, אנשי הקשר הועתקו בלי תווית"; }
            }
            for (int i = 0; i < items.size(); i++) {
                try { done.add(Store.insert(this, target, items.get(i), groupId)); }
                catch (Exception e) { fail++; if (firstError == null) firstError = e.getMessage(); }
                final int n = i + 1;
                if (n % 10 == 0 || n == items.size()) runOnUiThread(() -> progress.setMessage(n + " / " + items.size()));
            }
            final int f = fail;
            final String err = firstError;
            runOnUiThread(() -> {
                progress.dismiss();
                lastOp.clear();
                lastOp.addAll(done);
                String where = target.label + (labelTitle != null ? ", תווית \"" + labelTitle + "\"" : "");
                lastOpText = "העתקה של " + done.size() + " רשומות אל " + where;
                String msg = "הועתקו " + done.size() + " רשומות אל " + where + ".";
                if (f == 0 && err != null) msg += "\n" + err;
                if (f > 0) msg += "\nנכשלו " + f + ". " + (err == null ? "" : "\n" + err)
                        + (target.category == Source.SIM ? "\nייתכן שהסים מלא או שהמכשיר חוסם כתיבה לסים." : "");
                new AlertDialog.Builder(this).setMessage(msg).setPositiveButton("אישור", null).show();
                selected.clear();
                reload();
            });
        }).start();
    }

    private void undoLast() {
        if (lastOp.isEmpty()) { toast("אין פעולה לביטול."); return; }
        new AlertDialog.Builder(this).setTitle("ביטול הפעולה האחרונה")
                .setMessage(lastOpText + "\n\nהרשומות שנוצרו בפעולה הזו יימחקו מהיעד.")
                .setPositiveButton("מחק אותן", (d, w) -> new Thread(() -> {
                    ContentResolver cr = getContentResolver();
                    int ok = 0;
                    for (Store.UndoItem u : lastOp) if (Store.undo(cr, u)) ok++;
                    final int n = ok;
                    runOnUiThread(() -> {
                        toast("נמחקו " + n + " מתוך " + lastOp.size());
                        lastOp.clear();
                        reload();
                    });
                }).start())
                .setNegativeButton("ביטול", null).show();
    }

    // ================================================================ export / import

    private void startExport() {
        List<Contact> sel = selectedOrShown();
        if (sel.isEmpty()) sel = new ArrayList<>(shown);
        if (sel.isEmpty()) { toast("אין מה לייצא."); return; }
        final List<Contact> list = sel;
        String what = selected.isEmpty() ? "כל המוצגים" : "הנבחרים";
        new AlertDialog.Builder(this).setTitle("ייצוא " + list.size() + " (" + what + ")")
                .setItems(new String[]{"קובץ vCard (‎.vcf‎) – לטלפונים ולגוגל", "קובץ CSV – לאקסל"}, (d, w) -> {
                    pendingExport = list;
                    pendingCsv = w == 1;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType(pendingCsv ? "text/csv" : "text/x-vcard");
                    i.putExtra(Intent.EXTRA_TITLE, "contacts_" + stamp() + (pendingCsv ? ".csv" : ".vcf"));
                    startActivityForResult(i, REQ_EXPORT);
                }).show();
    }

    /** One file holding every contact that lives only on this phone: device storage and SIM. */
    private void startDeviceBackup() {
        List<Contact> list = new ArrayList<>();
        int sim = 0, phone = 0;
        for (Contact c : data.contacts) {
            Source s = sourceByKey.get(c.sourceKey);
            if (s == null) continue;
            if (s.category == Source.SIM) { list.add(c); sim++; }
            else if (s.category == Source.PHONE) { list.add(c); phone++; }
        }
        if (list.isEmpty()) { toast("לא נמצאו אנשי קשר בסים או בזיכרון המכשיר."); return; }
        pendingExport = list;
        pendingCsv = false;
        new AlertDialog.Builder(this).setTitle("גיבוי סים ומכשיר")
                .setMessage("יישמרו " + list.size() + " אנשי קשר בקובץ אחד:\n• מהסים: " + sim + "\n• מזיכרון המכשיר: " + phone
                        + "\n\nבחרי מקום שמור מחוץ לטלפון, למשל גוגל דרייב, או העבירי את הקובץ למחשב."
                        + "\nבקובץ מסומן לכל איש קשר מאיפה הגיע, כך שבשחזור אפשר להחזיר כל אחד למקומו.")
                .setPositiveButton("בחירת מקום שמירה", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("text/x-vcard");
                    i.putExtra(Intent.EXTRA_TITLE, "גיבוי_סים_ומכשיר_" + stamp() + ".vcf");
                    startActivityForResult(i, REQ_DEVICE_BACKUP);
                })
                .setNegativeButton("ביטול", null).show();
    }

    private void startImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    private static String stamp() { return new SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(new java.util.Date()); }

    @Override
    protected void onActivityResult(int req, int res, Intent intent) {
        super.onActivityResult(req, res, intent);
        if (res != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        try {
            if (req == REQ_EXPORT && pendingExport != null) {
                String text = pendingCsv ? Files.toCsv(pendingExport, sourceLabels()) : Files.toVcf(pendingExport, sourceLabels());
                write(uri, text);
                toast("נשמרו " + pendingExport.size() + " אנשי קשר.");
            } else if (req == REQ_DEVICE_BACKUP && pendingExport != null) {
                write(uri, Files.toVcf(pendingExport, sourceLabels()));
                new AlertDialog.Builder(this).setTitle("הגיבוי נשמר")
                        .setMessage("נשמרו " + pendingExport.size() + " אנשי קשר.\n\nלשחזור: ייבוא קובץ ← בוחרים את קובץ הגיבוי. "
                                + "הסים והמכשיר יופיעו כשני מקורות נפרדים, ומהם מעתיקים בחזרה לכל יעד, כולל לחשבון גוגל.")
                        .setPositiveButton("אישור", null).show();
            } else if (req == REQ_IMPORT) {
                importFile(uri);
            } else if (req == REQ_BACKUP) {
                backup(uri);
            }
        } catch (Exception e) {
            toast("שגיאה: " + e.getMessage());
        }
    }

    private void write(Uri uri, String text) throws Exception {
        OutputStream os = getContentResolver().openOutputStream(uri, "wt");
        if (os == null) throw new Exception("לא ניתן לכתוב לקובץ");
        try { os.write(text.getBytes(Charset.forName("UTF-8"))); } finally { os.close(); }
    }

    private void importFile(Uri uri) throws Exception {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new Exception("לא ניתן לפתוח את הקובץ");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try { while ((n = is.read(buf)) > 0) bo.write(buf, 0, n); } finally { is.close(); }
        byte[] bytes = bo.toByteArray();
        String text = new String(bytes, Charset.forName("UTF-8"));
        if (text.contains("\uFFFD")) { // old Hebrew Excel files
            try { text = new String(bytes, Charset.forName("windows-1255")); } catch (Exception ignored) { }
        }
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        boolean vcf = text.trim().toUpperCase().startsWith("BEGIN:VCARD");
        List<Contact> list = vcf ? Files.parseVcf(text) : Files.parseCsv(text);
        if (list.isEmpty()) { toast("לא נמצאו אנשי קשר בקובץ."); return; }

        String name = "קובץ";
        Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
        if (c != null) { try { if (c.moveToFirst() && c.getString(0) != null) name = c.getString(0); } finally { c.close(); } }
        // a backup made by this app records where each contact came from: restore them as separate sources
        Map<String, List<Contact>> byOrigin = new LinkedHashMap<>();
        for (Contact ct : list) {
            String o = ct.origin == null ? "" : ct.origin;
            List<Contact> l = byOrigin.get(o);
            if (l == null) { l = new ArrayList<>(); byOrigin.put(o, l); }
            l.add(ct);
        }
        int fileNo = fileSources.size() + 1;
        StringBuilder names = new StringBuilder();
        int part = 0;
        for (Map.Entry<String, List<Contact>> e : byOrigin.entrySet()) {
            String lbl = "קובץ " + fileNo + ": " + name + (e.getKey().isEmpty() ? "" : " ← " + e.getKey());
            Source s = new Source(Source.FILE, null, null, lbl);
            s.count = e.getValue().size();
            for (int i = 0; i < e.getValue().size(); i++) {
                e.getValue().get(i).sourceKey = s.key;
                e.getValue().get(i).uid = "F" + fileNo + "_" + part + "_" + i;
            }
            part++;
            fileSources.add(s);
            fileContacts.addAll(e.getValue());
            names.append("• ").append(lbl).append(" (").append(s.count).append(")\n");
        }
        rebuildSources();
        new AlertDialog.Builder(this).setTitle("הקובץ נטען")
                .setMessage("נמצאו " + list.size() + " אנשי קשר. הם מופיעים עכשיו כמקורות:\n" + names
                        + "\nאפשר לסנן, לבחור ולהעתיק אותם לכל יעד: טלפון, סים או גוגל (גם לתווית מסוימת).")
                .setPositiveButton("אישור", null).show();
    }

    private void backup(Uri tree) throws Exception {
        ContentResolver cr = getContentResolver();
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Map<String, String> labels = sourceLabels();
        String st = stamp();
        int files = 0;
        for (Source s : allSources()) {
            List<Contact> list = new ArrayList<>();
            for (Contact c : allContacts()) if (c.sourceKey.equals(s.key)) list.add(c);
            if (list.isEmpty()) continue;
            String base = s.label.replaceAll("[\\\\/:*?\"<>|#]", "_").replace(' ', '_') + "_" + st;
            Uri v = DocumentsContract.createDocument(cr, parent, "text/x-vcard", base + ".vcf");
            if (v != null) { write(v, Files.toVcf(list, labels)); files++; }
            Uri csv = DocumentsContract.createDocument(cr, parent, "text/csv", base + ".csv");
            if (csv != null) { write(csv, Files.toCsv(list, labels)); files++; }
        }
        new AlertDialog.Builder(this).setTitle("גיבוי הושלם")
                .setMessage("נוצרו " + files + " קבצים: לכל מקור קובץ vCard וקובץ CSV משלו.")
                .setPositiveButton("אישור", null).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
