package com.limelight.grid;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.limelight.AppView;
import com.limelight.LimeLog;
import com.limelight.R;
import com.limelight.grid.assets.CachedAppAssetLoader;
import com.limelight.grid.assets.DiskAssetLoader;
import com.limelight.grid.assets.MemoryAssetLoader;
import com.limelight.grid.assets.NetworkAssetLoader;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.FocusBorderView;
import com.limelight.utils.CoverColorExtractor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@SuppressWarnings("unchecked")
public class AppGridAdapter extends GenericGridAdapter<AppView.AppObject> {
    private static final int ART_WIDTH_PX = 300;
    private static final int SMALL_WIDTH_DP = 110;
    private static final int LARGE_WIDTH_DP = 170;

    private final ComputerDetails computer;
    private final String uniqueId;
    private final boolean showHiddenApps;

    private CachedAppAssetLoader loader;
    private Set<Integer> hiddenAppIds = new HashSet<>();
    private ArrayList<AppView.AppObject> allApps = new ArrayList<>();

    public AppGridAdapter(Context context, PreferenceConfiguration prefs, ComputerDetails computer, String uniqueId, boolean showHiddenApps) {
        super(context, getLayoutIdForPreferences(prefs));

        this.computer = computer;
        this.uniqueId = uniqueId;
        this.showHiddenApps = showHiddenApps;

        updateLayoutWithPreferences(context, prefs);
    }

    public void updateHiddenApps(Set<Integer> newHiddenAppIds, boolean hideImmediately) {
        this.hiddenAppIds.clear();
        this.hiddenAppIds.addAll(newHiddenAppIds);

        if (hideImmediately) {
            // Reconstruct the itemList with the new hidden app set
            itemList.clear();
            for (AppView.AppObject app : allApps) {
                app.isHidden = hiddenAppIds.contains(app.app.getAppId());

                if (!app.isHidden || showHiddenApps) {
                    itemList.add(app);
                }
            }
        }
        else {
            // Just update the isHidden state to show the correct UI indication
            for (AppView.AppObject app : allApps) {
                app.isHidden = hiddenAppIds.contains(app.app.getAppId());
            }
        }

        notifyDataSetChanged();
    }

    private static int getLayoutIdForPreferences(PreferenceConfiguration prefs) {
        if (prefs.smallIconMode) {
            return R.layout.app_grid_item_small;
        }
        else {
            return R.layout.app_grid_item;
        }
    }

    public void updateLayoutWithPreferences(Context context, PreferenceConfiguration prefs) {
        int dpi = context.getResources().getDisplayMetrics().densityDpi;
        int dp;

        if (prefs.smallIconMode) {
            dp = SMALL_WIDTH_DP;
        }
        else {
            dp = LARGE_WIDTH_DP;
        }

        double scalingDivisor = ART_WIDTH_PX / (dp * (dpi / 160.0));
        if (scalingDivisor < 1.0) {
            // We don't want to make them bigger before draw-time
            scalingDivisor = 1.0;
        }
        LimeLog.info("Art scaling divisor: " + scalingDivisor);

        if (loader != null) {
            // Cancel operations on the old loader
            cancelQueuedOperations();
        }

        this.loader = new CachedAppAssetLoader(computer, scalingDivisor,
                new NetworkAssetLoader(context, uniqueId),
                new MemoryAssetLoader(),
                new DiskAssetLoader(context),
                BitmapFactory.decodeResource(context.getResources(), R.drawable.no_app_image));

        // This will trigger the view to reload with the new layout
        setLayoutId(getLayoutIdForPreferences(prefs));
    }

    public void cancelQueuedOperations() {
        loader.cancelForegroundLoads();
        loader.cancelBackgroundLoads();
        loader.freeCacheMemory();
    }

    public Bitmap getCachedPosterBitmap(NvApp app) {
        return loader != null ? loader.getCachedBitmap(app) : null;
    }

    public void loadPosterInto(NvApp app, ImageView imgView, TextView fallbackText) {
        if (loader != null && app != null && imgView != null && fallbackText != null) {
            loader.populateImageView(app, imgView, fallbackText);
        }
    }

    public void bindConsoleTile(View tile, AppView.AppObject entry, boolean selected, int accentColor, boolean carouselMode) {
        View card = tile.findViewById(R.id.tileCard);
        if (card != null && !card.getClipToOutline()) {
            final float radiusPx = 14f * tile.getResources().getDisplayMetrics().density;
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            card.setClipToOutline(true);
        }
        ImageView image = tile.findViewById(R.id.grid_image);
        TextView name = tile.findViewById(R.id.grid_text);
        if (loader != null) {
            loader.populateImageView(entry.app, image, name);
        }
        View badge = tile.findViewById(R.id.runningBadge);
        if (badge != null) {
            badge.setVisibility(entry.isRunning ? View.VISIBLE : View.GONE);
        }
        tile.setTag(R.id.tileCard, entry.isHidden);
        setTileSelected(tile, selected, false, accentColor, carouselMode);
    }

    private static final DecelerateInterpolator FOCUS_INTERPOLATOR = new DecelerateInterpolator(2f);

    public static void setTileSelected(View tile, boolean selected, boolean animate, int accentColor, boolean carouselMode) {
        View card = tile.findViewById(R.id.tileCard);
        FocusBorderView border = tile.findViewById(R.id.focusBorder);
        boolean hidden = Boolean.TRUE.equals(tile.getTag(R.id.tileCard));
        float unfocusedAlpha = carouselMode ? 0.72f : 0.78f;
        float targetAlpha = hidden ? 0.40f : (selected ? 1f : unfocusedAlpha);
        float scale = selected ? (carouselMode ? 1.075f : 1.06f) : (carouselMode ? 0.95f : 1f);
        float density = tile.getResources().getDisplayMetrics().density;
        float liftPx = (selected ? (carouselMode ? -8f : -4f) : 0f) * density;

        if (card != null) {
            card.setActivated(selected);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                int rgb = accentColor & 0x00FFFFFF;
                card.setOutlineSpotShadowColor(selected ? (0xD9000000 | rgb) : 0xFF000000);
                card.setOutlineAmbientShadowColor(0x66000000);
            }
            card.setElevation((selected ? 14f : 2f) * density);
        }
        if (border != null) {
            border.setAccentColor(accentColor);
            border.setActive(selected, animate);
        }
        if (animate) {
            tile.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .translationY(liftPx)
                    .alpha(targetAlpha)
                    .setDuration(150)
                    .setInterpolator(FOCUS_INTERPOLATOR)
                    .start();
        }
        else {
            tile.animate().cancel();
            tile.setScaleX(scale);
            tile.setScaleY(scale);
            tile.setTranslationY(liftPx);
            tile.setAlpha(targetAlpha);
        }
    }

    private static void sortList(List<AppView.AppObject> list) {
        Collections.sort(list, new Comparator<AppView.AppObject>() {
            @Override
            public int compare(AppView.AppObject lhs, AppView.AppObject rhs) {
                int lIndex = lhs.app.getAppIndex();
                int rIndex = rhs.app.getAppIndex();
                if (lIndex == rIndex) {
                    return lhs.app.getAppName().toLowerCase().compareTo(rhs.app.getAppName().toLowerCase());
                } else {
                    return lIndex - rIndex;
                }
            }
        });
    }

    public void addApp(AppView.AppObject app) {
        // Update hidden state
        app.isHidden = hiddenAppIds.contains(app.app.getAppId());

        // Always add the app to the all apps list
        allApps.add(app);
        sortList(allApps);

        // Add the app to the adapter data if it's not hidden
        if (showHiddenApps || !app.isHidden) {
            // Queue a request to fetch this bitmap into cache
            loader.queueCacheLoad(app.app);

            // Add the app to our sorted list
            itemList.add(app);
            sortList(itemList);
        }
    }

    public void removeApp(AppView.AppObject app) {
        itemList.remove(app);
        allApps.remove(app);
    }

    @Override
    public void clear() {
        super.clear();
        allApps.clear();
    }

    @Override
    public void populateView(View parentView, ImageView imgView, RelativeLayout gridMask, ProgressBar prgView, TextView txtView, ImageView overlayView, AppView.AppObject obj) {
        // Let the cached asset loader handle it
        loader.populateImageView(obj.app, imgView, txtView);

        if (obj.isRunning) {
            // Show the play button overlay
            overlayView.setImageResource(R.drawable.ic_play);
            overlayView.setVisibility(View.VISIBLE);
            gridMask.setBackgroundColor(0x66000000);
        }
        else {
            overlayView.setVisibility(View.GONE);
            gridMask.setBackgroundColor(0x00000000);
        }

        if (obj.isHidden) {
            parentView.setAlpha(0.40f);
        }
        else {
            parentView.setAlpha(1.0f);
        }
    }
}
