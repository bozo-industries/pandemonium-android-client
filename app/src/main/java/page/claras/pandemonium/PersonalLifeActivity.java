package page.claras.pandemonium;

import static page.claras.pandemonium.PersonalLifeApi.Operation.*;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Currency;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PersonalLifeActivity extends ComponentActivity {
    static final String WEB_PATH = "personalLifeWebPath";
    static final String LIGHT_THEME = "personalLifeLightTheme";
    private static final String SETUP_PATH = "/personal-life/setup";
    private static final int CAMERA = 80;
    private static final int GALLERY = 81;
    private static final int URI_GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final String[] SCALE_KEYS = {"date", "weightKg", "bodyFatPercent", "muscleMassKg", "bodyWaterPercent"};
    private static final int[] SCALE_LABELS = {R.string.life_date, R.string.life_weight, R.string.life_fat,
        R.string.life_muscle, R.string.life_water};
    private enum Page { TODAY, SCALE, REWARDS }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout root;
    private LinearLayout nav;
    private LinearLayout body;
    private ScrollView scroll;
    private TextView status;
    private PersonalLifeStyle style;
    private Page page = Page.TODAY;
    private boolean busy;
    private int scalePage = 1;
    private final String[] draft = new String[SCALE_KEYS.length];
    private EditText[] scaleFields;
    private Uri captureUri;
    private String photoOccurrence;
    private boolean selectingPhoto;
    private LinearLayout scaleSyncCard;
    private boolean foreground;
    private int scaleSyncGeneration;
    private Runnable stopScaleSync;
    private String pendingScaleClient;
    private ActivityResultLauncher<Set<String>> scalePermissions;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        scalePermissions = registerForActivityResult(ScaleSync.permissionContract(), this::onScalePermissions);
        if (state != null) {
            page = Page.valueOf(state.getString("page", Page.TODAY.name()));
            selectingPhoto = state.getBoolean("selectingPhoto");
            photoOccurrence = state.getString("photoOccurrence");
            pendingScaleClient = state.getString("pendingScaleClient");
            String capture = state.getString("capture");
            if (capture != null) captureUri = Uri.parse(capture);
        }
        style = new PersonalLifeStyle(getIntent().getBooleanExtra(LIGHT_THEME, false),
            getResources().getDisplayMetrics().density);
        root = column();
        root.setBackgroundColor(style.page);
        if (Build.VERSION.SDK_INT < 30) {
            getWindow().setStatusBarColor(style.page);
            getWindow().setNavigationBarColor(style.page);
            if (style.light && Build.VERSION.SDK_INT >= 26) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((view, insets) -> {
            updateSystemBarAppearance();
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        LinearLayout shell = column();
        shell.setPadding(dp(14), dp(8), dp(14), dp(8));
        root.addView(shell, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout header = column();
        header.setBackground(style.surface(style.panel, style.line, 12));
        header.setClipToOutline(true);
        View stripe = new View(this);
        stripe.setBackground(style.gradient());
        header.addView(stripe, new LinearLayout.LayoutParams(-1, dp(3)));
        TextView title = label(R.string.life_title, 27);
        title.setPadding(dp(14), dp(12), dp(14), dp(12));
        title.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title);
        shell.addView(header, new LinearLayout.LayoutParams(-1, -2));
        nav = new LinearLayout(this);
        nav.setBaselineAligned(false);
        nav.setBackground(style.surface(style.panel, style.line, 10));
        nav.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams modules = new LinearLayout.LayoutParams(-1, -2);
        modules.topMargin = dp(8);
        shell.addView(nav, modules);
        status = label(0, 15);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        status.setPadding(dp(12), dp(9), dp(12), dp(9));
        status.setBackground(style.surface(style.status, style.line, 8));
        LinearLayout.LayoutParams feedback = new LinearLayout.LayoutParams(-1, -2);
        feedback.topMargin = dp(8);
        shell.addView(status, feedback);
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(8));
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body = column();
        scroll.addView(body);
        addGlobalNavigation(shell);
        setContentView(root);
        worker.execute(() -> CaptureProvider.pruneExpired(this));
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::goBack);
        if (selectingPhoto) drawNav(); else open(page);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        refreshScaleSync();
    }

    @Override protected void onStop() {
        foreground = false;
        cancelScaleSync();
        super.onStop();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && Build.VERSION.SDK_INT >= 30) updateSystemBarAppearance();
    }

    @android.annotation.TargetApi(30)
    private void updateSystemBarAppearance() {
        if (root == null) return;
        android.view.WindowInsetsController controller = root.getWindowInsetsController();
        if (controller == null) return;
        int lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(style.light ? lightBars : 0, lightBars);
    }

    private void addGlobalNavigation(LinearLayout shell) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.setBackground(style.surface(style.panel, style.line, 18));
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-1, -2);
        placement.topMargin = dp(5);
        shell.addView(row, placement);
        destination(row, R.string.life_nav_work, R.drawable.life_nav_work, "/work/");
        destination(row, R.string.life_nav_finance, R.drawable.life_nav_finance, "/finance/");
        destination(row, R.string.life_nav_transport, R.drawable.life_nav_transport, "/public-transport/");
        destination(row, R.string.life_title, R.drawable.life_nav_personal, null);
    }

    private void destination(LinearLayout row, int label, int icon, String path) {
        boolean selected = path == null;
        Button tile = new Button(this);
        tile.setText(label);
        style.destination(tile, selected);
        Drawable drawable = getDrawable(icon).mutate();
        drawable.setTint(selected ? style.accentDeep : style.muted);
        tile.setCompoundDrawablesWithIntrinsicBounds(null, drawable, null, null);
        tile.setCompoundDrawablePadding(dp(3));
        tile.setSelected(selected);
        tile.setOnClickListener(v -> {
            if (selected) open(Page.TODAY);
            else openWeb(path);
        });
        row.addView(tile, new LinearLayout.LayoutParams(0, -1, 1));
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", page.name());
        state.putBoolean("selectingPhoto", selectingPhoto);
        state.putString("photoOccurrence", photoOccurrence);
        state.putString("pendingScaleClient", pendingScaleClient);
        if (captureUri != null) state.putString("capture", captureUri.toString());
    }

    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (page == Page.TODAY || busy) finish();
        else open(Page.TODAY);
    }

    @Override protected void onDestroy() {
        if (isFinishing() && captureUri != null) deleteCapture(captureUri);
        worker.shutdown();
        super.onDestroy();
    }

    private void open(Page destination) {
        if (busy) return;
        if (destination != Page.SCALE) cancelScaleSync();
        captureDraft();
        page = destination;
        drawNav();
        resetBody();
        switch (page) {
            case TODAY: rpc(TODAY, new JSONObject(), this::today); break;
            case SCALE: loadScale(); refreshScaleSync(); break;
            case REWARDS: rpc(REWARDS, new JSONObject(), this::rewards); break;
        }
    }

    private void drawNav() {
        nav.removeAllViews();
        tab(R.string.life_today, Page.TODAY);
        tab(R.string.life_scale, Page.SCALE);
        tab(R.string.life_rewards, Page.REWARDS);
    }

    private void tab(int title, Page destination) {
        Button button = new Button(this);
        button.setText(title);
        style.tab(button, page == destination);
        button.setSelected(page == destination);
        button.setEnabled(page != destination);
        button.setOnClickListener(v -> open(destination));
        nav.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void today(JSONObject result) throws Exception {
        resetBody();
        points(result.getJSONObject("wallet").getInt("available"));
        JSONObject next = result.optJSONObject("next");
        if (next == null) {
            LinearLayout empty = card();
            addText(empty, getString(R.string.life_no_task), true);
            button(empty, R.string.life_task_settings, () -> openWeb(SETUP_PATH));
            return;
        }
        LinearLayout card = card();
        addText(card, next.getString("title"), true);
        ZoneId zone = ZoneId.of(result.getString("timezone"));
        DateTimeFormatter time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone);
        addText(card, getString(R.string.life_task_window, time.format(Instant.ofEpochMilli(next.getLong("startAt"))),
            time.format(Instant.ofEpochMilli(next.getLong("endAt"))), next.getInt("points")), false);
        addText(card, next.getString("action"), false);
        String state = next.getString("state");
        if (!"available".equals(state)) {
            if ("upcoming".equals(state)) notice(card, R.string.life_upcoming, style.warn);
            else if ("done".equals(state)) notice(card, R.string.life_completed, style.good);
            return;
        }
        String path = next.optString("actionPath");
        if (path.startsWith("/") && !path.startsWith("//")) secondary(card, R.string.life_open_task, () -> openWeb(path));
        String occurrence = next.getString("occurrenceId");
        if ("none".equals(next.getString("proofKind"))) {
            button(card, R.string.life_complete, () -> rpc(COMPLETE, params("occurrenceId", occurrence),
                response -> completed()));
        } else {
            button(card, R.string.life_add_proof, () -> choosePhoto(occurrence));
        }
    }

    private void completed() {
        rpc(TODAY, new JSONObject(), result -> {
            today(result);
            message(R.string.life_completed);
        });
    }

    private void loadScale() {
        rpc(SCALE_HISTORY, params("page", scalePage), this::scale);
    }

    private void scale(JSONObject result) throws Exception {
        resetBody();
        scaleSyncCard = card();
        drawScaleSync();
        LinearLayout form = card();
        addText(form, getString(R.string.life_scale_add), true);
        secondary(form, R.string.life_scale_import, () -> choosePhoto(null));
        scaleFields = new EditText[SCALE_KEYS.length];
        for (int i = 0; i < SCALE_KEYS.length; i++) {
            EditText field = new EditText(this);
            TextView label = label(SCALE_LABELS[i], 15);
            field.setId(View.generateViewId());
            field.setSaveEnabled(false);
            label.setLabelFor(field.getId());
            form.addView(label);
            field.setSingleLine(true);
            style.input(field);
            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(18)});
            field.setInputType(i == 0 ? InputType.TYPE_CLASS_TEXT
                : InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            field.setText(draft[i]);
            scaleFields[i] = field;
            form.addView(field);
        }
        button(form, R.string.life_save, this::saveScale);
        JSONArray readings = result.getJSONArray("readings");
        for (int i = 0; i < readings.length(); i++) {
            JSONObject row = readings.getJSONObject(i);
            LinearLayout card = card();
            addText(card, row.getString("date"), true);
            for (int j = 1; j < SCALE_KEYS.length; j++) {
                if (!row.isNull(SCALE_KEYS[j])) addText(card, getString(R.string.life_measurement,
                    getString(SCALE_LABELS[j]), row.getString(SCALE_KEYS[j])), false);
            }
        }
        if (readings.length() == 0) addText(card(), getString(R.string.life_scale_empty), false);
        final int currentPage = result.getInt("page");
        if (currentPage > 1) secondary(body, R.string.life_previous, () -> changeScalePage(currentPage - 1));
        if (result.getBoolean("hasMore")) secondary(body, R.string.life_next, () -> changeScalePage(currentPage + 1));
    }

    private void drawScaleSync() {
        if (scaleSyncCard == null || page != Page.SCALE) return;
        scaleSyncCard.removeAllViews();
        addText(scaleSyncCard, getString(R.string.life_scale_sync_title), true);
        if (ScaleSync.active(this)) {
            int state = ScaleSync.status(this);
            if (state != 0) addText(scaleSyncCard, getString(state), false);
            if (state == R.string.life_scale_sync_permission) {
                secondary(scaleSyncCard, R.string.life_scale_sync_share, this::requestScaleSync);
            }
            secondary(scaleSyncCard, R.string.life_scale_sync_disconnect, () -> {
                cancelScaleSync();
                ScaleSync.disconnect(this);
                drawScaleSync();
            });
        } else if (ScaleSync.available(this)) {
            addText(scaleSyncCard, getString(R.string.life_scale_sync_explain), false);
            secondary(scaleSyncCard, R.string.life_scale_sync_share, this::requestScaleSync);
        } else {
            addText(scaleSyncCard, getString(R.string.life_scale_sync_missing), false);
        }
        if (busy) setFormEnabled(scaleSyncCard, false);
    }

    private void requestScaleSync() {
        String client = ScaleSync.signedInBinding();
        if (client == null) {
            message(R.string.life_signin_required);
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.life_scale_sync_title)
            .setMessage(R.string.life_scale_sync_privacy)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.life_scale_sync_share, (dialog, button) -> {
                if (!client.equals(ScaleSync.signedInBinding())) {
                    message(R.string.life_signin_required);
                    return;
                }
                try {
                    pendingScaleClient = client;
                    scalePermissions.launch(ScaleSync.requestedPermissions(this));
                } catch (RuntimeException unavailable) {
                    pendingScaleClient = null;
                    message(R.string.life_scale_sync_unavailable);
                }
            }).show();
    }

    private void onScalePermissions(Set<String> granted) {
        String client = pendingScaleClient;
        pendingScaleClient = null;
        if (client == null) return;
        if (!ScaleSync.canReadWeight(granted)) {
            message(R.string.life_scale_sync_permission);
            return;
        }
        cancelScaleSync();
        int generation = ++scaleSyncGeneration;
        stopScaleSync = ScaleSync.enable(this, client,
            (state, changed) -> scaleSyncFinished(generation, state, changed));
    }

    private void refreshScaleSync() {
        if (!foreground || page != Page.SCALE || stopScaleSync != null || !ScaleSync.active(this)) return;
        int generation = ++scaleSyncGeneration;
        stopScaleSync = ScaleSync.foreground(this, (state, changed) -> scaleSyncFinished(generation, state, changed));
    }

    private void scaleSyncFinished(int generation, int state, boolean changed) {
        if (generation != scaleSyncGeneration) return;
        stopScaleSync = null;
        if (isDestroyed() || isFinishing() || page != Page.SCALE) return;
        drawScaleSync();
        if (changed && !busy) {
            captureDraft();
            scalePage = 1;
            loadScale();
        } else if (!ScaleSync.active(this) && state != 0 && !busy) {
            message(state);
        }
    }

    private void cancelScaleSync() {
        scaleSyncGeneration++;
        if (stopScaleSync != null) stopScaleSync.run();
        stopScaleSync = null;
    }

    private void changeScalePage(int target) {
        captureDraft();
        scalePage = target;
        loadScale();
    }

    private void captureDraft() {
        if (scaleFields == null) return;
        for (int i = 0; i < draft.length; i++) draft[i] = scaleFields[i].getText().toString().trim();
    }

    private void saveScale() {
        captureDraft();
        JSONObject data = new JSONObject();
        try {
            if (!LocalDate.parse(draft[0]).toString().equals(draft[0])) throw new IllegalArgumentException();
            data.put("date", draft[0]);
            for (int i = 1; i < draft.length; i++) {
                if (!draft[i].isEmpty()) data.put(SCALE_KEYS[i], new BigDecimal(draft[i].replace(',', '.')).toPlainString());
            }
            if (data.length() == 1) throw new IllegalArgumentException();
        } catch (Exception invalid) {
            message(R.string.life_scale_invalid);
            return;
        }
        rpc(SCALE_SAVE, data, result -> {
            java.util.Arrays.fill(draft, null);
            scalePage = 1;
            rpc(SCALE_HISTORY, params("page", scalePage), history -> {
                scale(history);
                message("duplicate".equals(result.getString("state")) ? R.string.life_duplicate : R.string.life_saved);
            });
        });
    }

    private void applySuggestion(JSONObject result) throws Exception {
        JSONObject suggestion = result.getJSONObject("suggestion");
        if (scaleFields == null) {
            rpc(SCALE_HISTORY, params("page", scalePage), history -> {
                scale(history);
                applySuggestion(result);
            });
            return;
        }
        for (int i = 0; i < SCALE_KEYS.length; i++) {
            if (!suggestion.isNull(SCALE_KEYS[i]) && scaleFields[i].getText().toString().trim().isEmpty()) {
                scaleFields[i].setText(suggestion.getString(SCALE_KEYS[i]));
            }
        }
        message(suggestion.length() == 0 ? R.string.life_manual_scale : R.string.life_review_scale);
    }

    private void rewards(JSONObject result) throws Exception {
        resetBody();
        int points = result.getJSONObject("wallet").getInt("available");
        points(points);
        JSONObject saved = pendingRequest();
        JSONArray redemptions = result.getJSONArray("redemptions");
        boolean found = false;
        java.util.Set<String> pendingItems = new java.util.HashSet<>();
        for (int i = 0; i < redemptions.length(); i++) {
            JSONObject redemption = redemptions.getJSONObject(i);
            String id = redemption.getString("id");
            String state = redemption.getString("state");
            if (saved != null && id.equals(saved.getString("redemptionId"))) {
                found = true;
                if (!"pending".equals(state)) clearPending();
            }
            LinearLayout card = card();
            addText(card, redemption.getString("title"), true);
            addText(card, getString(R.string.life_reward_price, redemption.getInt("points"),
                euro(redemption.getInt("amountMinor"))), false);
            if ("pending".equals(state)) {
                pendingItems.add(redemption.getString("itemId"));
                notice(card, R.string.life_pending, style.warn);
                secondary(card, R.string.life_check_transfer, () -> reconcile(id, null));
            } else {
                boolean settled = "settled".equals(state);
                notice(card, settled ? R.string.life_transferred : R.string.life_declined, settled ? style.good : style.bad);
            }
        }
        if (saved != null && !found) {
            LinearLayout card = card();
            notice(card, R.string.life_transfer_unknown, style.warn);
            String id = saved.getString("redemptionId");
            button(card, R.string.life_check_transfer, () -> reconcile(id, saved));
        }
        final boolean unresolved = pendingRequest() != null;
        JSONArray items = result.getJSONArray("items");
        if (items.length() == 0) {
            LinearLayout empty = card();
            addText(empty, getString(R.string.life_no_rewards), true);
            secondary(empty, R.string.life_shop_settings, () -> openWeb(SETUP_PATH));
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            LinearLayout card = card();
            String title = item.getString("title");
            addText(card, title, true);
            JSONObject offer = item.optJSONObject("offer");
            int cost = item.getInt("points");
            if (offer == null) {
                addText(card, getString(R.string.life_transfer_unavailable), false);
                continue;
            }
            String price = getString(R.string.life_reward_price, cost, euro(offer.getInt("amountMinor")));
            addText(card, price, false);
            String itemId = item.getString("itemId");
            if (unresolved || pendingItems.contains(itemId)) continue;
            if (points < cost) addText(card, getString(R.string.life_not_enough), false);
            else {
                String rewardId = offer.getString("rewardId");
                button(card, R.string.life_redeem, () -> confirmReward(title, price, itemId, rewardId));
            }
        }
    }

    private void confirmReward(String title, String price, String itemId, String rewardId) {
        if (busy || pendingRequest() != null) return;
        confirm(title, price, R.string.life_confirm, () -> {
            if (busy || pendingRequest() != null) return;
            JSONObject request = params("redemptionId", UUID.randomUUID().toString());
            put(request, "itemId", itemId);
            put(request, "rewardId", rewardId);
            if (!getPreferences(MODE_PRIVATE).edit().putString("pendingReward", request.toString()).commit()) {
                message(R.string.life_unavailable);
                return;
            }
            submitReward(request);
        });
    }

    private void submitReward(JSONObject request) {
        execute(() -> PersonalLifeApi.call(this, REDEEM, request), this::showTransfer, error -> {
            if (error instanceof PersonalLifeApi.Error && ((PersonalLifeApi.Error) error).status == 401) showError(error);
            else rpc(REWARDS, new JSONObject(), this::rewards);
        });
    }

    private void reconcile(String id, JSONObject retryRequest) {
        execute(() -> PersonalLifeApi.call(this, RECONCILE, params("redemptionId", id)), this::showTransfer, error -> {
            if (retryRequest != null && error instanceof PersonalLifeApi.Error
                    && ((PersonalLifeApi.Error) error).status == 404) {
                confirm(getString(R.string.life_request_missing), getString(R.string.life_retry_same_request),
                    R.string.life_retry, () -> submitReward(retryRequest));
            } else showError(error);
        });
    }

    private void showTransfer(JSONObject result) throws Exception {
        JSONObject redemption = result.getJSONObject("redemption");
        JSONObject saved = pendingRequest();
        if (saved != null && redemption.getString("id").equals(saved.getString("redemptionId"))
                && !"pending".equals(redemption.getString("state"))) clearPending();
        rpc(REWARDS, new JSONObject(), this::rewards);
    }

    private JSONObject pendingRequest() {
        String saved = getPreferences(MODE_PRIVATE).getString("pendingReward", null);
        if (saved == null) return null;
        try { return new JSONObject(saved); }
        catch (org.json.JSONException invalid) { throw new IllegalStateException("Invalid saved redemption"); }
    }

    private void clearPending() { getPreferences(MODE_PRIVATE).edit().remove("pendingReward").apply(); }

    private void choosePhoto(String occurrence) {
        if (busy || selectingPhoto) return;
        Dialog panel = new Dialog(this);
        LinearLayout actions = dialogPanel(panel, getString(occurrence == null ? R.string.life_scale_import : R.string.life_add_proof), null);
        button(actions, R.string.take_photo, () -> { panel.dismiss(); selectPhoto(occurrence, true); });
        secondary(actions, R.string.life_gallery, () -> { panel.dismiss(); selectPhoto(occurrence, false); });
        secondary(actions, android.R.string.cancel, panel::dismiss);
        showDialog(panel);
    }

    private void selectPhoto(String occurrence, boolean camera) {
        photoOccurrence = occurrence;
        selectingPhoto = true;
        try {
            if (camera) {
                if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    launchCamera();
                } else requestPermissions(new String[]{android.Manifest.permission.CAMERA}, CAMERA);
            } else {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, GALLERY);
            }
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            selectingPhoto = false;
            message(R.string.life_image_unavailable);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != CAMERA) return;
        if (grants.length == 1 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) launchCamera();
        else {
            selectingPhoto = false;
            message(R.string.life_image_unavailable);
            if (body.getChildCount() == 0) button(body, R.string.life_retry, () -> open(page));
        }
    }

    private void launchCamera() {
        try {
            captureUri = CaptureProvider.create(this);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, captureUri);
            intent.setClipData(ClipData.newRawUri("Photo", captureUri));
            intent.addFlags(URI_GRANTS);
            startActivityForResult(intent, CAMERA);
        } catch (ActivityNotFoundException | IOException | SecurityException unavailable) {
            if (captureUri != null) deleteCapture(captureUri);
            captureUri = null;
            selectingPhoto = false;
            message(R.string.life_image_unavailable);
            if (body.getChildCount() == 0) button(body, R.string.life_retry, () -> open(page));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CAMERA && request != GALLERY) return;
        Uri capture = captureUri;
        captureUri = null;
        selectingPhoto = false;
        String occurrence = photoOccurrence;
        photoOccurrence = null;
        if (capture != null) revokeUriPermission(capture, URI_GRANTS);
        Uri source = request == CAMERA ? capture : data == null ? null : data.getData();
        if (result != RESULT_OK || source == null || busy) {
            if (capture != null) deleteCapture(capture);
            if (body.getChildCount() == 0) open(page);
            return;
        }
        execute(() -> {
            JSONObject image;
            try { image = PersonalLifePhoto.read(getContentResolver(), source); }
            catch (Exception invalid) { throw new PersonalLifeApi.Error(415); }
            finally { if (capture != null) deleteCapture(capture); }
            JSONObject dataToSend = params("image", image);
            if (occurrence != null) put(dataToSend, "occurrenceId", occurrence);
            return PersonalLifeApi.call(this, occurrence == null ? SCALE_SUGGEST : COMPLETE, dataToSend);
        }, response -> {
            if (occurrence == null) applySuggestion(response);
            else completed();
        }, error -> {
            if (capture != null) deleteCapture(capture);
            showError(error);
        }, () -> { if (capture != null) deleteCapture(capture); });
    }

    private void deleteCapture(Uri uri) {
        revokeUriPermission(uri, URI_GRANTS);
        try { CaptureProvider.file(this, uri).delete(); }
        catch (IOException ignored) { }
    }

    private void openWeb(String path) {
        setResult(RESULT_OK, new Intent().putExtra(WEB_PATH, path));
        finish();
    }

    private interface Request { JSONObject run() throws Exception; }
    private interface Result { void accept(JSONObject result) throws Exception; }
    private interface Failure { void accept(Exception error); }

    private void rpc(PersonalLifeApi.Operation operation, JSONObject params, Result onResult) {
        execute(() -> PersonalLifeApi.call(this, operation, params), onResult, this::showError);
    }

    private void execute(Request request, Result onResult, Failure onFailure) {
        execute(request, onResult, onFailure, () -> { });
    }

    private void execute(Request request, Result onResult, Failure onFailure, Runnable abandoned) {
        if (busy) return;
        busy = true;
        message(R.string.life_loading);
        setActionsEnabled(false);
        SessionManager.get(this).sync(sync -> {
            if (isDestroyed() || isFinishing()) {
                abandoned.run();
                return;
            }
            if (sync == SessionManager.Result.UNAVAILABLE) {
                finishRequest(null, new IOException("Session unavailable"), onResult, onFailure);
                return;
            }
            worker.execute(() -> {
                try {
                    JSONObject result = request.run();
                    runOnUiThread(() -> finishRequest(result, null, onResult, onFailure));
                } catch (Exception error) {
                    runOnUiThread(() -> finishRequest(null, error, onResult, onFailure));
                }
            });
        });
    }

    private void finishRequest(JSONObject result, Exception error, Result onResult, Failure onFailure) {
        busy = false;
        if (isDestroyed() || isFinishing()) return;
        setActionsEnabled(true);
        message(0);
        if (error != null) onFailure.accept(error);
        else {
            try { onResult.accept(result); }
            catch (Exception invalid) { showError(invalid); }
        }
    }

    private void setActionsEnabled(boolean enabled) {
        nav.setEnabled(enabled);
        for (int i = 0; i < nav.getChildCount(); i++) nav.getChildAt(i).setEnabled(enabled && i != page.ordinal());
        setFormEnabled(body, enabled);
    }

    private void setFormEnabled(LinearLayout view, boolean enabled) {
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof LinearLayout) setFormEnabled((LinearLayout) child, enabled);
            else if (child instanceof Button || child instanceof EditText) child.setEnabled(enabled);
        }
    }

    private void showError(Exception error) {
        int code = error instanceof PersonalLifeApi.Error ? ((PersonalLifeApi.Error) error).status : 0;
        if (code == 401) {
            resetBody();
            message(R.string.life_signin_required);
            button(body, R.string.life_signin, () -> openWeb("/ui"));
        } else if (code == 422) {
            message(page == Page.SCALE ? R.string.life_manual_scale : R.string.life_retake);
            if (body.getChildCount() == 0) button(body, R.string.life_retry, () -> open(page));
        } else if (code == 413 || code == 415) {
            message(R.string.life_image_unavailable);
            if (body.getChildCount() == 0) button(body, R.string.life_retry, () -> open(page));
        }
        else if (code == 400 && page == Page.SCALE) message(R.string.life_scale_invalid);
        else {
            message(R.string.life_unavailable);
            if (body.getChildCount() == 0) button(body, R.string.life_retry, () -> open(page));
        }
    }

    private void message(int id) {
        status.setVisibility(id == 0 ? View.GONE : View.VISIBLE);
        if (id == 0) return;
        status.setText(id);
        final int color;
        if (id == R.string.life_completed || id == R.string.life_saved) color = style.good;
        else if (id == R.string.life_unavailable || id == R.string.life_scale_invalid) color = style.bad;
        else if (id == R.string.life_retake || id == R.string.life_image_unavailable || id == R.string.life_manual_scale) color = style.warn;
        else color = style.text;
        status.setTextColor(color);
    }

    private void resetBody() {
        body.removeAllViews();
        scaleFields = null;
        scroll.scrollTo(0, 0);
    }

    private LinearLayout card() {
        LinearLayout card = column();
        card.setBackground(style.surface(style.panel, style.line, 8));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(8);
        body.addView(card, layout);
        return card;
    }

    private void points(int value) {
        notice(card(), getString(R.string.life_points, value), style.accentDeep);
    }

    private void notice(LinearLayout view, int text, int color) { notice(view, getString(text), color); }

    private void notice(LinearLayout view, String text, int color) {
        TextView note = label(0, 15);
        note.setText(text);
        note.setTextColor(color);
        note.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.addView(note);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void addText(LinearLayout view, String text, boolean heading) {
        TextView label = label(0, heading ? 19 : 16);
        label.setText(text);
        if (heading) {
            label.setTypeface(null, Typeface.BOLD);
            if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
        }
        view.addView(label);
    }

    private TextView label(int text, int size) {
        TextView label = new TextView(this);
        label.setTextSize(size);
        label.setTextColor(style.text);
        label.setPadding(0, dp(5), 0, dp(5));
        if (text != 0) label.setText(text);
        return label;
    }

    private Button button(LinearLayout parent, int text, Runnable click) {
        return button(parent, text, click, true);
    }

    private Button secondary(LinearLayout parent, int text, Runnable click) {
        return button(parent, text, click, false);
    }

    private Button button(LinearLayout parent, int text, Runnable click, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        style.action(button, primary);
        button.setOnClickListener(view -> click.run());
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        parent.addView(button, layout);
        return button;
    }

    private void confirm(String title, String detail, int action, Runnable confirm) {
        Dialog panel = new Dialog(this);
        LinearLayout actions = dialogPanel(panel, title, detail);
        button(actions, action, () -> { panel.dismiss(); confirm.run(); });
        secondary(actions, android.R.string.cancel, panel::dismiss);
        showDialog(panel);
    }

    private LinearLayout dialogPanel(Dialog panel, String title, String detail) {
        panel.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout content = column();
        content.setBackground(style.surface(style.panel, style.accentBorder, 12));
        content.setPadding(dp(16), dp(14), dp(16), dp(16));
        addText(content, title, true);
        if (detail != null) addText(content, detail, false);
        ScrollView container = new ScrollView(this);
        container.addView(content);
        panel.setContentView(container);
        return content;
    }

    private void showDialog(Dialog panel) {
        panel.show();
        android.view.Window window = panel.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(420));
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        window.setDimAmount(.58f);
    }

    private int dp(int value) { return style.dp(value); }

    private static JSONObject params(String key, Object value) {
        JSONObject object = new JSONObject();
        put(object, key, value);
        return object;
    }

    private static void put(JSONObject object, String key, Object value) {
        try { object.put(key, value); }
        catch (org.json.JSONException invalid) { throw new IllegalArgumentException("Invalid Personal Life request"); }
    }

    private static String euro(int minor) {
        NumberFormat format = NumberFormat.getCurrencyInstance(Locale.getDefault());
        format.setCurrency(Currency.getInstance("EUR"));
        return format.format(BigDecimal.valueOf(minor, 2));
    }
}
