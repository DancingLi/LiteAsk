package com.liteask.android;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.liteask.android.ChatTestSupport.contains;
import static com.liteask.android.ChatTestSupport.equal;
import static com.liteask.android.ChatTestSupport.expectFailure;
import static com.liteask.android.ChatTestSupport.notContains;

final class ChatProtocolTest {
    private static String endpoint(String base) throws Exception {
        return ChatProtocol.buildEndpoint(base).toExternalForm();
    }

    private static JSONObject payload(String model, String text, boolean explain, boolean opencode) throws Exception {
        byte[] bytes = ChatProtocol.buildRequestBody(model, text, explain, opencode);
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    }

    private static String message(JSONArray messages, int index) throws Exception {
        return messages.getJSONObject(index).getString("content");
    }

    public static void main(String[] args) {
        ChatTestSupport.Suite suite = new ChatTestSupport.Suite("ChatProtocolTest");

        suite.run("endpoint_appends_chat_completions_and_keeps_base_path", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                equal("https://api.example.com/v1/chat/completions", endpoint("https://api.example.com/v1"), "plain base");
                equal("https://api.example.com/v1/chat/completions", endpoint("  https://api.example.com/v1/  "), "trimmed base");
                equal("https://api.example.com/v1/chat/completions", endpoint("https://api.example.com/v1/"), "trailing slash");
                equal("https://api.example.com/chat/completions", endpoint("https://api.example.com"), "root base");
                equal("https://api.example.com/chat/completions", endpoint("https://api.example.com/"), "root slash");
                equal("https://api.example.com:8443/openai/v1/chat/completions", endpoint("https://api.example.com:8443/openai/v1"), "port");
                equal("https://api.example.com/v1/chat/completions", endpoint("HTTPS://api.example.com/v1"), "uppercase scheme");
                equal("https://[2001:db8::1]:8443/v1/chat/completions", endpoint("https://[2001:db8::1]:8443/v1"), "ipv6");
                equal("https://api.example.com/v1%20beta/chat/completions", endpoint("https://api.example.com/v1%20beta"), "encoded path");
            }
        });

        suite.run("endpoint_does_not_duplicate_chat_completions", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                equal("https://api.example.com/v1/chat/completions", endpoint("https://api.example.com/v1/chat/completions"), "full endpoint");
                equal("https://api.example.com/v1/chat/completions", endpoint("https://api.example.com/v1/chat/completions/"), "full endpoint slash");
            }
        });

        suite.run("endpoint_rejects_non_https_and_broken_urls", new ChatTestSupport.Case() {
            @Override
            public void run() {
                String[] bad = {
                        null,
                        "",
                        "   ",
                        "api.example.com/v1",
                        "http://api.example.com/v1",
                        "ftp://api.example.com/v1",
                        "file:///tmp/v1",
                        "https://",
                        "https:///v1",
                        "https://exa mple.com/v1",
                        "https://api.example.com:0/v1",
                        "https://api.example.com:99999/v1",
                        "https://api.example.com:/v1",
                        "https://api.example.com\\evil/v1"
                };
                for (String value : bad) {
                    final String candidate = value;
                    ChatProtocol.Failure failure = expectFailure(new ChatTestSupport.Action() {
                        @Override
                        public void run() throws Exception {
                            ChatProtocol.buildEndpoint(candidate);
                        }
                    });
                    ChatTestSupport.check(failure.getMessage() != null && !failure.getMessage().isEmpty(), "failure message for " + value);
                }
            }
        });

        suite.run("endpoint_rejects_userinfo_query_and_fragment", new ChatTestSupport.Case() {
            @Override
            public void run() {
                final String[] bad = {
                        "https://user:pass@api.example.com/v1",
                        "https://user@api.example.com/v1",
                        "https://api.example.com/v1?key=abc",
                        "https://api.example.com/v1?",
                        "https://api.example.com/v1#fragment",
                        "https://api.example.com/v1#"
                };
                for (String value : bad) {
                    final String candidate = value;
                    ChatProtocol.Failure failure = expectFailure(new ChatTestSupport.Action() {
                        @Override
                        public void run() throws Exception {
                            ChatProtocol.buildEndpoint(candidate);
                        }
                    });
                    notContains(failure.getMessage(), "pass", "userinfo leak");
                    notContains(failure.getMessage(), "key=abc", "query leak");
                    notContains(failure.getMessage(), "fragment", "fragment leak");
                }
                ChatProtocol.Failure userinfo = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.buildEndpoint("https://user:pass@api.example.com/v1");
                    }
                });
                contains(userinfo.getMessage(), "用户名", "userinfo hint");
                ChatProtocol.Failure query = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.buildEndpoint("https://api.example.com/v1?key=abc");
                    }
                });
                contains(query.getMessage(), "查询参数", "query hint");
                ChatProtocol.Failure fragment = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.buildEndpoint("https://api.example.com/v1#fragment");
                    }
                });
                contains(fragment.getMessage(), "片段", "fragment hint");
            }
        });

        suite.run("opencode_host_detection_uses_exact_host_or_subdomain", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                ChatTestSupport.check(ChatProtocol.isOpenCodeHost(new URL("https://opencode.ai/inference/go/openai/v1")), "opencode.ai");
                ChatTestSupport.check(ChatProtocol.isOpenCodeHost(new URL("https://API.OPENCODE.AI/v1")), "uppercase host");
                ChatTestSupport.check(ChatProtocol.isOpenCodeHost(new URL("https://go.opencode.ai/v1")), "subdomain");
                ChatTestSupport.check(!ChatProtocol.isOpenCodeHost(new URL("https://example.com/opencode.ai/v1")), "path only");
                ChatTestSupport.check(!ChatProtocol.isOpenCodeHost(new URL("https://notopencode.ai/v1")), "suffix without dot");
                ChatTestSupport.check(!ChatProtocol.isOpenCodeHost(new URL("https://evil-opencode.ai/v1")), "hyphen suffix");
                ChatTestSupport.check(!ChatProtocol.isOpenCodeHost(new URL("https://opencode.ai.evil.com/v1")), "host prefix");
                ChatTestSupport.check(!ChatProtocol.isOpenCodeHost(new URL("https://api.example.com/v1")), "other provider");
            }
        });

        suite.run("translate_payload_keeps_raw_text_in_separate_user_message", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                String text = "    int count = 0;\r\n\r\n// 保留\t缩进与换行\nprintf(\"你好\");\n";
                JSONObject body = payload("deepseek-v4.1-flash", text, false, true);
                equal("deepseek-v4.1-flash", body.getString("model"), "model");
                equal(Boolean.TRUE, body.getBoolean("stream"), "stream");
                ChatTestSupport.check(Math.abs(body.getDouble("temperature") - 0.3) < 0.000001, "temperature");
                equal("none", body.getString("reasoning_effort"), "translate effort");
                JSONArray messages = body.getJSONArray("messages");
                equal(2, messages.length(), "message count");
                equal("system", messages.getJSONObject(0).getString("role"), "system role");
                equal("user", messages.getJSONObject(1).getString("role"), "user role");
                equal(text, message(messages, 1), "raw user text");
                String system = message(messages, 0);
                contains(system, "翻译", "translate prompt");
                contains(system, "标识符", "translate identifiers");
                contains(system, "纯文本", "translate plain text");
                contains(system, "中文", "translate Chinese");
                contains(system, "英文", "translate English");
                notContains(system, "int count", "prompt must not contain user text");
                notContains(message(messages, 1), "翻译以下内容", "user message must be raw");
                notContains(new String(ChatProtocol.buildRequestBody("m", text, false, true), StandardCharsets.UTF_8), "test-key", "no key in body");
            }
        });

        suite.run("explain_payload_uses_low_effort_and_explain_prompt", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                String text = "if (cache == null) return;";
                JSONObject body = payload("deepseek-v4.1-flash", text, true, true);
                equal("low", body.getString("reasoning_effort"), "explain effort");
                JSONArray messages = body.getJSONArray("messages");
                equal(text, message(messages, 1), "raw user text");
                String system = message(messages, 0);
                contains(system, "解释", "explain prompt");
                contains(system, "代码", "explain code");
                contains(system, "标识符", "explain identifiers");
                contains(system, "中文", "explain Chinese");
                contains(system, "纯文本", "explain plain text");
                notContains(system, "cache", "prompt must not contain user text");
                ChatTestSupport.check(!system.equals(message(payload("m", text, false, true).getJSONArray("messages"), 0)), "prompts differ");
            }
        });

        suite.run("other_provider_payload_has_no_opencode_fields", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                JSONObject body = payload("gpt-4o-mini", "hello", false, false);
                ChatTestSupport.check(!body.has("reasoning_effort"), "no reasoning_effort for other provider");
                JSONArray messages = body.getJSONArray("messages");
                equal("hello", message(messages, 1), "raw user text");
                equal(Boolean.TRUE, body.getBoolean("stream"), "stream flag");
                equal("gpt-4o-mini", body.getString("model"), "model");
            }
        });

        suite.run("session_ids_are_prefixed_unique_hex", new ChatTestSupport.Case() {
            @Override
            public void run() {
                String first = ChatProtocol.newSessionId();
                String second = ChatProtocol.newSessionId();
                ChatTestSupport.check(first.startsWith("ses_liteask_android_"), "prefix");
                equal(32, first.substring("ses_liteask_android_".length()).length(), "uuid hex length");
                ChatTestSupport.check(first.substring("ses_liteask_android_".length()).matches("[0-9a-f]{32}"), "uuid hex chars");
                ChatTestSupport.check(!first.equals(second), "session ids differ");
            }
        });

        suite.run("http_status_messages_are_friendly_and_do_not_echo_body", new ChatTestSupport.Case() {
            @Override
            public void run() {
                contains(ChatProtocol.httpErrorMessage(301), "重定向", "301");
                contains(ChatProtocol.httpErrorMessage(302), "重定向", "302");
                contains(ChatProtocol.httpErrorMessage(401), "API Key", "401");
                contains(ChatProtocol.httpErrorMessage(403), "权限", "403");
                contains(ChatProtocol.httpErrorMessage(404), "接口地址", "404");
                contains(ChatProtocol.httpErrorMessage(429), "频繁", "429");
                contains(ChatProtocol.httpErrorMessage(500), "暂时不可用", "500");
                contains(ChatProtocol.httpErrorMessage(503), "暂时不可用", "503");
                contains(ChatProtocol.httpErrorMessage(400), "无法处理", "400");
                ChatTestSupport.check(ChatProtocol.httpErrorMessage(418) != null && !ChatProtocol.httpErrorMessage(418).isEmpty(), "418 message");
            }
        });

        suite.run("non_stream_json_extracts_message_content_and_legacy_text", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                equal("你好，世界\n第二行", ChatProtocol.contentFromResponse("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"你好，世界\\n第二行\"}}]}"), "message content");
                equal("legacy", ChatProtocol.contentFromResponse("{\"choices\":[{\"text\":\"legacy\"}]}"), "legacy text");
                equal("AB", ChatProtocol.contentFromResponse("{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"A\"},{\"type\":\"text\",\"text\":\"B\"}]}}]}"), "content parts");
                equal("plain", ChatProtocol.contentFromResponse("{\"choices\":[{\"message\":{\"content\":\"plain\"}}],\"extra\":true}"), "extra fields");
            }
        });

        suite.run("non_stream_json_empty_error_and_malformed_are_failures", new ChatTestSupport.Case() {
            @Override
            public void run() {
                final String[] emptyBodies = {
                        "",
                        "   ",
                        "{\"choices\":[]}",
                        "{\"choices\":[{\"message\":{\"content\":\"\"}}]}",
                        "{\"choices\":[{\"message\":{\"content\":\" \\n \"}}]}",
                        "{\"choices\":[{\"message\":{\"content\":null}}]}"
                };
                for (String value : emptyBodies) {
                    final String candidate = value;
                    ChatProtocol.Failure failure = expectFailure(new ChatTestSupport.Action() {
                        @Override
                        public void run() throws Exception {
                            ChatProtocol.contentFromResponse(candidate);
                        }
                    });
                    contains(failure.getMessage(), "没有返回内容", "empty body " + value);
                }
                ChatProtocol.Failure error = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.contentFromResponse("{\"error\":{\"message\":\"raw-secret-detail\",\"code\":500}}");
                    }
                });
                notContains(error.getMessage(), "raw-secret-detail", "error detail leak");
                ChatProtocol.Failure malformed = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.contentFromResponse("not-json raw-secret");
                    }
                });
                contains(malformed.getMessage(), "无法识别", "malformed message");
                notContains(malformed.getMessage(), "raw-secret", "malformed leak");
            }
        });

        suite.run("stream_event_extracts_delta_and_handles_nulls_and_errors", new ChatTestSupport.Case() {
            @Override
            public void run() throws Exception {
                equal("你", ChatProtocol.contentFromStreamEvent("{\"choices\":[{\"delta\":{\"content\":\"你\"}}]}"), "delta");
                equal("", ChatProtocol.contentFromStreamEvent("{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"), "role only");
                equal("", ChatProtocol.contentFromStreamEvent("{\"choices\":[{\"delta\":{\"content\":null}}]}"), "null content");
                equal("", ChatProtocol.contentFromStreamEvent("{\"choices\":[]}"), "empty choices");
                equal("你好", ChatProtocol.contentFromStreamEvent("{\"choices\":[{\"delta\":{\"content\":\"\\u4f60\\u597d\"}}]}"), "unicode escapes");
                equal("fallback", ChatProtocol.contentFromStreamEvent("{\"choices\":[{\"delta\":{\"content\":\"\"},\"message\":{\"content\":\"fallback\"}}]}"), "message fallback");
                final ChatProtocol.Failure error = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.contentFromStreamEvent("{\"error\":{\"message\":\"raw-stream-secret\"}}");
                    }
                });
                notContains(error.getMessage(), "raw-stream-secret", "stream error leak");
                final ChatProtocol.Failure malformed = expectFailure(new ChatTestSupport.Action() {
                    @Override
                    public void run() throws Exception {
                        ChatProtocol.contentFromStreamEvent("{broken raw-secret");
                    }
                });
                contains(malformed.getMessage(), "无法识别", "malformed stream message");
                notContains(malformed.getMessage(), "raw-secret", "malformed stream leak");
            }
        });

        System.exit(suite.finish());
    }
}
