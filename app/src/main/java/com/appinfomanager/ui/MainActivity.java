package com.appinfomanager.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.appinfomanager.data.AppRepository;
import com.appinfomanager.data.SettingsNavigator;
import com.appinfomanager.model.AppEntry;
import com.appinfomanager.model.ColumnDef;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {

    private static final String PREFS = "aim_prefs";
    private static final String KEY_COLS = "cols_v2";
    private static final String KEY_DISPLAY = "display_mode";
    private static final String KEY_SHOW_ICONS = "show_icons";
    private static final String KEY_WIDTH_MODE = "width_mode";
    private static final String KEY_CUSTOM_WIDTH = "custom_width_px";
    private static final String KEY_TRAFFIC_MODE = "traffic_mode";

    // Display modes for pinned App column
    private static final int DISP_NAME_ONLY = 0;
    private static final int DISP_NAME_PKG  = 1;
    private static final int DISP_NAME_VER  = 2;
    private static final int DISP_NAME_SRC  = 3;
    private static final int DISP_PKG_ONLY  = 4;

    // App column width presets
    private static final int WIDTH_FIT     = 0;
    private static final int WIDTH_WIDE    = 1;
    private static final int WIDTH_COMPACT = 2;
    private static final int WIDTH_ICON    = 3;
    private static final int WIDTH_CUSTOM  = 4;

    // Traffic window modes (default = system Billing Cycle!)
    private static final int TRAFFIC_CYCLE = 0;
    private static final int TRAFFIC_24H   = 1;
    private static final int TRAFFIC_7D    = 2;
    private static final int TRAFFIC_30D   = 3;

    // Multi-column Sort Stack key types (max 3 active levels + implicit Name A-Z tiebreaker)
    private static final int SORT_NAME     = 0;
    private static final int SORT_SELECTED = 1;
    private static final int SORT_STATUS   = 2;
    private static final int SORT_UPDATED  = 3;
    private static final int SORT_SOURCE   = 4;
    private static final int SORT_COLUMN   = 5;
    private static final int MAX_SORT_LEVELS = 3;

    private static class SortKey {
        final int type;
        final ColumnDef col; // non-null only when type == SORT_COLUMN
        boolean desc;

        SortKey(int type, ColumnDef col, boolean desc) {
            this.type = type;
            this.col = col;
            this.desc = desc;
        }

        boolean sameKey(int t, ColumnDef c) {
            return this.type == t && this.col == c;
        }

        String describe() {
            String base;
            switch (type) {
                case SORT_NAME:     base = "Name"; break;
                case SORT_SELECTED: base = "Selected"; break;
                case SORT_STATUS:   base = "Status"; break;
                case SORT_UPDATED:  base = "Updated"; break;
                case SORT_SOURCE:   base = "Source"; break;
                case SORT_COLUMN:   base = col != null ? col.symbol : "?"; break;
                default:            base = "?"; break;
            }
            return base + (desc ? " desc" : " asc");
        }
    }

    // Filter state (AND across all dimensions)
    private int filterOrigin = 1;     // 0=All, 1=User, 2=System
    private int filterEnabled = 0;    // 0=All, 1=Enabled, 2=Disabled
    private int filterSuspended = 0;  // 0=Any, 1=+Only, 2=-Exclude
    private int filterHidden = 0;     // 0=Any, 1=+Only, 2=-Exclude
    private int filterArchived = 0;   // 0=Any, 1=+Only, 2=-Exclude
    private String filterSource = ""; // empty = All
    private boolean filterSelectedOnly = false;
    private String searchQuery = "";

    private int displayMode = DISP_NAME_PKG;
    private boolean showIcons = true;
    private int widthMode = WIDTH_FIT;
    private int customWidthPx = 0;
    private int appColWidthPx = 0;
    private int trafficMode = TRAFFIC_CYCLE;
    private int presetCycleIdx = 0;

    // Billing cycle detected from LineageOS / Android NetworkPolicy
    private long billingCycleStartMs = 0L;
    private long billingCycleEndMs = 0L;
    private int billingCycleDay = 1;

    // Hierarchical multi-column sort stack (index 0 = Primary, 1 = Secondary, 2 = Tertiary)
    private final List<SortKey> sortStack = new ArrayList<>();

    private ThemePalette pal;
    private AppRepository repo;
    private final ExecutorService rootExec = Executors.newSingleThreadExecutor();
    private final ExecutorService ioPool = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SyncHorizontalScrollView.Hub scrollHub = new SyncHorizontalScrollView.Hub();
    private final AtomicInteger loadGen = new AtomicInteger(0);
    private final AtomicInteger pendingStages = new AtomicInteger(0);

    private final List<AppEntry> allApps = new ArrayList<>();
    private final Map<String, AppEntry> appsByPkg = new HashMap<>();
    private final List<AppEntry> visibleApps = new ArrayList<>();
    private final List<ColumnDef> activeCols = new ArrayList<>();
    private int activeAdvMask = 0;

    // Telemetry for status dialog
    private long stage1Ms = 0, stage2Ms = 0, stage3NetMs = 0, stage3SzMs = 0;
    private boolean lastRootOk = false;
    private String lastRootErr = "";

    // Views
    private LinearLayout rootLayout;
    private EditText etSearch;
    private TextView btnClearSearch;
    private TextView btnTrafficRange;
    private TextView btnCols;
    private TextView btnRefresh;
    private ProgressBar progressBar;

    private TextView chipOrigin;
    private TextView chipEnabled;
    private TextView chipSuspended;
    private TextView chipHidden;
    private TextView chipArchived;
    private TextView chipSource;
    private TextView chipSelectedOnly;
    private TextView tvCount;

    private LinearLayout rootBanner;
    private TextView tvRootBanner;

    private LinearLayout appHeaderContainer;
    private TextView tvAppHeader;
    private SyncHorizontalScrollView headerScroll;
    private LinearLayout headerColsContainer;

    private ListView listView;
    private AppTableAdapter adapter;

    private LinearLayout batchBar;
    private TextView tvBatchCount;

    private int colRowVersion = 0;
    private String pendingJumpPkg = null;
    private long lastSingleSyncMs = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pal = new ThemePalette(this);
        repo = new AppRepository(this);
        sortStack.add(new SortKey(SORT_NAME, null, false));
        loadPrefs();
        buildUi();
        setupEdgeToEdge();
        recalcAppColWidth();
        applyAppColWidthToViews();
        rebuildHeaderColumns();
        updateFilterChipsUi();
        startProgressiveLoad();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingJumpPkg != null) {
            String pkg = pendingJumpPkg;
            pendingJumpPkg = null;
            refreshSingleAppOnReturn(pkg);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        rootExec.shutdownNow();
        ioPool.shutdownNow();
    }

    private void setupEdgeToEdge() {
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        WindowInsetsController ctrl = w.getInsetsController();
        if (ctrl != null) {
            int lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            ctrl.setSystemBarsAppearance(pal.dark ? 0 : lightFlags, lightFlags);
        }
    }

    private void loadPrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        activeCols.clear();
        activeCols.addAll(ColumnDef.deserializeOrder(sp.getString(KEY_COLS, "")));
        displayMode = sp.getInt(KEY_DISPLAY, DISP_NAME_PKG);
        showIcons = sp.getBoolean(KEY_SHOW_ICONS, true);
        widthMode = sp.getInt(KEY_WIDTH_MODE, WIDTH_FIT);
        customWidthPx = sp.getInt(KEY_CUSTOM_WIDTH, 0);
        trafficMode = sp.getInt(KEY_TRAFFIC_MODE, TRAFFIC_CYCLE);
    }

    private void savePrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        sp.edit()
            .putString(KEY_COLS, ColumnDef.serializeOrder(activeCols))
            .putInt(KEY_DISPLAY, displayMode)
            .putBoolean(KEY_SHOW_ICONS, showIcons)
            .putInt(KEY_WIDTH_MODE, widthMode)
            .putInt(KEY_CUSTOM_WIDTH, customWidthPx)
            .putInt(KEY_TRAFFIC_MODE, trafficMode)
            .apply();
    }

    private void buildUi() {
        int dp4 = ThemePalette.dp(this, 4);
        int dp6 = ThemePalette.dp(this, 6);
        int dp8 = ThemePalette.dp(this, 8);
        int dp10 = ThemePalette.dp(this, 10);

        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(pal.bg);
        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        // 1. TOP TOOLBAR
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp8, dp6, dp8, dp4);
        topBar.setBackgroundColor(pal.surface);

        // Search box
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setPadding(dp10, 0, dp6, 0);
        searchWrap.setBackground(ThemePalette.pill(pal.surfaceHigh, 0, 0, ThemePalette.dp(this, 18)));
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(0, ThemePalette.dp(this, 36), 1f);
        swLp.rightMargin = dp6;

        etSearch = new EditText(this);
        etSearch.setHint("Search name / package...");
        etSearch.setHintTextColor(pal.onSurfaceMuted);
        etSearch.setTextColor(pal.onSurface);
        etSearch.setTextSize(13f);
        etSearch.setSingleLine(true);
        etSearch.setBackground(null);
        etSearch.setPadding(0, 0, dp4, 0);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString().trim().toLowerCase(Locale.ROOT);
                btnClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilterAndSort();
            }
        });
        searchWrap.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        btnClearSearch = new TextView(this);
        btnClearSearch.setText("×");
        btnClearSearch.setTextSize(16f);
        btnClearSearch.setTextColor(pal.onSurfaceMuted);
        btnClearSearch.setPadding(dp6, dp4, dp6, dp4);
        btnClearSearch.setVisibility(View.GONE);
        btnClearSearch.setOnClickListener(v -> etSearch.setText(""));
        searchWrap.addView(btnClearSearch);
        topBar.addView(searchWrap, swLp);

        // Traffic period button (Cyc / 24h / 7d / 30d)
        btnTrafficRange = makeToolbarBtn(getTrafficShortLabel());
        btnTrafficRange.setOnClickListener(v -> {
            trafficMode = (trafficMode + 1) % 4;
            btnTrafficRange.setText(getTrafficShortLabel());
            savePrefs();
            reloadTrafficOnly();
        });
        btnTrafficRange.setOnLongClickListener(v -> {
            String cycDetail = "Billing cycle (" + formatCycleRange() + ")";
            String[] labels = { cycDetail, "Last 24 hours (24h)", "Last 7 days (7d)", "Last 30 days (30d)" };
            new AlertDialog.Builder(this)
                .setTitle("Data Usage Period")
                .setSingleChoiceItems(labels, trafficMode, (d, which) -> {
                    trafficMode = which;
                    btnTrafficRange.setText(getTrafficShortLabel());
                    savePrefs();
                    reloadTrafficOnly();
                    d.dismiss();
                }).show();
            return true;
        });
        topBar.addView(btnTrafficRange);

        // Columns & Order button (tap = picker, long-press = cycle presets)
        btnCols = makeToolbarBtn("Cols");
        btnCols.setOnClickListener(v -> openColumnPicker());
        btnCols.setOnLongClickListener(v -> {
            presetCycleIdx = (presetCycleIdx + 1) % 4;
            activeCols.clear();
            if (presetCycleIdx == 0) {
                activeCols.addAll(ColumnDef.presetCore());
                Toast.makeText(this, "Preset: Core", Toast.LENGTH_SHORT).show();
            } else if (presetCycleIdx == 1) {
                activeCols.addAll(ColumnDef.presetNetwork());
                Toast.makeText(this, "Preset: Network (LOS)", Toast.LENGTH_SHORT).show();
            } else if (presetCycleIdx == 2) {
                activeCols.addAll(ColumnDef.presetStorage());
                Toast.makeText(this, "Preset: Storage", Toast.LENGTH_SHORT).show();
            } else {
                activeCols.addAll(ColumnDef.presetAll(activeAdvMask));
                Toast.makeText(this, "Preset: All + Advanced", Toast.LENGTH_SHORT).show();
            }
            onColumnsChanged();
            return true;
        });
        topBar.addView(btnCols);

        // Refresh button (long-press = Status & Gestures)
        btnRefresh = makeToolbarBtn("Sync");
        btnRefresh.setOnClickListener(v -> startProgressiveLoad());
        btnRefresh.setOnLongClickListener(v -> {
            String info = "Root Bridge: " + (lastRootOk ? "Connected (UID 0)" : "Unavailable: " + lastRootErr)
                + "\nApps: " + visibleApps.size() + " / " + allApps.size()
                + "\nBilling Cycle: " + formatCycleRange()
                + "\nSort Chain: " + formatSortChain()
                + "\nStage timings: PM " + stage1Ms + "ms | Root " + stage2Ms + "ms | Net "
                + stage3NetMs + "ms | Size " + stage3SzMs + "ms"
                + (lastSingleSyncMs > 0 ? (" | Last jump sync " + lastSingleSyncMs + "ms") : "")
                + "\n\nGestures:"
                + "\n- Tap left icon/dot: toggle purple selection"
                + "\n- Tap app name: View / Functions / Open sheet"
                + "\n- Long-press app name: quick actions"
                + "\n- Long-press icon (in Icon-only width): open detail sheet"
                + "\n- Tap column header: multi-level sort (up to 3 keys)"
                + "\n- Long-press App header: sort / display / icons / width"
                + "\n- Drag header | : custom App column width (down to icon-only)"
                + "\n- Tap header | : cycle width presets (Fit/Wide/Compact/Icon)"
                + "\n- Long-press right header: batch toggle (when selected) or columns"
                + "\n- Long-press cell: jump to system Settings page";
            new AlertDialog.Builder(this)
                .setTitle("Status & Gestures")
                .setMessage(info)
                .setPositiveButton("OK", null)
                .show();
            return true;
        });
        topBar.addView(btnRefresh);

        rootLayout.addView(topBar);

        // Slim indeterminate loading bar
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        rootLayout.addView(progressBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ThemePalette.dp(this, 3)));

        // 2. FILTER BAR (AND chips)
        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.setBackgroundColor(pal.surface);
        filterScroll.setPadding(dp8, dp4, dp8, dp6);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);

        chipOrigin = makeChip();
        chipOrigin.setOnClickListener(v -> {
            filterOrigin = (filterOrigin + 1) % 3;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipOrigin.setOnLongClickListener(v -> {
            String[] opts = { "All apps", "User apps only", "System apps only" };
            new AlertDialog.Builder(this).setTitle("App Type").setItems(opts, (d, w) -> {
                filterOrigin = w;
                updateFilterChipsUi();
                applyFilterAndSort();
            }).show();
            return true;
        });
        filterRow.addView(chipOrigin);

        chipEnabled = makeChip();
        chipEnabled.setOnClickListener(v -> {
            filterEnabled = (filterEnabled + 1) % 3;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipEnabled.setOnLongClickListener(v -> {
            String[] opts = { "Any state", "Enabled only", "Disabled only" };
            new AlertDialog.Builder(this).setTitle("Enabled State").setItems(opts, (d, w) -> {
                filterEnabled = w;
                updateFilterChipsUi();
                applyFilterAndSort();
            }).show();
            return true;
        });
        filterRow.addView(chipEnabled);

        chipSuspended = makeChip();
        chipSuspended.setOnClickListener(v -> {
            filterSuspended = (filterSuspended + 1) % 3;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipSuspended.setOnLongClickListener(v -> {
            filterSuspended = 0;
            updateFilterChipsUi();
            applyFilterAndSort();
            return true;
        });
        filterRow.addView(chipSuspended);

        chipHidden = makeChip();
        chipHidden.setOnClickListener(v -> {
            filterHidden = (filterHidden + 1) % 3;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipHidden.setOnLongClickListener(v -> {
            filterHidden = 0;
            updateFilterChipsUi();
            applyFilterAndSort();
            return true;
        });
        filterRow.addView(chipHidden);

        chipArchived = makeChip();
        chipArchived.setOnClickListener(v -> {
            filterArchived = (filterArchived + 1) % 3;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipArchived.setOnLongClickListener(v -> {
            filterArchived = 0;
            updateFilterChipsUi();
            applyFilterAndSort();
            return true;
        });
        filterRow.addView(chipArchived);

        chipSource = makeChip();
        chipSource.setOnClickListener(v -> openSourceFilterDialog());
        chipSource.setOnLongClickListener(v -> {
            filterSource = "";
            updateFilterChipsUi();
            applyFilterAndSort();
            return true;
        });
        filterRow.addView(chipSource);

        chipSelectedOnly = makeChip();
        chipSelectedOnly.setVisibility(View.GONE);
        chipSelectedOnly.setOnClickListener(v -> {
            filterSelectedOnly = !filterSelectedOnly;
            updateFilterChipsUi();
            applyFilterAndSort();
        });
        chipSelectedOnly.setOnLongClickListener(v -> {
            clearAllSelection();
            return true;
        });
        filterRow.addView(chipSelectedOnly);

        tvCount = new TextView(this);
        tvCount.setTextSize(11.5f);
        tvCount.setTextColor(pal.onSurfaceMuted);
        tvCount.setPadding(dp6, 0, dp4, 0);
        filterRow.addView(tvCount);

        filterScroll.addView(filterRow);
        rootLayout.addView(filterScroll);

        // Root error banner (hidden when connected)
        rootBanner = new LinearLayout(this);
        rootBanner.setOrientation(LinearLayout.HORIZONTAL);
        rootBanner.setGravity(Gravity.CENTER_VERTICAL);
        rootBanner.setBackgroundColor(pal.excludeBg);
        rootBanner.setPadding(dp10, dp6, dp10, dp6);
        rootBanner.setVisibility(View.GONE);
        tvRootBanner = new TextView(this);
        tvRootBanner.setTextColor(pal.excludeText);
        tvRootBanner.setTextSize(12f);
        rootBanner.addView(tvRootBanner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btnRetryRoot = new TextView(this);
        btnRetryRoot.setText("Retry Root");
        btnRetryRoot.setTextSize(12f);
        btnRetryRoot.setTypeface(null, Typeface.BOLD);
        btnRetryRoot.setTextColor(pal.excludeText);
        btnRetryRoot.setPadding(dp8, dp4, dp8, dp4);
        btnRetryRoot.setOnClickListener(v -> startProgressiveLoad());
        rootBanner.addView(btnRetryRoot);
        rootLayout.addView(rootBanner);

        // 3. STICKY TABLE HEADER
        LinearLayout headerBar = new LinearLayout(this);
        headerBar.setOrientation(LinearLayout.HORIZONTAL);
        headerBar.setGravity(Gravity.CENTER_VERTICAL);
        headerBar.setBackgroundColor(pal.headerBg);
        int headerH = ThemePalette.dp(this, 36);

        appHeaderContainer = new LinearLayout(this);
        appHeaderContainer.setOrientation(LinearLayout.HORIZONTAL);
        appHeaderContainer.setGravity(Gravity.CENTER_VERTICAL);

        tvAppHeader = new TextView(this);
        tvAppHeader.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        tvAppHeader.setPadding(dp6, 0, ThemePalette.dp(this, 2), 0);
        tvAppHeader.setTextSize(12f);
        tvAppHeader.setTypeface(null, Typeface.BOLD);
        tvAppHeader.setTextColor(pal.onSurface);
        tvAppHeader.setSingleLine(true);
        tvAppHeader.setEllipsize(TextUtils.TruncateAt.END);
        tvAppHeader.setOnClickListener(v -> onSortKeyTapped(SORT_NAME, null, false));
        tvAppHeader.setOnLongClickListener(v -> {
            openAppHeaderMenu();
            return true;
        });
        appHeaderContainer.addView(tvAppHeader, new LinearLayout.LayoutParams(0, headerH, 1f));

        // Draggable column width resize handle on right edge of App header
        TextView handleTv = new TextView(this);
        handleTv.setText("|");
        handleTv.setGravity(Gravity.CENTER);
        handleTv.setTextSize(14f);
        handleTv.setTypeface(null, Typeface.BOLD);
        handleTv.setTextColor(pal.primary);
        setupHeaderResizeHandle(handleTv);
        appHeaderContainer.addView(handleTv, new LinearLayout.LayoutParams(ThemePalette.dp(this, 16), headerH));

        headerBar.addView(appHeaderContainer, new LinearLayout.LayoutParams(
            ThemePalette.dp(this, 140), headerH));

        View headerVDiv = new View(this);
        headerVDiv.setBackgroundColor(pal.outline);
        headerBar.addView(headerVDiv, new LinearLayout.LayoutParams(ThemePalette.dp(this, 1), headerH));

        headerScroll = new SyncHorizontalScrollView(this);
        headerScroll.attachHub(scrollHub);
        headerColsContainer = new LinearLayout(this);
        headerColsContainer.setOrientation(LinearLayout.HORIZONTAL);
        headerColsContainer.setGravity(Gravity.CENTER_VERTICAL);
        headerScroll.addView(headerColsContainer, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, headerH));
        headerBar.addView(headerScroll, new LinearLayout.LayoutParams(0, headerH, 1f));
        rootLayout.addView(headerBar);

        // Header bottom hairline
        View hLine = new View(this);
        hLine.setBackgroundColor(pal.outline);
        rootLayout.addView(hLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        // 4. MAIN LIST
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setFastScrollEnabled(true);
        listView.setCacheColorHint(Color.TRANSPARENT);
        adapter = new AppTableAdapter();
        listView.setAdapter(adapter);
        rootLayout.addView(listView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 5. FLOATING PURPLE BATCH ACTION BAR
        batchBar = new LinearLayout(this);
        batchBar.setOrientation(LinearLayout.HORIZONTAL);
        batchBar.setGravity(Gravity.CENTER_VERTICAL);
        batchBar.setBackgroundColor(pal.purpleBarBg);
        batchBar.setPadding(dp8, dp6, dp8, dp6);
        batchBar.setVisibility(View.GONE);

        tvBatchCount = new TextView(this);
        tvBatchCount.setTextColor(pal.purpleBarText);
        tvBatchCount.setTextSize(12.5f);
        tvBatchCount.setTypeface(null, Typeface.BOLD);
        tvBatchCount.setPadding(dp4, dp4, dp8, dp4);
        tvBatchCount.setOnClickListener(v -> clearAllSelection());
        tvBatchCount.setOnLongClickListener(v -> {
            openSelectionHelpers();
            return true;
        });
        batchBar.addView(tvBatchCount);

        HorizontalScrollView batchBtnsScroll = new HorizontalScrollView(this);
        batchBtnsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout batchBtns = new LinearLayout(this);
        batchBtns.setOrientation(LinearLayout.HORIZONTAL);
        batchBtns.addView(makeBatchBtn("Stop", () -> runBatchOp("Force stop", e -> repo.forceStop(e), false)));
        batchBtns.addView(makeBatchBtn("Cache", () -> runBatchOp("Clear cache", e -> repo.clearCache(e), true)));
        batchBtns.addView(makeBatchBtn("En/Dis", this::openBatchEnableDialog));
        batchBtns.addView(makeBatchBtn("Susp", this::openBatchSuspendDialog));
        batchBtns.addView(makeBatchBtn("Hide", this::openBatchHideDialog));
        batchBtns.addView(makeBatchBtn("Columns...", this::openBatchColumnPicker));
        batchBtnsScroll.addView(batchBtns);
        batchBar.addView(batchBtnsScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rootLayout.addView(batchBar);
        setContentView(rootLayout);
    }

    private TextView makeToolbarBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(pal.onSurface);
        tv.setGravity(Gravity.CENTER);
        int ph = ThemePalette.dp(this, 8);
        tv.setPadding(ph, 0, ph, 0);
        tv.setBackground(ThemePalette.pill(pal.surfaceHigh, 0, 0, ThemePalette.dp(this, 10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ThemePalette.dp(this, 34));
        lp.leftMargin = ThemePalette.dp(this, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeChip() {
        TextView tv = new TextView(this);
        tv.setTextSize(11.5f);
        tv.setGravity(Gravity.CENTER);
        int ph = ThemePalette.dp(this, 9);
        int pv = ThemePalette.dp(this, 4);
        tv.setPadding(ph, pv, ph, pv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = ThemePalette.dp(this, 5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeBatchBtn(String text, Runnable action) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(pal.purpleBarText);
        int ph = ThemePalette.dp(this, 9);
        int pv = ThemePalette.dp(this, 5);
        tv.setPadding(ph, pv, ph, pv);
        tv.setBackground(ThemePalette.pill(0x33FFFFFF, 0, 0, ThemePalette.dp(this, 10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = ThemePalette.dp(this, 5);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> action.run());
        return tv;
    }

    // --- WIDTH HANDLING (down to 38dp Icon-Only!) ---

    private int getMinAppColWidthPx() {
        return ThemePalette.dp(this, showIcons ? 38 : 48);
    }

    private boolean isIconOnlyNarrow() {
        return showIcons && appColWidthPx <= ThemePalette.dp(this, 46);
    }

    private void setupHeaderResizeHandle(View handle) {
        final float[] startRawX = new float[1];
        final int[] startWidth = new int[1];
        final boolean[] dragged = new boolean[1];
        final int touchSlop = ThemePalette.dp(this, 5);

        handle.setOnTouchListener((v, ev) -> {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int minW = getMinAppColWidthPx();
            int maxW = (int) (screenW * 0.72f);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startRawX[0] = ev.getRawX();
                    startWidth[0] = appColWidthPx;
                    dragged[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - startRawX[0];
                    if (Math.abs(dx) > touchSlop) dragged[0] = true;
                    if (dragged[0]) {
                        int nw = Math.max(minW, Math.min(maxW, startWidth[0] + (int) dx));
                        if (nw != appColWidthPx) {
                            boolean wasIconOnly = isIconOnlyNarrow();
                            widthMode = WIDTH_CUSTOM;
                            customWidthPx = nw;
                            appColWidthPx = nw;
                            applyAppColWidthToViews();
                            if (wasIconOnly != isIconOnlyNarrow()) {
                                updateHeaderIndicators();
                                adapter.notifyDataSetChanged();
                            }
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragged[0]) {
                        savePrefs();
                        adapter.notifyDataSetChanged();
                    } else {
                        // Tap on | cycles Fit -> Wide -> Compact -> Icon
                        int nextMode = (widthMode >= WIDTH_CUSTOM) ? WIDTH_FIT : ((widthMode + 1) % 4);
                        if (nextMode == WIDTH_ICON && !showIcons) nextMode = WIDTH_FIT;
                        widthMode = nextMode;
                        recalcAppColWidth();
                        applyAppColWidthToViews();
                        updateHeaderIndicators();
                        adapter.notifyDataSetChanged();
                        savePrefs();
                        String[] wn = { "Fit", "Wide", "Compact", "Icon-only" };
                        Toast.makeText(this, "Width: " + wn[widthMode], Toast.LENGTH_SHORT).show();
                    }
                    return true;
            }
            return false;
        });
    }

    private void recalcAppColWidth() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int handleW = ThemePalette.dp(this, 1);
        int minW = getMinAppColWidthPx();
        int maxW = (int) (screenW * 0.72f);

        if (widthMode == WIDTH_CUSTOM && customWidthPx > 0) {
            appColWidthPx = Math.max(minW, Math.min(maxW, customWidthPx));
            return;
        }
        if (widthMode == WIDTH_ICON && showIcons) {
            appColWidthPx = ThemePalette.dp(this, 38);
            return;
        }
        if (widthMode == WIDTH_WIDE) {
            appColWidthPx = (int) (screenW * 0.56f);
            return;
        }
        if (widthMode == WIDTH_COMPACT) {
            appColWidthPx = Math.max(minW, (int) (screenW * 0.25f));
            return;
        }
        // WIDTH_FIT: fit up to first 5 active cols cleanly, give rest to App column
        int fitColsW = 0;
        int take = Math.min(activeCols.size(), 5);
        for (int i = 0; i < take; i++) {
            fitColsW += ThemePalette.dp(this, activeCols.get(i).widthDp);
        }
        int remaining = screenW - handleW - fitColsW;
        appColWidthPx = Math.max(ThemePalette.dp(this, 112), Math.min((int) (screenW * 0.52f), remaining));
    }

    private void applyAppColWidthToViews() {
        ViewGroup.LayoutParams hlp = appHeaderContainer.getLayoutParams();
        if (hlp != null) {
            hlp.width = appColWidthPx;
            appHeaderContainer.setLayoutParams(hlp);
        }
        boolean iconOnly = isIconOnlyNarrow();
        int hitW = iconOnly ? appColWidthPx : ThemePalette.dp(this, showIcons ? 36 : 22);
        int childCount = listView.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View row = listView.getChildAt(i);
            Object tag = row.getTag();
            if (tag instanceof RowHolder) {
                RowHolder rh = (RowHolder) tag;
                ViewGroup.LayoutParams lp = rh.leftContainer.getLayoutParams();
                if (lp != null && lp.width != appColWidthPx) {
                    lp.width = appColWidthPx;
                    rh.leftContainer.setLayoutParams(lp);
                }
                ViewGroup.LayoutParams hitLp = rh.iconHitbox.getLayoutParams();
                if (hitLp != null && hitLp.width != hitW) {
                    hitLp.width = hitW;
                    rh.iconHitbox.setLayoutParams(hitLp);
                }
                rh.textHitbox.setVisibility(iconOnly ? View.GONE : View.VISIBLE);
                rh.hScroll.syncNow();
                row.requestLayout();
            }
        }
    }

    private void onColumnsChanged() {
        colRowVersion++;
        recalcAppColWidth();
        applyAppColWidthToViews();
        rebuildHeaderColumns();
        scrollHub.reset();
        savePrefs();
        adapter.notifyDataSetChanged();
    }

    private void rebuildHeaderColumns() {
        headerColsContainer.removeAllViews();
        int headerH = ThemePalette.dp(this, 36);
        for (ColumnDef col : activeCols) {
            TextView tv = new TextView(this);
            tv.setTag(col);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(11.5f);
            tv.setTypeface(null, Typeface.BOLD);
            tv.setSingleLine(true);
            int w = ThemePalette.dp(this, col.widthDp);
            tv.setLayoutParams(new LinearLayout.LayoutParams(w, headerH));

            tv.setOnClickListener(v -> onSortKeyTapped(SORT_COLUMN, col, true));
            tv.setOnLongClickListener(v -> {
                int selCount = countSelected();
                if (selCount > 0 && col.isToggleable()) {
                    openBatchColumnToggleDialog(col, selCount);
                } else {
                    openColumnHeaderMenu(col);
                }
                return true;
            });

            headerColsContainer.addView(tv);
        }
        updateHeaderIndicators();
    }

    // --- MULTI-COLUMN HIERARCHICAL SORT STACK ---

    private void onSortKeyTapped(int type, ColumnDef col, boolean allowRemoveOnThirdTap) {
        if (!sortStack.isEmpty() && sortStack.get(0).sameKey(type, col)) {
            SortKey primary = sortStack.get(0);
            if (!allowRemoveOnThirdTap) {
                // App Name header toggles A->Z / Z->A cleanly
                primary.desc = !primary.desc;
            } else {
                // Right columns: 1st tap=High/ON first (desc=false), 2nd=Low/OFF first (desc=true), 3rd=remove
                if (!primary.desc) {
                    primary.desc = true;
                } else {
                    sortStack.remove(0);
                    if (sortStack.isEmpty()) {
                        sortStack.add(new SortKey(SORT_NAME, null, false));
                    }
                }
            }
        } else {
            // Remove existing occurrence if already secondary/tertiary, then push to Primary (#1)!
            for (int i = sortStack.size() - 1; i >= 0; i--) {
                if (sortStack.get(i).sameKey(type, col)) {
                    sortStack.remove(i);
                }
            }
            sortStack.add(0, new SortKey(type, col, false));
            while (sortStack.size() > MAX_SORT_LEVELS) {
                sortStack.remove(sortStack.size() - 1);
            }
        }
        applyFilterAndSort();
        updateHeaderIndicators();
    }

    private int findSortRank(int type, ColumnDef col) {
        for (int i = 0; i < sortStack.size(); i++) {
            if (sortStack.get(i).sameKey(type, col)) return i;
        }
        return -1;
    }

    private String formatRankArrow(int rank, boolean desc) {
        String arrow = desc ? "▴" : "▾";
        if (rank == 0) return arrow;
        return (rank + 1) + arrow;
    }

    private String formatSortChain() {
        if (sortStack.isEmpty()) return "Name asc";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sortStack.size(); i++) {
            if (i > 0) sb.append(" -> ");
            sb.append(i + 1).append(".").append(sortStack.get(i).describe());
        }
        return sb.toString();
    }

    private void updateHeaderIndicators() {
        boolean iconOnly = isIconOnlyNarrow();
        // Find highest-priority non-column sort key for App header display
        int appRank = -1;
        SortKey appKey = null;
        for (int i = 0; i < sortStack.size(); i++) {
            if (sortStack.get(i).type != SORT_COLUMN) {
                appRank = i;
                appKey = sortStack.get(i);
                break;
            }
        }

        String base = iconOnly ? "A" : ((displayMode == DISP_PKG_ONLY) ? "Pkg" : "App");
        if (appKey != null && !iconOnly) {
            String tag;
            switch (appKey.type) {
                case SORT_SELECTED: tag = " *"; break;
                case SORT_STATUS:   tag = " St"; break;
                case SORT_UPDATED:  tag = " Upd"; break;
                case SORT_SOURCE:   tag = " Src"; break;
                case SORT_NAME:
                default:            tag = " " + formatRankArrow(appRank, appKey.desc); break;
            }
            if (appKey.type != SORT_NAME && appRank > 0) tag += (appRank + 1);
            tvAppHeader.setText(base + tag);
            tvAppHeader.setTextColor(appRank == 0 ? pal.primary : pal.onSurface);
        } else {
            tvAppHeader.setText(base);
            tvAppHeader.setTextColor(appRank == 0 ? pal.primary : pal.onSurface);
        }

        for (int i = 0; i < headerColsContainer.getChildCount(); i++) {
            TextView tv = (TextView) headerColsContainer.getChildAt(i);
            ColumnDef col = (ColumnDef) tv.getTag();
            int rank = findSortRank(SORT_COLUMN, col);
            if (rank >= 0) {
                SortKey sk = sortStack.get(rank);
                tv.setText(col.symbol + formatRankArrow(rank, sk.desc));
                tv.setTextColor(rank == 0 ? pal.primary : pal.onSurfaceMuted);
            } else {
                tv.setText(col.symbol);
                tv.setTextColor(pal.onSurface);
            }
        }
    }

    private void updateFilterChipsUi() {
        int r = ThemePalette.dp(this, 12);

        String[] origLabels = { "Type:All", "User", "System" };
        styleChip(chipOrigin, origLabels[filterOrigin], filterOrigin != 0, false, r);

        String[] enLabels = { "State:All", "Enabled", "Disabled" };
        styleChip(chipEnabled, enLabels[filterEnabled], filterEnabled != 0, filterEnabled == 2, r);

        styleTriChip(chipSuspended, "Susp", filterSuspended, r);
        styleTriChip(chipHidden, "Hid", filterHidden, r);
        styleTriChip(chipArchived, "Arch", filterArchived, r);

        String srcText = filterSource.isEmpty() ? "Src:All" : ("Src:" + filterSource);
        styleChip(chipSource, srcText, !filterSource.isEmpty(), false, r);

        int sel = countSelected();
        if (sel > 0) {
            chipSelectedOnly.setVisibility(View.VISIBLE);
            chipSelectedOnly.setText("Sel:" + sel);
            chipSelectedOnly.setTextColor(filterSelectedOnly ? pal.purpleBarText : pal.purpleText);
            chipSelectedOnly.setBackground(ThemePalette.pill(
                filterSelectedOnly ? pal.purpleBarBg : pal.purpleRowBg, pal.purpleText, 1, r));
        } else {
            filterSelectedOnly = false;
            chipSelectedOnly.setVisibility(View.GONE);
        }
    }

    private void styleChip(TextView tv, String text, boolean active, boolean dangerTone, int radius) {
        tv.setText(text);
        if (!active) {
            tv.setTextColor(pal.onSurfaceMuted);
            tv.setBackground(ThemePalette.pill(pal.surfaceHigh, 0, 0, radius));
        } else if (dangerTone) {
            tv.setTextColor(pal.excludeText);
            tv.setBackground(ThemePalette.pill(pal.excludeBg, 0, 0, radius));
        } else {
            tv.setTextColor(pal.onPrimaryContainer);
            tv.setBackground(ThemePalette.pill(pal.primaryContainer, 0, 0, radius));
        }
    }

    private void styleTriChip(TextView tv, String name, int state, int radius) {
        if (state == 0) styleChip(tv, name, false, false, radius);
        else if (state == 1) styleChip(tv, "+" + name, true, false, radius);
        else styleChip(tv, "-" + name, true, true, radius);
    }

    // --- TRAFFIC PERIOD HELPERS ---

    private String getTrafficShortLabel() {
        switch (trafficMode) {
            case TRAFFIC_24H: return "24h";
            case TRAFFIC_7D:  return "7d";
            case TRAFFIC_30D: return "30d";
            case TRAFFIC_CYCLE:
            default:
                return billingCycleDay > 0 && billingCycleStartMs > 0
                    ? ("Cyc:" + billingCycleDay) : "Cyc";
        }
    }

    private long getTrafficStartMs() {
        long now = System.currentTimeMillis();
        switch (trafficMode) {
            case TRAFFIC_24H: return now - 24L * 3600L * 1000L;
            case TRAFFIC_7D:  return now - 7L * 24L * 3600L * 1000L;
            case TRAFFIC_30D: return now - 30L * 24L * 3600L * 1000L;
            case TRAFFIC_CYCLE:
            default:
                return billingCycleStartMs > 0
                    ? billingCycleStartMs
                    : AppRepository.fallbackMonthCycleStartMs();
        }
    }

    private String formatCycleRange() {
        long start = billingCycleStartMs > 0 ? billingCycleStartMs : AppRepository.fallbackMonthCycleStartMs();
        SimpleDateFormat fmt = new SimpleDateFormat("MMM d", Locale.US);
        return fmt.format(new Date(start)) + " - Now";
    }

    // --- DECOUPLED 3-STAGE PROGRESSIVE LOADING ---

    private void beginStage() {
        pendingStages.incrementAndGet();
        progressBar.setVisibility(View.VISIBLE);
    }

    private void endStage() {
        if (pendingStages.decrementAndGet() <= 0) {
            pendingStages.set(0);
            progressBar.setVisibility(View.GONE);
        }
    }

    private void startProgressiveLoad() {
        final int gen = loadGen.incrementAndGet();
        pendingStages.set(0);
        final Set<String> prevSelected = new LinkedHashSet<>();
        for (AppEntry e : allApps) {
            if (e.selected) prevSelected.add(e.packageName);
        }

        // Stage 1: Instant local PackageManager skeleton (~120ms) -> renders full list immediately!
        beginStage();
        ioPool.execute(() -> {
            AppRepository.SkeletonResult skel = repo.loadQuickSkeleton();
            mainHandler.post(() -> {
                if (loadGen.get() != gen) return;
                stage1Ms = skel.loadMs;
                allApps.clear();
                appsByPkg.clear();
                for (AppEntry e : skel.apps) {
                    if (prevSelected.contains(e.packageName)) e.selected = true;
                    allApps.add(e);
                    appsByPkg.put(e.packageName, e);
                }
                updateFilterChipsUi();
                updateBatchBarUi();
                applyFilterAndSort();
                endStage();

                // Kick off Stage 2 (Root Bridge) & Stage 3B (Storage Sizes) decoupled!
                startStage2Root(gen, skel.launchablePkgs, skel.extraSettingsPkgs, prevSelected);
            });
        });
    }

    private void startStage2Root(final int gen, final Set<String> launchablePkgs,
                                 final Set<String> extraSettingsPkgs, final Set<String> prevSelected) {
        beginStage();
        rootExec.execute(() -> {
            AppRepository.RootSnapshotResult snap = repo.loadRootSnapshot();

            // Build any hidden/archived entries missing from local PM on worker thread
            final List<AppEntry> addedFromRoot = new ArrayList<>();
            if (snap.rootOk) {
                for (AppRepository.RootPkgData d : snap.pkgMap.values()) {
                    if (!appsByPkg.containsKey(d.packageName)) {
                        AppEntry extra = repo.createEntryFromRoot(d, launchablePkgs, extraSettingsPkgs);
                        if (prevSelected.contains(extra.packageName)) extra.selected = true;
                        addedFromRoot.add(extra);
                    }
                }
            }

            mainHandler.post(() -> {
                if (loadGen.get() != gen) return;
                stage2Ms = snap.loadMs;
                lastRootOk = snap.rootOk;
                lastRootErr = snap.rootError;
                activeAdvMask = snap.activeAdvMask;

                if (snap.cycleStartMs > 0) {
                    billingCycleStartMs = snap.cycleStartMs;
                    billingCycleEndMs = snap.cycleEndMs;
                    billingCycleDay = snap.cycleDay;
                    btnTrafficRange.setText(getTrafficShortLabel());
                }

                if (!snap.rootOk) {
                    rootBanner.setVisibility(View.VISIBLE);
                    tvRootBanner.setText("Root unavailable (read-only mode): " + snap.rootError);
                } else {
                    rootBanner.setVisibility(View.GONE);
                    for (AppEntry e : allApps) {
                        AppRepository.RootPkgData d = snap.pkgMap.get(e.packageName);
                        if (d != null) AppRepository.applyRootData(e, d);
                    }
                    for (AppEntry extra : addedFromRoot) {
                        if (!appsByPkg.containsKey(extra.packageName)) {
                            allApps.add(extra);
                            appsByPkg.put(extra.packageName, extra);
                        }
                    }
                    for (AppEntry e : allApps) {
                        Double mah = snap.batMahByUid.get(e.uid);
                        if (mah != null && mah > 0) {
                            e.batteryMah = mah;
                            e.batteryPct = snap.totalBatteryMah > 0
                                ? (float) (mah * 100.0 / snap.totalBatteryMah) : 0f;
                        } else {
                            e.batteryMah = 0.0;
                            e.batteryPct = 0f;
                        }
                    }
                }

                updateFilterChipsUi();
                applyFilterAndSort();
                endStage();

                // Now launch Stage 3A (Traffic from exact Billing Cycle) & Stage 3B (Storage sizes) in parallel!
                List<String> allPkgNames = new ArrayList<>(allApps.size());
                for (AppEntry e : allApps) allPkgNames.add(e.packageName);
                startStage3Traffic(gen);
                startStage3Storage(gen, allPkgNames);
            });
        });
    }

    private void reloadTrafficOnly() {
        final int gen = loadGen.get();
        for (AppEntry e : allApps) e.trafficLoaded = false;
        adapter.notifyDataSetChanged();
        startStage3Traffic(gen);
    }

    private void startStage3Traffic(final int gen) {
        beginStage();
        final long startMs = getTrafficStartMs();
        final long endMs = System.currentTimeMillis();
        ioPool.execute(() -> {
            AppRepository.TrafficResult tr = repo.loadTrafficStats(startMs, endMs);
            mainHandler.post(() -> {
                if (loadGen.get() != gen) return;
                stage3NetMs = tr.loadMs;
                for (AppEntry e : allApps) {
                    Long wb = tr.wifiByUid.get(e.uid);
                    Long mb = tr.mobileByUid.get(e.uid);
                    e.wifiBytes = wb != null ? wb : 0L;
                    e.mobileBytes = mb != null ? mb : 0L;
                    e.trafficLoaded = true;
                }
                applyFilterAndSort();
                endStage();
            });
        });
    }

    private void startStage3Storage(final int gen, final List<String> pkgNames) {
        beginStage();
        ioPool.execute(() -> {
            AppRepository.StorageResult sr = repo.loadStorageSizes(pkgNames);
            mainHandler.post(() -> {
                if (loadGen.get() != gen) return;
                stage3SzMs = sr.loadMs;
                for (AppEntry e : allApps) {
                    AppRepository.StorageSize sz = sr.byPkg.get(e.packageName);
                    if (sz != null) {
                        e.sizeTotalBytes = sz.total;
                        e.sizeAppBytes = sz.app;
                        e.sizeDataBytes = sz.data;
                        e.sizeCacheBytes = sz.cache;
                    }
                    e.storageLoaded = true;
                }
                applyFilterAndSort();
                endStage();
            });
        });
    }

    // --- FILTERING & MULTI-COLUMN SORTING ---

    private void applyFilterAndSort() {
        visibleApps.clear();
        for (AppEntry e : allApps) {
            if (filterOrigin == 1 && e.isSystem) continue;
            if (filterOrigin == 2 && !e.isSystem) continue;

            if (filterEnabled == 1 && !e.isEnabled) continue;
            if (filterEnabled == 2 && e.isEnabled) continue;

            if (filterSuspended == 1 && !e.isSuspended) continue;
            if (filterSuspended == 2 && e.isSuspended) continue;

            if (filterHidden == 1 && !e.isHidden) continue;
            if (filterHidden == 2 && e.isHidden) continue;

            if (filterArchived == 1 && !e.isArchived) continue;
            if (filterArchived == 2 && e.isArchived) continue;

            if (!filterSource.isEmpty() && !filterSource.equals(e.installerLabel)) continue;
            if (filterSelectedOnly && !e.selected) continue;

            if (!searchQuery.isEmpty()) {
                String lbl = e.label != null ? e.label.toLowerCase(Locale.ROOT) : "";
                String pkg = e.packageName != null ? e.packageName.toLowerCase(Locale.ROOT) : "";
                if (!lbl.contains(searchQuery) && !pkg.contains(searchQuery)) continue;
            }

            visibleApps.add(e);
        }

        Collections.sort(visibleApps, buildMultiLevelComparator());
        tvCount.setText(visibleApps.size() + "/" + allApps.size());
        adapter.notifyDataSetChanged();
    }

    private Comparator<AppEntry> buildMultiLevelComparator() {
        return (a, b) -> {
            for (SortKey sk : sortStack) {
                int cmp = compareBySortKey(a, b, sk);
                if (cmp != 0) return cmp;
            }
            return compareByName(a, b);
        };
    }

    private int compareBySortKey(AppEntry a, AppEntry b, SortKey sk) {
        int cmp;
        switch (sk.type) {
            case SORT_SELECTED:
                cmp = Boolean.compare(b.selected, a.selected);
                break;
            case SORT_STATUS:
                cmp = Integer.compare(b.getStatusRank(), a.getStatusRank());
                break;
            case SORT_UPDATED:
                cmp = Long.compare(b.lastUpdateTime, a.lastUpdateTime);
                break;
            case SORT_SOURCE:
                cmp = safeStr(a.installerLabel).compareToIgnoreCase(safeStr(b.installerLabel));
                break;
            case SORT_COLUMN:
                cmp = sk.col != null ? compareByColumn(a, b, sk.col) : 0;
                break;
            case SORT_NAME:
            default:
                cmp = compareByName(a, b);
                break;
        }
        return sk.desc ? -cmp : cmp;
    }

    private int compareByName(AppEntry a, AppEntry b) {
        String sa = displayMode == DISP_PKG_ONLY ? safeStr(a.packageName) : safeStr(a.label);
        String sb = displayMode == DISP_PKG_ONLY ? safeStr(b.packageName) : safeStr(b.label);
        int c = sa.compareToIgnoreCase(sb);
        return c != 0 ? c : safeStr(a.packageName).compareToIgnoreCase(safeStr(b.packageName));
    }

    private int compareByColumn(AppEntry a, AppEntry b, ColumnDef col) {
        switch (col) {
            case NOTIF:     return Boolean.compare(b.notifEnabled, a.notifEnabled);
            case NET_ALL:   return Boolean.compare(b.isNetAllAllowed(), a.isNetAllAllowed());
            case NET_WIFI:  return Boolean.compare(b.isNetWifiAllowed(), a.isNetWifiAllowed());
            case NET_CELL:  return Boolean.compare(b.isNetCellAllowed(), a.isNetCellAllowed());
            case NET_VPN:   return Boolean.compare(b.isNetVpnAllowed(), a.isNetVpnAllowed());
            case NET_BG:    return Boolean.compare(b.isNetBgAllowed(), a.isNetBgAllowed());
            case NET_UNR:   return Boolean.compare(b.isNetUnrestricted(), a.isNetUnrestricted());
            case BAT_MODE:  return Integer.compare(b.batteryMode, a.batteryMode);
            case UNUSED:    return Boolean.compare(b.manageIfUnused, a.manageIfUnused);
            case STAT_WIFI: return Long.compare(b.wifiBytes, a.wifiBytes);
            case STAT_MOB:  return Long.compare(b.mobileBytes, a.mobileBytes);
            case STAT_BAT:  return Double.compare(b.batteryMah, a.batteryMah);
            case SZ_TOTAL:  return Long.compare(b.sizeTotalBytes, a.sizeTotalBytes);
            case SZ_APP:    return Long.compare(b.sizeAppBytes, a.sizeAppBytes);
            case SZ_DATA:   return Long.compare(b.sizeDataBytes, a.sizeDataBytes);
            case SZ_CACHE:  return Long.compare(b.sizeCacheBytes, a.sizeCacheBytes);
            default:
                if (col.kind == ColumnDef.Kind.ADV) {
                    int ra = !a.isAdvDeclared(col.advIndex) ? 0 : (a.isAdvGranted(col.advIndex) ? 2 : 1);
                    int rb = !b.isAdvDeclared(col.advIndex) ? 0 : (b.isAdvGranted(col.advIndex) ? 2 : 1);
                    return Integer.compare(rb, ra);
                }
                return 0;
        }
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }

    // --- MENUS & DIALOGS ---

    private void openColumnPicker() {
        ColumnPickerDialog.show(this, pal, activeCols, allApps, activeAdvMask, orderedSelected -> {
            activeCols.clear();
            activeCols.addAll(orderedSelected);
            onColumnsChanged();
        });
    }

    private void openSourceFilterDialog() {
        Set<String> sources = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (AppEntry e : allApps) {
            if (e.installerLabel != null && !e.installerLabel.isEmpty()) {
                sources.add(e.installerLabel);
            }
        }
        List<String> items = new ArrayList<>();
        items.add("All sources");
        items.addAll(sources);
        new AlertDialog.Builder(this)
            .setTitle("Filter by Installer Source")
            .setItems(items.toArray(new String[0]), (d, which) -> {
                filterSource = (which == 0) ? "" : items.get(which);
                updateFilterChipsUi();
                applyFilterAndSort();
            }).show();
    }

    private void openAppHeaderMenu() {
        String[] items = {
            "Sort: Reset to Name A-Z",
            "Sort +: Selected (purple) first",
            "Sort +: Status (Disabled/Susp/Hid)",
            "Sort +: Recently updated",
            "Sort +: Installer source",
            "Display: Name / Pkg / Ver / Source...",
            "App icons: " + (showIcons ? "Shown (tap to hide)" : "Hidden (tap to show)"),
            "Width: Fit screen",
            "Width: Wide",
            "Width: Compact",
            "Width: Icon-only (38dp)",
            "Select: All visible",
            "Select: Invert visible",
            "Select: Clear all"
        };
        new AlertDialog.Builder(this)
            .setTitle("App Column (" + formatSortChain() + ")")
            .setItems(items, (d, which) -> {
                switch (which) {
                    case 0:
                        sortStack.clear();
                        sortStack.add(new SortKey(SORT_NAME, null, false));
                        applyFilterAndSort();
                        updateHeaderIndicators();
                        break;
                    case 1: onSortKeyTapped(SORT_SELECTED, null, true); break;
                    case 2: onSortKeyTapped(SORT_STATUS, null, true); break;
                    case 3: onSortKeyTapped(SORT_UPDATED, null, true); break;
                    case 4: onSortKeyTapped(SORT_SOURCE, null, true); break;
                    case 5: openDisplayModeDialog(); break;
                    case 6:
                        showIcons = !showIcons;
                        if (!showIcons && widthMode == WIDTH_ICON) widthMode = WIDTH_FIT;
                        recalcAppColWidth();
                        applyAppColWidthToViews();
                        updateHeaderIndicators();
                        savePrefs();
                        adapter.notifyDataSetChanged();
                        break;
                    case 7: setWidthPreset(WIDTH_FIT); break;
                    case 8: setWidthPreset(WIDTH_WIDE); break;
                    case 9: setWidthPreset(WIDTH_COMPACT); break;
                    case 10:
                        if (!showIcons) showIcons = true;
                        setWidthPreset(WIDTH_ICON);
                        break;
                    case 11: selectVisible(true); break;
                    case 12: invertVisibleSelection(); break;
                    case 13: clearAllSelection(); break;
                }
            }).show();
    }

    private void setWidthPreset(int mode) {
        widthMode = mode;
        recalcAppColWidth();
        applyAppColWidthToViews();
        updateHeaderIndicators();
        adapter.notifyDataSetChanged();
        savePrefs();
    }

    private void openDisplayModeDialog() {
        String[] modes = {
            "Name only (hide package)",
            "Name + Package name",
            "Name + Version",
            "Name + Installer source",
            "Package name only"
        };
        new AlertDialog.Builder(this)
            .setTitle("App Column Display")
            .setSingleChoiceItems(modes, displayMode, (d, which) -> {
                displayMode = which;
                savePrefs();
                updateHeaderIndicators();
                adapter.notifyDataSetChanged();
                d.dismiss();
            }).show();
    }

    private void openColumnHeaderMenu(ColumnDef col) {
        String[] opts = {
            "Columns & Order...",
            "Hide column [" + col.symbol + "]",
            "Preset: Core",
            "Preset: Network (LOS)",
            "Preset: Storage",
            "Preset: All + Advanced"
        };
        new AlertDialog.Builder(this)
            .setTitle("[" + col.symbol + "] " + col.title)
            .setItems(opts, (d, which) -> {
                if (which == 0) {
                    openColumnPicker();
                } else if (which == 1) {
                    if (activeCols.size() > 1) {
                        activeCols.remove(col);
                        onColumnsChanged();
                    }
                } else if (which == 2) {
                    activeCols.clear();
                    activeCols.addAll(ColumnDef.presetCore());
                    onColumnsChanged();
                } else if (which == 3) {
                    activeCols.clear();
                    activeCols.addAll(ColumnDef.presetNetwork());
                    onColumnsChanged();
                } else if (which == 4) {
                    activeCols.clear();
                    activeCols.addAll(ColumnDef.presetStorage());
                    onColumnsChanged();
                } else if (which == 5) {
                    activeCols.clear();
                    activeCols.addAll(ColumnDef.presetAll(activeAdvMask));
                    onColumnsChanged();
                }
            }).show();
    }

    private void openQuickRowMenu(AppEntry e) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (e.hasLaunchIntent && e.isEnabled && !e.isHidden && !e.isSuspended) {
            labels.add("Run " + e.label);
            actions.add(() -> SettingsNavigator.launchApp(this, e.packageName));
        }
        labels.add("Force stop");
        actions.add(() -> runRootOp("Force stop", () -> {
            try { repo.forceStop(e); } catch (Exception ex) { throw new RuntimeException(ex); }
        }, () -> Toast.makeText(this, "Stopped " + e.label, Toast.LENGTH_SHORT).show()));
        labels.add("Clear cache");
        actions.add(() -> runRootOp("Clear cache", () -> {
            try { repo.clearCache(e); } catch (Exception ex) { throw new RuntimeException(ex); }
        }, () -> {
            applyFilterAndSort();
            Toast.makeText(this, "Cleared cache: " + e.label, Toast.LENGTH_SHORT).show();
        }));
        labels.add("Open App Info");
        actions.add(() -> {
            pendingJumpPkg = e.packageName;
            SettingsNavigator.openAppInfo(this, e.packageName);
        });
        labels.add("Open Permissions (Root)");
        actions.add(() -> {
            pendingJumpPkg = e.packageName;
            SettingsNavigator.openPermissions(this, e.packageName, repo.getRoot(), rootExec);
        });
        if (e.hasStoreJump()) {
            labels.add("Open in " + e.installerLabel);
            actions.add(() -> {
                pendingJumpPkg = e.packageName;
                SettingsNavigator.openStorePage(this, e);
            });
        }
        labels.add(e.selected ? "Unselect (purple)" : "Select (purple)");
        actions.add(() -> toggleSelection(e));

        new AlertDialog.Builder(this)
            .setTitle(e.label)
            .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
            .show();
    }

    private void openSingleAppSheet(AppEntry e) {
        AppActionDialog.show(this, pal, repo, e, getTrafficShortLabel(), rootExec, new AppActionDialog.ActionHost() {
            @Override
            public void runRootOp(String label, Runnable op, Runnable onSuccess) {
                MainActivity.this.runRootOp(label, op, onSuccess);
            }
            @Override
            public void onAppRemoved(AppEntry entry) {
                allApps.remove(entry);
                appsByPkg.remove(entry.packageName);
                updateFilterChipsUi();
                updateBatchBarUi();
                applyFilterAndSort();
            }
            @Override
            public void onAppChanged(AppEntry entry) {
                applyFilterAndSort();
            }
            @Override
            public void onExternalJump(String pkg) {
                pendingJumpPkg = pkg;
            }
        });
    }

    private void refreshSingleAppOnReturn(final String pkg) {
        final AppEntry target = appsByPkg.get(pkg);
        if (target == null) return;
        rootExec.execute(() -> {
            AppRepository.SingleRefreshResult res = repo.refreshSingleApp(pkg);
            mainHandler.post(() -> {
                lastSingleSyncMs = res.elapsedMs;
                if (!res.ok) return;
                if (res.removed) {
                    allApps.remove(target);
                    appsByPkg.remove(pkg);
                    updateFilterChipsUi();
                    updateBatchBarUi();
                    applyFilterAndSort();
                    Toast.makeText(this, "Removed: " + target.label, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (res.rootData != null) {
                    int oldNet = target.netPolicy;
                    AppRepository.applyRootData(target, res.rootData);
                    activeAdvMask |= target.advDeclaredMask;
                    if (target.netPolicy != oldNet) {
                        for (AppEntry other : allApps) {
                            if (other.uid == target.uid) {
                                other.netPolicy = target.netPolicy;
                            }
                        }
                    }
                }
                if (res.storage != null) {
                    target.sizeTotalBytes = res.storage.total;
                    target.sizeAppBytes = res.storage.app;
                    target.sizeDataBytes = res.storage.data;
                    target.sizeCacheBytes = res.storage.cache;
                    target.storageLoaded = true;
                }
                updateFilterChipsUi();
                applyFilterAndSort();
            });
        });
    }

    // --- SELECTION & BATCH OPERATIONS ---

    private int countSelected() {
        int c = 0;
        for (AppEntry e : allApps) if (e.selected) c++;
        return c;
    }

    private List<AppEntry> getSelectedApps() {
        List<AppEntry> list = new ArrayList<>();
        for (AppEntry e : allApps) if (e.selected) list.add(e);
        return list;
    }

    private void toggleSelection(AppEntry e) {
        e.selected = !e.selected;
        updateFilterChipsUi();
        updateBatchBarUi();
        if (filterSelectedOnly) applyFilterAndSort();
        else adapter.notifyDataSetChanged();
    }

    private void selectVisible(boolean select) {
        for (AppEntry e : visibleApps) e.selected = select;
        updateFilterChipsUi();
        updateBatchBarUi();
        adapter.notifyDataSetChanged();
    }

    private void invertVisibleSelection() {
        for (AppEntry e : visibleApps) e.selected = !e.selected;
        updateFilterChipsUi();
        updateBatchBarUi();
        adapter.notifyDataSetChanged();
    }

    private void clearAllSelection() {
        for (AppEntry e : allApps) e.selected = false;
        filterSelectedOnly = false;
        updateFilterChipsUi();
        updateBatchBarUi();
        applyFilterAndSort();
    }

    private void updateBatchBarUi() {
        int sel = countSelected();
        if (sel > 0) {
            batchBar.setVisibility(View.VISIBLE);
            tvBatchCount.setText("Sel " + sel + " ×");
        } else {
            batchBar.setVisibility(View.GONE);
        }
    }

    private void openSelectionHelpers() {
        String[] opts = { "Select all visible (" + visibleApps.size() + ")", "Invert visible", "Clear all" };
        new AlertDialog.Builder(this)
            .setTitle("Batch Selection")
            .setItems(opts, (d, which) -> {
                if (which == 0) selectVisible(true);
                else if (which == 1) invertVisibleSelection();
                else clearAllSelection();
            }).show();
    }

    private void openBatchColumnPicker() {
        List<ColumnDef> toggleCols = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (ColumnDef c : ColumnDef.values()) {
            if (c.isToggleable()) {
                toggleCols.add(c);
                names.add("[" + c.symbol + "] " + c.title);
            }
        }
        int sel = countSelected();
        new AlertDialog.Builder(this)
            .setTitle("Batch Toggle Column (" + sel + " selected)")
            .setItems(names.toArray(new String[0]), (d, which) ->
                openBatchColumnToggleDialog(toggleCols.get(which), sel))
            .show();
    }

    private void openBatchColumnToggleDialog(ColumnDef col, int selCount) {
        if (col == ColumnDef.BAT_MODE) {
            String[] opts = { "Set all: Restricted (×)", "Set all: Optimized (○)", "Set all: Unrestricted (●)" };
            new AlertDialog.Builder(this)
                .setTitle("Batch [" + col.symbol + "] (" + selCount + " apps)")
                .setItems(opts, (d, which) ->
                    runBatchOp("Battery mode", e -> repo.applyColumnChange(e, col, which), true))
                .show();
        } else {
            String[] opts = { "Set all ON (✓)", "Set all OFF (×)", "Invert each" };
            new AlertDialog.Builder(this)
                .setTitle("Batch [" + col.symbol + "] " + col.title + " (" + selCount + ")")
                .setItems(opts, (d, which) -> {
                    Integer target = (which == 0) ? 1 : (which == 1 ? 0 : null);
                    runBatchOp("Batch " + col.symbol, e -> {
                        repo.applyColumnChange(e, col, target);
                        syncUidNetPolicyIfNeeded(e, col);
                    }, true);
                }).show();
        }
    }

    private void openBatchEnableDialog() {
        String[] opts = { "Disable all selected", "Enable all selected" };
        new AlertDialog.Builder(this)
            .setTitle("Batch Enable / Disable")
            .setItems(opts, (d, which) ->
                runBatchOp(which == 0 ? "Disable" : "Enable", e -> repo.setEnabled(e, which == 1), true))
            .show();
    }

    private void openBatchSuspendDialog() {
        String[] opts = { "Suspend all selected", "Unsuspend all selected" };
        new AlertDialog.Builder(this)
            .setTitle("Batch Suspend")
            .setItems(opts, (d, which) ->
                runBatchOp(which == 0 ? "Suspend" : "Unsuspend", e -> repo.setSuspended(e, which == 0), true))
            .show();
    }

    private void openBatchHideDialog() {
        String[] opts = { "Hide all selected", "Unhide all selected" };
        new AlertDialog.Builder(this)
            .setTitle("Batch Hide")
            .setItems(opts, (d, which) ->
                runBatchOp(which == 0 ? "Hide" : "Unhide", e -> repo.setHidden(e, which == 0), true))
            .show();
    }

    private interface AppOp {
        void run(AppEntry e) throws Exception;
    }

    private void runBatchOp(String label, AppOp op, boolean refreshList) {
        List<AppEntry> targets = getSelectedApps();
        if (targets.isEmpty()) return;
        beginStage();
        rootExec.execute(() -> {
            int ok = 0, fail = 0;
            for (AppEntry e : targets) {
                try {
                    op.run(e);
                    ok++;
                } catch (Throwable ignored) {
                    fail++;
                }
            }
            final int fOk = ok, fFail = fail;
            mainHandler.post(() -> {
                endStage();
                Toast.makeText(this, label + ": " + fOk + " ok" + (fFail > 0 ? (", " + fFail + " failed") : ""),
                    Toast.LENGTH_SHORT).show();
                if (refreshList) applyFilterAndSort();
                else adapter.notifyDataSetChanged();
            });
        });
    }

    private void runRootOp(String label, Runnable op, Runnable onSuccess) {
        beginStage();
        rootExec.execute(() -> {
            try {
                op.run();
                mainHandler.post(() -> {
                    endStage();
                    if (onSuccess != null) onSuccess.run();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    endStage();
                    String msg = t.getCause() != null ? t.getCause().getMessage() : t.getMessage();
                    Toast.makeText(this, label + " failed: " + msg, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void syncUidNetPolicyIfNeeded(AppEntry changed, ColumnDef col) {
        if (col == ColumnDef.NET_ALL || col == ColumnDef.NET_WIFI || col == ColumnDef.NET_CELL
                || col == ColumnDef.NET_VPN || col == ColumnDef.NET_BG || col == ColumnDef.NET_UNR) {
            for (AppEntry other : allApps) {
                if (other.uid == changed.uid) {
                    other.netPolicy = changed.netPolicy;
                }
            }
        }
    }

    // --- TABLE ADAPTER ---

    private static class RowHolder {
        LinearLayout rowRoot;
        LinearLayout leftContainer;
        LinearLayout iconHitbox;
        ImageView iconView;
        TextView dotSelectView;
        LinearLayout textHitbox;
        TextView tvTitle;
        TextView tvSub;
        SyncHorizontalScrollView hScroll;
        LinearLayout cellsRow;
        TextView[] cellViews;
        int builtColVersion;
    }

    private class AppTableAdapter extends BaseAdapter {

        @Override public int getCount() { return visibleApps.size(); }
        @Override public AppEntry getItem(int position) { return visibleApps.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder h;
            if (convertView == null || ((RowHolder) convertView.getTag()).builtColVersion != colRowVersion) {
                h = createRow();
                convertView = h.rowRoot;
                convertView.setTag(h);
            } else {
                h = (RowHolder) convertView.getTag();
            }

            AppEntry e = visibleApps.get(position);
            bindRow(h, e);
            return convertView;
        }

        private RowHolder createRow() {
            RowHolder h = new RowHolder();
            h.builtColVersion = colRowVersion;

            int dp4 = ThemePalette.dp(MainActivity.this, 4);
            int dp6 = ThemePalette.dp(MainActivity.this, 6);
            int iconSize = ThemePalette.dp(MainActivity.this, 24);
            int iconZoneW = ThemePalette.dp(MainActivity.this, 36);

            LinearLayout outer = new LinearLayout(MainActivity.this);
            outer.setOrientation(LinearLayout.VERTICAL);

            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            // Pinned Left Container: [Icon / Dot Select Zone] + [Text Zone]
            LinearLayout left = new LinearLayout(MainActivity.this);
            left.setOrientation(LinearLayout.HORIZONTAL);
            left.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout iconWrap = new LinearLayout(MainActivity.this);
            iconWrap.setGravity(Gravity.CENTER);
            ImageView iv = new ImageView(MainActivity.this);
            iconWrap.addView(iv, new LinearLayout.LayoutParams(iconSize, iconSize));

            // Compact monochrome selection dot shown when App Icons are hidden
            TextView dot = new TextView(MainActivity.this);
            dot.setGravity(Gravity.CENTER);
            dot.setTextSize(13f);
            dot.setVisibility(View.GONE);
            iconWrap.addView(dot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            left.addView(iconWrap, new LinearLayout.LayoutParams(iconZoneW, ViewGroup.LayoutParams.MATCH_PARENT));

            LinearLayout textWrap = new LinearLayout(MainActivity.this);
            textWrap.setOrientation(LinearLayout.VERTICAL);
            textWrap.setGravity(Gravity.CENTER_VERTICAL);
            textWrap.setPadding(dp4 / 2, dp4, dp6, dp4);

            TextView tvTitle = new TextView(MainActivity.this);
            tvTitle.setTextSize(13f);
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            textWrap.addView(tvTitle);

            TextView tvSub = new TextView(MainActivity.this);
            tvSub.setTextSize(10.5f);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            textWrap.addView(tvSub);

            left.addView(textWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            row.addView(left, new LinearLayout.LayoutParams(appColWidthPx, ViewGroup.LayoutParams.MATCH_PARENT));

            // 1dp vertical separator aligned with header divider
            View vDiv = new View(MainActivity.this);
            vDiv.setBackgroundColor(pal.divider);
            row.addView(vDiv, new LinearLayout.LayoutParams(ThemePalette.dp(MainActivity.this, 1), ViewGroup.LayoutParams.MATCH_PARENT));

            // Right Synchronized Scrollable Cells
            SyncHorizontalScrollView hScroll = new SyncHorizontalScrollView(MainActivity.this);
            hScroll.attachHub(scrollHub);
            LinearLayout cellsRow = new LinearLayout(MainActivity.this);
            cellsRow.setOrientation(LinearLayout.HORIZONTAL);
            cellsRow.setGravity(Gravity.CENTER_VERTICAL);

            int colCount = activeCols.size();
            TextView[] cellViews = new TextView[colCount];
            for (int i = 0; i < colCount; i++) {
                ColumnDef col = activeCols.get(i);
                TextView cell = new TextView(MainActivity.this);
                cell.setGravity(Gravity.CENTER);
                cell.setSingleLine(true);
                int w = ThemePalette.dp(MainActivity.this, col.widthDp);
                cellsRow.addView(cell, new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT));
                cellViews[i] = cell;
            }
            hScroll.addView(cellsRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            row.addView(hScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

            outer.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ThemePalette.dp(MainActivity.this, 48)));

            View hDiv = new View(MainActivity.this);
            hDiv.setBackgroundColor(pal.divider);
            outer.addView(hDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

            h.rowRoot = outer;
            h.leftContainer = left;
            h.iconHitbox = iconWrap;
            h.iconView = iv;
            h.dotSelectView = dot;
            h.textHitbox = textWrap;
            h.tvTitle = tvTitle;
            h.tvSub = tvSub;
            h.hScroll = hScroll;
            h.cellsRow = cellsRow;
            h.cellViews = cellViews;
            return h;
        }

        private void bindRow(RowHolder h, AppEntry e) {
            boolean iconOnly = isIconOnlyNarrow();
            boolean twoLine = !iconOnly && (displayMode == DISP_NAME_PKG
                || displayMode == DISP_NAME_VER || displayMode == DISP_NAME_SRC);
            int rowH = ThemePalette.dp(MainActivity.this, twoLine ? 50 : 40);
            View innerRow = h.rowRoot.getChildAt(0);
            ViewGroup.LayoutParams innerLp = innerRow.getLayoutParams();
            if (innerLp.height != rowH) {
                innerLp.height = rowH;
                innerRow.setLayoutParams(innerLp);
            }
            ViewGroup.LayoutParams leftLp = h.leftContainer.getLayoutParams();
            if (leftLp.width != appColWidthPx) {
                leftLp.width = appColWidthPx;
                h.leftContainer.setLayoutParams(leftLp);
            }

            // Show Icons vs Hide Icons (slim 22dp monochrome selection dot)
            int hitW = iconOnly ? appColWidthPx : ThemePalette.dp(MainActivity.this, showIcons ? 36 : 22);
            ViewGroup.LayoutParams hitLp = h.iconHitbox.getLayoutParams();
            if (hitLp.width != hitW) {
                hitLp.width = hitW;
                h.iconHitbox.setLayoutParams(hitLp);
            }
            h.textHitbox.setVisibility(iconOnly ? View.GONE : View.VISIBLE);

            boolean dimmed = !e.isEnabled || e.isHidden || e.isSuspended || e.isArchived;

            if (showIcons) {
                h.iconView.setVisibility(View.VISIBLE);
                h.dotSelectView.setVisibility(View.GONE);
                h.iconView.setImageDrawable(repo.getIcon(e.packageName));
                h.iconView.setAlpha(dimmed ? 0.45f : 1f);
            } else {
                h.iconView.setVisibility(View.GONE);
                h.dotSelectView.setVisibility(View.VISIBLE);
                h.dotSelectView.setText(e.selected ? "●" : "○");
                h.dotSelectView.setTextColor(e.selected ? pal.purpleText : pal.symFaint);
            }

            // Selection highlight (Purple)
            if (e.selected) {
                innerRow.setBackgroundColor(pal.purpleRowBg);
                if (showIcons) {
                    h.iconHitbox.setBackground(ThemePalette.pill(
                        ThemePalette.withAlpha(pal.purpleText, 55), pal.purpleText, 2,
                        ThemePalette.dp(MainActivity.this, 8)));
                } else {
                    h.iconHitbox.setBackground(null);
                }
            } else {
                innerRow.setBackgroundColor(Color.TRANSPARENT);
                h.iconHitbox.setBackground(null);
            }

            if (!iconOnly) {
                String tags = e.getStatusTags();
                String mainText = (displayMode == DISP_PKG_ONLY) ? e.packageName : e.label;
                if (!tags.isEmpty()) mainText = tags + " " + mainText;
                h.tvTitle.setText(mainText);
                if (e.selected) {
                    h.tvTitle.setTextColor(pal.purpleText);
                    h.tvTitle.setTypeface(null, Typeface.BOLD);
                } else if (dimmed) {
                    h.tvTitle.setTextColor(pal.onSurfaceMuted);
                    h.tvTitle.setTypeface(null, Typeface.ITALIC);
                } else {
                    h.tvTitle.setTextColor(pal.onSurface);
                    h.tvTitle.setTypeface(null, Typeface.NORMAL);
                }

                if (twoLine) {
                    h.tvSub.setVisibility(View.VISIBLE);
                    String sub;
                    if (displayMode == DISP_NAME_PKG) sub = e.packageName;
                    else if (displayMode == DISP_NAME_VER) sub = "v" + (e.versionName.isEmpty() ? "-" : e.versionName);
                    else sub = e.installerLabel;
                    h.tvSub.setText(sub);
                    h.tvSub.setTextColor(e.selected ? pal.purpleText : pal.onSurfaceMuted);
                } else {
                    h.tvSub.setVisibility(View.GONE);
                }
            }

            // Icon/Dot tap = instant Purple Multi-Select (NO tedious long-press!)
            h.iconHitbox.setOnClickListener(v -> toggleSelection(e));
            h.iconHitbox.setOnLongClickListener(v -> {
                if (isIconOnlyNarrow()) {
                    openSingleAppSheet(e);
                } else {
                    openSelectionHelpers();
                }
                return true;
            });

            // Text tap = Single-App Detail Sheet; Long-press = Quick Actions
            h.textHitbox.setOnClickListener(v -> openSingleAppSheet(e));
            h.textHitbox.setOnLongClickListener(v -> {
                openQuickRowMenu(e);
                return true;
            });

            // Bind right scrollable data cells (all strictly monochrome!)
            int count = Math.min(activeCols.size(), h.cellViews.length);
            for (int i = 0; i < count; i++) {
                ColumnDef col = activeCols.get(i);
                TextView cell = h.cellViews[i];
                renderCell(cell, e, col);

                cell.setOnClickListener(v -> onCellTap(e, col));
                cell.setOnLongClickListener(v -> {
                    pendingJumpPkg = e.packageName;
                    SettingsNavigator.openForColumn(MainActivity.this, e, col, repo.getRoot(), rootExec);
                    return true;
                });
            }

            h.hScroll.syncNow();
        }

        private void renderCell(TextView cell, AppEntry e, ColumnDef col) {
            // Progressive loading placeholder while decoupled stage hasn't completed yet
            if (col.kind == ColumnDef.Kind.STAT_NET && !e.trafficLoaded) {
                setPendingCell(cell);
                return;
            }
            if (col.kind == ColumnDef.Kind.STAT_SZ && !e.storageLoaded) {
                setPendingCell(cell);
                return;
            }
            if ((col.isToggleable() || col.kind == ColumnDef.Kind.STAT_BAT) && !e.rootDataLoaded) {
                setPendingCell(cell);
                return;
            }

            switch (col) {
                case NOTIF:     setMonoBool(cell, e.notifEnabled); break;
                case NET_ALL:   setMonoBool(cell, e.isNetAllAllowed()); break;
                case NET_WIFI:  setMonoBool(cell, e.isNetWifiAllowed()); break;
                case NET_CELL:  setMonoBool(cell, e.isNetCellAllowed()); break;
                case NET_VPN:   setMonoBool(cell, e.isNetVpnAllowed()); break;
                case NET_BG:    setMonoBool(cell, e.isNetBgAllowed()); break;
                case NET_UNR:   setMonoBool(cell, e.isNetUnrestricted()); break;
                case UNUSED:    setMonoBool(cell, e.manageIfUnused); break;
                case BAT_MODE:
                    cell.setTextSize(14.5f);
                    if (e.batteryMode == AppEntry.BG_RESTRICTED) {
                        cell.setText("×");
                        cell.setTypeface(null, Typeface.NORMAL);
                        cell.setTextColor(pal.symMuted);
                    } else if (e.batteryMode == AppEntry.BG_UNRESTRICTED) {
                        cell.setText("●");
                        cell.setTypeface(null, Typeface.BOLD);
                        cell.setTextColor(pal.symStrong);
                    } else {
                        cell.setText("○");
                        cell.setTypeface(null, Typeface.NORMAL);
                        cell.setTextColor(pal.symStrong);
                    }
                    break;
                case STAT_WIFI: setStatCell(cell, AppRepository.formatBytesShort(e.wifiBytes), e.wifiBytes > 0); break;
                case STAT_MOB:  setStatCell(cell, AppRepository.formatBytesShort(e.mobileBytes), e.mobileBytes > 0); break;
                case STAT_BAT:  setStatCell(cell, AppRepository.formatBatteryShort(e.batteryPct, e.batteryMah), e.batteryMah >= 0.1); break;
                case SZ_TOTAL:  setStatCell(cell, AppRepository.formatBytesShort(e.sizeTotalBytes), e.sizeTotalBytes > 0); break;
                case SZ_APP:    setStatCell(cell, AppRepository.formatBytesShort(e.sizeAppBytes), e.sizeAppBytes > 0); break;
                case SZ_DATA:   setStatCell(cell, AppRepository.formatBytesShort(e.sizeDataBytes), e.sizeDataBytes > 0); break;
                case SZ_CACHE:  setStatCell(cell, AppRepository.formatBytesShort(e.sizeCacheBytes), e.sizeCacheBytes > 0); break;
                default:
                    if (col.kind == ColumnDef.Kind.ADV) {
                        if (!e.isAdvDeclared(col.advIndex)) {
                            cell.setText("·");
                            cell.setTextSize(14f);
                            cell.setTypeface(null, Typeface.NORMAL);
                            cell.setTextColor(pal.symFaint);
                        } else {
                            setMonoBool(cell, e.isAdvGranted(col.advIndex));
                        }
                    }
                    break;
            }
        }

        private void setPendingCell(TextView cell) {
            cell.setText("…");
            cell.setTextSize(12f);
            cell.setTypeface(null, Typeface.NORMAL);
            cell.setTextColor(pal.symFaint);
        }

        private void setMonoBool(TextView cell, boolean on) {
            cell.setTextSize(15f);
            if (on) {
                cell.setText("✓");
                cell.setTypeface(null, Typeface.BOLD);
                cell.setTextColor(pal.symStrong);
            } else {
                cell.setText("×");
                cell.setTypeface(null, Typeface.NORMAL);
                cell.setTextColor(pal.symMuted);
            }
        }

        private void setStatCell(TextView cell, String text, boolean nonZero) {
            cell.setTextSize(11f);
            cell.setTypeface(null, Typeface.NORMAL);
            cell.setText(text);
            cell.setTextColor(nonZero ? pal.onSurface : pal.symFaint);
        }
    }

    private void onCellTap(AppEntry e, ColumnDef col) {
        if (col.isStat()) {
            String msg;
            if (col.kind == ColumnDef.Kind.STAT_SZ) {
                msg = String.format(Locale.US, "%s Storage\nTotal: %s | App: %s | Data: %s | Cache: %s",
                    e.label,
                    AppRepository.formatBytesShort(e.sizeTotalBytes),
                    AppRepository.formatBytesShort(e.sizeAppBytes),
                    AppRepository.formatBytesShort(e.sizeDataBytes),
                    AppRepository.formatBytesShort(e.sizeCacheBytes));
            } else {
                msg = String.format(Locale.US, "%s (%s)\nWi-Fi: %s | Mobile: %s | Bat: %s (%.1f mAh)",
                    e.label, getTrafficShortLabel(),
                    AppRepository.formatBytesShort(e.wifiBytes),
                    AppRepository.formatBytesShort(e.mobileBytes),
                    AppRepository.formatBatteryShort(e.batteryPct, e.batteryMah),
                    e.batteryMah);
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            return;
        }
        if (col.kind == ColumnDef.Kind.ADV && !e.isAdvDeclared(col.advIndex)) {
            return;
        }
        if (!lastRootOk) {
            Toast.makeText(this, "Root required to toggle (long-press to open Settings)", Toast.LENGTH_SHORT).show();
            return;
        }

        rootExec.execute(() -> {
            try {
                repo.applyColumnChange(e, col, null);
                syncUidNetPolicyIfNeeded(e, col);
                mainHandler.post(() -> adapter.notifyDataSetChanged());
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this,
                    "Toggle failed: " + t.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }
}
