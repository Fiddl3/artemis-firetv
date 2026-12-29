package com.limelight;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;

import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.limelight.computers.ComputerManagerListener;
import com.limelight.computers.ComputerManagerService;
import com.limelight.grid.AppGridAdapter;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.StreamSettings;
import com.limelight.profiles.ProfilesManager;
import com.limelight.ui.AdapterFragment;
import com.limelight.ui.AdapterFragmentCallbacks;
import com.limelight.ui.AmbientAuroraView;
import com.limelight.utils.AppUpdater;
import com.limelight.utils.CacheHelper;
import com.limelight.utils.CoverColorExtractor;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.SpinnerDialog;
import com.limelight.utils.UiHelper;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ContextMenu.ContextMenuInfo;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.AdapterView.OnItemClickListener;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.AdapterView.AdapterContextMenuInfo;

import java.util.ArrayList;
import java.util.HashMap;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import org.xmlpull.v1.XmlPullParserException;

public class AppView extends AppCompatActivity implements AdapterFragmentCallbacks {
    private AppGridAdapter appGridAdapter;
    private String uuidString;
    private ShortcutHelper shortcutHelper;

    private ComputerDetails computer;
    private ComputerManagerService.ApplistPoller poller;
    private SpinnerDialog blockingLoadSpinner;
    private String lastRawApplist;
    private int lastRunningAppId;
    private boolean suspendGridUpdates;
    private boolean inForeground;
    private boolean showHiddenApps;
    private HashSet<Integer> hiddenAppIds = new HashSet<>();

    private PreferenceConfiguration prefConfig;
    private static final String VIEW_MODE_PREF = "firetv_view_mode";

    private ImageView ambientBackdrop;
    private AmbientAuroraView ambientAurora;
    private ObjectAnimator backdropAnimator;
    private View runningHeroPanel;
    private ImageView runningHeroPoster;
    private TextView runningHeroPosterFallback;
    private TextView runningHeroTitle;
    private TextView runningHeroSpec;
    private View carouselContainer;
    private HorizontalScrollView carouselScroll;
    private LinearLayout carouselRow;
    private View carouselAccentBar;
    private TextView carouselGameTitle;
    private TextView carouselActionPrimary;
    private TextView carouselSpecBadge;
    private TextView carouselIndexBadge;
    private View gridContainer;
    private View gridAccentBar;
    private TextView focusedGameTitle;
    private TextView focusedSpecBadge;
    private TextView libraryCount;
    private ImageButton viewModeButton;
    private TextView updateButton;
    private TextView profilesButton;
    private AbsListView appListView;
    private AppUpdater.ReleaseInfo availableUpdate;
    private boolean carouselMode = true;
    private int selectedCarouselIndex;
    private int focusedAppId;
    private int runningHeroAppId;
    private int currentAccentColor = CoverColorExtractor.DEFAULT_ACCENT;
    private final ArrayList<Integer> carouselAppIds = new ArrayList<>();
    private final HashMap<Integer, Integer> accentCache = new HashMap<>();
    private final HashMap<Integer, Bitmap> backdropCache = new HashMap<>();
    private final Handler showcaseHandler = new Handler(Looper.getMainLooper());

    private final static int START_OR_RESUME_ID = 1;
    private final static int QUIT_ID = 2;
    private final static int START_WITH_QUIT = 4;
    private final static int VIEW_DETAILS_ID = 5;
    private final static int CREATE_SHORTCUT_ID = 6;
    private final static int EXPORT_LAUNCHER_FILE_ID = 7;
    private final static int HIDE_APP_ID = 8;
    private final static int START_WITH_VDISPLAY = 20;
    private final static int START_WITH_QUIT_VDISPLAY = 21;

    public final static String HIDDEN_APPS_PREF_FILENAME = "HiddenApps";

    public final static String NAME_EXTRA = "Name";
    public final static String UUID_EXTRA = "UUID";
    public final static String NEW_PAIR_EXTRA = "NewPair";
    public final static String SHOW_HIDDEN_APPS_EXTRA = "ShowHiddenApps";

    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    ((ComputerManagerService.ComputerManagerBinder)binder);

            // Wait in a separate thread to avoid stalling the UI
            new Thread() {
                @Override
                public void run() {
                    // Wait for the binder to be ready
                    localBinder.waitForReady();

                    // Get the computer object
                    computer = localBinder.getComputer(uuidString);
                    if (computer == null) {
                        finish();
                        return;
                    }

                    // Add a launcher shortcut for this PC (forced, since this is user interaction)
                    shortcutHelper.createAppViewShortcut(computer, true, getIntent().getBooleanExtra(NEW_PAIR_EXTRA, false));
                    shortcutHelper.reportComputerShortcutUsed(computer);

                    try {
                        appGridAdapter = new AppGridAdapter(AppView.this,
                                PreferenceConfiguration.readPreferences(AppView.this),
                                computer, localBinder.getUniqueId(),
                                showHiddenApps);
                    } catch (Exception e) {
                        e.printStackTrace();
                        finish();
                        return;
                    }

                    appGridAdapter.updateHiddenApps(hiddenAppIds, true);

                    // Now make the binder visible. We must do this after appGridAdapter
                    // is set to prevent us from reaching updateUiWithServerinfo() and
                    // touching the appGridAdapter prior to initialization.
                    managerBinder = localBinder;

                    // Load the app grid with cached data (if possible).
                    // This must be done _before_ startComputerUpdates()
                    // so the initial serverinfo response can update the running
                    // icon.
                    populateAppGridWithCache();

                    // Start updates
                    startComputerUpdates();

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isChangingConfigurations()) {
                                return;
                            }

                            // Despite my best efforts to catch all conditions that could
                            // cause the activity to be destroyed when we try to commit
                            // I haven't been able to, so we have this try-catch block.
                            try {
                                getFragmentManager().beginTransaction()
                                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                                        .commitAllowingStateLoss();
                            } catch (IllegalStateException e) {
                                e.printStackTrace();
                            }
                        }
                    });
                }
            }.start();
        }

        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        this.prefConfig = PreferenceConfiguration.readPreferences(this);

        // If appGridAdapter is initialized, let it know about the configuration change.
        // If not, it will pick it up when it initializes.
        if (appGridAdapter != null) {
            // Update the app grid adapter to create grid items with the correct layout
            appGridAdapter.updateLayoutWithPreferences(this, this.prefConfig);

            try {
                // Reinflate the app grid itself to pick up the layout change
                getFragmentManager().beginTransaction()
                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                        .commitAllowingStateLoss();
            } catch (IllegalStateException e) {
                e.printStackTrace();
            }
        }
    }

    private void startComputerUpdates() {
        // Don't start polling if we're not bound or in the foreground
        if (managerBinder == null || !inForeground) {
            return;
        }

        managerBinder.startPolling(new ComputerManagerListener() {
            @Override
            public void notifyComputerUpdated(final ComputerDetails details) {
                // Do nothing if updates are suspended
                if (suspendGridUpdates) {
                    return;
                }

                // Don't care about other computers
                if (!details.uuid.equalsIgnoreCase(uuidString)) {
                    return;
                }

                if (details.state == ComputerDetails.State.OFFLINE) {
                    // The PC is unreachable now
                    AppView.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            // Display a toast to the user and quit the activity
                            Toast.makeText(AppView.this, R.string.lost_connection, Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });

                    return;
                }

                // Close immediately if the PC is no longer paired
                if (details.state == ComputerDetails.State.ONLINE && details.pairState != PairingManager.PairState.PAIRED) {
                    AppView.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            // Disable shortcuts referencing this PC for now
                            shortcutHelper.disableComputerShortcut(details,
                                    getResources().getString(R.string.scut_not_paired));

                            // Display a toast to the user and quit the activity
                            Toast.makeText(AppView.this, R.string.scut_not_paired, Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });

                    return;
                }

                // App list is the same or empty
                if (details.rawAppList == null || details.rawAppList.equals(lastRawApplist)) {

                    // Let's check if the running app ID changed
                    if (details.runningGameId != lastRunningAppId) {
                        // Update the currently running game using the app ID
                        lastRunningAppId = details.runningGameId;
                        updateUiWithServerinfo(details);
                    }

                    return;
                }

                lastRunningAppId = details.runningGameId;
                lastRawApplist = details.rawAppList;

                try {
                    updateUiWithAppList(NvHTTP.getAppListByReader(new StringReader(details.rawAppList)));
                    updateUiWithServerinfo(details);

                    if (blockingLoadSpinner != null) {
                        blockingLoadSpinner.dismiss();
                        blockingLoadSpinner = null;
                    }
                } catch (XmlPullParserException | IOException e) {
                    e.printStackTrace();
                }
            }
        });

        if (poller == null) {
            poller = managerBinder.createAppListPoller(computer);
        }
        poller.start();
    }

    private void stopComputerUpdates() {
        if (poller != null) {
            poller.stop();
        }

        if (managerBinder != null) {
            managerBinder.stopPolling();
        }

        if (appGridAdapter != null) {
            appGridAdapter.cancelQueuedOperations();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Assume we're in the foreground when created to avoid a race
        // between binding to CMS and onResume()
        inForeground = true;

        shortcutHelper = new ShortcutHelper(this);

        UiHelper.setLocale(this);

        setContentView(R.layout.activity_app_view);

        // Allow floating expanded PiP overlays while browsing apps
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setShouldDockBigOverlays(false);
        }

        UiHelper.notifyNewRootView(this);
        View contentRoot = findViewById(android.R.id.content);
        if (contentRoot != null) {
            contentRoot.setPadding(0, 0, 0, 0);
        }

        ambientBackdrop = findViewById(R.id.ambientBackdrop);
        ambientAurora = findViewById(R.id.ambientAurora);
        runningHeroPanel = findViewById(R.id.runningHeroPanel);
        runningHeroPoster = findViewById(R.id.runningHeroPoster);
        runningHeroPosterFallback = findViewById(R.id.runningHeroPosterFallback);
        runningHeroTitle = findViewById(R.id.runningHeroTitle);
        runningHeroSpec = findViewById(R.id.runningHeroSpec);

        // API 21-30 ignores XML android:clipToOutline; apply ViewOutlineProvider programmatically
        float density = getResources().getDisplayMetrics().density;
        View appMark = findViewById(R.id.appMark);
        if (appMark != null) {
            appMark.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            appMark.setClipToOutline(true);
        }
        if (runningHeroPanel != null) {
            final float heroRadius = 14f * density;
            runningHeroPanel.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), heroRadius);
                }
            });
            runningHeroPanel.setClipToOutline(true);
        }
        if (runningHeroPoster != null && runningHeroPoster.getParent() instanceof View) {
            View posterFrame = (View) runningHeroPoster.getParent();
            final float posterRadius = 8f * density;
            posterFrame.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), posterRadius);
                }
            });
            posterFrame.setClipToOutline(true);
        }
        carouselContainer = findViewById(R.id.carouselContainer);
        carouselScroll = findViewById(R.id.carouselScroll);
        carouselRow = findViewById(R.id.carouselRow);
        carouselAccentBar = findViewById(R.id.carouselAccentBar);
        carouselGameTitle = findViewById(R.id.carouselGameTitle);
        carouselActionPrimary = findViewById(R.id.carouselActionPrimary);
        carouselSpecBadge = findViewById(R.id.carouselSpecBadge);
        carouselIndexBadge = findViewById(R.id.carouselIndexBadge);
        gridContainer = findViewById(R.id.gridContainer);
        gridAccentBar = findViewById(R.id.gridAccentBar);
        focusedGameTitle = findViewById(R.id.focusedGameTitle);
        focusedSpecBadge = findViewById(R.id.focusedSpecBadge);
        libraryCount = findViewById(R.id.libraryCount);
        viewModeButton = findViewById(R.id.viewModeButton);
        updateButton = findViewById(R.id.updateButton);
        profilesButton = findViewById(R.id.profilesButton);

        TextView appTitle = findViewById(R.id.appTitle);
        if (appTitle != null) {
            SpannableString brand = new SpannableString("ARTEMIS");
            brand.setSpan(new ForegroundColorSpan(0xFFE2E8F0), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            brand.setSpan(new ForegroundColorSpan(0xFF38BDF8), 4, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            appTitle.setText(brand);
        }

        carouselMode = !"grid".equals(
                PreferenceManager.getDefaultSharedPreferences(this).getString(VIEW_MODE_PREF, "carousel"));
        updateViewModeButton();
        viewModeButton.setOnClickListener(v -> toggleViewMode());
        findViewById(R.id.settingsButton).setOnClickListener(v -> startActivity(new Intent(this, StreamSettings.class)));
        profilesButton.setOnClickListener(v -> startActivity(new Intent(this, ProfilesActivity.class)));
        updateButton.setOnClickListener(v -> AppUpdater.showUpdateDialog(this, availableUpdate));

        AppUpdater.checkSilently(this, info -> {
            availableUpdate = info;
            if (updateButton != null) {
                updateButton.setVisibility(View.VISIBLE);
            }
        });

        showHiddenApps = getIntent().getBooleanExtra(SHOW_HIDDEN_APPS_EXTRA, false);
        uuidString = getIntent().getStringExtra(UUID_EXTRA);

        SharedPreferences hiddenAppsPrefs = getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE);
        for (String hiddenAppIdStr : hiddenAppsPrefs.getStringSet(uuidString, new HashSet<String>())) {
            hiddenAppIds.add(Integer.parseInt(hiddenAppIdStr));
        }

        String computerName = getIntent().getStringExtra(NAME_EXTRA);

        TextView label = findViewById(R.id.appListText);
        setTitle(computerName);
        label.setText(computerName);

        this.prefConfig = PreferenceConfiguration.readPreferences(this);

        // Bind to the computer manager service
        bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);
    }

    private void updateHiddenApps(boolean hideImmediately) {
        HashSet<String> hiddenAppIdStringSet = new HashSet<>();

        for (Integer hiddenAppId : hiddenAppIds) {
            hiddenAppIdStringSet.add(hiddenAppId.toString());
        }

        getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE)
                .edit()
                .putStringSet(uuidString, hiddenAppIdStringSet)
                .apply();

        appGridAdapter.updateHiddenApps(hiddenAppIds, hideImmediately);
    }

    private void populateAppGridWithCache() {
        try {
            // Try to load from cache
            lastRawApplist = CacheHelper.readInputStreamToString(CacheHelper.openCacheFileForInput(getCacheDir(), "applist", uuidString));
            List<NvApp> applist = NvHTTP.getAppListByReader(new StringReader(lastRawApplist));
            updateUiWithAppList(applist);
            LimeLog.info("Loaded applist from cache");
        } catch (IOException | XmlPullParserException e) {
            if (lastRawApplist != null) {
                LimeLog.warning("Saved applist corrupted: "+lastRawApplist);
                e.printStackTrace();
            }
            LimeLog.info("Loading applist from the network");
            // We'll need to load from the network
            loadAppsBlocking();
        }
    }

    private void loadAppsBlocking() {
        blockingLoadSpinner = SpinnerDialog.displayDialog(this, getResources().getString(R.string.applist_refresh_title),
                getResources().getString(R.string.applist_refresh_msg), true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopAmbientAnimations();
        for (Bitmap b : backdropCache.values()) {
            if (b != null && !b.isRecycled()) {
                b.recycle();
            }
        }
        backdropCache.clear();

        SpinnerDialog.closeDialogs(this);
        Dialog.closeDialogs();

        if (managerBinder != null) {
            unbindService(serviceConnection);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this);

        this.prefConfig = PreferenceConfiguration.readPreferences(this);
        inForeground = true;
        startComputerUpdates();
        startAmbientAnimations();
        updateShowcase();

        if (profilesButton != null) {
            String activeProfileName = ProfilesManager.getInstance().getActiveName();
            profilesButton.setText(activeProfileName == null || activeProfileName.isEmpty()
                    ? getString(R.string.main_profile) : activeProfileName);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();

        inForeground = false;
        stopComputerUpdates();
        stopAmbientAnimations();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopAmbientAnimations();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_BUTTON_START:
                case KeyEvent.KEYCODE_BUTTON_Y: {
                    View focus = getCurrentFocus();
                    if (focus != null && focus.getParent() == carouselRow && focus.getTag() instanceof AppObject) {
                        showCarouselAppMenu((AppObject) focus.getTag());
                        return true;
                    }
                    break;
                }
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void startAmbientAnimations() {
        if (ambientAurora != null) {
            ambientAurora.startAmbient();
        }
        if (ambientBackdrop == null || (backdropAnimator != null && backdropAnimator.isRunning())) {
            return;
        }
        float scale = Settings.Global.getFloat(
                getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        if (scale <= 0f) {
            return;
        }
        backdropAnimator = ObjectAnimator.ofPropertyValuesHolder(
                ambientBackdrop,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.10f, 1.16f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.10f, 1.16f));
        backdropAnimator.setDuration(18000);
        backdropAnimator.setRepeatCount(ValueAnimator.INFINITE);
        backdropAnimator.setRepeatMode(ValueAnimator.REVERSE);
        backdropAnimator.start();
    }

    private void stopAmbientAnimations() {
        showcaseHandler.removeCallbacksAndMessages(null);
        if (ambientAurora != null) {
            ambientAurora.stopAmbient();
        }
        if (backdropAnimator != null) {
            backdropAnimator.cancel();
            backdropAnimator = null;
        }
    }

    private void updateViewModeButton() {
        if (viewModeButton == null) {
            return;
        }
        viewModeButton.setImageResource(carouselMode ? R.drawable.ic_view_grid : R.drawable.ic_view_carousel);
        viewModeButton.setContentDescription(getString(
                carouselMode ? R.string.main_switch_to_grid : R.string.main_switch_to_carousel));
    }

    private void toggleViewMode() {
        carouselMode = !carouselMode;
        PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putString(VIEW_MODE_PREF, carouselMode ? "carousel" : "grid").apply();
        updateViewModeButton();
        if (appGridAdapter == null || appGridAdapter.getCount() == 0) {
            return;
        }
        if (carouselMode) {
            if (appListView != null) {
                selectedCarouselIndex = Math.max(0, Math.min(appGridAdapter.getCount() - 1, appListView.getSelectedItemPosition()));
            }
            gridContainer.setVisibility(View.GONE);
            carouselContainer.setVisibility(View.VISIBLE);
            syncCarouselViews();
            updateShowcase();
            focusCarouselAt(selectedCarouselIndex);
        }
        else {
            carouselContainer.setVisibility(View.GONE);
            gridContainer.setVisibility(View.VISIBLE);
            if (appListView != null) {
                appListView.setSelection(Math.max(0, Math.min(appGridAdapter.getCount() - 1, selectedCarouselIndex)));
                appListView.requestFocus();
            }
            updateShowcase();
        }
    }

    private void focusCarouselAt(int index) {
        if (carouselRow == null || carouselRow.getChildCount() == 0) {
            return;
        }
        int clamped = Math.max(0, Math.min(carouselRow.getChildCount() - 1, index));
        View child = carouselRow.getChildAt(clamped);
        child.requestFocus();
        scrollCarouselToCenter(child);
    }

    private void scrollCarouselToCenter(View child) {
        if (carouselScroll == null || child == null) {
            return;
        }
        carouselScroll.post(() -> {
            int targetX = child.getLeft() - (carouselScroll.getWidth() - child.getWidth()) / 2;
            carouselScroll.smoothScrollTo(Math.max(0, targetX), 0);
        });
    }

    private void syncCarouselViews() {
        if (carouselRow == null || appGridAdapter == null) {
            return;
        }
        int count = appGridAdapter.getCount();
        boolean same = count == carouselAppIds.size();
        if (same) {
            for (int i = 0; i < count; i++) {
                AppObject obj = (AppObject) appGridAdapter.getItem(i);
                if (obj.app.getAppId() != carouselAppIds.get(i)) {
                    same = false;
                    break;
                }
            }
        }
        if (same) {
            for (int i = 0; i < count; i++) {
                View child = carouselRow.getChildAt(i);
                AppObject obj = (AppObject) appGridAdapter.getItem(i);
                child.setTag(obj);
                child.setTag(R.id.tileCard, obj.isHidden);
                View badge = child.findViewById(R.id.runningBadge);
                if (badge != null) {
                    badge.setVisibility(obj.isRunning ? View.VISIBLE : View.GONE);
                }
            }
            return;
        }

        boolean hadFocus = getCurrentFocus() != null && getCurrentFocus().getParent() == carouselRow;
        carouselRow.removeAllViews();
        carouselAppIds.clear();
        LayoutInflater inflater = LayoutInflater.from(this);
        float density = getResources().getDisplayMetrics().density;
        int tileW = Math.round(150 * density);
        int tileH = Math.round(210 * density);
        int gap = Math.round(12 * density);

        for (int i = 0; i < count; i++) {
            final int index = i;
            final AppObject entry = (AppObject) appGridAdapter.getItem(i);
            carouselAppIds.add(entry.app.getAppId());

            View tile = inflater.inflate(R.layout.app_console_tile, carouselRow, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tileW, tileH);
            lp.setMarginEnd(gap);
            tile.setLayoutParams(lp);
            tile.setFocusable(true);
            tile.setClickable(true);
            tile.setTag(entry);

            boolean isSelected = (i == Math.min(selectedCarouselIndex, Math.max(0, count - 1)));
            appGridAdapter.bindConsoleTile(tile, entry, isSelected, currentAccentColor, true);

            tile.setOnClickListener(v -> onCarouselAppClick(entry));
            tile.setOnLongClickListener(v -> {
                showCarouselAppMenu(entry);
                return true;
            });
            tile.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    selectedCarouselIndex = index;
                    for (int j = 0; j < carouselRow.getChildCount(); j++) {
                        AppGridAdapter.setTileSelected(carouselRow.getChildAt(j), j == index, true, currentAccentColor, true);
                    }
                    scrollCarouselToCenter(v);
                    updateShowcase();
                }
                else {
                    AppGridAdapter.setTileSelected(v, false, true, currentAccentColor, true);
                }
            });
            carouselRow.addView(tile);
        }

        if (count > 0 && (hadFocus || (carouselMode && getCurrentFocus() == null))) {
            carouselRow.post(() -> focusCarouselAt(Math.min(selectedCarouselIndex, count - 1)));
        }
    }

    private void onCarouselAppClick(AppObject app) {
        if (computer == null || managerBinder == null) {
            return;
        }
        if (lastRunningAppId != 0) {
            if (prefConfig.resumeWithoutConfirm && lastRunningAppId == app.app.getAppId()) {
                ServerHelper.doStart(this, app.app, computer, managerBinder, prefConfig.useVirtualDisplay);
            }
            else {
                showCarouselAppMenu(app);
            }
        }
        else {
            if (prefConfig.useVirtualDisplay && !(computer.vDisplaySupported && computer.vDisplayDriverReady)) {
                UiHelper.displayVdisplayConfirmationDialog(this, computer,
                        () -> ServerHelper.doStart(this, app.app, computer, managerBinder, true), null);
            }
            else {
                ServerHelper.doStart(this, app.app, computer, managerBinder, prefConfig.useVirtualDisplay);
            }
        }
    }

    private void showCarouselAppMenu(AppObject selectedApp) {
        if (computer == null || managerBinder == null || selectedApp == null) {
            return;
        }
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        boolean thisRunning = lastRunningAppId == selectedApp.app.getAppId();

        if (lastRunningAppId == 0) {
            labels.add(getString(R.string.action_launch));
            actions.add(() -> ServerHelper.doStart(this, selectedApp.app, computer, managerBinder, prefConfig.useVirtualDisplay));
            labels.add(getString(prefConfig.useVirtualDisplay
                    ? R.string.applist_menu_start_primarydisplay : R.string.applist_menu_start_vdisplay));
            actions.add(() -> ServerHelper.doStart(this, selectedApp.app, computer, managerBinder, !prefConfig.useVirtualDisplay));
        }
        else if (thisRunning) {
            labels.add(getString(R.string.applist_menu_resume));
            actions.add(() -> ServerHelper.doStart(this, selectedApp.app, computer, managerBinder, prefConfig.useVirtualDisplay));
            labels.add(getString(R.string.applist_menu_quit));
            actions.add(() -> UiHelper.displayQuitConfirmationDialog(this, () -> {
                suspendGridUpdates = true;
                ServerHelper.doQuit(this, computer, selectedApp.app, managerBinder, () -> {
                    suspendGridUpdates = false;
                    if (poller != null) {
                        poller.pollNow();
                    }
                });
            }, null));
        }
        else {
            labels.add(getString(R.string.applist_menu_quit_and_start));
            actions.add(() -> UiHelper.displayQuitConfirmationDialog(this,
                    () -> ServerHelper.doStart(this, selectedApp.app, computer, managerBinder, prefConfig.useVirtualDisplay), null));
        }

        if (!thisRunning || selectedApp.isHidden) {
            labels.add(getString(R.string.applist_menu_hide_app));
            actions.add(() -> {
                if (selectedApp.isHidden) {
                    hiddenAppIds.remove(selectedApp.app.getAppId());
                }
                else {
                    hiddenAppIds.add(selectedApp.app.getAppId());
                }
                updateHiddenApps(false);
                syncCarouselViews();
            });
        }

        labels.add(getString(R.string.applist_menu_details));
        actions.add(() -> Dialog.displayDialog(this, getString(R.string.title_details), selectedApp.app.toString(), false));

        new AlertDialog.Builder(this)
                .setTitle(selectedApp.app.getAppName())
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    private String formatStreamSpec() {
        if (prefConfig == null) {
            return "";
        }
        String res = (prefConfig.width >= 3840) ? "4K"
                : (prefConfig.width >= 2560) ? "1440p"
                : (prefConfig.height > 0 ? prefConfig.height + "p" : "Auto");
        int fpsInt = Math.round(prefConfig.fps);
        String spec = res + " \u00B7 " + (fpsInt > 0 ? fpsInt : 60) + " FPS";
        if (prefConfig.enableHdr) {
            spec += " \u00B7 HDR";
        }
        return spec;
    }

    private void applyAccentColor(int color) {
        currentAccentColor = color;
        if (ambientAurora != null) {
            ambientAurora.setAccentColor(color);
        }
        if (carouselAccentBar != null && carouselAccentBar.getBackground() != null) {
            carouselAccentBar.getBackground().mutate().setTint(color);
        }
        if (gridAccentBar != null && gridAccentBar.getBackground() != null) {
            gridAccentBar.getBackground().mutate().setTint(color);
        }
        if (carouselMode && carouselRow != null && selectedCarouselIndex >= 0 && selectedCarouselIndex < carouselRow.getChildCount()) {
            View child = carouselRow.getChildAt(selectedCarouselIndex);
            AppGridAdapter.setTileSelected(child, child.hasFocus() || carouselRow.hasFocus(), false, color, true);
        }
    }

    private void updateAccentForEntry(AppObject entry, int retriesLeft) {
        showcaseHandler.removeCallbacksAndMessages(null);
        if (entry == null || appGridAdapter == null) {
            applyAccentColor(CoverColorExtractor.DEFAULT_ACCENT);
            return;
        }
        final int appId = entry.app.getAppId();
        Integer cachedAccent = accentCache.get(appId);
        Bitmap cachedBackdrop = backdropCache.get(appId);
        if (cachedAccent != null && cachedBackdrop != null && !cachedBackdrop.isRecycled()) {
            applyAccentColor(cachedAccent);
            crossFadeBackdrop(cachedBackdrop);
            return;
        }
        Bitmap bmp = appGridAdapter.getCachedPosterBitmap(entry.app);
        if (bmp != null) {
            int color = cachedAccent != null ? cachedAccent : CoverColorExtractor.extractAccent(bmp);
            accentCache.put(appId, color);
            applyAccentColor(color);
            Bitmap ambient = CoverColorExtractor.createAmbientBackdrop(bmp);
            if (ambient != null) {
                backdropCache.put(appId, ambient);
                crossFadeBackdrop(ambient);
            }
        }
        else {
            applyAccentColor(cachedAccent != null ? cachedAccent : CoverColorExtractor.DEFAULT_ACCENT);
            if (retriesLeft > 0) {
                showcaseHandler.postDelayed(() -> {
                    if (!isFinishing() && !isDestroyed() && focusedAppId == appId) {
                        updateAccentForEntry(entry, retriesLeft - 1);
                    }
                }, 350);
            }
        }
    }

    private void crossFadeBackdrop(Bitmap ambient) {
        if (ambientBackdrop == null || ambient == null || ambient.isRecycled()) {
            return;
        }
        ambientBackdrop.animate().cancel();
        ambientBackdrop.setAlpha(0.25f);
        ambientBackdrop.setImageBitmap(ambient);
        ambientBackdrop.animate().alpha(0.72f).setDuration(280).start();
    }

    private void updateShowcase() {
        if (appGridAdapter == null || appGridAdapter.getCount() == 0) {
            if (runningHeroPanel != null) {
                runningHeroPanel.setVisibility(View.GONE);
            }
            if (carouselContainer != null) {
                carouselContainer.setVisibility(View.GONE);
            }
            if (gridContainer != null) {
                gridContainer.setVisibility(View.GONE);
            }
            return;
        }

        String spec = formatStreamSpec();
        int count = appGridAdapter.getCount();

        AppObject runningObj = null;
        if (lastRunningAppId != 0) {
            for (int i = 0; i < count; i++) {
                AppObject obj = (AppObject) appGridAdapter.getItem(i);
                if (obj.app.getAppId() == lastRunningAppId) {
                    runningObj = obj;
                    break;
                }
            }
        }
        if (runningObj != null && runningHeroPanel != null) {
            runningHeroPanel.setVisibility(View.VISIBLE);
            runningHeroTitle.setText(runningObj.app.getAppName());
            runningHeroSpec.setText(spec);
            if (runningHeroAppId != runningObj.app.getAppId()) {
                runningHeroAppId = runningObj.app.getAppId();
                appGridAdapter.loadPosterInto(runningObj.app, runningHeroPoster, runningHeroPosterFallback);
            }
        }
        else if (runningHeroPanel != null) {
            runningHeroAppId = 0;
            runningHeroPanel.setVisibility(View.GONE);
        }

        int pos = carouselMode
                ? selectedCarouselIndex
                : (appListView != null ? appListView.getSelectedItemPosition() : 0);
        if (pos < 0 || pos >= count) {
            pos = 0;
        }
        AppObject entry = (AppObject) appGridAdapter.getItem(pos);
        if (entry == null) {
            return;
        }

        boolean isRunning = lastRunningAppId != 0 && entry.app.getAppId() == lastRunningAppId;
        boolean otherRunning = lastRunningAppId != 0 && !isRunning;
        int primaryActionRes = isRunning ? R.string.action_resume
                : otherRunning ? R.string.action_quit_launch
                : R.string.action_launch;

        if (carouselContainer != null) {
            carouselContainer.setVisibility(carouselMode ? View.VISIBLE : View.GONE);
        }
        if (gridContainer != null) {
            gridContainer.setVisibility(carouselMode ? View.GONE : View.VISIBLE);
        }
        if (carouselGameTitle != null) {
            carouselGameTitle.setText(entry.app.getAppName());
        }
        if (carouselSpecBadge != null) {
            carouselSpecBadge.setText(spec);
        }
        if (carouselIndexBadge != null) {
            carouselIndexBadge.setText((pos + 1) + " / " + count);
        }
        if (carouselActionPrimary != null) {
            carouselActionPrimary.setText(primaryActionRes);
        }
        if (focusedGameTitle != null) {
            focusedGameTitle.setText(entry.app.getAppName());
        }
        if (focusedSpecBadge != null) {
            focusedSpecBadge.setText(spec);
        }
        if (libraryCount != null) {
            libraryCount.setText(getString(R.string.main_library_count, count));
        }

        if (focusedAppId != entry.app.getAppId()) {
            focusedAppId = entry.app.getAppId();
            updateAccentForEntry(entry, 2);
            TextView titleView = carouselMode ? carouselGameTitle : focusedGameTitle;
            if (titleView != null) {
                titleView.animate().cancel();
                titleView.setAlpha(0.55f);
                titleView.animate().alpha(1f).setDuration(170).start();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == ShortcutHelper.REQUEST_CODE_EXPORT_ART_FILE) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                ShortcutHelper.writeArtFileToUri(this, uri);
            } else {
                // Clear the content if the user cancelled or if there was an error before this point
                ShortcutHelper.artFileContentToExport = null;
                // Show "File export cancelled." toast only if the user explicitly cancelled.
                if (resultCode == Activity.RESULT_CANCELED) {
                    Toast.makeText(this, R.string.file_export_cancelled, Toast.LENGTH_SHORT).show();
                }
            }
        }
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);

        AdapterContextMenuInfo info = (AdapterContextMenuInfo) menuInfo;
        AppObject selectedApp = (AppObject) appGridAdapter.getItem(info.position);

        menu.setHeaderTitle(selectedApp.app.getAppName());

        if (lastRunningAppId == 0) {
            if (prefConfig.useVirtualDisplay) {
                menu.add(Menu.NONE, START_OR_RESUME_ID, 1, getResources().getString(R.string.applist_menu_start_primarydisplay));
            } else {
                menu.add(Menu.NONE, START_WITH_VDISPLAY, 1, getResources().getString(R.string.applist_menu_start_vdisplay));
            }
        } else {
            if (lastRunningAppId == selectedApp.app.getAppId()) {
                menu.add(Menu.NONE, START_OR_RESUME_ID, 1, getResources().getString(R.string.applist_menu_resume));
                menu.add(Menu.NONE, QUIT_ID, 2, getResources().getString(R.string.applist_menu_quit));
            }
            else {
                if (prefConfig.useVirtualDisplay) {
                    menu.add(Menu.NONE, START_WITH_QUIT_VDISPLAY, 1, getResources().getString(R.string.applist_menu_quit_and_start));
                    menu.add(Menu.NONE, START_WITH_QUIT, 2, getResources().getString(R.string.applist_menu_quit_and_start_primarydisplay));
                } else{
                    menu.add(Menu.NONE, START_WITH_QUIT, 1, getResources().getString(R.string.applist_menu_quit_and_start));
                    menu.add(Menu.NONE, START_WITH_QUIT_VDISPLAY, 2, getResources().getString(R.string.applist_menu_quit_and_start_vdisplay));
                }
            }
        }

        // Only show the hide checkbox if this is not the currently running app or it's already hidden
        if (lastRunningAppId != selectedApp.app.getAppId() || selectedApp.isHidden) {
            MenuItem hideAppItem = menu.add(Menu.NONE, HIDE_APP_ID, 3, getResources().getString(R.string.applist_menu_hide_app));
            hideAppItem.setCheckable(true);
            hideAppItem.setChecked(selectedApp.isHidden);
        }

        menu.add(Menu.NONE, VIEW_DETAILS_ID, 4, getResources().getString(R.string.applist_menu_details));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Only add an option to create shortcut if box art is loaded
            // and when we're in grid-mode (not list-mode).
            ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
            if (appImageView != null) {
                // We have a grid ImageView, so we must be in grid-mode
                BitmapDrawable drawable = (BitmapDrawable)appImageView.getDrawable();
                if (drawable != null && drawable.getBitmap() != null) {
                    // We have a bitmap loaded too
                    menu.add(Menu.NONE, CREATE_SHORTCUT_ID, 5, getResources().getString(R.string.applist_menu_scut));
                }
            }
        }

        menu.add(Menu.NONE, EXPORT_LAUNCHER_FILE_ID, 6, getResources().getString(R.string.applist_menu_export_launcher));
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        AdapterContextMenuInfo info = (AdapterContextMenuInfo) item.getMenuInfo();
        final AppObject app = (AppObject) appGridAdapter.getItem(info.position);
        int itemId = item.getItemId();
        switch (itemId) {
            case START_WITH_QUIT:
            case START_WITH_QUIT_VDISPLAY: {
                boolean withVDiaplay = itemId == START_WITH_QUIT_VDISPLAY;
                if (withVDiaplay && !(computer.vDisplaySupported && computer.vDisplayDriverReady)) {
                    UiHelper.displayVdisplayConfirmationDialog(
                        AppView.this,
                        computer,
                        () -> UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                            @Override
                            public void run() {
                                ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, true);
                            }
                        }, null),
                        null
                    );
                } else {
                    // Display a confirmation dialog first
                    UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                        @Override
                        public void run() {
                            ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, withVDiaplay);
                        }
                    }, null);
                }
                return true;
            }

            case START_OR_RESUME_ID:
            case START_WITH_VDISPLAY: {
                boolean withVDiaplay = itemId == START_WITH_VDISPLAY;
                if (withVDiaplay && !(computer.vDisplaySupported && computer.vDisplayDriverReady)) {
                    UiHelper.displayVdisplayConfirmationDialog(
                            AppView.this,
                            computer,
                            () -> ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, true),
                            null
                    );
                } else {
                    // Resume is the same as start for us
                    ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, withVDiaplay);
                }
                return true;
            }

            case QUIT_ID: {
                // Display a confirmation dialog first
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        suspendGridUpdates = true;
                        ServerHelper.doQuit(AppView.this, computer,
                                app.app, managerBinder, new Runnable() {
                                    @Override
                                    public void run() {
                                        // Trigger a poll immediately
                                        suspendGridUpdates = false;
                                        if (poller != null) {
                                            poller.pollNow();
                                        }
                                    }
                                });
                    }
                }, null);
                return true;
            }

            case VIEW_DETAILS_ID: {
                Dialog.displayDialog(AppView.this, getResources().getString(R.string.title_details), app.app.toString(), false);
                return true;
            }

            case HIDE_APP_ID: {
                if (item.isChecked()) {
                    // Transitioning hidden to shown
                    hiddenAppIds.remove(app.app.getAppId());
                } else {
                    // Transitioning shown to hidden
                    hiddenAppIds.add(app.app.getAppId());
                }
                updateHiddenApps(false);
                return true;
            }

            case CREATE_SHORTCUT_ID: {
                ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
                Bitmap appBits = ((BitmapDrawable) appImageView.getDrawable()).getBitmap();
                if (!shortcutHelper.createPinnedGameShortcut(computer, app.app, appBits)) {
                    Toast.makeText(AppView.this, getResources().getString(R.string.unable_to_pin_shortcut), Toast.LENGTH_LONG).show();
                }
                return true;
            }

            case EXPORT_LAUNCHER_FILE_ID: {
                if (app.app.getAppUUID() == null || (app.app.getAppUUID() != null && app.app.getAppUUID().isEmpty())) {
                    UiHelper.displayConfirmationDialog(
                            AppView.this,
                            getResources().getString(R.string.title_export_sunshine_launcher_file),
                            getResources().getString(R.string.message_export_sunshine_launcher_file),
                            getResources().getString(R.string.proceed),
                            getResources().getString(R.string.cancel),
                            () -> shortcutHelper.exportLauncherFile(computer, app.app),
                            null
                    );
                } else {
                    shortcutHelper.exportLauncherFile(computer, app.app);
                }
                return true;
            }

            default: {
                return super.onContextItemSelected(item);
            }
        }
    }

    private void updateUiWithServerinfo(final ComputerDetails details) {
        AppView.this.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                boolean updated = false;

                    // Look through our current app list to tag the running app
                for (int i = 0; i < appGridAdapter.getCount(); i++) {
                    AppObject existingApp = (AppObject) appGridAdapter.getItem(i);

                    // There can only be one or zero apps running.
                    if (existingApp.isRunning &&
                            existingApp.app.getAppId() == details.runningGameId) {
                        // This app was running and still is, so we're done now
                        return;
                    }
                    else if (existingApp.app.getAppId() == details.runningGameId) {
                        // This app wasn't running but now is
                        existingApp.isRunning = true;
                        updated = true;
                    }
                    else if (existingApp.isRunning) {
                        // This app was running but now isn't
                        existingApp.isRunning = false;
                        updated = true;
                    }
                    else {
                        // This app wasn't running and still isn't
                    }
                }

                if (updated) {
                    appGridAdapter.notifyDataSetChanged();
                    syncCarouselViews();
                    updateShowcase();
                }
            }
        });
    }

    private void updateUiWithAppList(final List<NvApp> appList) {
        AppView.this.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                boolean updated = false;

                // First handle app updates and additions
                for (NvApp app : appList) {
                    boolean foundExistingApp = false;

                    // Try to update an existing app in the list first
                    for (int i = 0; i < appGridAdapter.getCount(); i++) {
                        AppObject existingApp = (AppObject) appGridAdapter.getItem(i);
                        if (existingApp.app.getAppId() == app.getAppId()) {
                            // Found the app; update its properties
                            if (!existingApp.app.getAppName().equals(app.getAppName())) {
                                existingApp.app.setAppName(app.getAppName());
                                updated = true;
                            }

                            foundExistingApp = true;
                            break;
                        }
                    }

                    if (!foundExistingApp) {
                        // This app must be new
                        appGridAdapter.addApp(new AppObject(app));

                        // We could have a leftover shortcut from last time this PC was paired
                        // or if this app was removed then added again. Enable those shortcuts
                        // again if present.
                        shortcutHelper.enableAppShortcut(computer, app);

                        updated = true;
                    }
                }

                // Next handle app removals
                int i = 0;
                while (i < appGridAdapter.getCount()) {
                    boolean foundExistingApp = false;
                    AppObject existingApp = (AppObject) appGridAdapter.getItem(i);

                    // Check if this app is in the latest list
                    for (NvApp app : appList) {
                        if (existingApp.app.getAppId() == app.getAppId()) {
                            foundExistingApp = true;
                            break;
                        }
                    }

                    // This app was removed in the latest app list
                    if (!foundExistingApp) {
                        shortcutHelper.disableAppShortcut(computer, existingApp.app, getString(R.string.app_removed_from_pc));
                        appGridAdapter.removeApp(existingApp);
                        updated = true;

                        // Check this same index again because the item at i+1 is now at i after
                        // the removal
                        continue;
                    }

                    // Move on to the next item
                    i++;
                }

                if (updated) {
                    appGridAdapter.notifyDataSetChanged();
                    syncCarouselViews();
                    updateShowcase();
                }
            }
        });
    }

    @Override
    public int getAdapterFragmentLayoutId() {
        return PreferenceConfiguration.readPreferences(AppView.this).smallIconMode ?
                    R.layout.app_grid_view_small : R.layout.app_grid_view;
    }

    @Override
    public void receiveAbsListView(AbsListView listView) {
        this.appListView = listView;
        listView.setAdapter(appGridAdapter);
        listView.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateShowcase();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                updateShowcase();
            }
        });
        listView.setOnItemClickListener(new OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> arg0, View arg1, int pos,
                                    long id) {
                AppObject app = (AppObject) appGridAdapter.getItem(pos);

                // Only open the context menu if something is running, otherwise start it
                if (lastRunningAppId != 0) {
                    if (prefConfig.resumeWithoutConfirm && lastRunningAppId == app.app.getAppId()) {
                        ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, prefConfig.useVirtualDisplay);
                    } else {
                        openContextMenu(arg1);
                    }
                } else {
                    if (prefConfig.useVirtualDisplay && !(computer.vDisplaySupported && computer.vDisplayDriverReady)) {
                        UiHelper.displayVdisplayConfirmationDialog(
                                AppView.this,
                                computer,
                                () -> ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, true),
                                null
                        );
                    } else {
                        ServerHelper.doStart(AppView.this, app.app, computer, managerBinder, prefConfig.useVirtualDisplay);
                    }
                }
            }
        });
        UiHelper.applyStatusBarPadding(listView);
        registerForContextMenu(listView);
        if (!carouselMode) {
            listView.requestFocus();
        }
    }

    public static class AppObject {
        public final NvApp app;
        public boolean isRunning;
        public boolean isHidden;

        public AppObject(NvApp app) {
            if (app == null) {
                throw new IllegalArgumentException("app must not be null");
            }
            this.app = app;
        }

        @Override
        public String toString() {
            return app.getAppName();
        }
    }
}
