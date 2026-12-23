package com.liteask.android;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

final class ChatSse {
    interface Sink {
        boolean onData(String data);
    }

    private final Sink sink;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private final StringBuilder data = new StringBuilder();
    private boolean hasData;
    private boolean firstLine = true;
    private boolean afterCr;
    private boolean stopped;
    private boolean finished;

    ChatSse(Sink sink) {
        this.sink = sink;
    }

    void feed(byte[] bytes, int offset, int length) {
        if (bytes == null || stopped) {
            return;
        }
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            if (stopped) {
                return;
            }
            byte value = bytes[i];
            if (value == '\n') {
                if (afterCr) {
                    afterCr = false;
                    continue;
                }
                endLine();
            } else if (value == '\r') {
                afterCr = true;
                endLine();
            } else {
                afterCr = false;
                line.write(value);
            }
        }
    }

    void finish() {
        if (stopped || finished) {
            return;
        }
        finished = true;
        if (line.size() > 0) {
            endLine();
        }
        dispatch();
    }

    boolean stopped() {
        return stopped;
    }

    private void endLine() {
        if (stopped) {
            line.reset();
            return;
        }
        String text = new String(line.toByteArray(), StandardCharsets.UTF_8);
        line.reset();
        if (firstLine) {
            firstLine = false;
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
        }
        if (text.isEmpty()) {
            dispatch();
            return;
        }
        if (text.charAt(0) == ':') {
            return;
        }
        int colon = text.indexOf(':');
        String field;
        String value;
        if (colon < 0) {
            field = text;
            value = "";
        } else {
            field = text.substring(0, colon);
            value = text.substring(colon + 1);
            if (value.startsWith(" ")) {
                value = value.substring(1);
            }
        }
        if ("data".equals(field)) {
            if (hasData) {
                data.append('\n');
            }
            data.append(value);
            hasData = true;
        }
    }

    private void dispatch() {
        if (stopped || !hasData) {
            return;
        }
        String payload = data.toString();
        data.setLength(0);
        hasData = false;
        if (!sink.onData(payload)) {
            stopped = true;
        }
    }
}
