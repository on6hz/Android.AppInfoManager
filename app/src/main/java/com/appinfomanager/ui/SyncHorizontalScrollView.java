package com.appinfomanager.ui;

import android.content.Context;
import android.widget.HorizontalScrollView;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;

/**
 * HorizontalScrollView that stays 100% scroll-synchronized with the header and all recycled table rows.
 */
public class SyncHorizontalScrollView extends HorizontalScrollView {

    public static class Hub {
        private final List<WeakReference<SyncHorizontalScrollView>> views = new LinkedList<>();
        private int scrollX = 0;
        private boolean syncing = false;

        public void register(SyncHorizontalScrollView v) {
            Iterator<WeakReference<SyncHorizontalScrollView>> it = views.iterator();
            while (it.hasNext()) {
                SyncHorizontalScrollView existing = it.next().get();
                if (existing == null) {
                    it.remove();
                } else if (existing == v) {
                    return;
                }
            }
            views.add(new WeakReference<>(v));
        }

        public int getScrollX() {
            return scrollX;
        }

        public void reset() {
            scrollX = 0;
            onScrollChanged(null, 0);
        }

        void onScrollChanged(SyncHorizontalScrollView source, int x) {
            if (syncing) return;
            syncing = true;
            scrollX = x;
            try {
                Iterator<WeakReference<SyncHorizontalScrollView>> it = views.iterator();
                while (it.hasNext()) {
                    SyncHorizontalScrollView v = it.next().get();
                    if (v == null) {
                        it.remove();
                    } else if (v != source && v.getScrollX() != x) {
                        v.scrollTo(x, 0);
                    }
                }
            } finally {
                syncing = false;
            }
        }
    }

    private Hub hub;

    public SyncHorizontalScrollView(Context context) {
        super(context);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFillViewport(false);
    }

    public void attachHub(Hub hub) {
        this.hub = hub;
        if (hub != null) {
            hub.register(this);
            syncNow();
        }
    }

    public void syncNow() {
        if (hub == null) return;
        final int target = hub.getScrollX();
        if (getScrollX() != target) {
            scrollTo(target, 0);
        }
        post(() -> {
            if (hub != null && getScrollX() != hub.getScrollX()) {
                scrollTo(hub.getScrollX(), 0);
            }
        });
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (hub != null && l != oldl) {
            hub.onScrollChanged(this, l);
        }
    }
}
