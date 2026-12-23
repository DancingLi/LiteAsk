package com.liteask.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int EDIT_SETTINGS = 1;
    private static final long RENDER_INTERVAL_MS = 50L;
    private static final int MODE_NONE = 0;
    private static final int MODE_TRANSLATE = 1;
    private static final int MODE_EXPLAIN = 2;
    private static final int STATUS_NEUTRAL = 0;
    private static final int STATUS_WORKING = 1;
    private static final int STATUS_DONE = 2;
    private static final int STATUS_ERROR = 3;
    private static final int STYLE_PRIMARY = 0;
    private static final int STYLE_SECONDARY = 1;
    private static final int STYLE_TEXT = 2;
    private static final int STYLE_QUIET = 3;
    private static final String STATE_INPUT = "liteask.input";
    private static final String STATE_RESULT = "liteask.result";
    private static final String STATE_MODE = "liteask.mode";
    private static final String STATE_STATUS = "liteask.status";
    private static final String STATE_STATUS_KIND = "liteask.status_kind";
    private static final String STATE_PLACEHOLDER = "liteask.placeholder";
    private static final String STATE_SETTINGS_ACTION_VISIBLE = "liteask.settings_action_visible";
    private static final String STATE_SETTINGS_ACTION_TEXT = "liteask.settings_action_text";
    private static final String STATE_WAS_BUSY = "liteask.was_busy";
    private static final String STATE_INPUT_MESSAGE = "liteask.input_message";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SelectionRequestGate requestGate = new SelectionRequestGate();
    private final Object streamLock = new Object();
    private final StringBuilder streamBuilder = new StringBuilder();
    private final Runnable renderTask = new Runnable() {
        @Override
        public void run() {
            renderStream();
        }
    };
    private final TextWatcher inputWatcher = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable text) {
            if (destroyed) {
                return;
            }
            refreshInputMeta();
            if (resultText.length() > 0 && !requestGate.isBusy()) {
                setStatus(STATUS_NEUTRAL, "原文已更改，下方仍为上一次结果。");
            }
        }
    };

    private boolean destroyed;
    private boolean night;
    private Palette palette;
    private ExecutorService configExecutor;
    private ChatClient activeClient;
    private long streamToken;
    private boolean renderScheduled;
    private long lastRenderUptime;
    private long scrollRequestId;
    private String resultText = "";
    private int currentMode = MODE_NONE;
    private int currentStatusKind = STATUS_NEUTRAL;
    private LinearLayout root;
    private ScrollView scrollView;
    private LinearLayout content;
    private EditText input;
    private TextView counter;
    private TextView inputMessage;
    private ImageView brandMark;
    private LinearLayout titleGroup;
    private LinearLayout.LayoutParams titlesLp;
    private TextView titleView;
    private TextView subtitle;
    private Button translateButton;
    private Button explainButton;
    private Button settingsButton;
    private Button closeButton;
    private Button settingsAction;
    private LinearLayout resultCard;
    private TextView resultTitle;
    private Button copyButton;
    private ProgressBar progress;
    private TextView statusLabel;
    private Button cancelButton;
    private TextView placeholder;
    private TextView resultBody;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        night = isNight(getResources().getConfiguration());
        palette = new Palette(night);
        configExecutor = Executors.newSingleThreadExecutor();
        buildUi();
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        applyWindowFrame();
        if (savedInstanceState != null) {
            restoreInstanceState(savedInstanceState);
        } else {
            consumeIncoming(getIntent());
        }
        input.addTextChangedListener(inputWatcher);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setPadding(dp(20), dp(16), dp(20), dp(18));
        root.setClipToPadding(false);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        brandMark = new ImageView(this);
        brandMark.setImageResource(R.mipmap.ic_launcher);
        brandMark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(brandMark, new LinearLayout.LayoutParams(dp(38), dp(38)));

        titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.VERTICAL);
        titlesLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.setMargins(dp(11), 0, dp(4), 0);
        header.addView(titleGroup, titlesLp);

        titleView = new TextView(this);
        titleView.setText("LiteAsk");
        titleView.setTextColor(palette.text);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setIncludeFontPadding(false);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setLetterSpacing(0.01f);
        titleGroup.addView(titleView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        subtitle = new TextView(this);
        subtitle.setText("划词翻译与解释");
        subtitle.setTextColor(palette.subtext);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        subtitle.setIncludeFontPadding(false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setLetterSpacing(0.02f);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subtitleLp.setMargins(0, dp(2), 0, 0);
        titleGroup.addView(subtitle, subtitleLp);

        settingsButton = makeButton("设置", STYLE_TEXT, 14f);
        settingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSettings();
            }
        });
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        settingsLp.setMargins(0, 0, dp(2), 0);
        header.addView(settingsButton, settingsLp);

        closeButton = makeButton("关闭", STYLE_QUIET, 14f);
        closeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        header.addView(closeButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(false);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        scrollLp.setMargins(0, dp(10), 0, 0);
        root.addView(scrollView, scrollLp);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        TextView sourceLabel = new TextView(this);
        sourceLabel.setText("原文");
        sourceLabel.setTextColor(palette.primary);
        sourceLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sourceLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sourceLabel.setIncludeFontPadding(false);
        sourceLabel.setSingleLine(true);
        sourceLabel.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams sourceLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sourceLp.setMargins(0, 0, 0, dp(8));
        content.addView(sourceLabel, sourceLp);

        input = new EditText(this);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.hint);
        input.setHint("输入或粘贴需要翻译或解释的文字");
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(false);
        input.setImeOptions(EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setLineSpacing(0f, 1.25f);
        input.setHorizontallyScrolling(false);
        input.setIncludeFontPadding(false);
        input.setSelectAllOnFocus(false);
        input.setVerticalScrollBarEnabled(true);
        input.setBackground(inputBackground());
        input.setBackgroundTintList(null);
        input.setHighlightColor(withAlpha(palette.primary, 48));
        content.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView meta = new TextView(this);
        meta.setText("点翻译或解释后才会发送原文");
        meta.setTextColor(palette.subtext);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        meta.setIncludeFontPadding(false);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        metaRow.addView(meta, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        counter = new TextView(this);
        counter.setTextColor(palette.subtext);
        counter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        counter.setIncludeFontPadding(false);
        counter.setSingleLine(true);
        counter.setGravity(Gravity.END);
        LinearLayout.LayoutParams counterLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        counterLp.setMargins(dp(8), 0, 0, 0);
        metaRow.addView(counter, counterLp);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaLp.setMargins(0, dp(7), 0, 0);
        content.addView(metaRow, metaLp);

        inputMessage = new TextView(this);
        inputMessage.setBackground(null);
        inputMessage.setTextColor(palette.error);
        inputMessage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        inputMessage.setIncludeFontPadding(false);
        inputMessage.setLineSpacing(0f, 1.15f);
        inputMessage.setVisibility(View.GONE);
        inputMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams messageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        messageLp.setMargins(dp(2), dp(5), dp(2), 0);
        content.addView(inputMessage, messageLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        translateButton = makeButton("翻译", STYLE_PRIMARY, 15f);
        explainButton = makeButton("解释", STYLE_SECONDARY, 15f);
        translateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                request(false);
            }
        });
        explainButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                request(true);
            }
        });
        LinearLayout.LayoutParams translateLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        translateLp.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams explainLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        explainLp.setMargins(dp(5), 0, 0, 0);
        actions.addView(translateButton, translateLp);
        actions.addView(explainButton, explainLp);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionsLp.setMargins(0, dp(14), 0, 0);
        content.addView(actions, actionsLp);

        settingsAction = makeButton("配置 API Key · 前往设置", STYLE_SECONDARY, 14f);
        settingsAction.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSettings();
            }
        });
        settingsAction.setVisibility(View.GONE);
        LinearLayout.LayoutParams settingsActionLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        settingsActionLp.setMargins(0, dp(10), 0, 0);
        content.addView(settingsAction, settingsActionLp);

        resultCard = new LinearLayout(this);
        resultCard.setVisibility(View.GONE);
        resultCard.setOrientation(LinearLayout.VERTICAL);
        resultCard.setPadding(dp(16), dp(10), dp(4), dp(14));
        resultCard.setBackground(shape(palette.resultBg, 18, 1, palette.outline));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(0, dp(16), 0, 0);
        content.addView(resultCard, cardLp);

        LinearLayout resultHeader = new LinearLayout(this);
        resultHeader.setOrientation(LinearLayout.HORIZONTAL);
        resultHeader.setGravity(Gravity.CENTER_VERTICAL);
        resultTitle = new TextView(this);
        resultTitle.setText("结果");
        resultTitle.setTextColor(palette.primary);
        resultTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        resultTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resultTitle.setIncludeFontPadding(false);
        resultTitle.setSingleLine(true);
        resultTitle.setEllipsize(TextUtils.TruncateAt.END);
        resultTitle.setLetterSpacing(0.04f);
        resultHeader.addView(resultTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        copyButton = makeButton("复制结果", STYLE_TEXT, 13f);
        copyButton.setEnabled(false);
        copyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyResult();
            }
        });
        resultHeader.addView(copyButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        resultCard.addView(resultHeader, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(palette.primary));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        progressLp.setMargins(0, 0, dp(8), 0);
        statusRow.addView(progress, progressLp);

        statusLabel = new TextView(this);
        statusLabel.setTextColor(palette.subtext);
        statusLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusLabel.setIncludeFontPadding(false);
        statusLabel.setLineSpacing(0f, 1.15f);
        statusLabel.setMaxLines(4);
        statusLabel.setEllipsize(TextUtils.TruncateAt.END);
        statusLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(statusLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        cancelButton = makeButton("取消", STYLE_TEXT, 13f);
        cancelButton.setVisibility(View.GONE);
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                cancelActiveByUser();
            }
        });
        statusRow.addView(cancelButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        resultCard.addView(statusRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        placeholder = new TextView(this);
        placeholder.setText("结果会显示在这里。");
        placeholder.setTextColor(palette.subtext);
        placeholder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        placeholder.setIncludeFontPadding(false);
        placeholder.setLineSpacing(0f, 1.3f);
        placeholder.setPadding(0, dp(5), dp(12), dp(3));
        resultCard.addView(placeholder, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        resultBody = new TextView(this);
        resultBody.setTextColor(palette.text);
        resultBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        resultBody.setIncludeFontPadding(false);
        resultBody.setLineSpacing(0f, 1.38f);
        resultBody.setPadding(0, dp(6), dp(12), dp(2));
        resultBody.setTextIsSelectable(true);
        resultBody.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        resultBody.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        resultBody.setVisibility(View.GONE);
        resultCard.addView(resultBody, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setStatus(STATUS_NEUTRAL, "内容只在点击按钮后发送。");
        setBusyUi(false);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (destroyed || root == null) {
            return;
        }
        if (isNight(newConfig) != night) {
            recreate();
            return;
        }
        applyWindowFrame();
    }

    private boolean isNight(Configuration configuration) {
        return (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void applyWindowFrame() {
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        int sideMargin = dp(screenWidthDp < 360 ? 10 : 16);
        int width = Math.max(dp(160), Math.min(dp(542), screenWidth - sideMargin * 2));
        getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (root != null) {
            boolean compactHeader = width < dp(280);
            int horizontalPadding = dp(compactHeader ? 14 : 20);
            root.setPadding(horizontalPadding, dp(16), horizontalPadding, dp(18));
            if (brandMark != null) {
                brandMark.setVisibility(compactHeader ? View.GONE : View.VISIBLE);
            }
            if (subtitle != null) {
                subtitle.setVisibility(compactHeader ? View.GONE : View.VISIBLE);
            }
            if (titleView != null) {
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, compactHeader ? 18f : 20f);
            }
            if (titlesLp != null && titleGroup != null) {
                titlesLp.setMargins(compactHeader ? 0 : dp(11), 0, compactHeader ? dp(2) : dp(4), 0);
                titleGroup.setLayoutParams(titlesLp);
            }
        }
        if (input != null) {
            boolean compact = getResources().getConfiguration().screenHeightDp < 520;
            input.setMaxHeight(dp(compact ? 112 : 164));
            input.setMinHeight(dp(56));
            input.requestLayout();
        }
    }

    private void restoreInstanceState(Bundle state) {
        currentMode = state.getInt(STATE_MODE, MODE_NONE);
        resultCard.setVisibility(currentMode == MODE_NONE ? View.GONE : View.VISIBLE);
        String savedInput = state.getString(STATE_INPUT, "");
        input.setText(savedInput == null ? "" : savedInput);
        refreshInputMeta();
        resultTitle.setText(titleForMode(currentMode));
        String savedResult = state.getString(STATE_RESULT, "");
        boolean wasBusy = state.getBoolean(STATE_WAS_BUSY, false);
        setBusyUi(false);
        if (wasBusy) {
            if (savedResult != null && savedResult.length() > 0) {
                showResultBody(savedResult);
            } else {
                showPlaceholder("上次请求已中断，可重新点击按钮。");
            }
            setSettingsAction(false, "");
            setStatus(STATUS_NEUTRAL, "上次请求已中断，可重新发起。");
        } else {
            String savedPlaceholder = state.getString(STATE_PLACEHOLDER, "结果会显示在这里。");
            if (savedResult != null && savedResult.length() > 0) {
                showResultBody(savedResult);
            } else {
                showPlaceholder(savedPlaceholder == null ? "结果会显示在这里。" : savedPlaceholder);
            }
            setSettingsAction(state.getBoolean(STATE_SETTINGS_ACTION_VISIBLE, false),
                    state.getString(STATE_SETTINGS_ACTION_TEXT, ""));
            String savedStatus = state.getString(STATE_STATUS, "");
            setStatus(state.getInt(STATE_STATUS_KIND, STATUS_NEUTRAL),
                    savedStatus == null || savedStatus.length() == 0
                            ? "内容只在点击按钮后发送。" : savedStatus);
        }
        String savedMessage = state.getString(STATE_INPUT_MESSAGE, "");
        if (savedMessage != null && savedMessage.length() > 0) {
            showInputMessage(savedMessage);
        }
    }

    private void consumeIncoming(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        String type = intent == null ? null : intent.getType();
        String processText = null;
        String sendText = null;
        if (intent != null) {
            if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
                CharSequence extra = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
                if (extra != null) {
                    processText = extra.toString();
                }
            } else if (Intent.ACTION_SEND.equals(action)) {
                CharSequence extra = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (extra != null) {
                    sendText = extra.toString();
                }
            }
        }
        SelectionRules.Incoming incoming = SelectionRules.resolve(action, type, processText, sendText);
        input.setText(incoming.text);
        refreshInputMeta();
        if (incoming.problem != null) {
            showInputMessage(incoming.problem);
        }
    }

    private void refreshInputMeta() {
        String text = input.getText().toString();
        int length = text.length();
        counter.setText(length + " / " + SelectionRules.MAX_CHARS);
        if (length > SelectionRules.MAX_CHARS) {
            counter.setTextColor(palette.error);
            showInputMessage(SelectionRules.inputProblem(text));
        } else {
            counter.setTextColor(palette.subtext);
            hideInputMessage();
        }
    }

    private void showInputMessage(String message) {
        inputMessage.setText(message == null ? "" : message);
        inputMessage.setVisibility(View.VISIBLE);
    }

    private void hideInputMessage() {
        inputMessage.setText("");
        inputMessage.setVisibility(View.GONE);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        boolean busy = requestGate.isBusy();
        String savedResult = resultText;
        if (busy) {
            synchronized (streamLock) {
                if (streamToken != 0L) {
                    savedResult = streamBuilder.toString();
                }
            }
        }
        if (input.length() <= SelectionRules.MAX_CHARS) {
            outState.putString(STATE_INPUT, input.getText().toString());
        }
        outState.putString(STATE_RESULT, savedResult);
        outState.putInt(STATE_MODE, currentMode);
        outState.putString(STATE_STATUS, statusLabel.getText().toString());
        outState.putInt(STATE_STATUS_KIND, currentStatusKind);
        outState.putString(STATE_PLACEHOLDER, placeholder.getText().toString());
        outState.putBoolean(STATE_SETTINGS_ACTION_VISIBLE, settingsAction.getVisibility() == View.VISIBLE);
        outState.putString(STATE_SETTINGS_ACTION_TEXT, settingsAction.getText().toString());
        outState.putBoolean(STATE_WAS_BUSY, busy);
        outState.putString(STATE_INPUT_MESSAGE,
                inputMessage.getVisibility() == View.VISIBLE ? inputMessage.getText().toString() : "");
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onStop() {
        if (isFinishing() || isChangingConfigurations()) {
            stopActiveOperation();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        stopActiveOperation();
        mainHandler.removeCallbacksAndMessages(null);
        if (configExecutor != null) {
            configExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    private void request(final boolean explain) {
        if (destroyed || requestGate.isBusy()) {
            return;
        }
        final String source = input.getText().toString();
        String problem = SelectionRules.inputProblem(source);
        if (problem != null) {
            showInputMessage(problem);
            if (SelectionRules.isBlank(source)) {
                input.requestFocus();
                input.setSelection(input.length());
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                }
            }
            return;
        }
        final long token = requestGate.begin();
        if (token == 0L) {
            return;
        }
        scrollRequestId++;
        synchronized (streamLock) {
            streamToken = 0L;
            renderScheduled = false;
            streamBuilder.setLength(0);
            mainHandler.removeCallbacks(renderTask);
        }
        hideKeyboard();
        hideInputMessage();
        currentMode = explain ? MODE_EXPLAIN : MODE_TRANSLATE;
        resultCard.setVisibility(View.VISIBLE);
        resultTitle.setText(titleForMode(currentMode));
        setSettingsAction(false, "");
        showPlaceholder("");
        setBusyUi(true);
        setStatus(STATUS_WORKING, "正在检查设置…");
        final boolean explainRequested = explain;
        final Context appContext = getApplicationContext();
        try {
            configExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    ConfigResult loaded;
                    try {
                        AppSettings settings = AppSettings.load(appContext);
                        boolean ready = settings.isConfigured();
                        if (ready) {
                            loaded = new ConfigResult(false, true,
                                    settings.baseUrl, settings.model, settings.apiKey);
                        } else {
                            loaded = new ConfigResult(false, false, null, null, null);
                        }
                    } catch (Exception error) {
                        loaded = new ConfigResult(true, false, null, null, null);
                    }
                    final ConfigResult delivered = loaded;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || !requestGate.isActive(token)) {
                                return;
                            }
                            applyConfig(token, delivered, source, explainRequested);
                        }
                    });
                }
            });
        } catch (RuntimeException rejected) {
            if (requestGate.finish(token)) {
                setBusyUi(false);
                showPlaceholder("本次未返回结果，可重试。");
                setStatus(STATUS_ERROR, "无法读取设置，请检查设置后重试。");
            }
        }
    }

    private void applyConfig(final long token, ConfigResult config, final String source, final boolean explain) {
        if (destroyed || !requestGate.isActive(token)) {
            return;
        }
        if (config.failed) {
            requestGate.finish(token);
            setBusyUi(false);
            showPlaceholder("");
            setSettingsAction(true, "检查设置");
            setStatus(STATUS_ERROR, "无法读取设置，请检查设置后重试。");
            requestScrollTo(settingsAction, 8);
            return;
        }
        if (!config.configured) {
            requestGate.finish(token);
            setBusyUi(false);
            currentMode = MODE_NONE;
            resultCard.setVisibility(View.GONE);
            setSettingsAction(true, "首次使用，点此填写 API Key");
            requestScrollTo(settingsAction, 8);
            return;
        }
        ChatClient client;
        try {
            client = new ChatClient(config.baseUrl, config.model, config.apiKey, source, explain,
                    new ChatClient.Listener() {
                        @Override
                        public void onDelta(String text) {
                            handleDelta(token, text);
                        }

                        @Override
                        public void onDone() {
                            handleDone(token);
                        }

                        @Override
                        public void onError(String message) {
                            handleError(token, message);
                        }
                    });
        } catch (RuntimeException error) {
            requestGate.finish(token);
            setBusyUi(false);
            showPlaceholder("本次未返回结果，可重试。");
            setStatus(STATUS_ERROR, "无法发起请求，请重试。");
            return;
        }
        if (destroyed || !requestGate.isActive(token)) {
            client.cancel();
            return;
        }
        activeClient = client;
        synchronized (streamLock) {
            streamBuilder.setLength(0);
            streamToken = token;
            renderScheduled = false;
            lastRenderUptime = SystemClock.uptimeMillis();
        }
        showPlaceholder("");
        setStatus(STATUS_WORKING, explain ? "正在解释…" : "正在翻译…");
        try {
            new Thread(client, "LiteAsk-chat").start();
        } catch (RuntimeException error) {
            synchronized (streamLock) {
                streamToken = 0L;
                renderScheduled = false;
                mainHandler.removeCallbacks(renderTask);
            }
            activeClient = null;
            if (requestGate.finish(token)) {
                setBusyUi(false);
                showPlaceholder("本次未返回结果，可重试。");
                setStatus(STATUS_ERROR, "无法发起请求，请重试。");
            }
            return;
        }
        scrollToResult();
    }

    private void scrollToResult() {
        requestScrollTo(resultCard, 8);
    }

    private void requestScrollTo(final View target, final int topInsetDp) {
        final long requestId = ++scrollRequestId;
        final ViewTreeObserver observer = scrollView.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                if (!observer.isAlive()) {
                    return;
                }
                observer.removeOnGlobalLayoutListener(this);
                if (destroyed) {
                    return;
                }
                scrollView.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || requestId != scrollRequestId) {
                            return;
                        }
                        scrollView.smoothScrollTo(0, Math.max(0, target.getTop() - dp(topInsetDp)));
                    }
                });
            }
        });
    }

    private void handleDelta(long token, String delta) {
        if (delta == null || delta.length() == 0) {
            return;
        }
        synchronized (streamLock) {
            if (streamToken != token) {
                return;
            }
            streamBuilder.append(delta);
            if (renderScheduled) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            long delay = RENDER_INTERVAL_MS - (now - lastRenderUptime);
            if (delay < 0L) {
                delay = 0L;
            }
            renderScheduled = true;
            if (!mainHandler.postDelayed(renderTask, delay)) {
                renderScheduled = false;
            }
        }
    }

    private void handleDone(final long token) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                completeStream(token);
            }
        });
    }

    private void handleError(final long token, final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                failStream(token, message);
            }
        });
    }

    private void renderStream() {
        if (destroyed) {
            return;
        }
        final String snapshot;
        final long token;
        synchronized (streamLock) {
            renderScheduled = false;
            token = streamToken;
            if (token == 0L) {
                return;
            }
            snapshot = streamBuilder.toString();
            lastRenderUptime = SystemClock.uptimeMillis();
        }
        if (!requestGate.isActive(token)) {
            return;
        }
        if (snapshot.length() > 0) {
            showResultBody(snapshot);
        }
    }

    private void completeStream(long token) {
        if (destroyed || !requestGate.isActive(token)) {
            return;
        }
        String snapshot;
        synchronized (streamLock) {
            if (streamToken != token) {
                return;
            }
            streamToken = 0L;
            renderScheduled = false;
            mainHandler.removeCallbacks(renderTask);
            snapshot = streamBuilder.toString();
        }
        if (!requestGate.finish(token)) {
            return;
        }
        activeClient = null;
        setBusyUi(false);
        if (snapshot.length() == 0) {
            showPlaceholder("本次没有收到结果，可重新点击按钮。");
            setStatus(STATUS_ERROR, "未返回内容，请重试。");
        } else {
            showResultBody(snapshot);
            setStatus(STATUS_DONE, "已完成");
        }
    }

    private void failStream(long token, String message) {
        if (destroyed || !requestGate.isActive(token)) {
            return;
        }
        String snapshot;
        synchronized (streamLock) {
            if (streamToken != token) {
                return;
            }
            streamToken = 0L;
            renderScheduled = false;
            mainHandler.removeCallbacks(renderTask);
            snapshot = streamBuilder.toString();
        }
        if (!requestGate.finish(token)) {
            return;
        }
        activeClient = null;
        setBusyUi(false);
        String readable = message == null ? "" : message.trim();
        if (readable.length() == 0) {
            readable = "请求失败，请检查设置或网络后重试。";
        }
        if (snapshot.length() > 0) {
            showResultBody(snapshot);
        } else {
            showPlaceholder("本次未返回结果，可重试。");
        }
        setStatus(STATUS_ERROR, readable);
    }

    private String stopActiveOperation() {
        long token = requestGate.cancel();
        if (token == 0L) {
            return null;
        }
        ChatClient client = activeClient;
        activeClient = null;
        String snapshot;
        synchronized (streamLock) {
            streamToken = 0L;
            renderScheduled = false;
            mainHandler.removeCallbacks(renderTask);
            snapshot = streamBuilder.toString();
        }
        if (client != null) {
            try {
                client.cancel();
            } catch (RuntimeException ignored) {
            }
        }
        return snapshot;
    }

    private void cancelActiveByUser() {
        if (destroyed) {
            return;
        }
        String snapshot = stopActiveOperation();
        if (snapshot == null) {
            return;
        }
        setBusyUi(false);
        setSettingsAction(false, "");
        if (snapshot.length() > 0) {
            showResultBody(snapshot);
            setStatus(STATUS_NEUTRAL, "已取消，已保留部分结果。");
        } else {
            showPlaceholder("已取消，可重新尝试。");
            setStatus(STATUS_NEUTRAL, "已取消。");
        }
    }

    private void setBusyUi(boolean busy) {
        translateButton.setEnabled(!busy);
        explainButton.setEnabled(!busy);
        settingsButton.setEnabled(!busy);
        input.setEnabled(!busy);
        cancelButton.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        copyButton.setEnabled(!busy && resultText.length() > 0);
    }

    private void setStatus(int kind, String message) {
        currentStatusKind = kind;
        statusLabel.setText(message == null ? "" : message);
        if (kind == STATUS_ERROR) {
            statusLabel.setTextColor(palette.error);
        } else if (kind == STATUS_WORKING) {
            statusLabel.setTextColor(palette.primary);
        } else {
            statusLabel.setTextColor(palette.subtext);
        }
    }

    private void setSettingsAction(boolean visible, String text) {
        if (visible) {
            settingsAction.setText(text == null ? "" : text);
            settingsAction.setVisibility(View.VISIBLE);
        } else {
            settingsAction.setVisibility(View.GONE);
        }
    }

    private void showResultBody(String text) {
        resultText = text == null ? "" : text;
        resultBody.setText(resultText);
        if (resultText.length() > 0) {
            resultBody.setVisibility(View.VISIBLE);
            placeholder.setVisibility(View.GONE);
        } else {
            resultBody.setVisibility(View.GONE);
        }
        copyButton.setEnabled(!requestGate.isBusy() && resultText.length() > 0);
    }

    private void showPlaceholder(String message) {
        resultText = "";
        resultBody.setText("");
        resultBody.setVisibility(View.GONE);
        placeholder.setText(message == null ? "" : message);
        placeholder.setVisibility(TextUtils.isEmpty(message) ? View.GONE : View.VISIBLE);
        copyButton.setEnabled(false);
    }

    private void copyResult() {
        if (resultText.length() == 0) {
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            setStatus(STATUS_ERROR, "无法访问剪贴板，请长按结果文字复制。");
            return;
        }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("LiteAsk 结果", resultText));
        } catch (RuntimeException error) {
            setStatus(STATUS_ERROR, "复制失败，请长按结果文字复制。");
            return;
        }
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "结果已复制", Toast.LENGTH_SHORT).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void openSettings() {
        startActivityForResult(new Intent(this, SettingsActivity.class), EDIT_SETTINGS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == EDIT_SETTINGS && resultCode == RESULT_OK) {
            setSettingsAction(false, "");
            if (resultText.isEmpty()) {
                currentMode = MODE_NONE;
                resultCard.setVisibility(View.GONE);
            }
        }
    }

    private void hideKeyboard() {
        input.clearFocus();
        root.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
    }

    private String titleForMode(int mode) {
        if (mode == MODE_TRANSLATE) {
            return "翻译结果";
        }
        if (mode == MODE_EXPLAIN) {
            return "解释结果";
        }
        return "结果";
    }

    private Drawable inputBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(palette.inputBg, 16, 1, palette.outline));
        states.addState(new int[]{android.R.attr.state_focused},
                shape(palette.inputBg, 16, 2, palette.primary));
        states.addState(new int[]{}, shape(palette.inputBg, 16, 1, palette.outline));
        return states;
    }

    private Drawable buttonBackground(int normal, int pressed, int disabled, int border, int ripple) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(disabled, 14, border == 0 ? 0 : 1, border));
        states.addState(new int[]{android.R.attr.state_pressed},
                shape(pressed, 14, border == 0 ? 0 : 1, border));
        states.addState(new int[]{}, shape(normal, 14, border == 0 ? 0 : 1, border));
        return new RippleDrawable(ColorStateList.valueOf(ripple), states, shape(Color.WHITE, 14, 0, 0));
    }

    private GradientDrawable shape(int fill, int radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            drawable.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return drawable;
    }

    private ColorStateList textColors(int enabled, int disabled) {
        return new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{disabled, enabled});
    }

    private Button makeButton(String text, int style, float sizeSp) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setIncludeFontPadding(false);
        button.setSingleLine(false);
        button.setMaxLines(2);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setStateListAnimator(null);
        if (style == STYLE_PRIMARY) {
            button.setTextColor(textColors(palette.onPrimary, palette.disabledText));
            button.setBackground(buttonBackground(palette.primary, palette.primaryPressed,
                    palette.disabledBg, 0, withAlpha(palette.onPrimary, 50)));
        } else if (style == STYLE_SECONDARY) {
            button.setTextColor(textColors(palette.secondaryText, palette.disabledText));
            button.setBackground(buttonBackground(palette.secondaryBg, palette.secondaryPressed,
                    palette.disabledBg, palette.outline, withAlpha(palette.primary, 38)));
        } else {
            int enabledColor = style == STYLE_QUIET ? palette.subtext : palette.primary;
            button.setTextColor(textColors(enabledColor, palette.disabledText));
            button.setBackground(buttonBackground(Color.TRANSPARENT, palette.soft,
                    Color.TRANSPARENT, 0, withAlpha(palette.primary, 30)));
        }
        button.setBackgroundTintList(null);
        return button;
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static final class ConfigResult {
        final boolean failed;
        final boolean configured;
        final String baseUrl;
        final String model;
        final String apiKey;

        ConfigResult(boolean failed, boolean configured, String baseUrl, String model, String apiKey) {
            this.failed = failed;
            this.configured = configured;
            this.baseUrl = baseUrl;
            this.model = model;
            this.apiKey = apiKey;
        }
    }

    private static final class Palette {
        final int text;
        final int subtext;
        final int hint;
        final int primary;
        final int onPrimary;
        final int primaryPressed;
        final int disabledBg;
        final int disabledText;
        final int secondaryBg;
        final int secondaryPressed;
        final int secondaryText;
        final int outline;
        final int inputBg;
        final int resultBg;
        final int soft;
        final int error;

        Palette(boolean night) {
            if (night) {
                text = Color.rgb(241, 244, 255);
                subtext = Color.rgb(170, 180, 202);
                hint = Color.rgb(130, 141, 166);
                primary = Color.rgb(171, 188, 255);
                onPrimary = Color.rgb(21, 32, 60);
                primaryPressed = Color.rgb(195, 208, 255);
                disabledBg = Color.rgb(42, 48, 66);
                disabledText = Color.rgb(120, 133, 160);
                secondaryBg = Color.rgb(37, 44, 64);
                secondaryPressed = Color.rgb(48, 58, 86);
                secondaryText = Color.rgb(215, 224, 255);
                outline = Color.rgb(53, 62, 85);
                inputBg = Color.rgb(32, 37, 51);
                resultBg = Color.rgb(31, 36, 51);
                soft = Color.rgb(42, 52, 81);
                error = Color.rgb(255, 180, 171);
            } else {
                text = Color.rgb(24, 32, 56);
                subtext = Color.rgb(91, 102, 126);
                hint = Color.rgb(133, 143, 165);
                primary = Color.rgb(56, 85, 203);
                onPrimary = Color.WHITE;
                primaryPressed = Color.rgb(44, 67, 166);
                disabledBg = Color.rgb(225, 231, 243);
                disabledText = Color.rgb(120, 133, 161);
                secondaryBg = Color.rgb(237, 241, 255);
                secondaryPressed = Color.rgb(225, 232, 255);
                secondaryText = Color.rgb(46, 68, 151);
                outline = Color.rgb(220, 226, 238);
                inputBg = Color.rgb(246, 247, 252);
                resultBg = Color.rgb(247, 248, 254);
                soft = Color.rgb(233, 238, 255);
                error = Color.rgb(172, 44, 37);
            }
        }
    }
}
