package com.liteask.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public class SettingsActivity extends Activity {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "LiteAsk-settings-io");
            thread.setDaemon(true);
            return thread;
        }
    });

    private static final int PAGE_PADDING_DP = 16;
    private static final int CARD_MAX_WIDTH_DP = 560;
    private static final int CARD_PADDING_SIDE_DP = 24;

    private Retained retained;
    private ScrollView page;
    private LinearLayout card;
    private EditText baseUrlInput;
    private EditText modelInput;
    private EditText keyInput;
    private CheckBox showKeyCheck;
    private Button saveButton;
    private Button cancelButton;
    private Button clearKeyButton;
    private Button restoreButton;
    private TextView statusView;
    private TextView keyStatusView;
    private AlertDialog activeDialog;
    private boolean rendering;
    private boolean keyTypeApplied;
    private boolean appliedKeyVisible;
    private int accentColor;
    private int textPrimaryColor;
    private int textSecondaryColor;
    private int errorColor;
    private ColorStateList secondaryColors;

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Object previous = getLastNonConfigurationInstance();
        if (previous instanceof Retained) {
            retained = (Retained) previous;
        } else {
            retained = new Retained();
        }
        retained.activity = this;
        if (retained.finishAfterSave) {
            retained.finishAfterSave = false;
            setResult(RESULT_OK);
            finish();
            return;
        }
        setTitle("设置");
        configureWindow();
        resolveThemeColors();
        buildContent();
        if (!retained.started) {
            startLoad();
        } else {
            renderState();
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public Object onRetainNonConfigurationInstance() {
        return retained;
    }

    @Override
    protected void onDestroy() {
        if (activeDialog != null) {
            activeDialog.setOnDismissListener(null);
            if (activeDialog.isShowing()) {
                activeDialog.dismiss();
            }
            activeDialog = null;
        }
        if (retained != null && retained.activity == this) {
            retained.activity = null;
            if (isFinishing()) {
                retained.baseUrlDraft = "";
                retained.modelDraft = "";
                retained.keyDraft = "";
                retained.keyVisible = false;
            }
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (page != null) {
            page.setPadding(dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP));
        }
        if (card != null) {
            applyCardWidth(newConfig);
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (retained != null && retained.busyForExit()) {
            Toast.makeText(this, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    @SuppressWarnings("deprecation")
    private void configureWindow() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        int scrim = scrimColor();
        window.setStatusBarColor(scrim);
        window.setNavigationBarColor(scrim);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    private int scrimColor() {
        TypedValue value = new TypedValue();
        float alpha = 0.3f;
        if (getTheme().resolveAttribute(android.R.attr.backgroundDimAmount, value, true)) {
            alpha = value.getFloat();
        }
        if (alpha < 0f) {
            alpha = 0f;
        }
        if (alpha > 1f) {
            alpha = 1f;
        }
        return Color.argb(Math.round(alpha * 255f), 0, 0, 0);
    }

    private void resolveThemeColors() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        accentColor = themeColor(android.R.attr.colorAccent, 0xFF3855CB);
        textPrimaryColor = themeColor(android.R.attr.textColorPrimary, night ? 0xFFE4E1E9 : 0xFF1B1B1F);
        textSecondaryColor = themeColor(android.R.attr.textColorSecondary, night ? 0xFFC4C6D0 : 0xFF5A5D72);
        errorColor = themeColor(android.R.attr.colorError, night ? 0xFFFFB4AB : 0xFFB3261E);
        secondaryColors = themeColorStateList(android.R.attr.textColorSecondary);
        if (secondaryColors == null) {
            secondaryColors = ColorStateList.valueOf(textSecondaryColor);
        }
    }

    private int themeColor(int attribute, int fallback) {
        TypedValue value = new TypedValue();
        if (!getTheme().resolveAttribute(attribute, value, true)) {
            return fallback;
        }
        if (value.resourceId != 0) {
            try {
                return getResources().getColor(value.resourceId, getTheme());
            } catch (RuntimeException missingColor) {
                return fallback;
            }
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return fallback;
    }

    private ColorStateList themeColorStateList(int attribute) {
        TypedValue value = new TypedValue();
        if (!getTheme().resolveAttribute(attribute, value, true)) {
            return null;
        }
        if (value.resourceId != 0) {
            try {
                return getResources().getColorStateList(value.resourceId, getTheme());
            } catch (RuntimeException missingColors) {
                return null;
            }
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return ColorStateList.valueOf(value.data);
        }
        return null;
    }

    private Drawable cardBackground() {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.windowBackground, value, true) && value.resourceId != 0) {
            try {
                return getResources().getDrawable(value.resourceId, getTheme());
            } catch (RuntimeException missingBackground) {
                return fallbackCardBackground();
            }
        }
        return fallbackCardBackground();
    }

    private Drawable fallbackCardBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(dp(22));
        background.setColor(themeColor(android.R.attr.colorBackground, Color.WHITE));
        return background;
    }

    private void buildContent() {
        page = new ScrollView(this);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        page.setPadding(dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP), dp(PAGE_PADDING_DP));
        page.setBackgroundColor(scrimColor());
        if (Build.VERSION.SDK_INT >= 26) {
            page.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }

        FrameLayout center = new FrameLayout(this);
        center.setClipChildren(false);
        page.addView(center, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBackground());
        card.setElevation(dp(12));
        card.setPadding(dp(CARD_PADDING_SIDE_DP), dp(20), dp(CARD_PADDING_SIDE_DP), dp(16));
        card.setClickable(true);
        center.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(textPrimaryColor);
        card.addView(title, matchWrap(0));

        TextView disclosure = new TextView(this);
        disclosure.setText("仅当你主动发起翻译或解释时，选中的文本才会发送到下面指定的服务。\n设置仅保存在本机。");
        disclosure.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        disclosure.setLineSpacing(0f, 1.15f);
        disclosure.setTextColor(textPrimaryColor);
        disclosure.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable noteBackground = new GradientDrawable();
        noteBackground.setShape(GradientDrawable.RECTANGLE);
        noteBackground.setCornerRadius(dp(12));
        noteBackground.setColor(Color.argb(24, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        disclosure.setBackground(noteBackground);
        card.addView(disclosure, matchWrap(14));

        baseUrlInput = createInput("https://example.com/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        baseUrlInput.setId(View.generateViewId());
        baseUrlInput.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        addFieldLabel("服务地址", baseUrlInput, 18);
        card.addView(baseUrlInput, matchWrap(6));
        card.addView(createHelper("仅支持 HTTPS，请填写 OpenAI 兼容 API 的基础地址。"), matchWrap(6));

        modelInput = createInput(AppSettings.DEFAULT_MODEL,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        modelInput.setId(View.generateViewId());
        modelInput.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        addFieldLabel("模型", modelInput, 16);
        card.addView(modelInput, matchWrap(6));

        keyInput = createInput("粘贴 API 密钥",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keyInput.setId(View.generateViewId());
        keyInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        addFieldLabel("API 密钥", keyInput, 16);
        card.addView(keyInput, matchWrap(6));

        keyStatusView = createHelper("");
        card.addView(keyStatusView, matchWrap(6));

        showKeyCheck = new CheckBox(this);
        showKeyCheck.setText("显示正在输入的密钥");
        showKeyCheck.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        showKeyCheck.setTextColor(secondaryColors);
        showKeyCheck.setButtonTintList(new ColorStateList(
                new int[][] { new int[] { android.R.attr.state_checked }, new int[0] },
                new int[] { accentColor, textSecondaryColor }));
        showKeyCheck.setSaveEnabled(false);
        card.addView(showKeyCheck, matchWrap(0));

        LinearLayout utilities = new LinearLayout(this);
        utilities.setOrientation(LinearLayout.HORIZONTAL);
        utilities.setGravity(Gravity.CENTER_VERTICAL);
        restoreButton = createTextButton("恢复默认");
        utilities.addView(restoreButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        clearKeyButton = createTextButton("清除密钥");
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearParams.leftMargin = dp(8);
        utilities.addView(clearKeyButton, clearParams);
        card.addView(utilities, matchWrap(6));

        statusView = new TextView(this);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusView.setLineSpacing(0f, 1.15f);
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusView.setVisibility(View.GONE);
        card.addView(statusView, matchWrap(6));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        cancelButton = createDefaultButton("取消");
        actions.addView(cancelButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        saveButton = createPrimaryButton("保存");
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        saveParams.leftMargin = dp(12);
        actions.addView(saveButton, saveParams);
        card.addView(actions, matchWrap(12));

        watchDraft(baseUrlInput, 0);
        watchDraft(modelInput, 1);
        watchDraft(keyInput, 2);

        baseUrlInput.setOnEditorActionListener(nextFieldListener(modelInput));
        modelInput.setOnEditorActionListener(nextFieldListener(keyInput));
        keyInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    if (retained != null && retained.editable()) {
                        attemptSave();
                    }
                    return true;
                }
                return false;
            }
        });
        showKeyCheck.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (rendering || retained == null) {
                    return;
                }
                retained.keyVisible = checked;
                applyKeyInputType();
            }
        });
        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (retained == null) {
                    return;
                }
                if (retained.loadFailed) {
                    startLoad();
                } else {
                    attemptSave();
                }
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (retained != null && retained.busyForExit()) {
                    return;
                }
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        clearKeyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmClearKey();
            }
        });
        restoreButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                restoreDefaults();
            }
        });

        setContentView(page);
        applyCardWidth(getResources().getConfiguration());
    }

    private EditText createInput(String hint, int inputType) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setInputType(inputType);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setMinHeight(dp(48));
        input.setSaveEnabled(false);
        input.setSelectAllOnFocus(false);
        input.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        if (Build.VERSION.SDK_INT >= 26) {
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        return input;
    }

    private void addFieldLabel(String labelText, EditText input, int topMarginDp) {
        TextView label = new TextView(this);
        label.setText(labelText);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(textPrimaryColor);
        label.setLabelFor(input.getId());
        card.addView(label, matchWrap(topMarginDp));
    }

    private TextView createHelper(String text) {
        TextView helper = new TextView(this);
        helper.setText(text);
        helper.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        helper.setLineSpacing(0f, 1.15f);
        helper.setTextColor(textSecondaryColor);
        return helper;
    }

    private Button createPrimaryButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setSaveEnabled(false);
        int[][] states = new int[][] { new int[] { -android.R.attr.state_enabled }, new int[0] };
        int disabledAccent = Color.argb(80, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        button.setBackgroundTintList(new ColorStateList(states, new int[] { disabledAccent, accentColor }));
        int luminance = (Color.red(accentColor) * 299 + Color.green(accentColor) * 587 + Color.blue(accentColor) * 114) / 1000;
        int enabledText = luminance > 165 ? Color.BLACK : Color.WHITE;
        int disabledText = Color.argb(150, Color.red(enabledText), Color.green(enabledText), Color.blue(enabledText));
        button.setTextColor(new ColorStateList(states, new int[] { disabledText, enabledText }));
        return button;
    }

    private Button createDefaultButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setSaveEnabled(false);
        return button;
    }

    private Button createTextButton(String text) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(dp(64));
        button.setMinimumWidth(dp(64));
        int disabledAccent = Color.argb(100, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        button.setTextColor(new ColorStateList(
                new int[][] { new int[] { -android.R.attr.state_enabled }, new int[0] },
                new int[] { disabledAccent, accentColor }));
        button.setSaveEnabled(false);
        return button;
    }

    private TextView.OnEditorActionListener nextFieldListener(final View next) {
        return new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE) {
                    next.requestFocus();
                    return true;
                }
                return false;
            }
        };
    }

    private void watchDraft(final EditText input, final int which) {
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                if (rendering || retained == null) {
                    return;
                }
                input.setError(null);
                if (which == 0) {
                    retained.baseUrlDraft = text.toString();
                } else if (which == 1) {
                    retained.modelDraft = text.toString();
                } else {
                    retained.keyDraft = text.toString();
                }
                if (retained.error != null || retained.notice != null) {
                    retained.error = null;
                    retained.notice = null;
                    renderStatus();
                }
                refreshHints();
            }
        });
    }

    private LinearLayout.LayoutParams matchWrap(int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMarginDp);
        return params;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void applyCardWidth(Configuration configuration) {
        if (card == null) {
            return;
        }
        float density = configuration.densityDpi / 160f;
        if (density <= 0f) {
            density = getResources().getDisplayMetrics().density;
        }
        int available = configuration.screenWidthDp > 0
                ? Math.round(configuration.screenWidthDp * density)
                : getResources().getDisplayMetrics().widthPixels;
        int inset = Math.round(dp(PAGE_PADDING_DP));
        int width = Math.min(Math.round(dp(CARD_MAX_WIDTH_DP)), available - 2 * inset);
        if (width < Math.round(dp(200))) {
            width = Math.max(1, available - inset);
        }
        ViewGroup.LayoutParams existing = card.getLayoutParams();
        existing.width = width;
        card.setLayoutParams(existing);
    }

    private void setFieldText(EditText input, String value) {
        if (!input.getText().toString().equals(value)) {
            input.setText(value);
            input.setSelection(value.length());
        }
    }

    private void applyKeyInputType() {
        if (keyInput == null || retained == null) {
            return;
        }
        if (keyTypeApplied && appliedKeyVisible == retained.keyVisible) {
            return;
        }
        int variation = retained.keyVisible
                ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_PASSWORD;
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | variation;
        keyInput.setInputType(type);
        keyInput.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        keyInput.setSingleLine(true);
        keyTypeApplied = true;
        appliedKeyVisible = retained.keyVisible;
        keyInput.setSelection(keyInput.getText().length());
    }

    private void renderState() {
        if (card == null || retained == null) {
            return;
        }
        rendering = true;
        setFieldText(baseUrlInput, retained.baseUrlDraft);
        setFieldText(modelInput, retained.modelDraft);
        setFieldText(keyInput, retained.keyDraft);
        if (showKeyCheck.isChecked() != retained.keyVisible) {
            showKeyCheck.setChecked(retained.keyVisible);
        }
        applyKeyInputType();
        boolean editable = retained.editable();
        boolean busyForExit = retained.busyForExit();
        baseUrlInput.setEnabled(editable);
        modelInput.setEnabled(editable);
        keyInput.setEnabled(editable);
        showKeyCheck.setEnabled(editable);
        saveButton.setEnabled(editable || (retained.loadFailed && !busyForExit && !retained.loading));
        cancelButton.setEnabled(!busyForExit);
        restoreButton.setEnabled(editable);
        clearKeyButton.setEnabled(editable);
        clearKeyButton.setVisibility(retained.loaded && retained.hasStoredKey ? View.VISIBLE : View.GONE);
        if (retained.loading) {
            saveButton.setText("请稍候");
        } else if (retained.loadFailed) {
            saveButton.setText("重试");
        } else if (retained.saving) {
            saveButton.setText("保存中…");
        } else {
            saveButton.setText("保存");
        }
        rendering = false;
        renderStatus();
        refreshHints();
    }

    private void renderStatus() {
        String message = null;
        int color = textSecondaryColor;
        if (retained.loading) {
            message = "正在读取设置…";
        } else if (retained.saving) {
            message = "正在保存…";
        } else if (retained.clearing) {
            message = "正在清除密钥…";
        } else if (retained.error != null) {
            message = retained.error;
            color = errorColor;
        } else if (retained.notice != null) {
            message = retained.notice;
            color = accentColor;
        }
        if (message == null) {
            statusView.setVisibility(View.GONE);
            statusView.setText("");
            return;
        }
        statusView.setVisibility(View.VISIBLE);
        statusView.setText(message);
        statusView.setTextColor(color);
    }

    private void refreshHints() {
        if (keyStatusView == null || keyInput == null || retained == null) {
            return;
        }
        if (!retained.loaded) {
            keyStatusView.setText("密钥仅加密保存在本机，并与服务地址绑定。");
            keyInput.setHint("粘贴 API 密钥");
            return;
        }
        String normalizedDraft = null;
        try {
            normalizedDraft = AppSettings.normalizeBaseUrl(retained.baseUrlDraft);
        } catch (IllegalArgumentException invalidDraft) {
            normalizedDraft = null;
        }
        boolean sameAddress = normalizedDraft != null && normalizedDraft.equals(retained.storedBaseUrl);
        if (!retained.hasStoredKey) {
            keyStatusView.setText("尚未保存密钥。密钥仅加密保存在本机，并与服务地址绑定。");
            keyInput.setHint("粘贴 API 密钥");
        } else if (normalizedDraft == null) {
            keyStatusView.setText("已保存密钥（不显示）。请输入有效的 HTTPS 服务地址；地址未变时留空将保留原密钥。");
            keyInput.setHint("地址未变时可留空保留密钥");
        } else if (sameAddress) {
            keyStatusView.setText("已保存密钥（不显示）。地址未变时留空将保留原密钥。");
            keyInput.setHint("留空保留已保存的密钥");
        } else {
            keyStatusView.setText("已保存密钥（不显示）。服务地址已更改，留空保存将清除原密钥。");
            keyInput.setHint("地址已更改，请重新输入密钥");
        }
    }

    private void startLoad() {
        final Retained state = retained;
        state.started = true;
        state.loading = true;
        state.loadFailed = false;
        state.error = null;
        state.notice = null;
        renderState();
        final Context appContext = getApplicationContext();
        IO.execute(new Runnable() {
            @Override
            public void run() {
                AppSettings settings = null;
                Exception error = null;
                try {
                    settings = AppSettings.load(appContext);
                } catch (Exception failure) {
                    error = failure;
                }
                postLoadResult(state, settings, error);
            }
        });
    }

    private void postLoadResult(final Retained state, final AppSettings settings, final Exception error) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                completeLoad(state, settings, error);
            }
        });
    }

    private void completeLoad(Retained state, AppSettings settings, Exception error) {
        state.loading = false;
        if (error != null || settings == null) {
            state.loaded = false;
            state.loadFailed = true;
            state.error = "读取设置失败，请重试。";
        } else {
            state.loaded = true;
            state.loadFailed = false;
            state.hasStoredKey = !settings.apiKey.isEmpty();
            state.storedBaseUrl = settings.baseUrl;
            state.baseUrlDraft = settings.baseUrl;
            state.modelDraft = settings.model;
            state.keyDraft = "";
            state.keyVisible = false;
            state.error = null;
            state.notice = null;
        }
        renderIfActive(state);
    }

    private void attemptSave() {
        Retained state = retained;
        if (state == null || !state.editable()) {
            return;
        }
        String url;
        try {
            url = AppSettings.normalizeBaseUrl(state.baseUrlDraft);
        } catch (IllegalArgumentException invalidUrl) {
            baseUrlInput.setError(invalidUrl.getMessage());
            baseUrlInput.requestFocus();
            return;
        }
        String model;
        try {
            model = AppSettings.normalizeModel(state.modelDraft);
        } catch (IllegalArgumentException invalidModel) {
            modelInput.setError(invalidModel.getMessage());
            modelInput.requestFocus();
            return;
        }
        String key;
        try {
            key = AppSettings.normalizeApiKey(state.keyDraft);
        } catch (IllegalArgumentException invalidKey) {
            keyInput.setError(invalidKey.getMessage());
            keyInput.requestFocus();
            return;
        }
        if (key.isEmpty() && state.hasStoredKey && !url.equals(state.storedBaseUrl)) {
            confirmAddressChange(url, model, key);
            return;
        }
        executeSave(url, model, key);
    }

    private void confirmAddressChange(final String url, final String model, final String key) {
        if (activeDialog != null && activeDialog.isShowing()) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("服务地址已更改")
                .setMessage("原密钥不会用于新的服务地址。继续保存会清除已保存的密钥，之后需要重新输入密钥。")
                .setNegativeButton("取消", null)
                .setPositiveButton("继续保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        executeSave(url, model, key);
                    }
                })
                .create();
        showProtected(dialog);
    }

    private void executeSave(final String url, final String model, final String key) {
        final Retained state = retained;
        if (state == null || !state.editable()) {
            return;
        }
        state.saving = true;
        state.error = null;
        state.notice = null;
        renderState();
        final Context appContext = getApplicationContext();
        IO.execute(new Runnable() {
            @Override
            public void run() {
                AppSettings saved = null;
                Exception error = null;
                try {
                    saved = AppSettings.save(appContext, url, model, key);
                } catch (Exception failure) {
                    error = failure;
                }
                postSaveResult(state, saved, error);
            }
        });
    }

    private void postSaveResult(final Retained state, final AppSettings saved, final Exception error) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                completeSave(state, saved, error);
            }
        });
    }

    private void completeSave(Retained state, AppSettings saved, Exception error) {
        state.saving = false;
        if (error != null || saved == null) {
            state.error = "保存失败，请重试。";
            state.notice = null;
            renderIfActive(state);
            return;
        }
        state.loaded = true;
        state.loadFailed = false;
        state.hasStoredKey = !saved.apiKey.isEmpty();
        state.storedBaseUrl = saved.baseUrl;
        state.baseUrlDraft = saved.baseUrl;
        state.modelDraft = saved.model;
        state.keyDraft = "";
        state.keyVisible = false;
        state.error = null;
        state.notice = null;
        SettingsActivity activity = state.activity;
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.setResult(RESULT_OK);
            activity.finish();
        } else {
            state.finishAfterSave = true;
        }
    }

    private void confirmClearKey() {
        if (retained == null || !retained.editable() || (activeDialog != null && activeDialog.isShowing())) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("清除已保存的密钥？")
                .setMessage("清除后，翻译和解释将无法使用，直到你重新输入并保存密钥。服务地址和模型不会改变。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        executeClearKey();
                    }
                })
                .create();
        showProtected(dialog);
    }

    private void executeClearKey() {
        final Retained state = retained;
        if (state == null || !state.editable()) {
            return;
        }
        state.clearing = true;
        state.error = null;
        state.notice = null;
        renderState();
        final Context appContext = getApplicationContext();
        IO.execute(new Runnable() {
            @Override
            public void run() {
                Exception error = null;
                try {
                    AppSettings.clearApiKey(appContext);
                } catch (Exception failure) {
                    error = failure;
                }
                postClearResult(state, error);
            }
        });
    }

    private void postClearResult(final Retained state, final Exception error) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                completeClearKey(state, error);
            }
        });
    }

    private void completeClearKey(Retained state, Exception error) {
        state.clearing = false;
        if (error != null) {
            state.error = "清除密钥失败，请重试。";
            state.notice = null;
        } else {
            state.hasStoredKey = false;
            state.keyDraft = "";
            state.keyVisible = false;
            state.error = null;
            state.notice = "已清除已保存的密钥。";
        }
        renderIfActive(state);
    }

    private void restoreDefaults() {
        Retained state = retained;
        if (state == null || !state.editable()) {
            return;
        }
        state.baseUrlDraft = AppSettings.DEFAULT_BASE_URL;
        state.modelDraft = AppSettings.DEFAULT_MODEL;
        state.keyDraft = "";
        state.keyVisible = false;
        state.error = null;
        state.notice = "已恢复默认地址和模型，保存后生效。";
        renderState();
    }

    private void showProtected(final AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        activeDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dismissed) {
                if (activeDialog == dialog) {
                    activeDialog = null;
                }
            }
        });
        dialog.show();
    }

    private static void renderIfActive(Retained state) {
        SettingsActivity activity = state.activity;
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.renderState();
        }
    }

    private static final class Retained {
        SettingsActivity activity;
        boolean started;
        boolean loading;
        boolean loaded;
        boolean loadFailed;
        boolean saving;
        boolean clearing;
        boolean finishAfterSave;
        boolean hasStoredKey;
        boolean keyVisible;
        String storedBaseUrl = AppSettings.DEFAULT_BASE_URL;
        String baseUrlDraft = "";
        String modelDraft = "";
        String keyDraft = "";
        String notice;
        String error;

        boolean editable() {
            return loaded && !loading && !saving && !clearing;
        }

        boolean busyForExit() {
            return saving || clearing;
        }
    }
}
