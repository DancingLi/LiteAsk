package com.liteask.android;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLHandshakeException;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.liteask.android.ChatTestSupport.check;
import static com.liteask.android.ChatTestSupport.contains;
import static com.liteask.android.ChatTestSupport.equal;
import static com.liteask.android.ChatTestSupport.join;
import static com.liteask.android.ChatTestSupport.notContains;
import static com.liteask.android.ChatTestSupport.start;

final class ChatClientTest {
    private static final String OPENCODE_BASE = "https://opencode.ai/inference/go/openai/v1";
    private static final String OPENCODE_ENDPOINT = OPENCODE_BASE + "/chat/completions";
    private static final String OTHER_BASE = "https://api.example.com/v1";
    private static final String OTHER_ENDPOINT = OTHER_BASE + "/chat/completions";
    private static final String KEY = "test-key-123";
    private static final String TEXT = "    int count = 0;\r\n\twhile (count < 3) {\n\t\tcount++;\n\t}\n";
    private static final String DONE = "data: [DONE]\n\n";

    private static ChatTestSupport.FakeHttpsConnection fake(String endpoint) throws Exception {
        return new ChatTestSupport.FakeHttpsConnection(new URL(endpoint));
    }

    private static ChatTestSupport.TestClient client(ChatTestSupport.FakeHttpsConnection connection, String base, String model, String key, String text, boolean explain, ChatTestSupport.RecordingListener listener) {
        return new ChatTestSupport.TestClient(connection, base, model, key, text, explain, listener);
    }

    private static String deltaEvent(String content) throws Exception {
        JSONObject delta = new JSONObject();
        delta.put("content", content);
        JSONObject choice = new JSONObject();
        choice.put("delta", delta);
        JSONArray choices = new JSONArray();
        choices.put(choice);
        JSONObject root = new JSONObject();
        root.put("choices", choices);
        return "data: " + root.toString() + "\n\n";
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, value);
        return new String(chars);
    }

    private static String sseError(String raw) {
        return "data: {\"error\":{\"message\":\"" + raw + "\",\"type\":\"server_error\"}}\n\n";
    }

    private static void assertHttpError(int status, String expectedFragment) throws Exception {
        ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
        connection.status = status;
        connection.contentType = "application/json";
        connection.body = bytes("{\"error\":{\"message\":\"raw-error-body sk-live-secret\"}}");
        ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
        ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
        client.run();
        equal(1, listener.errorCount, "status " + status + " error count");
        equal(0, listener.doneCount, "status " + status + " done count");
        equal(0, listener.deltas.size(), "status " + status + " deltas");
        equal(1, client.openCount, "status " + status + " no retry");
        equal(0, connection.inputOpened, "status " + status + " response stream untouched");
        contains(listener.error, expectedFragment, "status " + status + " message");
        notContains(listener.error, "raw-error-body", "status " + status + " body leak");
        notContains(listener.error, "sk-live-secret", "status " + status + " secret leak");
        notContains(listener.error, KEY, "status " + status + " key leak");
        check(connection.disconnected, "status " + status + " disconnected");
    }

    private static void assertEmpty(String contentType, String body, String label) throws Exception {
        ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
        connection.contentType = contentType;
        connection.body = bytes(body);
        ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
        ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
        client.run();
        equal(1, listener.errorCount, label + " error count");
        equal(0, listener.doneCount, label + " done count");
        contains(listener.error, "没有返回内容", label + " message");
        equal(1, client.openCount, label + " single attempt");
    }

    private static void assertConfigFailure(ChatTestSupport.FakeHttpsConnection connection, String base, String model, String key, String text, String fragment) throws Exception {
        ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
        ChatTestSupport.TestClient client = client(connection, base, model, key, text, false, listener);
        client.run();
        equal(1, listener.errorCount, "config error count for " + fragment);
        equal(0, listener.doneCount, "config done count for " + fragment);
        equal(0, client.openCount, "config must not connect for " + fragment);
        contains(listener.error, fragment, "config message for " + fragment);
        if (key != null && key.trim().length() > 0) {
            notContains(listener.error, key.trim(), "config key leak for " + fragment);
        }
    }

    public static void main(String[] args) {
        ChatTestSupport.Suite suite = new ChatTestSupport.Suite("ChatClientTest");

        suite.run("opencode_stream_success_sends_expected_request_and_delivers_unicode_deltas", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.chunkSize = 1;
                String body = "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}\r\n\r\n"
                        + deltaEvent("第一行\n").replace("\n", "\r\n")
                        + deltaEvent("变量名 `foo` 保持不变 😀").replace("\n", "\r\n")
                        + deltaEvent("\n结束").replace("\n", "\r\n")
                        + DONE.replace("\n", "\r\n");
                connection.body = bytes(body);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done once");
                equal(3, listener.deltas.size(), "delta count");
                equal("第一行\n变量名 `foo` 保持不变 😀\n结束", listener.joined(), "joined content");
                equal("done", listener.events.get(listener.events.size() - 1), "done is last callback");
                equal(Thread.currentThread().getName(), listener.callbackThreadName, "callback thread");
                equal(1, client.openCount, "one connection");
                equal(OPENCODE_ENDPOINT, client.openedUrl, "endpoint");
                check(!connection.getInstanceFollowRedirects(), "redirects disabled");
                equal("POST", connection.getRequestMethod(), "method");
                check(connection.getDoOutput(), "doOutput");
                check(!connection.getUseCaches(), "useCaches");
                equal(ChatProtocol.CONNECT_TIMEOUT_MS, connection.getConnectTimeout(), "connect timeout");
                equal(ChatProtocol.READ_TIMEOUT_MS, connection.getReadTimeout(), "read timeout");
                equal(1, connection.inputOpened, "response opened once");
                check(connection.disconnectCount >= 1, "disconnected");
                equal("Bearer " + KEY, connection.header("Authorization"), "authorization");
                contains(connection.header("Content-Type"), "application/json", "content type");
                contains(connection.header("Accept"), "text/event-stream", "accept");
                equal("LiteAsk-Android/0.1.0", connection.header("User-Agent"), "user agent");
                String session = connection.header("x-opencode-session");
                check(session != null && session.startsWith("ses_liteask_android_"), "session header");
                equal(32, session.substring("ses_liteask_android_".length()).length(), "session suffix length");
                JSONObject payload = connection.requestJson();
                equal("deepseek-v4.1-flash", payload.getString("model"), "model");
                check(payload.getBoolean("stream"), "stream requested");
                equal("none", payload.getString("reasoning_effort"), "translate effort");
                JSONArray messages = payload.getJSONArray("messages");
                equal(2, messages.length(), "messages length");
                equal("system", messages.getJSONObject(0).getString("role"), "system role");
                equal("user", messages.getJSONObject(1).getString("role"), "user role");
                equal(TEXT, messages.getJSONObject(1).getString("content"), "raw text preserved");
                contains(messages.getJSONObject(0).getString("content"), "翻译", "translate prompt");
                notContains(connection.requestText(), KEY, "key absent from body");
                notContains(connection.requestText(), "Bearer", "auth absent from body");
            }
        });

        suite.run("explain_mode_sends_low_effort_and_explain_prompt", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("这段代码的作用是计数。") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, true, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("这段代码的作用是计数。", listener.joined(), "explain content");
                equal("low", connection.requestJson().getString("reasoning_effort"), "explain effort");
                contains(connection.requestJson().getJSONArray("messages").getJSONObject(0).getString("content"), "解释", "explain prompt");
            }
        });

        suite.run("other_provider_omits_opencode_session_and_effort", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OTHER_ENDPOINT);
                connection.body = bytes(deltaEvent("兼容供应商") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OTHER_BASE, "gpt-4o-mini", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("兼容供应商", listener.joined(), "content");
                equal("Bearer " + KEY, connection.header("Authorization"), "authorization");
                equal(null, connection.header("x-opencode-session"), "no session header");
                check(!connection.requestJson().has("reasoning_effort"), "no reasoning_effort");
                equal(OTHER_ENDPOINT, client.openedUrl, "endpoint");
            }
        });

        suite.run("non_stream_json_fallback_delivers_full_content", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = "application/json; charset=utf-8";
                connection.chunkSize = 2;
                connection.body = bytes("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"非流式回答\\n保留换行\"}}]}");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal(1, listener.deltas.size(), "single delta");
                equal("非流式回答\n保留换行", listener.joined(), "content");
                check(connection.requestJson().getBoolean("stream"), "still requested stream");
            }
        });

        suite.run("non_stream_json_fallback_when_content_type_missing", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = null;
                connection.body = bytes("{\"choices\":[{\"message\":{\"content\":\"无类型 JSON\"}}]}");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("无类型 JSON", listener.joined(), "content");
            }
        });

        suite.run("json_fallback_when_content_type_is_event_stream_but_body_is_json", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = "text/event-stream";
                connection.chunkSize = 1;
                connection.body = bytes("\uFEFF  {\"choices\":[{\"message\":{\"content\":\"错标类型的 JSON\"}}]}");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("错标类型的 JSON", listener.joined(), "content");
            }
        });

        suite.run("json_fallback_when_content_type_is_text_plain", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = "text/plain; charset=utf-8";
                connection.body = bytes("{\"choices\":[{\"message\":{\"content\":\"纯文本类型 JSON\"}}]}");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("纯文本类型 JSON", listener.joined(), "content");
            }
        });

        suite.run("sse_fallback_when_content_type_is_text_plain", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = "text/plain; charset=utf-8";
                connection.chunkSize = 3;
                connection.body = bytes(deltaEvent("甲") + deltaEvent("乙") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("甲乙", listener.joined(), "content");
            }
        });

        suite.run("sse_fallback_when_content_type_is_missing", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = null;
                connection.body = bytes(deltaEvent("无类型 SSE") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("无类型 SSE", listener.joined(), "content");
            }
        });

        suite.run("stream_error_event_is_friendly_and_does_not_leak_details", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("部分") + sseError("raw-stream-secret sk-live-secret"));
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(1, listener.errorCount, "error count");
                equal(0, listener.doneCount, "done count");
                equal("部分", listener.joined(), "partial delta already delivered");
                notContains(listener.error, "raw-stream-secret", "stream error leak");
                notContains(listener.error, "sk-live-secret", "stream secret leak");
                notContains(listener.error, KEY, "key leak");
                check(listener.error != null && !listener.error.isEmpty(), "error message present");
                equal(1, client.openCount, "no retry");
            }
        });

        suite.run("http_errors_are_friendly_and_never_retried", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                assertHttpError(301, "重定向");
                assertHttpError(302, "重定向");
                assertHttpError(400, "无法处理");
                assertHttpError(401, "API Key");
                assertHttpError(403, "权限");
                assertHttpError(404, "接口地址");
                assertHttpError(429, "频繁");
                assertHttpError(500, "暂时不可用");
                assertHttpError(503, "暂时不可用");
            }
        });

        suite.run("empty_or_whitespace_only_responses_are_errors", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                assertEmpty("text/event-stream", DONE, "done only");
                assertEmpty("text/event-stream", deltaEvent("") + deltaEvent("\n  ") + DONE, "whitespace delta");
                assertEmpty("application/json", "", "empty json body");
                assertEmpty("application/json", "{\"choices\":[]}", "empty choices");
                assertEmpty("application/json", "{\"choices\":[{\"message\":{\"content\":\"  \\n \"}}]}", "blank content");
            }
        });

        suite.run("malformed_sse_json_reports_friendly_error", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes("data: {not-json raw-secret\n\n");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "deepseek-v4.1-flash", KEY, TEXT, false, listener);
                client.run();
                equal(1, listener.errorCount, "error count");
                equal(0, listener.doneCount, "done count");
                contains(listener.error, "无法识别", "message");
                notContains(listener.error, "{not-json", "raw payload leak");
                notContains(listener.error, "raw-secret", "raw secret leak");
            }
        });

        suite.run("timeouts_and_tls_and_network_failures_map_to_friendly_messages", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection readTimeout = fake(OPENCODE_ENDPOINT);
                readTimeout.readFailure = new SocketTimeoutException("raw-read-timeout-secret");
                readTimeout.body = bytes(deltaEvent("x") + DONE);
                ChatTestSupport.RecordingListener l1 = new ChatTestSupport.RecordingListener();
                client(readTimeout, OPENCODE_BASE, "m", KEY, TEXT, false, l1).run();
                equal(1, l1.errorCount, "read timeout error count");
                contains(l1.error, "超时", "read timeout message");
                notContains(l1.error, "raw-read-timeout-secret", "read timeout leak");

                ChatTestSupport.FakeHttpsConnection connectTimeout = fake(OPENCODE_ENDPOINT);
                connectTimeout.responseCodeFailure = new SocketTimeoutException("raw-connect-timeout-secret");
                ChatTestSupport.RecordingListener l2 = new ChatTestSupport.RecordingListener();
                client(connectTimeout, OPENCODE_BASE, "m", KEY, TEXT, false, l2).run();
                equal(1, l2.errorCount, "connect timeout error count");
                contains(l2.error, "超时", "connect timeout message");
                notContains(l2.error, "raw-connect-timeout-secret", "connect timeout leak");

                ChatTestSupport.FakeHttpsConnection tls = fake(OPENCODE_ENDPOINT);
                tls.responseCodeFailure = new SSLHandshakeException("raw-cert-secret");
                ChatTestSupport.RecordingListener l3 = new ChatTestSupport.RecordingListener();
                client(tls, OPENCODE_BASE, "m", KEY, TEXT, false, l3).run();
                equal(1, l3.errorCount, "tls error count");
                contains(l3.error, "安全连接", "tls message");
                notContains(l3.error, "raw-cert-secret", "tls leak");

                ChatTestSupport.FakeHttpsConnection host = fake(OPENCODE_ENDPOINT);
                host.responseCodeFailure = new UnknownHostException("raw-host-secret");
                ChatTestSupport.RecordingListener l4 = new ChatTestSupport.RecordingListener();
                client(host, OPENCODE_BASE, "m", KEY, TEXT, false, l4).run();
                equal(1, l4.errorCount, "host error count");
                contains(l4.error, "服务器地址", "host message");
                notContains(l4.error, "raw-host-secret", "host leak");

                ChatTestSupport.FakeHttpsConnection io = fake(OPENCODE_ENDPOINT);
                io.responseCodeFailure = new IOException("raw-io-secret");
                ChatTestSupport.RecordingListener l5 = new ChatTestSupport.RecordingListener();
                client(io, OPENCODE_BASE, "m", KEY, TEXT, false, l5).run();
                equal(1, l5.errorCount, "io error count");
                contains(l5.error, "网络", "io message");
                notContains(l5.error, "raw-io-secret", "io leak");

                ChatTestSupport.FakeHttpsConnection write = fake(OPENCODE_ENDPOINT);
                write.outputFailure = new IOException("raw-write-secret");
                ChatTestSupport.RecordingListener l6 = new ChatTestSupport.RecordingListener();
                client(write, OPENCODE_BASE, "m", KEY, TEXT, false, l6).run();
                equal(1, l6.errorCount, "write error count");
                contains(l6.error, "网络", "write message");
                notContains(l6.error, "raw-write-secret", "write leak");
            }
        });

        suite.run("cancel_before_run_does_not_connect_or_callback", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("never") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                client.cancel();
                client.run();
                equal(0, client.openCount, "no connection");
                listener.assertNoCallbacks("cancel before run");
            }
        });

        suite.run("cancel_during_blocked_read_returns_quickly_and_suppresses_callbacks", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.blockReads = true;
                connection.body = bytes(deltaEvent("late") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                final ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                Thread thread = start(client);
                check(connection.readStarted.await(5, TimeUnit.SECONDS), "read should start");
                long began = System.nanoTime();
                client.cancel();
                long elapsedMillis = (System.nanoTime() - began) / 1000000L;
                check(elapsedMillis < 500, "cancel must return quickly, took " + elapsedMillis + "ms");
                join(thread, 3000);
                listener.assertNoCallbacks("cancel during blocked read");
                check(connection.disconnected, "connection disconnected");
                check(connection.disconnectCount >= 1, "disconnect invoked");
            }
        });

        suite.run("cancel_from_delta_callback_stops_further_callbacks", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("A") + deltaEvent("B") + deltaEvent("C") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                final ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                listener.afterFirstDelta = new Runnable() {
                    @Override
                    public void run() {
                        client.cancel();
                    }
                };
                Thread thread = start(client);
                join(thread, 3000);
                equal(Arrays.asList("A"), listener.deltas, "only first delta");
                equal(0, listener.doneCount, "no done after cancel");
                equal(0, listener.errorCount, "no error after cancel");
                check(connection.disconnected, "connection disconnected");
            }
        });

        suite.run("cancel_returns_while_listener_callback_is_blocked_and_no_more_callbacks_follow", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("A") + deltaEvent("B") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                final ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                final CountDownLatch entered = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                listener.afterFirstDelta = new Runnable() {
                    @Override
                    public void run() {
                        entered.countDown();
                        boolean done = false;
                        while (!done) {
                            try {
                                done = release.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException ignored) {
                            }
                        }
                    }
                };
                Thread thread = start(client);
                check(entered.await(5, TimeUnit.SECONDS), "callback should start");
                long began = System.nanoTime();
                client.cancel();
                long elapsedMillis = (System.nanoTime() - began) / 1000000L;
                check(elapsedMillis < 500, "cancel must not wait for the callback, took " + elapsedMillis + "ms");
                release.countDown();
                join(thread, 3000);
                equal(Arrays.asList("A"), listener.deltas, "only the in-flight delta");
                equal(0, listener.doneCount, "no done after cancel");
                equal(0, listener.errorCount, "no error after cancel");
            }
        });

        suite.run("cancel_does_not_run_slow_disconnect_on_the_calling_thread", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.blockReads = true;
                connection.disconnectDelayMs = 1000;
                connection.body = bytes(deltaEvent("late") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                final ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                Thread thread = start(client);
                check(connection.readStarted.await(5, TimeUnit.SECONDS), "read should start");
                long began = System.nanoTime();
                client.cancel();
                long elapsedMillis = (System.nanoTime() - began) / 1000000L;
                check(elapsedMillis < 500, "cancel must not wait for slow disconnect, took " + elapsedMillis + "ms");
                long deadline = System.currentTimeMillis() + 4000;
                while (!connection.disconnected && System.currentTimeMillis() < deadline) {
                    Thread.sleep(10);
                }
                check(connection.disconnected, "async disconnect should finish");
                check(connection.firstDisconnectThreadName != null, "disconnect thread recorded");
                check(!Thread.currentThread().getName().equals(connection.firstDisconnectThreadName), "disconnect must not run on the calling thread");
                join(thread, 5000);
                listener.assertNoCallbacks("slow async disconnect");
            }
        });

        suite.run("oversized_stream_and_json_responses_are_stopped", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                String huge = repeat('a', ChatProtocol.MAX_RESPONSE_BYTES + 1024);

                ChatTestSupport.FakeHttpsConnection stream = fake(OPENCODE_ENDPOINT);
                stream.body = bytes("data: {\"choices\":[{\"delta\":{\"content\":\"" + huge + "\"}}]}\n\n");
                ChatTestSupport.RecordingListener l1 = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient c1 = client(stream, OPENCODE_BASE, "m", KEY, TEXT, false, l1);
                c1.run();
                equal(1, l1.errorCount, "stream size error count");
                equal(0, l1.doneCount, "stream size done count");
                equal(0, l1.deltas.size(), "stream size deltas");
                contains(l1.error, "过长", "stream size message");
                equal(1, c1.openCount, "stream size no retry");

                ChatTestSupport.FakeHttpsConnection json = fake(OPENCODE_ENDPOINT);
                json.contentType = "application/json";
                json.body = bytes("{\"choices\":[{\"message\":{\"content\":\"" + huge + "\"}}]}");
                ChatTestSupport.RecordingListener l2 = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient c2 = client(json, OPENCODE_BASE, "m", KEY, TEXT, false, l2);
                c2.run();
                equal(1, l2.errorCount, "json size error count");
                equal(0, l2.doneCount, "json size done count");
                equal(0, l2.deltas.size(), "json size deltas");
                contains(l2.error, "过长", "json size message");
                equal(1, c2.openCount, "json size no retry");
            }
        });

        suite.run("visible_output_limit_blocks_oversized_non_stream_json", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                String tooLong = repeat('b', ChatProtocol.MAX_VISIBLE_CHARS + 1);
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.contentType = "application/json";
                connection.body = bytes("{\"choices\":[{\"message\":{\"content\":\"" + tooLong + "\"}}]}");
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                client.run();
                equal(1, listener.errorCount, "visible limit error count");
                equal(0, listener.doneCount, "visible limit done count");
                equal(0, listener.deltas.size(), "no oversized delta delivered");
                contains(listener.error, "过长", "visible limit message");
                equal(1, client.openCount, "visible limit no retry");
            }
        });

        suite.run("visible_output_limit_stops_streaming_before_handing_large_text_to_listener", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                int half = ChatProtocol.MAX_VISIBLE_CHARS / 2 + 1;
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent(repeat('a', half)) + deltaEvent(repeat('b', half)) + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                client.run();
                equal(1, listener.errorCount, "stream visible limit error count");
                equal(0, listener.doneCount, "stream visible limit done count");
                equal(half, listener.joined().length(), "only first delta delivered");
                check(listener.joined().length() <= ChatProtocol.MAX_VISIBLE_CHARS, "delivered text stays within limit");
                contains(listener.error, "过长", "stream visible limit message");
            }
        });

        suite.run("visible_output_limit_allows_exact_limit", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                String exact = repeat('c', ChatProtocol.MAX_VISIBLE_CHARS);
                ChatTestSupport.FakeHttpsConnection json = fake(OPENCODE_ENDPOINT);
                json.contentType = "application/json";
                json.body = bytes("{\"choices\":[{\"message\":{\"content\":\"" + exact + "\"}}]}");
                ChatTestSupport.RecordingListener l1 = new ChatTestSupport.RecordingListener();
                client(json, OPENCODE_BASE, "m", KEY, TEXT, false, l1).run();
                equal(0, l1.errorCount, "json exact limit error count");
                equal(1, l1.doneCount, "json exact limit done count");
                equal(ChatProtocol.MAX_VISIBLE_CHARS, l1.joined().length(), "json exact limit length");

                int half = ChatProtocol.MAX_VISIBLE_CHARS / 2;
                ChatTestSupport.FakeHttpsConnection stream = fake(OPENCODE_ENDPOINT);
                stream.body = bytes(deltaEvent(repeat('d', half)) + deltaEvent(repeat('e', half)) + DONE);
                ChatTestSupport.RecordingListener l2 = new ChatTestSupport.RecordingListener();
                client(stream, OPENCODE_BASE, "m", KEY, TEXT, false, l2).run();
                equal(0, l2.errorCount, "stream exact limit error count");
                equal(1, l2.doneCount, "stream exact limit done count");
                equal(ChatProtocol.MAX_VISIBLE_CHARS, l2.joined().length(), "stream exact limit length");
            }
        });

        suite.run("invalid_configuration_fails_before_connecting", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                assertConfigFailure(connection, "http://api.example.com/v1", "m", KEY, TEXT, "https");
                assertConfigFailure(connection, "ftp://api.example.com/v1", "m", KEY, TEXT, "https");
                assertConfigFailure(connection, "https://user:pass@api.example.com/v1", "m", KEY, TEXT, "用户名");
                assertConfigFailure(connection, "https://api.example.com/v1?x=1", "m", KEY, TEXT, "查询参数");
                assertConfigFailure(connection, "https://api.example.com/v1#f", "m", KEY, TEXT, "片段");
                assertConfigFailure(connection, "not a url", "m", KEY, TEXT, "格式无效");
                assertConfigFailure(connection, OPENCODE_BASE, "", KEY, TEXT, "模型名称");
                assertConfigFailure(connection, OPENCODE_BASE, "   ", KEY, TEXT, "模型名称");
                assertConfigFailure(connection, OPENCODE_BASE, "m", KEY, "", "文本");
                assertConfigFailure(connection, OPENCODE_BASE, "m", KEY, " \n\t ", "文本");
                assertConfigFailure(connection, OPENCODE_BASE, "m", KEY, null, "文本");
                assertConfigFailure(connection, OPENCODE_BASE, "m", "bad\r\nkey", TEXT, "API Key 格式无效");
                assertConfigFailure(connection, OPENCODE_BASE, "m", "bad\u0000key", TEXT, "API Key 格式无效");
            }
        });

        suite.run("empty_api_key_omits_authorization_header", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OTHER_ENDPOINT);
                connection.body = bytes(deltaEvent("本地模型") + DONE);
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OTHER_BASE, "local-model", "   ", TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("本地模型", listener.joined(), "content");
                equal(null, connection.header("Authorization"), "no authorization header");
                notContains(connection.requestText(), "Bearer", "no bearer in body");
            }
        });

        suite.run("stream_without_done_marker_but_with_content_completes", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection connection = fake(OPENCODE_ENDPOINT);
                connection.body = bytes(deltaEvent("没有终止标记"));
                ChatTestSupport.RecordingListener listener = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient client = client(connection, OPENCODE_BASE, "m", KEY, TEXT, false, listener);
                client.run();
                equal(0, listener.errorCount, "no error");
                equal(1, listener.doneCount, "done");
                equal("没有终止标记", listener.joined(), "content");
            }
        });

        suite.run("invalid_json_and_unknown_content_types_fail_without_leaking_body", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.FakeHttpsConnection invalid = fake(OPENCODE_ENDPOINT);
                invalid.contentType = "application/json";
                invalid.body = bytes("not-json raw-secret");
                ChatTestSupport.RecordingListener l1 = new ChatTestSupport.RecordingListener();
                ChatTestSupport.TestClient c1 = client(invalid, OPENCODE_BASE, "m", KEY, TEXT, false, l1);
                c1.run();
                equal(1, l1.errorCount, "invalid json error count");
                equal(0, l1.doneCount, "invalid json done count");
                contains(l1.error, "无法识别", "invalid json message");
                notContains(l1.error, "raw-secret", "invalid json leak");
                equal(1, c1.openCount, "invalid json no retry");

                ChatTestSupport.FakeHttpsConnection html = fake(OPENCODE_ENDPOINT);
                html.contentType = null;
                html.body = bytes("<html>raw-secret</html>");
                ChatTestSupport.RecordingListener l2 = new ChatTestSupport.RecordingListener();
                client(html, OPENCODE_BASE, "m", KEY, TEXT, false, l2).run();
                equal(1, l2.errorCount, "html error count");
                equal(0, l2.doneCount, "html done count");
                contains(l2.error, "无法识别", "html message");
                notContains(l2.error, "raw-secret", "html leak");
            }
        });

        System.exit(suite.finish());
    }
}
