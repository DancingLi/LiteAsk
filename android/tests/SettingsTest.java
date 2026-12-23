package com.liteask.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.InvalidAlgorithmParameterException;
import java.security.Key;
import java.security.KeyStoreSpi;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.spec.AlgorithmParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.KeyGeneratorSpi;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public final class SettingsTest {
    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        if (Security.getProvider("AndroidKeyStore") == null) {
            Security.addProvider(new FakeProvider());
        }

        test("defaults_on_empty_storage", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                AppSettings settings = AppSettings.load(ctx);
                check(settings != null, "load must never return null");
                equal("https://opencode.ai/inference/go/openai/v1", settings.baseUrl, "default base url");
                equal("deepseek-v4.1-flash", settings.model, "default model");
                equal("", settings.apiKey, "default key");
                check(!settings.isConfigured(), "empty key is not configured");
                equal("liteask_settings", ctx.lastName, "prefs file name");
                equal(Context.MODE_PRIVATE, ctx.lastMode, "prefs mode");
                check(ctx.preferences.snapshot().isEmpty(), "load must not write defaults");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "load without a key must not touch keystore");
                equal(settings.baseUrl, AppSettings.DEFAULT_BASE_URL, "public default url constant");
                equal(settings.model, AppSettings.DEFAULT_MODEL, "public default model constant");
            }
        });

        test("accepts_and_canonicalizes_https_urls", new Case() {
            public void run() {
                equal("https://opencode.ai/inference/go/openai/v1",
                        AppSettings.normalizeBaseUrl("  HTTPS://OpenCode.AI:443/inference/go/openai/v1  "),
                        "canonical default");
                equal("https://api.example.com:8443/v1",
                        AppSettings.normalizeBaseUrl("https://api.example.com:8443/v1"),
                        "custom port");
                equal("https://api.example.com/v1/",
                        AppSettings.normalizeBaseUrl("https://API.EXAMPLE.COM/v1/"),
                        "trailing slash preserved");
                equal("https://[::1]:8443/v1",
                        AppSettings.normalizeBaseUrl("https://[::1]:8443/v1"),
                        "ipv6 host");
                equal("https://example.com", AppSettings.normalizeBaseUrl("https://example.com"), "empty path");
                equal("https://example.com/v1/chat%20completions",
                        AppSettings.normalizeBaseUrl("https://example.com/v1/chat%20completions"),
                        "escaped path preserved");
                equal("https://example.com:65535/v1",
                        AppSettings.normalizeBaseUrl("https://example.com:65535/v1"),
                        "maximum port");
                equal(AppSettings.DEFAULT_BASE_URL, AppSettings.normalizeBaseUrl(AppSettings.DEFAULT_BASE_URL),
                        "default constant is valid");
            }
        });

        test("rejects_non_https_or_unsafe_urls", new Case() {
            public void run() {
                final String[] invalid = {
                        null, "", "   ", "http://example.com/v1", "ftp://example.com/v1", "example.com/v1",
                        "https://", "https:///v1", "https:example.com/v1",
                        "https://user@example.com/v1", "https://user:pass@example.com/v1", "https://@example.com/v1",
                        "https://example.com/v1?x=1", "https://example.com/v1?", "https://example.com/v1#frag",
                        "https://example.com/v1#", "https://example.com/v 1", "https://example.com/v\t1",
                        "https://example.com/v1\r\nX-Test: 1", "https://example.com/v\u00001",
                        "https://example.com/v1\u0000",
                        "https://example.com:0/v1", "https://example.com:65536/v1", "https://example.com:99999/v1",
                        "https://example.com:bad/v1", "https://exa_mple.com/v1", "https://例子.测试/v1",
                        "https://example.com/v1/中", "https://example.com\\@evil.com/v1", "https://example.com/v1\u00a0"
                };
                for (int i = 0; i < invalid.length; i++) {
                    final String candidate = invalid[i];
                    final String label = "invalid url #" + i + " <" + String.valueOf(candidate) + ">";
                    expectIllegal(new Case() {
                        public void run() {
                            AppSettings.normalizeBaseUrl(candidate);
                        }
                    }, label);
                }
                final String max = "https://example.com/" + repeat('a', AppSettings.MAX_BASE_URL_LENGTH - 20);
                equal(max, AppSettings.normalizeBaseUrl(max), "maximum length accepted");
                final String tooLong = max + "a";
                expectIllegal(new Case() {
                    public void run() {
                        AppSettings.normalizeBaseUrl(tooLong);
                    }
                }, "overlong url");
            }
        });

        test("validates_and_normalizes_model_and_key", new Case() {
            public void run() {
                equal("deepseek-v4.1-flash", AppSettings.normalizeModel("  deepseek-v4.1-flash  "), "model trimmed");
                equal("openai/gpt-4.1-mini:free", AppSettings.normalizeModel("openai/gpt-4.1-mini:free"),
                        "model characters");
                final String[] invalidModels = {
                        null, "", "   ", "bad model", "bad\nmodel", "bad\tmodel", "model\u0000",
                        repeat('m', AppSettings.MAX_MODEL_LENGTH + 1)
                };
                for (int i = 0; i < invalidModels.length; i++) {
                    final String candidate = invalidModels[i];
                    expectIllegal(new Case() {
                        public void run() {
                            AppSettings.normalizeModel(candidate);
                        }
                    }, "invalid model #" + i);
                }
                equal(repeat('m', AppSettings.MAX_MODEL_LENGTH),
                        AppSettings.normalizeModel(repeat('m', AppSettings.MAX_MODEL_LENGTH)), "maximum model length");

                equal("", AppSettings.normalizeApiKey(null), "null key is blank");
                equal("", AppSettings.normalizeApiKey("  \t\n  "), "whitespace key is blank");
                equal("sk-test_123-ABC.+/=", AppSettings.normalizeApiKey("  sk-test_123-ABC.+/=  "), "key trimmed");
                final String[] invalidKeys = {
                        "sk-abc def", "sk-abc\r\nX-Evil: 1", "sk-\tabc", "sk-abc\u0000", "sk-abc\u007f",
                        "sk-中文", "sk-abc\u00a0def", repeat('k', AppSettings.MAX_API_KEY_LENGTH + 1)
                };
                for (int i = 0; i < invalidKeys.length; i++) {
                    final String candidate = invalidKeys[i];
                    expectIllegal(new Case() {
                        public void run() {
                            AppSettings.normalizeApiKey(candidate);
                        }
                    }, "invalid key #" + i);
                }
                final String maxKey = repeat('k', AppSettings.MAX_API_KEY_LENGTH);
                equal(maxKey, AppSettings.normalizeApiKey(maxKey), "maximum key length");
            }
        });

        test("roundtrip_encrypts_key_at_rest", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                final String model = "vendor/model-x";
                final String key = "sk-test-unit-7f3a9";
                AppSettings saved = AppSettings.save(ctx, " " + url + " ", " " + model + " ", " " + key + " ");
                equal(url, saved.baseUrl, "saved url");
                equal(model, saved.model, "saved model");
                equal(key, saved.apiKey, "saved key");
                check(saved.isConfigured(), "configured after save");
                equal("liteask_settings", ctx.lastName, "prefs name");
                equal(Context.MODE_PRIVATE, ctx.lastMode, "prefs mode");
                equal(url, ctx.preferences.rawString("base_url"), "stored url");
                equal(model, ctx.preferences.rawString("model"), "stored model");
                String blob = ctx.preferences.rawString("api_key");
                check(blob != null && !blob.isEmpty(), "ciphertext blob stored");
                check(!blob.equals(key) && !blob.contains(key), "blob is not plaintext");
                byte[] packed = Base64.getDecoder().decode(blob);
                check(!containsBytes(packed, key.getBytes(StandardCharsets.UTF_8)), "packed bytes are not plaintext");
                equal(1, FakeKeyStoreSpi.KEYS.size(), "one keystore key generated");
                equal(3, ctx.preferences.snapshot().size(), "only url, model and blob stored");
                AppSettings loaded = AppSettings.load(ctx);
                equal(url, loaded.baseUrl, "loaded url");
                equal(model, loaded.model, "loaded model");
                equal(key, loaded.apiKey, "loaded key");
                check(loaded.isConfigured(), "configured after load");
                AppSettings again = AppSettings.save(ctx, url, model, key);
                String secondBlob = ctx.preferences.rawString("api_key");
                check(secondBlob != null && !blob.equals(secondBlob), "fresh IV on every save");
                equal(key, again.apiKey, "resaved key");
                equal(1, FakeKeyStoreSpi.KEYS.size(), "keystore key reused for same provider");
                equal(key, AppSettings.load(ctx).apiKey, "key loads after resave");
                AppSettings changed = AppSettings.save(ctx, url, model, "sk-another-key");
                equal("sk-another-key", changed.apiKey, "replacement key returned");
                equal("sk-another-key", AppSettings.load(ctx).apiKey, "replacement key loaded");
            }
        });

        test("blank_key_preserves_only_for_same_address", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                final String key = "sk-preserve-me";
                AppSettings.save(ctx, url, "model-a", key);
                final String blob = ctx.preferences.rawString("api_key");
                AppSettings kept = AppSettings.save(ctx, url, "model-b", "   ");
                equal(key, kept.apiKey, "blank key on same url keeps key");
                check(kept.isConfigured(), "kept key configures the app");
                equal(blob, ctx.preferences.rawString("api_key"), "stored blob untouched when preserved");
                equal("model-b", ctx.preferences.rawString("model"), "model saved while key preserved");
                AppSettings canonical = AppSettings.save(ctx, "HTTPS://API.EXAMPLE.COM:443/v1", "model-c", "");
                equal(key, canonical.apiKey, "canonical equivalent url keeps key");
                equal(url, canonical.baseUrl, "canonical url saved");
                equal(key, AppSettings.load(ctx).apiKey, "preserved key loads");
                AppSettings moved = AppSettings.save(ctx, "https://api.example.com/v1/other", "model-c", "");
                equal("", moved.apiKey, "blank key on changed url clears key");
                check(!moved.isConfigured(), "cleared key is not configured");
                check(ctx.preferences.rawString("api_key") == null, "blob removed on changed url");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "key material removed on changed url");
                AppSettings reloaded = AppSettings.load(ctx);
                equal("", reloaded.apiKey, "cleared key not loaded");
                equal("https://api.example.com/v1/other", reloaded.baseUrl, "new url persisted");
                AppSettings back = AppSettings.save(ctx, url, "model-c", "");
                equal("", back.apiKey, "old key does not come back");
                check(ctx.preferences.rawString("api_key") == null, "no blob resurrected");
                AppSettings newKey = AppSettings.save(ctx, url, "model-c", "sk-new-after-move");
                equal("sk-new-after-move", newKey.apiKey, "new key accepted");
                equal("sk-new-after-move", AppSettings.load(ctx).apiKey, "new key loads");
            }
        });

        test("key_is_cryptographically_bound_to_address", new Case() {
            public void run() throws Exception {
                final String key = "sk-bound-address";
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                AppSettings.save(ctx, url, "model-a", key);
                ctx.preferences.putRaw("base_url", "https://attacker.example/v1");
                AppSettings tampered = AppSettings.load(ctx);
                equal("https://attacker.example/v1", tampered.baseUrl, "changed valid url loaded");
                equal("", tampered.apiKey, "key not decrypted with changed url");
                check(!tampered.isConfigured(), "bound key not reported configured");
                check(ctx.preferences.rawString("api_key") == null, "unusable ciphertext dropped");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "unusable key material dropped");

                FakeContext equivalentCtx = freshContext();
                AppSettings.save(equivalentCtx, AppSettings.DEFAULT_BASE_URL, AppSettings.DEFAULT_MODEL, key);
                equivalentCtx.preferences.putRaw("base_url", "HTTPS://OPENCODE.AI:443/inference/go/openai/v1");
                AppSettings equivalent = AppSettings.load(equivalentCtx);
                equal(AppSettings.DEFAULT_BASE_URL, equivalent.baseUrl, "legacy url canonicalized");
                equal(key, equivalent.apiKey, "key decrypts for canonical equivalent url");
                equal(AppSettings.DEFAULT_BASE_URL, equivalentCtx.preferences.rawString("base_url"),
                        "canonical url persisted by repair");
            }
        });

        test("corrupted_ciphertext_is_discarded_and_can_be_replaced", new Case() {
            public void run() throws Exception {
                final String url = "https://api.example.com/v1";
                FakeContext ctx = freshContext();
                AppSettings.save(ctx, url, "model-a", "sk-corrupt-target");
                String blob = ctx.preferences.rawString("api_key");
                byte[] packed = Base64.getDecoder().decode(blob);
                packed[packed.length - 1] ^= 0x01;
                ctx.preferences.putRaw("api_key", Base64.getEncoder().encodeToString(packed));
                AppSettings broken = AppSettings.load(ctx);
                equal("", broken.apiKey, "tampered ciphertext rejected");
                check(!broken.isConfigured(), "broken key not configured");
                check(ctx.preferences.rawString("api_key") == null, "tampered blob removed");
                equal(url, broken.baseUrl, "address survives key corruption");
                equal("model-a", broken.model, "model survives key corruption");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "key alias deleted after corruption");
                AppSettings replaced = AppSettings.save(ctx, url, "model-a", "sk-fresh-after-corruption");
                equal("sk-fresh-after-corruption", replaced.apiKey, "replacement key returned");
                equal("sk-fresh-after-corruption", AppSettings.load(ctx).apiKey, "replacement key works");

                final String[] malformed = {
                        "not-base64!!",
                        Base64.getEncoder().encodeToString(new byte[] {1, 12, 0, 1}),
                        Base64.getEncoder().encodeToString(new byte[] {9, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}),
                        Base64.getEncoder().encodeToString(new byte[] {1, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0})
                };
                for (int i = 0; i < malformed.length; i++) {
                    FakeContext badCtx = freshContext();
                    AppSettings.save(badCtx, url, "model-a", "sk-valid-before-malformed");
                    badCtx.preferences.putRaw("api_key", malformed[i]);
                    AppSettings recovered = AppSettings.load(badCtx);
                    equal("", recovered.apiKey, "malformed blob #" + i + " rejected");
                    check(badCtx.preferences.rawString("api_key") == null, "malformed blob #" + i + " removed");
                }

                FakeContext missingCtx = freshContext();
                AppSettings.save(missingCtx, url, "model-a", "sk-lost-keystore-key");
                FakeKeyStoreSpi.KEYS.clear();
                AppSettings missing = AppSettings.load(missingCtx);
                equal("", missing.apiKey, "missing keystore key yields empty key");
                check(missingCtx.preferences.rawString("api_key") == null, "orphan blob removed");

                FakeContext typedCtx = freshContext();
                AppSettings.save(typedCtx, url, "model-a", "sk-wrong-type");
                typedCtx.preferences.putRaw("api_key", Integer.valueOf(5));
                AppSettings typed = AppSettings.load(typedCtx);
                equal("", typed.apiKey, "wrongly typed blob rejected");
                check(!typed.isConfigured(), "wrongly typed blob not configured");
                check(typedCtx.preferences.rawString("api_key") == null, "wrongly typed blob removed");

                FakeContext emptyCtx = freshContext();
                emptyCtx.preferences.putRaw("api_key", "");
                AppSettings empty = AppSettings.load(emptyCtx);
                equal("", empty.apiKey, "empty blob ignored");
                check(emptyCtx.preferences.rawString("api_key") == null, "empty blob removed");
            }
        });

        test("invalid_stored_settings_reset_to_defaults", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                AppSettings.save(ctx, "https://api.example.com/v1", "model-a", "sk-invalid-storage");
                ctx.preferences.putRaw("base_url", "http://insecure.example/v1");
                ctx.preferences.putRaw("model", "bad model");
                AppSettings healed = AppSettings.load(ctx);
                equal(AppSettings.DEFAULT_BASE_URL, healed.baseUrl, "invalid url falls back");
                equal(AppSettings.DEFAULT_MODEL, healed.model, "invalid model falls back");
                equal("", healed.apiKey, "key dropped with invalid url");
                check(!healed.isConfigured(), "healed settings not configured");
                equal(AppSettings.DEFAULT_BASE_URL, ctx.preferences.rawString("base_url"), "invalid url repaired in storage");
                equal(AppSettings.DEFAULT_MODEL, ctx.preferences.rawString("model"), "invalid model repaired in storage");
                check(ctx.preferences.rawString("api_key") == null, "blob dropped with invalid url");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "keys dropped with invalid settings");

                FakeContext typedCtx = freshContext();
                typedCtx.preferences.putRaw("base_url", Integer.valueOf(3));
                typedCtx.preferences.putRaw("model", new Object());
                typedCtx.preferences.putRaw("api_key", Boolean.TRUE);
                AppSettings healedTypes = AppSettings.load(typedCtx);
                equal(AppSettings.DEFAULT_BASE_URL, healedTypes.baseUrl, "wrongly typed url falls back");
                equal(AppSettings.DEFAULT_MODEL, healedTypes.model, "wrongly typed model falls back");
                equal("", healedTypes.apiKey, "wrongly typed key falls back");
                equal(AppSettings.DEFAULT_BASE_URL, typedCtx.preferences.rawString("base_url"), "typed url repaired");
                equal(AppSettings.DEFAULT_MODEL, typedCtx.preferences.rawString("model"), "typed model repaired");
                check(typedCtx.preferences.rawString("api_key") == null, "typed key removed");

                AppSettings fresh = AppSettings.save(ctx, "https://api.example.com/v1", "model-b", "sk-after-heal");
                equal("sk-after-heal", fresh.apiKey, "save works after healing");
                equal("sk-after-heal", AppSettings.load(ctx).apiKey, "healed storage accepts new key");
            }
        });

        test("blank_or_corrupt_key_can_be_overwritten_by_blank_save", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                AppSettings.save(ctx, url, "model-a", "sk-will-break");
                ctx.preferences.putRaw("api_key", "not-base64!!");
                AppSettings cleaned = AppSettings.save(ctx, url, "model-b", "");
                equal("", cleaned.apiKey, "blank save drops corrupt key");
                check(cleaned != null, "save never returns null");
                check(ctx.preferences.rawString("api_key") == null, "corrupt blob cleared on save");
                equal("model-b", cleaned.model, "other changes still saved");
                equal("", AppSettings.load(ctx).apiKey, "cleaned state loads");

                FakeContext missingCtx = freshContext();
                AppSettings.save(missingCtx, url, "model-a", "sk-will-lose-alias");
                FakeKeyStoreSpi.KEYS.clear();
                AppSettings repaired = AppSettings.save(missingCtx, url, "model-b", "");
                equal("", repaired.apiKey, "blank save recovers missing alias");
                check(missingCtx.preferences.rawString("api_key") == null, "blob removed after missing alias save");
                AppSettings after = AppSettings.save(missingCtx, url, "model-b", "sk-recovered");
                equal("sk-recovered", after.apiKey, "new key works after recovery");
                equal("sk-recovered", AppSettings.load(missingCtx).apiKey, "recovered key loads");
            }
        });

        test("clear_and_reset_wipe_key_material", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                AppSettings.save(ctx, url, "model-a", "sk-to-clear");
                check(!FakeKeyStoreSpi.KEYS.isEmpty(), "key stored before clear");
                AppSettings.clearApiKey(ctx);
                AppSettings cleared = AppSettings.load(ctx);
                equal(url, cleared.baseUrl, "url preserved by clear");
                equal("model-a", cleared.model, "model preserved by clear");
                equal("", cleared.apiKey, "key cleared");
                check(!cleared.isConfigured(), "cleared settings not configured");
                check(ctx.preferences.rawString("api_key") == null, "blob gone after clear");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "keystore alias deleted by clear");
                AppSettings.clearApiKey(ctx);
                AppSettings.save(ctx, url, "model-a", "sk-again");
                check(!FakeKeyStoreSpi.KEYS.isEmpty(), "new key generated after clear");
                equal("sk-again", AppSettings.load(ctx).apiKey, "save after clear works");
                AppSettings.reset(ctx);
                AppSettings defaults = AppSettings.load(ctx);
                equal(AppSettings.DEFAULT_BASE_URL, defaults.baseUrl, "reset base url");
                equal(AppSettings.DEFAULT_MODEL, defaults.model, "reset model");
                equal("", defaults.apiKey, "reset key");
                check(!defaults.isConfigured(), "reset settings not configured");
                check(ctx.preferences.snapshot().isEmpty(), "all prefs cleared by reset");
                check(FakeKeyStoreSpi.KEYS.isEmpty(), "keystore alias deleted by reset");
                AppSettings.reset(ctx);
                equal("", AppSettings.load(ctx).apiKey, "reset is idempotent");
            }
        });

        test("failed_writes_and_invalid_saves_leave_old_settings_intact", new Case() {
            public void run() throws Exception {
                FakeContext ctx = freshContext();
                final String url = "https://api.example.com/v1";
                final String key = "sk-original";
                AppSettings.save(ctx, url, "model-a", key);
                final String blob = ctx.preferences.rawString("api_key");
                ctx.preferences.failCommits = true;
                expectThrows(IOException.class, new Case() {
                    public void run() throws Exception {
                        AppSettings.save(ctx, "https://other.example/v1", "model-x", "sk-other");
                    }
                }, "failed save commit");
                equal(url, ctx.preferences.rawString("base_url"), "failed save keeps stored url");
                equal("model-a", ctx.preferences.rawString("model"), "failed save keeps stored model");
                equal(blob, ctx.preferences.rawString("api_key"), "failed save keeps old ciphertext");
                expectThrows(IOException.class, new Case() {
                    public void run() throws Exception {
                        AppSettings.clearApiKey(ctx);
                    }
                }, "failed clear commit");
                equal(blob, ctx.preferences.rawString("api_key"), "failed clear keeps ciphertext");
                expectThrows(IOException.class, new Case() {
                    public void run() throws Exception {
                        AppSettings.reset(ctx);
                    }
                }, "failed reset commit");
                equal(blob, ctx.preferences.rawString("api_key"), "failed reset keeps ciphertext");
                ctx.preferences.failCommits = false;
                AppSettings intact = AppSettings.load(ctx);
                equal(key, intact.apiKey, "old key still decrypts after failed writes");
                equal(url, intact.baseUrl, "old url still present after failed writes");
                equal("model-a", intact.model, "old model still present after failed writes");

                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.save(ctx, "http://insecure.example/v1", "model-y", "sk-new");
                    }
                }, "invalid url save");
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.save(ctx, url, "bad model", "sk-new");
                    }
                }, "invalid model save");
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.save(ctx, url, "model-y", "sk-bad\r\nX-Evil: 1");
                    }
                }, "invalid key save");
                equal(blob, ctx.preferences.rawString("api_key"), "invalid save keeps blob");
                equal(url, ctx.preferences.rawString("base_url"), "invalid save keeps url");
                equal("model-a", ctx.preferences.rawString("model"), "invalid save keeps model");
                equal(key, AppSettings.load(ctx).apiKey, "invalid save keeps working key");
            }
        });

        test("null_context_is_rejected", new Case() {
            public void run() {
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.load(null);
                    }
                }, "load null context");
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.save(null, "https://example.com/v1", "model", "sk-x");
                    }
                }, "save null context");
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.clearApiKey(null);
                    }
                }, "clear null context");
                expectIllegal(new Case() {
                    public void run() throws Exception {
                        AppSettings.reset(null);
                    }
                }, "reset null context");
            }
        });

        System.out.println("SettingsTest: " + passed + " passed, " + failed + " failed");
        if (failed != 0) {
            System.exit(1);
        }
    }

    private interface Case {
        void run() throws Exception;
    }

    private static void test(String name, Case body) {
        FakeKeyStoreSpi.KEYS.clear();
        try {
            body.run();
            passed++;
            System.out.println("PASS " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL " + name + " -> " + t);
            StackTraceElement[] trace = t.getStackTrace();
            for (int i = 0; i < Math.min(6, trace.length); i++) {
                System.out.println("    at " + trace[i]);
            }
        }
    }

    private static FakeContext freshContext() {
        return new FakeContext();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    private static IllegalArgumentException expectIllegal(Case body, String message) {
        return expectThrows(IllegalArgumentException.class, body, message);
    }

    private static <T extends Throwable> T expectThrows(Class<T> type, Case body, String message) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            throw new AssertionError(message + ": expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError(message + ": expected " + type.getSimpleName() + " but nothing was thrown");
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, value);
        return new String(chars);
    }

    private static boolean containsBytes(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    static final class FakeContext extends Context {
        final FakeSharedPreferences preferences = new FakeSharedPreferences();
        String lastName;
        int lastMode = -1;

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            lastName = name;
            lastMode = mode;
            return preferences;
        }
    }

    static final class FakeSharedPreferences implements SharedPreferences {
        final Map<String, Object> data = new HashMap<String, Object>();
        boolean failCommits;

        public String getString(String key, String defValue) {
            Object value = data.get(key);
            if (value == null) {
                return defValue;
            }
            if (value instanceof String) {
                return (String) value;
            }
            throw new ClassCastException("wrong type for " + key);
        }

        public boolean contains(String key) {
            return data.containsKey(key);
        }

        public Editor edit() {
            return new FakeEditor(this);
        }

        void putRaw(String key, Object value) {
            if (value == null) {
                data.remove(key);
            } else {
                data.put(key, value);
            }
        }

        String rawString(String key) {
            Object value = data.get(key);
            return value instanceof String ? (String) value : null;
        }

        Map<String, Object> snapshot() {
            return new HashMap<String, Object>(data);
        }
    }

    static final class FakeEditor implements SharedPreferences.Editor {
        private final FakeSharedPreferences owner;
        private final Map<String, Object> staged = new HashMap<String, Object>();
        private final Set<String> removed = new HashSet<String>();
        private boolean cleared;

        FakeEditor(FakeSharedPreferences owner) {
            this.owner = owner;
        }

        public SharedPreferences.Editor putString(String key, String value) {
            if (value == null) {
                return remove(key);
            }
            removed.remove(key);
            staged.put(key, value);
            return this;
        }

        public SharedPreferences.Editor remove(String key) {
            staged.remove(key);
            removed.add(key);
            return this;
        }

        public SharedPreferences.Editor clear() {
            cleared = true;
            staged.clear();
            removed.clear();
            return this;
        }

        public boolean commit() {
            if (owner.failCommits) {
                return false;
            }
            if (cleared) {
                owner.data.clear();
            }
            for (String key : removed) {
                owner.data.remove(key);
            }
            owner.data.putAll(staged);
            return true;
        }

        public void apply() {
            commit();
        }
    }

    public static final class FakeProvider extends Provider {
        public FakeProvider() {
            super("AndroidKeyStore", "1.0", "LiteAsk JVM test provider");
            put("KeyStore.AndroidKeyStore", FakeKeyStoreSpi.class.getName());
            put("KeyGenerator.AES", FakeKeyGeneratorSpi.class.getName());
        }
    }

    public static final class FakeKeyStoreSpi extends KeyStoreSpi {
        static final Map<String, Key> KEYS = new ConcurrentHashMap<String, Key>();

        public FakeKeyStoreSpi() {
        }

        @Override
        public Key engineGetKey(String alias, char[] password) {
            return KEYS.get(alias);
        }

        @Override
        public Certificate[] engineGetCertificateChain(String alias) {
            return null;
        }

        @Override
        public Certificate engineGetCertificate(String alias) {
            return null;
        }

        @Override
        public Date engineGetCreationDate(String alias) {
            return new Date(0L);
        }

        @Override
        public void engineSetKeyEntry(String alias, Key key, char[] password, Certificate[] chain) {
            KEYS.put(alias, key);
        }

        @Override
        public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void engineSetCertificateEntry(String alias, Certificate cert) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void engineDeleteEntry(String alias) {
            KEYS.remove(alias);
        }

        @Override
        public Enumeration<String> engineAliases() {
            return Collections.enumeration(new HashSet<String>(KEYS.keySet()));
        }

        @Override
        public boolean engineContainsAlias(String alias) {
            return KEYS.containsKey(alias);
        }

        @Override
        public int engineSize() {
            return KEYS.size();
        }

        @Override
        public boolean engineIsKeyEntry(String alias) {
            return KEYS.containsKey(alias);
        }

        @Override
        public boolean engineIsCertificateEntry(String alias) {
            return false;
        }

        @Override
        public String engineGetCertificateAlias(Certificate cert) {
            return null;
        }

        @Override
        public void engineStore(OutputStream stream, char[] password) {
        }

        @Override
        public void engineLoad(InputStream stream, char[] password) {
        }
    }

    public static final class FakeKeyGeneratorSpi extends KeyGeneratorSpi {
        private String alias;
        private int keySizeBits = 256;

        public FakeKeyGeneratorSpi() {
        }

        @Override
        protected void engineInit(SecureRandom random) {
            throw new UnsupportedOperationException("KeyGenParameterSpec required");
        }

        @Override
        protected void engineInit(AlgorithmParameterSpec params, SecureRandom random) throws InvalidAlgorithmParameterException {
            if (!(params instanceof KeyGenParameterSpec)) {
                throw new InvalidAlgorithmParameterException("KeyGenParameterSpec required");
            }
            KeyGenParameterSpec spec = (KeyGenParameterSpec) params;
            int purposes = spec.getPurposes();
            boolean encrypt = (purposes & 1) != 0;
            boolean decrypt = (purposes & 2) != 0;
            String[] modes = spec.getBlockModes();
            String[] paddings = spec.getEncryptionPaddings();
            boolean gcm = modes != null && Arrays.asList(modes).contains("GCM");
            boolean noPadding = paddings != null && Arrays.asList(paddings).contains("NoPadding");
            if (!encrypt || !decrypt || !gcm || !noPadding || spec.getKeySize() != 256
                    || !spec.isRandomizedEncryptionRequired()) {
                throw new InvalidAlgorithmParameterException("unexpected AES-GCM key spec");
            }
            alias = spec.getKeystoreAlias();
            keySizeBits = spec.getKeySize();
        }

        @Override
        protected void engineInit(int keysize, SecureRandom random) {
            throw new UnsupportedOperationException("KeyGenParameterSpec required");
        }

        @Override
        protected SecretKey engineGenerateKey() {
            if (alias == null) {
                throw new IllegalStateException("generator not initialized");
            }
            byte[] raw = new byte[keySizeBits / 8];
            new SecureRandom().nextBytes(raw);
            SecretKey key = new SecretKeySpec(raw, "AES");
            FakeKeyStoreSpi.KEYS.put(alias, key);
            return key;
        }
    }
}
