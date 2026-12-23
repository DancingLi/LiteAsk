package com.liteask.android;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import javax.net.ssl.HttpsURLConnection;

final class ChatTestSupport {
    private ChatTestSupport() {
    }

    interface Case {
        void run() throws Exception;
    }

    interface Action {
        void run() throws Exception;
    }

    static final class Suite {
        private final String name;
        private int passed;
        private int failed;

        Suite(String name) {
            this.name = name;
        }

        void run(String caseName, Case c) {
            try {
                c.run();
                passed++;
                System.out.println("PASS " + caseName);
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL " + caseName + " -> " + t);
                StackTraceElement[] trace = t.getStackTrace();
                for (int i = 0; i < Math.min(5, trace.length); i++) {
                    System.out.println("    at " + trace[i]);
                }
            }
        }

        int finish() {
            System.out.println(name + ": " + passed + " passed, " + failed + " failed");
            return failed == 0 ? 0 : 1;
        }
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void equal(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    static void contains(String haystack, String needle, String message) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(message + " missing <" + needle + "> in <" + haystack + ">");
        }
    }

    static void notContains(String haystack, String needle, String message) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError(message + " unexpectedly contains <" + needle + ">");
        }
    }

    static <T extends Throwable> T expectThrows(Class<T> type, Action action) {
        try {
            action.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    static ChatProtocol.Failure expectFailure(Action action) {
        return expectThrows(ChatProtocol.Failure.class, action);
    }

    static Thread start(Runnable runnable) {
        Thread thread = new Thread(runnable, "chat-test-worker");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    static void join(Thread thread, long millis) throws Exception {
        thread.join(millis);
        check(!thread.isAlive(), "worker thread did not finish in " + millis + "ms");
    }

    static final class RecordingListener implements ChatClient.Listener {
        final List<String> deltas = Collections.synchronizedList(new ArrayList<String>());
        final List<String> events = Collections.synchronizedList(new ArrayList<String>());
        volatile int doneCount;
        volatile int errorCount;
        volatile String error;
        volatile String callbackThreadName;
        volatile Runnable afterFirstDelta;

        @Override
        public void onDelta(String text) {
            deltas.add(text);
            events.add("delta:" + text);
            callbackThreadName = Thread.currentThread().getName();
            Runnable action = afterFirstDelta;
            if (action != null) {
                afterFirstDelta = null;
                action.run();
            }
        }

        @Override
        public void onDone() {
            doneCount++;
            events.add("done");
        }

        @Override
        public void onError(String message) {
            errorCount++;
            error = message;
            events.add("error:" + message);
        }

        String joined() {
            StringBuilder builder = new StringBuilder();
            synchronized (deltas) {
                for (String delta : deltas) {
                    builder.append(delta);
                }
            }
            return builder.toString();
        }

        void assertNoCallbacks(String context) {
            equal(0, deltas.size(), context + " deltas");
            equal(0, doneCount, context + " done");
            equal(0, errorCount, context + " error");
        }
    }

    static final class FakeHttpsConnection extends HttpsURLConnection {
        final URL target;
        volatile int status = 200;
        volatile String contentType = "text/event-stream";
        volatile byte[] body = new byte[0];
        volatile int chunkSize = 4096;
        volatile boolean blockReads;
        volatile long disconnectDelayMs;
        volatile SocketTimeoutException readFailure;
        volatile IOException responseCodeFailure;
        volatile IOException outputFailure;
        final CountDownLatch readStarted = new CountDownLatch(1);
        final Object lock = new Object();
        final ByteArrayOutputStream requestBody = new ByteArrayOutputStream();
        final Map<String, String> headers = Collections.synchronizedMap(new LinkedHashMap<String, String>());
        volatile boolean disconnected;
        volatile int inputOpened;
        volatile int disconnectCount;
        volatile int openCount;
        volatile String firstDisconnectThreadName;

        FakeHttpsConnection(URL target) {
            super(target);
            this.target = target;
        }

        @Override
        public void connect() {
            connected = true;
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void disconnect() {
            if (firstDisconnectThreadName == null) {
                firstDisconnectThreadName = Thread.currentThread().getName();
            }
            long delay = disconnectDelayMs;
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ignored) {
                }
            }
            disconnected = true;
            synchronized (lock) {
                disconnectCount++;
                lock.notifyAll();
            }
        }

        @Override
        public String getCipherSuite() {
            return "TLS_TEST";
        }

        @Override
        public Certificate[] getLocalCertificates() {
            return null;
        }

        @Override
        public Certificate[] getServerCertificates() {
            return null;
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            if (outputFailure != null) {
                throw outputFailure;
            }
            connected = true;
            return requestBody;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            inputOpened++;
            if (status < 200 || status >= 300) {
                throw new IOException("no response stream for status " + status);
            }
            return new ChunkedInputStream(this);
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public int getResponseCode() throws IOException {
            if (responseCodeFailure != null) {
                throw responseCodeFailure;
            }
            return status;
        }

        @Override
        public String getResponseMessage() {
            return status >= 200 && status < 300 ? "OK" : "Error";
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public String getHeaderField(String name) {
            if ("content-type".equalsIgnoreCase(name)) {
                return contentType;
            }
            return null;
        }

        @Override
        public void setRequestProperty(String key, String value) {
            headers.put(key, value);
            super.setRequestProperty(key, value);
        }

        String header(String name) {
            synchronized (headers) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey().equalsIgnoreCase(name)) {
                        return entry.getValue();
                    }
                }
            }
            return null;
        }

        String requestText() {
            return new String(requestBody.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        }

        org.json.JSONObject requestJson() throws Exception {
            return new org.json.JSONObject(requestText());
        }
    }

    static final class ChunkedInputStream extends InputStream {
        private final FakeHttpsConnection connection;
        private int position;

        ChunkedInputStream(FakeHttpsConnection connection) {
            this.connection = connection;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (connection.readFailure != null) {
                throw connection.readFailure;
            }
            if (connection.blockReads && position == 0) {
                connection.readStarted.countDown();
                synchronized (connection.lock) {
                    while (!connection.disconnected) {
                        try {
                            connection.lock.wait();
                        } catch (InterruptedException ignored) {
                        }
                    }
                }
                throw new IOException("stream closed");
            }
            if (connection.disconnected) {
                throw new IOException("stream closed");
            }
            byte[] data = connection.body;
            if (position >= data.length) {
                return -1;
            }
            int count = Math.min(Math.min(length, connection.chunkSize), data.length - position);
            System.arraycopy(data, position, buffer, offset, count);
            position += count;
            return count;
        }
    }

    static final class TestClient extends ChatClient {
        final FakeHttpsConnection connection;
        volatile int openCount;
        volatile String openedUrl;

        TestClient(FakeHttpsConnection connection, String baseUrl, String model, String apiKey, String text, boolean explain, Listener listener) {
            super(baseUrl, model, apiKey, text, explain, listener);
            this.connection = connection;
        }

        @Override
        HttpsURLConnection openConnection(URL url) throws IOException {
            openCount++;
            openedUrl = url.toExternalForm();
            if (connection == null) {
                throw new IOException("no fake connection configured");
            }
            connection.openCount++;
            return connection;
        }
    }
}
