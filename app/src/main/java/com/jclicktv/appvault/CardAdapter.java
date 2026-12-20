package com.jclicktv.appvault;

import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Recycling adapter for the store grid. Every card has identical dimensions regardless of how many apps exist. */
final class CardAdapter extends BaseAdapter {

    interface Status {
        /** Label of the card's gold button ("Download", "Update", "Install", …). */
        String action(Catalog.App a);

        /** Small corner badge or null. */
        String badge(Catalog.App a);

        /** Whether this position is the remote-selected card (to keep its zoom when recycled). */
        boolean zoomed(int position);
    }

    static final float ZOOM = 1.06f;
    /** Logo tile corner radius as a fraction of its side (same as the website's 22%). */
    static final float CORNER = 0.22f;

    private final LayoutInflater inflater;
    private final ImageLoader images;
    private final Status status;
    private List<Catalog.App> items = new ArrayList<>();
    private int logoPx = 0;
    private float radius;

    CardAdapter(LayoutInflater inflater, ImageLoader images, Status status) {
        this.inflater = inflater;
        this.images = images;
        this.status = status;
    }

    void setItems(List<Catalog.App> list) {
        items = list;
        notifyDataSetChanged();
    }

    List<Catalog.App> items() { return items; }

    /** Logo size follows the column width so logos stay the visual focus at any resolution. */
    void setLogoSize(int px) {
        if (px == logoPx) return;
        logoPx = px;
        radius = px * CORNER;
        notifyDataSetChanged();
    }

    int logoSize() { return logoPx; }

    @Override public int getCount() { return items.size(); }

    @Override public Catalog.App getItem(int position) { return items.get(position); }

    @Override public long getItemId(int position) { return items.get(position).id.hashCode(); }

    @Override public boolean hasStableIds() { return true; }

    @Override public View getView(int position, View convert, ViewGroup parent) {
        Holder h;
        if (convert == null) {
            convert = inflater.inflate(R.layout.item_app, parent, false);
            h = new Holder(convert);
            convert.setTag(h);
        } else {
            h = (Holder) convert.getTag();
        }
        if (h.sizedFor != logoPx && logoPx > 0) {
            ViewGroup.LayoutParams lp = h.box.getLayoutParams();
            lp.height = logoPx;
            h.box.setLayoutParams(lp);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF0C0C0D);
            bg.setStroke(Math.max(1, Math.round(logoPx / 140f)), 0xFF201E1A);
            bg.setCornerRadius(radius);
            h.box.setBackground(bg);
            h.box.setClipToOutline(true);
            h.sizedFor = logoPx;
        }
        Catalog.App a = items.get(position);
        h.name.setText(a.name);
        String v = a.versionLabel();
        h.meta.setText(v.isEmpty() ? Fmt.bytes(a.size) : v + "  ·  " + Fmt.bytes(a.size));
        String action = status.action(a);
        h.action.setText(action);
        h.action.setCompoundDrawablesWithIntrinsicBounds("Download".equals(action) || "Update".equals(action) ? R.drawable.ic_download : 0, 0, 0, 0);
        h.action.setBackgroundResource("Installed".equals(action) ? R.drawable.bg_pill_ghost : R.drawable.bg_pill);
        h.action.setTextColor("Installed".equals(action) ? 0xFFF6E3A5 : 0xFF1A1307);
        String badge = status.badge(a);
        h.badge.setVisibility(badge == null ? View.GONE : View.VISIBLE);
        if (badge != null) h.badge.setText(badge);
        h.initial.setText(a.name.isEmpty() ? "?" : a.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        if (a.logoUrl != null && logoPx > 0) {
            images.load(a.logoUrl, h.logo, logoPx, CORNER);
        } else {
            h.logo.setTag(R.id.tag_logo, null);
            h.logo.setImageDrawable(null);
        }
        float s = status.zoomed(position) ? ZOOM : 1f;
        convert.animate().cancel();
        convert.setScaleX(s);
        convert.setScaleY(s);
        convert.setContentDescription(a.name + ", " + v + ", " + Fmt.bytes(a.size) + ". " + action);
        return convert;
    }

    private static final class Holder {
        final View box;
        final ImageView logo;
        final TextView initial, name, meta, action, badge;
        int sizedFor = -1;

        Holder(View v) {
            box = v.findViewById(R.id.logo_box);
            logo = v.findViewById(R.id.logo);
            initial = v.findViewById(R.id.initial);
            name = v.findViewById(R.id.name);
            meta = v.findViewById(R.id.meta);
            action = v.findViewById(R.id.action);
            badge = v.findViewById(R.id.badge);
        }
    }
}
