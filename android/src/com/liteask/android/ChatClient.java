package com.liteask.android;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

public class ChatClient implements Runnable {
    public interface Listener {
        void onDelta(String text);

        void onDone();

        void onError(String message);
    }

    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final String text;
    private final boolean explain;
    private final Listener listener;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile HttpsURLConnection connection;
    private volatile Thread worker;

    public ChatClient(String baseUrl, String model, String apiKey, String text, boolean explain, Listener listener) {
        this.baseUrl = baseUrl;
        this.model = model;
        this.apiKey = apiKey;
        this.text = text;
        this.explain = explain;
        this.listener = listener;
    }

    public void cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return;
        }
        final HttpsURLConnection active = connection;
        Thread running = worker;
        if (running != null && running != Thread.currentThread()) {
            running.interrupt();
        }
        if (active != null) {
            Thread closer = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        active.disconnect();
                    } catch (RuntimeException ignored) {
                    }
                }
            }, "LiteAsk-ChatCancel");
            closer.setDaemon(true);
            closer.start();
        }
    }

    HttpsURLConnection openConnection(URL url) throws IOException {
        URLConnection raw = url.openConnection();
        if (!(raw instanceof HttpsURLConnection)) {
            throw new IOException("https unavailable");
        }
        return (HttpsURLConnection) raw;
    }

    @Override
    public void run() {
        if (cancelled.get()) {
            return;
        }
        worker = Thread.currentThread();
        if (cancelled.get()) {
            worker = null;
            return;
        }
        HttpsURLConnection active = null;
        try {
            URL url = ChatProtocol.buildEndpoint(baseUrl == null ? "" : baseUrl.trim());
            String trimmedModel = model == null ? "" : model.trim();
            if (trimmedModel.isEmpty()) {
                throw new ChatProtocol.Failure("请先配置模型名称。");
            }
            if (text == null || text.trim().isEmpty()) {
                throw new ChatProtocol.Failure("请先选择要处理的文本。");
            }
            String trimmedKey = apiKey == null ? "" : apiKey.trim();
            validateKey(trimmedKey);
            boolean opencode = ChatProtocol.isOpenCodeHost(url);
            byte[] body = ChatProtocol.buildRequestBody(trimmedModel, text, explain, opencode);
            if (cancelled.get()) {
                return;
            }
            active = openConnection(url);
            connection = active;
            if (cancelled.get()) {
                return;
            }
            request(active, body, trimmedKey, opencode);
        } catch (ChatProtocol.Failure failure) {
            fail(failure.getMessage());
        } catch (SocketTimeoutException e) {
            fail("等待模型回复超时，请检查网络后重试。");
        } catch (SSLException e) {
            fail("安全连接失败，请检查网络或证书设置。");
        } catch (UnknownHostException e) {
            fail("无法解析服务器地址，请检查网络和 Base URL。");
        } catch (IOException e) {
            fail("网络请求失败，请检查网络后重试。");
        } catch (RuntimeException e) {
            fail("模型请求失败，请稍后重试。");
        } finally {
            connection = null;
            worker = null;
            if (active != null) {
                try {
                    active.disconnect();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static void validateKey(String key) throws ChatProtocol.Failure {
        for (int i = 0; i < key.length(); i++) {
            char value = key.charAt(i);
            if (value < 0x20 || value == 0x7f) {
                throw new ChatProtocol.Failure("API Key 格式无效，请检查设置。");
            }
        }
    }

    private void request(HttpsURLConnection active, byte[] body, String key, boolean opencode) throws IOException, ChatProtocol.Failure {
        active.setConnectTimeout(ChatProtocol.CONNECT_TIMEOUT_MS);
        active.setReadTimeout(ChatProtocol.READ_TIMEOUT_MS);
        active.setInstanceFollowRedirects(false);
        active.setUseCaches(false);
        active.setDoOutput(true);
        active.setRequestMethod("POST");
        active.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        active.setRequestProperty("Accept", "text/event-stream");
        active.setRequestProperty("User-Agent", "LiteAsk-Android/0.1.0");
        if (!key.isEmpty()) {
            active.setRequestProperty("Authorization", "Bearer " + key);
        }
        if (opencode) {
            active.setRequestProperty("x-opencode-session", ChatProtocol.newSessionId());
        }
        active.setFixedLengthStreamingMode(body.length);
        OutputStream out = active.getOutputStream();
        try {
            out.write(body);
            out.flush();
        } finally {
            out.close();
        }
        if (cancelled.get()) {
            return;
        }
        int status = active.getResponseCode();
        if (cancelled.get()) {
            return;
        }
        if (status < 200 || status >= 300) {
            throw new ChatProtocol.Failure(ChatProtocol.httpErrorMessage(status));
        }
        String contentType = active.getContentType();
        String lower = contentType == null ? "" : contentType.toLowerCase(Locale.US);
        if (lower.contains("text/event-stream")) {
            consumeSse(active.getInputStream());
        } else {
            handleBuffered(active.getInputStream());
        }
    }

    private void handleBuffered(InputStream stream) throws IOException, ChatProtocol.Failure {
        byte[] raw = readLimited(stream, null);
        if (cancelled.get()) {
            return;
        }
        if (looksLikeSse(raw)) {
            consumeSse(new ByteArrayInputStream(raw));
        } else {
            handleJson(raw);
        }
    }

    private void handleJson(byte[] raw) throws ChatProtocol.Failure {
        if (cancelled.get()) {
            return;
        }
        String content = ChatProtocol.contentFromResponse(new String(raw, StandardCharsets.UTF_8));
        if (content.length() > ChatProtocol.MAX_VISIBLE_CHARS) {
            throw new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
        }
        if (!emitDelta(content)) {
            return;
        }
        done();
    }

    private void consumeSse(InputStream stream) throws IOException, ChatProtocol.Failure {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        byte[] probe = new byte[1024];
        int significant = -1;
        while (significant < 0 && head.size() < 1024) {
            int count = stream.read(probe);
            if (count < 0) {
                break;
            }
            if (count == 0) {
                continue;
            }
            head.write(probe, 0, count);
            significant = firstSignificantByte(head.toByteArray());
        }
        byte[] prefix = head.toByteArray();
        if (significant == '{' || significant == '[') {
            byte[] raw = readLimited(stream, prefix);
            if (cancelled.get()) {
                return;
            }
            handleJson(raw);
            return;
        }
        final boolean[] visible = new boolean[1];
        final int[] delivered = new int[1];
        final ChatProtocol.Failure[] failure = new ChatProtocol.Failure[1];
        ChatSse parser = new ChatSse(new ChatSse.Sink() {
            @Override
            public boolean onData(String data) {
                if (cancelled.get()) {
                    return false;
                }
                String trimmed = data.trim();
                if (trimmed.isEmpty()) {
                    return true;
                }
                if ("[DONE]".equals(trimmed)) {
                    return false;
                }
                String content;
                try {
                    content = ChatProtocol.contentFromStreamEvent(trimmed);
                } catch (ChatProtocol.Failure problem) {
                    failure[0] = problem;
                    return false;
                }
                if (content.isEmpty()) {
                    return true;
                }
                if (content.length() > ChatProtocol.MAX_VISIBLE_CHARS - delivered[0]) {
                    failure[0] = new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
                    return false;
                }
                delivered[0] += content.length();
                if (!content.trim().isEmpty()) {
                    visible[0] = true;
                }
                return emitDelta(content) && !cancelled.get();
            }
        });
        try {
            byte[] buffer = new byte[8192];
            int total = 0;
            if (prefix.length > 0) {
                total = prefix.length;
                if (total > ChatProtocol.MAX_RESPONSE_BYTES) {
                    throw new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
                }
                parser.feed(prefix, 0, prefix.length);
            }
            while (!parser.stopped() && !cancelled.get()) {
                int count = stream.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count == 0) {
                    continue;
                }
                total += count;
                if (total > ChatProtocol.MAX_RESPONSE_BYTES) {
                    throw new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
                }
                parser.feed(buffer, 0, count);
            }
            if (!parser.stopped() && !cancelled.get()) {
                parser.finish();
            }
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
        if (cancelled.get()) {
            return;
        }
        if (failure[0] != null) {
            throw failure[0];
        }
        if (!visible[0]) {
            throw new ChatProtocol.Failure(ChatProtocol.EMPTY_RESPONSE_MESSAGE);
        }
        done();
    }

    private byte[] readLimited(InputStream stream, byte[] prefix) throws IOException, ChatProtocol.Failure {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            if (prefix != null && prefix.length > 0) {
                total = prefix.length;
                if (total > ChatProtocol.MAX_RESPONSE_BYTES) {
                    throw new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
                }
                out.write(prefix, 0, prefix.length);
            }
            while (!cancelled.get()) {
                int count = stream.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count == 0) {
                    continue;
                }
                total += count;
                if (total > ChatProtocol.MAX_RESPONSE_BYTES) {
                    throw new ChatProtocol.Failure(ChatProtocol.TOO_LARGE_MESSAGE);
                }
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean looksLikeSse(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return false;
        }
        String text = new String(raw, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        int index = 0;
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        if (index >= text.length()) {
            return false;
        }
        String rest = text.substring(index);
        char first = rest.charAt(0);
        if (first == '{' || first == '[') {
            return false;
        }
        return rest.startsWith("data:")
                || rest.startsWith("event:")
                || rest.startsWith("id:")
                || rest.startsWith("retry:")
                || rest.startsWith(":")
                || rest.contains("\ndata:")
                || rest.contains("\rdata:");
    }

    private static int firstSignificantByte(byte[] raw) {
        int index = 0;
        if (raw.length > 0 && (raw[0] & 0xff) == 0xEF) {
            if (raw.length < 3) {
                if (raw.length == 1 || (raw[1] & 0xff) == 0xBB) {
                    return -1;
                }
                return 0xEF;
            }
            if ((raw[1] & 0xff) == 0xBB && (raw[2] & 0xff) == 0xBF) {
                index = 3;
            }
        }
        while (index < raw.length) {
            int value = raw[index] & 0xff;
            if (value == ' ' || value == '\t' || value == '\r' || value == '\n') {
                index++;
                continue;
            }
            return value;
        }
        return -1;
    }

    private boolean emitDelta(String delta) {
        if (cancelled.get() || listener == null) {
            return false;
        }
        listener.onDelta(delta);
        return !cancelled.get();
    }

    private void done() {
        if (cancelled.get() || listener == null) {
            return;
        }
        listener.onDone();
    }

    private void fail(String message) {
        if (cancelled.get() || listener == null) {
            return;
        }
        listener.onError(message == null || message.isEmpty() ? "模型请求失败，请稍后重试。" : message);
    }
}
