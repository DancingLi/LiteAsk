package com.liteask.android;

import java.util.Locale;

public final class SelectionRules {
    public static final int MAX_CHARS = 16000;
    public static final int SOURCE_MANUAL = 0;
    public static final int SOURCE_PROCESS_TEXT = 1;
    public static final int SOURCE_SEND = 2;
    public static final String ACTION_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT";
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String SEND_TYPE = "text/plain";

    public static final class Incoming {
        public final int source;
        public final String text;
        public final String problem;

        private Incoming(int source, String text, String problem) {
            this.source = source;
            this.text = text;
            this.problem = problem;
        }
    }

    private SelectionRules() {
    }

    public static Incoming resolve(String action, String type, String processText, String sendText) {
        if (ACTION_PROCESS_TEXT.equals(action)) {
            return new Incoming(SOURCE_PROCESS_TEXT, processText == null ? "" : processText, null);
        }
        if (ACTION_SEND.equals(action)) {
            if (!isPlainTextType(type)) {
                return new Incoming(SOURCE_MANUAL, "", "仅支持分享纯文本内容。");
            }
            return new Incoming(SOURCE_SEND, sendText == null ? "" : sendText, null);
        }
        return new Incoming(SOURCE_MANUAL, "", null);
    }

    public static boolean isPlainTextType(String type) {
        if (type == null) {
            return false;
        }
        String normalized = type.trim().toLowerCase(Locale.ROOT);
        int separator = normalized.indexOf(';');
        if (separator >= 0) {
            normalized = normalized.substring(0, separator).trim();
        }
        return SEND_TYPE.equals(normalized);
    }

    public static boolean isBlank(String text) {
        if (text == null) {
            return true;
        }
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)) {
                return false;
            }
            index += Character.charCount(codePoint);
        }
        return true;
    }

    public static String inputProblem(String text) {
        if (text == null) {
            return "请先输入或粘贴需要翻译或解释的文字。";
        }
        if (text.length() > MAX_CHARS) {
            return "原文有 " + text.length() + " 个字符，超过 " + MAX_CHARS
                    + " 字符上限，未发送、不会截断，请精简后重试。";
        }
        if (isBlank(text)) {
            return "请先输入或粘贴需要翻译或解释的文字。";
        }
        return null;
    }
}
