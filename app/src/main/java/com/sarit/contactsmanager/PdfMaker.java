package com.sarit.contactsmanager;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

/** Printable A4 list of contacts, right to left. */
public class PdfMaker {
    private static final int W = 595, H = 842, M = 40;

    public static byte[] make(List<Contact> list, Map<String, String> labels, String title) throws Exception {
        PdfDocument doc = new PdfDocument();
        TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        head.setTextSize(18);
        head.setFakeBoldText(true);
        TextPaint name = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        name.setTextSize(12);
        name.setFakeBoldText(true);
        TextPaint body = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        body.setTextSize(10);
        body.setColor(0xFF444444);
        Paint line = new Paint();
        line.setColor(0xFFDDDDDD);

        int pageNo = 1;
        PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, pageNo).create());
        Canvas c = page.getCanvas();
        float y = M;
        y += draw(c, title + " (" + list.size() + ")", head, y);
        y += 8;
        for (Contact ct : list) {
            StringBuilder d = new StringBuilder();
            for (String p : ct.phones) { if (d.length() > 0) d.append("   "); d.append(p); }
            for (String e : ct.emails) { if (d.length() > 0) d.append("   "); d.append(e); }
            if (!ct.org.isEmpty() || !ct.title.isEmpty()) d.append("\n").append((ct.title + " " + ct.org).trim());
            if (!ct.address.isEmpty()) d.append("\n").append(ct.address);
            String src = labels == null ? null : labels.get(ct.sourceKey);
            if (src != null) d.append("\n").append("מקור: ").append(src);
            StaticLayout ln = layout((ct.starred ? "★ " : "") + ct.name, name);
            StaticLayout lb = layout(d.toString(), body);
            float need = ln.getHeight() + lb.getHeight() + 10;
            if (y + need > H - M) {
                doc.finishPage(page);
                page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, ++pageNo).create());
                c = page.getCanvas();
                y = M;
            }
            y += place(c, ln, y);
            y += place(c, lb, y) + 4;
            c.drawLine(M, y, W - M, y, line);
            y += 6;
        }
        doc.finishPage(page);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.writeTo(out);
        doc.close();
        return out.toByteArray();
    }

    @SuppressWarnings("deprecation")
    private static StaticLayout layout(String text, TextPaint p) {
        return new StaticLayout(text, p, W - 2 * M, Layout.Alignment.ALIGN_NORMAL, 1.1f, 0, false);
    }

    private static float draw(Canvas c, String text, TextPaint p, float y) { return place(c, layout(text, p), y); }

    private static float place(Canvas c, StaticLayout l, float y) {
        c.save();
        c.translate(M, y);
        l.draw(c);
        c.restore();
        return l.getHeight();
    }
}
