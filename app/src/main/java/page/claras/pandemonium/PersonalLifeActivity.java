package page.claras.pandemonium;

import static page.claras.pandemonium.PersonalLifeApi.Operation.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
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
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PersonalLifeActivity extends Activity {
    static final String WEB_PATH = "personalLifeWebPath";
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
    private Page page = Page.TODAY;
    private boolean busy;
    private int scalePage = 1;
    private final String[] draft = new String[SCALE_KEYS.length];
    private EditText[] scaleFields;
    private Uri captureUri;
    private String photoOccurrence;
    private boolean selectingPhoto;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            page = Page.valueOf(state.getString("page", Page.TODAY.name()));
            selectingPhoto = state.getBoolean("selectingPhoto");
            photoOccurrence = state.getString("photoOccurrence");
            String capture = state.getString("capture");
            if (capture != null) captureUri = Uri.parse(capture);
        }
        root = column();
        root.setBackgroundColor(Color.rgb(15, 11, 22));
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        LinearLayout shell = column();
        shell.setPadding(dp(16), dp(8), dp(16), dp(12));
        root.addView(shell, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout header = new LinearLayout(this);
        shell.addView(header);
        button(header, R.string.life_back, this::goBack);
        TextView title = label(R.string.life_title, 24);
        title.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title);
        nav = new LinearLayout(this);
        shell.addView(nav);
        status = label(0, 15);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        shell.addView(status);
        scroll = new ScrollView(this);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body = column();
        scroll.addView(body);
        setContentView(root);
        worker.execute(() -> CaptureProvider.pruneExpired(this));
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::goBack);
        if (selectingPhoto) drawNav(); else open(page);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", page.name());
        state.putBoolean("selectingPhoto", selectingPhoto);
        state.putString("photoOccurrence", photoOccurrence);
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
        captureDraft();
        page = destination;
        drawNav();
        resetBody();
        switch (page) {
            case TODAY: rpc(TODAY, new JSONObject(), this::today); break;
            case SCALE: loadScale(); break;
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
        Button button = button(nav, title, () -> open(destination));
        button.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        button.setSelected(page == destination);
        button.setEnabled(page != destination);
    }

    private void today(JSONObject result) throws Exception {
        resetBody();
        addText(body, getString(R.string.life_points, result.getJSONObject("wallet").getInt("available")), false);
        JSONObject next = result.optJSONObject("next");
        if (next == null) {
            addText(body, getString(R.string.life_no_task), false);
            return;
        }
        LinearLayout card = card();
        addText(card, next.getString("title"), true);
        ZoneId zone = ZoneId.of(result.getString("timezone"));
        DateTimeFormatter time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone);
        addText(card, getString(R.string.life_task_window, time.format(Instant.ofEpochMilli(next.getLong("startAt"))),
            time.format(Instant.ofEpochMilli(next.getLong("endAt"))), next.getInt("points")), false);
        addText(card, next.getString("action"), false);
        if (!"available".equals(next.getString("state"))) return;
        String path = next.optString("actionPath");
        if (path.startsWith("/") && !path.startsWith("//")) button(card, R.string.life_open_task, () -> openWeb(path));
        String occurrence = next.getString("occurrenceId");
        if ("none".equals(next.getString("proofKind"))) {
            button(card, R.string.life_complete, () -> rpc(COMPLETE, params("occurrenceId", occurrence),
                response -> completed()));
        } else {
            button(card, R.string.life_add_proof, () -> choosePhoto(occurrence));
        }
    }

    private void completed() {
        open(Page.TODAY);
    }

    private void loadScale() {
        rpc(SCALE_HISTORY, params("page", scalePage), this::scale);
    }

    private void scale(JSONObject result) throws Exception {
        resetBody();
        LinearLayout form = card();
        addText(form, getString(R.string.life_scale_add), true);
        button(form, R.string.life_scale_import, () -> choosePhoto(null));
        scaleFields = new EditText[SCALE_KEYS.length];
        for (int i = 0; i < SCALE_KEYS.length; i++) {
            EditText field = new EditText(this);
            TextView label = label(SCALE_LABELS[i], 15);
            field.setId(View.generateViewId());
            field.setSaveEnabled(false);
            label.setLabelFor(field.getId());
            form.addView(label);
            field.setSingleLine(true);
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
        if (readings.length() == 0) addText(body, getString(R.string.life_scale_empty), false);
        final int currentPage = result.getInt("page");
        if (currentPage > 1) button(body, R.string.life_previous, () -> changeScalePage(currentPage - 1));
        if (result.getBoolean("hasMore")) button(body, R.string.life_next, () -> changeScalePage(currentPage + 1));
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
        addText(body, getString(R.string.life_points, points), false);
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
                addText(card, getString(R.string.life_pending), false);
                button(card, R.string.life_check_transfer, () -> reconcile(id, null));
            } else {
                addText(card, getString("settled".equals(state) ? R.string.life_transferred : R.string.life_declined), false);
            }
        }
        if (saved != null && !found) {
            LinearLayout card = card();
            addText(card, getString(R.string.life_transfer_unknown), false);
            String id = saved.getString("redemptionId");
            button(card, R.string.life_check_transfer, () -> reconcile(id, saved));
        }
        final boolean unresolved = pendingRequest() != null;
        JSONArray items = result.getJSONArray("items");
        if (items.length() == 0) addText(body, getString(R.string.life_no_rewards), false);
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
        new AlertDialog.Builder(this).setTitle(title).setMessage(price)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.life_confirm, (dialog, selected) -> {
                if (busy || pendingRequest() != null) return;
                JSONObject request = params("redemptionId", UUID.randomUUID().toString());
                put(request, "itemId", itemId);
                put(request, "rewardId", rewardId);
                if (!getPreferences(MODE_PRIVATE).edit().putString("pendingReward", request.toString()).commit()) {
                    message(R.string.life_unavailable);
                    return;
                }
                submitReward(request);
            }).show();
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
                new AlertDialog.Builder(this).setTitle(R.string.life_request_missing)
                    .setMessage(R.string.life_retry_same_request).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.life_retry, (dialog, which) -> submitReward(retryRequest)).show();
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
        new AlertDialog.Builder(this).setTitle(occurrence == null ? R.string.life_scale_import : R.string.life_add_proof)
            .setItems(new String[]{getString(R.string.take_photo), getString(R.string.life_gallery)}, (dialog, index) -> {
                photoOccurrence = occurrence;
                selectingPhoto = true;
                try {
                    if (index == 0) {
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
            }).show();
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
        if (id != 0) status.setText(id);
    }

    private void resetBody() {
        body.removeAllViews();
        scaleFields = null;
        scroll.scrollTo(0, 0);
    }

    private LinearLayout card() {
        LinearLayout card = column();
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(Color.rgb(21, 16, 29));
        surface.setStroke(dp(1), Color.rgb(56, 40, 79));
        surface.setCornerRadius(dp(8));
        card.setBackground(surface);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(8);
        body.addView(card, layout);
        return card;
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
        label.setTextColor(Color.rgb(244, 239, 255));
        label.setPadding(0, dp(5), 0, dp(5));
        if (text != 0) label.setText(text);
        return label;
    }

    private Button button(LinearLayout parent, int text, Runnable click) {
        Button button = new Button(this);
        button.setText(text);
        button.setMinHeight(dp(48));
        button.setAllCaps(false);
        button.setOnClickListener(view -> click.run());
        parent.addView(button);
        return button;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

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
