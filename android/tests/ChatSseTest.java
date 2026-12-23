package com.liteask.android;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.liteask.android.ChatTestSupport.equal;

final class ChatSseTest {
    private static List<String> collect(String text, int step) {
        final List<String> events = new ArrayList<String>();
        ChatSse parser = new ChatSse(new ChatSse.Sink() {
            @Override
            public boolean onData(String data) {
                events.add(data);
                return true;
            }
        });
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i += step) {
            parser.feed(bytes, i, Math.min(step, bytes.length - i));
        }
        parser.finish();
        return events;
    }

    public static void main(String[] args) {
        ChatTestSupport.Suite suite = new ChatTestSupport.Suite("ChatSseTest");

        suite.run("splits_utf8_inside_multibyte_char", new ChatTestSupport.Case() {
            @Override
            public void run() {
                String line = "data: {\"choices\":[{\"delta\":{\"content\":\"你好🌍\"}}]}\n\n";
                List<String> events = collect(line, 1);
                equal(1, events.size(), "event count");
                equal("{\"choices\":[{\"delta\":{\"content\":\"你好🌍\"}}]}", events.get(0), "event payload");
            }
        });

        suite.run("handles_crlf_split_between_cr_and_lf", new ChatTestSupport.Case() {
            @Override
            public void run() {
                String line = "data: a\r\n\r\ndata: b\r\n\r\n";
                List<String> events = collect(line, 1);
                equal(Arrays.asList("a", "b"), events, "crlf events");
            }
        });

        suite.run("joins_multiline_data_and_ignores_comments_and_other_fields", new ChatTestSupport.Case() {
            @Override
            public void run() {
                String line = ": keep-alive\nid: 7\nevent: message\ndata: {\"a\":\ndata: 1}\n\n";
                List<String> events = collect(line, 3);
                equal(Arrays.asList("{\"a\":\n1}"), events, "multiline data");
                equal(Arrays.asList("no-space"), collect("data:no-space\n\n", 2), "data without space");
                equal(Arrays.asList("x"), collect("unknown\ndata: x\n\n", 1), "field without colon");
            }
        });

        suite.run("strips_bom_and_only_one_leading_space", new ChatTestSupport.Case() {
            @Override
            public void run() {
                List<String> events = collect("\uFEFFdata:  two spaces\n\n", 1);
                equal(Arrays.asList(" two spaces"), events, "bom and space");
            }
        });

        suite.run("done_event_stops_parser", new ChatTestSupport.Case() {
            @Override
            public void run() {
                final List<String> events = new ArrayList<String>();
                ChatSse parser = new ChatSse(new ChatSse.Sink() {
                    @Override
                    public boolean onData(String data) {
                        events.add(data);
                        return !"[DONE]".equals(data);
                    }
                });
                byte[] bytes = "data: one\n\ndata: [DONE]\n\ndata: after\n\n".getBytes(StandardCharsets.UTF_8);
                parser.feed(bytes, 0, bytes.length);
                parser.finish();
                equal(Arrays.asList("one", "[DONE]"), events, "stopped events");
                ChatTestSupport.check(parser.stopped(), "parser should be stopped");
            }
        });

        suite.run("finish_dispatches_pending_event_once", new ChatTestSupport.Case() {
            @Override
            public void run() {
                final List<String> events = new ArrayList<String>();
                ChatSse parser = new ChatSse(new ChatSse.Sink() {
                    @Override
                    public boolean onData(String data) {
                        events.add(data);
                        return true;
                    }
                });
                byte[] bytes = "data: tail".getBytes(StandardCharsets.UTF_8);
                parser.feed(bytes, 0, bytes.length);
                parser.finish();
                parser.finish();
                equal(Arrays.asList("tail"), events, "pending tail");
            }
        });

        suite.run("supports_empty_data_lf_only_and_cr_only", new ChatTestSupport.Case() {
            @Override
            public void run() {
                equal(Arrays.asList(""), collect("data:\n\n", 1), "empty data");
                equal(Arrays.asList("x", "y"), collect("data: x\r\rdata: y\r\r", 2), "cr endings");
                equal(Arrays.asList("only"), collect("data: only\n", 1), "single trailing newline");
            }
        });

        suite.run("sink_returning_false_stops_immediately", new ChatTestSupport.Case() {
            @Override
            public void run() {
                final List<String> events = new ArrayList<String>();
                ChatSse parser = new ChatSse(new ChatSse.Sink() {
                    @Override
                    public boolean onData(String data) {
                        events.add(data);
                        return false;
                    }
                });
                byte[] bytes = "data: first\n\ndata: second\n\n".getBytes(StandardCharsets.UTF_8);
                parser.feed(bytes, 0, bytes.length);
                parser.finish();
                equal(Arrays.asList("first"), events, "only first event");
            }
        });

        System.exit(suite.finish());
    }
}
