package com.liteask.android;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ChatProtocol {
    static final int CONNECT_TIMEOUT_MS = 15000;
    static final int READ_TIMEOUT_MS = 45000;
    static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    static final int MAX_VISIBLE_CHARS = 32768;
    static final String EMPTY_RESPONSE_MESSAGE = "模型没有返回内容，请稍后重试。";
    static final String UNREADABLE_RESPONSE_MESSAGE = "模型返回了无法识别的内容，请稍后重试。";
    static final String REMOTE_ERROR_MESSAGE = "模型服务返回了错误，请稍后重试。";
    static final String TOO_LARGE_MESSAGE = "模型返回内容过长，已停止接收。";
    static final String INVALID_URL_MESSAGE = "模型接口地址格式无效，请检查 Base URL。";

    static final String TRANSLATE_PROMPT =
            "你是 LiteAsk 的翻译助手。用户消息就是需要翻译的原文，请自动判断翻译方向：原文主要为中文时译成自然、准确的英文，主要为英文或其他外语时译成简体中文。\n"
                    + "要求：\n"
                    + "1. 只输出译文，不要复述原文、解释指令或添加开场白。\n"
                    + "2. 保留原文的段落、换行、Markdown 结构、代码、标识符、变量名、专有名词和数字，不要翻译或改写代码标识符。\n"
                    + "3. 尽量使用纯文本，不要添加 Markdown 标题、代码围栏或多余格式。";

    static final String EXPLAIN_PROMPT =
            "你是 LiteAsk 的解释助手。用户消息就是需要解释的原文，请用清晰、简洁、准确的简体中文直接解释。\n"
                    + "要求：\n"
                    + "1. 单词或术语：给出核心含义、词性（如适用）、常见用法和一个简短例句。\n"
                    + "2. 代码或句子：先用一句话说明作用或核心意思，再说明关键步骤、逻辑或技术细节，保留代码标识符、变量名和关键字不变。\n"
                    + "3. 段落：先概括核心观点，再分点说明重点。\n"
                    + "4. 尽量使用纯文本，不要使用 Markdown 标题、代码围栏或表格；不要复述原文或重复指令。";

    static final class Failure extends Exception {
        Failure(String message) {
            super(message);
        }
    }

    private ChatProtocol() {
    }

    static URL buildEndpoint(String baseUrl) throws Failure {
        if (baseUrl == null) {
            throw new Failure("请先配置模型接口地址。");
        }
        String raw = baseUrl.trim();
        if (raw.isEmpty()) {
            throw new Failure("请先配置模型接口地址。");
        }
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            throw new Failure(INVALID_URL_MESSAGE);
        }
        if (!uri.isAbsolute() || uri.isOpaque() || !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new Failure("模型接口地址必须使用 https。");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new Failure(INVALID_URL_MESSAGE);
        }
        if (uri.getRawUserInfo() != null) {
            throw new Failure("模型接口地址不能包含用户名或密码。");
        }
        if (uri.getRawQuery() != null) {
            throw new Failure("模型接口地址不能包含查询参数。");
        }
        if (uri.getRawFragment() != null) {
            throw new Failure("模型接口地址不能包含 # 片段。");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw new Failure("模型接口地址端口无效，请检查 Base URL。");
        }
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty() || authority.indexOf('@') >= 0 || authority.endsWith(":")) {
            throw new Failure(INVALID_URL_MESSAGE);
        }
        String path = uri.getRawPath();
        if (path == null) {
            path = "";
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (!path.endsWith("/chat/completions")) {
            path = path + "/chat/completions";
        }
        String endpoint = "https://" + authority + path;
        try {
            URL url = new URL(endpoint);
            String resolvedHost = url.getHost();
            if (resolvedHost == null || resolvedHost.isEmpty() || !"https".equalsIgnoreCase(url.getProtocol())) {
                throw new Failure(INVALID_URL_MESSAGE);
            }
            return url;
        } catch (MalformedURLException e) {
            throw new Failure(INVALID_URL_MESSAGE);
        }
    }

    static boolean isOpenCodeHost(URL url) {
        if (url == null) {
            return false;
        }
        String host = url.getHost();
        if (host == null) {
            return false;
        }
        host = host.toLowerCase(Locale.US);
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host.equals("opencode.ai") || host.endsWith(".opencode.ai");
    }

    static String newSessionId() {
        return "ses_liteask_android_" + UUID.randomUUID().toString().replace("-", "");
    }

    static byte[] buildRequestBody(String model, String text, boolean explain, boolean opencode) throws Failure {
        try {
            JSONObject payload = new JSONObject();
            payload.put("model", model);
            JSONArray messages = new JSONArray();
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", explain ? EXPLAIN_PROMPT : TRANSLATE_PROMPT);
            JSONObject user = new JSONObject();
            user.put("role", "user");
            user.put("content", text);
            messages.put(system);
            messages.put(user);
            payload.put("messages", messages);
            payload.put("stream", true);
            payload.put("temperature", 0.3);
            if (opencode) {
                payload.put("reasoning_effort", explain ? "low" : "none");
            }
            return payload.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            throw new Failure("请求参数无效，请检查模型设置。");
        }
    }

    static String httpErrorMessage(int status) {
        if (status >= 300 && status < 400) {
            return "接口地址发生了重定向，请检查 Base URL 设置。";
        }
        if (status == 401 || status == 403) {
            return "API Key 无效或没有访问权限，请检查设置。";
        }
        if (status == 404) {
            return "接口地址或模型不存在，请检查 Base URL 和模型设置。";
        }
        if (status == 408) {
            return "模型服务响应超时，请稍后重试。";
        }
        if (status == 413) {
            return "请求内容过长，请缩短选中文本后重试。";
        }
        if (status == 429) {
            return "请求过于频繁或额度不足，请稍后重试。";
        }
        if (status >= 500) {
            return "模型服务暂时不可用，请稍后重试。";
        }
        if (status == 400) {
            return "模型服务无法处理本次请求，请检查模型设置后重试。";
        }
        return "模型服务返回了错误（HTTP " + status + "），请稍后重试。";
    }

    static String contentFromResponse(String body) throws Failure {
        if (body == null) {
            throw new Failure(EMPTY_RESPONSE_MESSAGE);
        }
        String text = body;
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (text.trim().isEmpty()) {
            throw new Failure(EMPTY_RESPONSE_MESSAGE);
        }
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (JSONException e) {
            throw new Failure(UNREADABLE_RESPONSE_MESSAGE);
        }
        String content = contentFromJson(root, false);
        if (content.trim().isEmpty()) {
            throw new Failure(EMPTY_RESPONSE_MESSAGE);
        }
        return content;
    }

    static String contentFromStreamEvent(String data) throws Failure {
        if (data == null) {
            return "";
        }
        String text = data.trim();
        if (text.isEmpty()) {
            return "";
        }
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (JSONException e) {
            throw new Failure(UNREADABLE_RESPONSE_MESSAGE);
        }
        return contentFromJson(root, true);
    }

    static String contentFromJson(JSONObject root, boolean delta) throws Failure {
        if (root == null) {
            return "";
        }
        if (root.has("error") && !root.isNull("error")) {
            throw new Failure(REMOTE_ERROR_MESSAGE);
        }
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            return "";
        }
        JSONObject choice = choices.optJSONObject(0);
        if (choice == null) {
            return "";
        }
        if (delta) {
            String content = contentText(choice.optJSONObject("delta"));
            if (!content.isEmpty()) {
                return content;
            }
            content = contentText(choice.optJSONObject("message"));
            if (!content.isEmpty()) {
                return content;
            }
            return stringField(choice, "text");
        }
        String content = contentText(choice.optJSONObject("message"));
        if (!content.isEmpty()) {
            return content;
        }
        return stringField(choice, "text");
    }

    private static String contentText(JSONObject object) {
        if (object == null || !object.has("content") || object.isNull("content")) {
            return "";
        }
        Object value = object.opt("content");
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof JSONArray) {
            JSONArray parts = (JSONArray) value;
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                Object part = parts.opt(i);
                if (part instanceof String) {
                    builder.append((String) part);
                } else if (part instanceof JSONObject) {
                    JSONObject partObject = (JSONObject) part;
                    if (!partObject.isNull("text")) {
                        Object partText = partObject.opt("text");
                        if (partText instanceof String) {
                            builder.append((String) partText);
                        }
                    }
                }
            }
            return builder.toString();
        }
        return "";
    }

    private static String stringField(JSONObject object, String key) {
        if (object == null || !object.has(key) || object.isNull(key)) {
            return "";
        }
        Object value = object.opt(key);
        return value instanceof String ? (String) value : "";
    }
}
