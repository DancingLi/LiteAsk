package com.liteask.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyStore;
import java.security.UnrecoverableKeyException;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class AppSettings {
    public static final String DEFAULT_BASE_URL = "https://opencode.ai/inference/go/openai/v1";
    public static final String DEFAULT_MODEL = "deepseek-v4.1-flash";
    public static final int MAX_BASE_URL_LENGTH = 2048;
    public static final int MAX_MODEL_LENGTH = 200;
    public static final int MAX_API_KEY_LENGTH = 8192;

    static final String PREFS_NAME = "liteask_settings";
    static final String PREF_BASE_URL = "base_url";
    static final String PREF_MODEL = "model";
    static final String PREF_API_KEY = "api_key";

    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "liteask_settings_api_key_v1";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_TAG_BYTES = GCM_TAG_BITS / 8;
    private static final int MIN_GCM_IV_BYTES = 12;
    private static final int MAX_GCM_IV_BYTES = 16;
    private static final int BLOB_VERSION = 1;

    public final String baseUrl;
    public final String model;
    public final String apiKey;

    private AppSettings(String baseUrl, String model, String apiKey) {
        this.baseUrl = baseUrl;
        this.model = model;
        this.apiKey = apiKey;
    }

    public boolean isConfigured() {
        return !baseUrl.isEmpty() && !model.isEmpty() && !apiKey.isEmpty();
    }

    public static synchronized AppSettings load(Context context) throws Exception {
        requireContext(context);
        SharedPreferences preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        StoredValue storedUrl = readString(preferences, PREF_BASE_URL);
        StoredValue storedModel = readString(preferences, PREF_MODEL);
        StoredValue storedApiKey = readString(preferences, PREF_API_KEY);

        String baseUrl = DEFAULT_BASE_URL;
        boolean repairUrl = false;
        if (storedUrl.present) {
            if (storedUrl.value != null) {
                try {
                    baseUrl = normalizeBaseUrl(storedUrl.value);
                } catch (IllegalArgumentException invalidUrl) {
                    baseUrl = DEFAULT_BASE_URL;
                }
            }
            repairUrl = !baseUrl.equals(storedUrl.value);
        }

        String model = DEFAULT_MODEL;
        boolean repairModel = false;
        if (storedModel.present) {
            if (storedModel.value != null) {
                try {
                    model = normalizeModel(storedModel.value);
                } catch (IllegalArgumentException invalidModel) {
                    model = DEFAULT_MODEL;
                }
            }
            repairModel = !model.equals(storedModel.value);
        }

        String apiKey = "";
        boolean dropBlob = false;
        if (storedApiKey.present) {
            if (storedApiKey.value == null || storedApiKey.value.isEmpty()) {
                dropBlob = true;
            } else {
                try {
                    apiKey = decryptApiKey(storedApiKey.value, baseUrl);
                } catch (CorruptDataException corrupted) {
                    apiKey = "";
                    dropBlob = true;
                }
            }
        }

        if (repairUrl || repairModel || dropBlob) {
            SharedPreferences.Editor editor = preferences.edit();
            if (repairUrl) {
                editor.putString(PREF_BASE_URL, baseUrl);
            }
            if (repairModel) {
                editor.putString(PREF_MODEL, model);
            }
            if (dropBlob) {
                editor.remove(PREF_API_KEY);
            }
            editor.commit();
        }
        if (dropBlob) {
            deleteKeyAliasQuietly();
        }
        return new AppSettings(baseUrl, model, apiKey);
    }

    public static synchronized AppSettings save(Context context, String baseUrl, String model, String apiKey) throws Exception {
        requireContext(context);
        String normalizedBaseUrl = normalizeBaseUrl(baseUrl);
        String normalizedModel = normalizeModel(model);
        String normalizedApiKey = normalizeApiKey(apiKey);
        SharedPreferences preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        StoredValue storedUrl = readString(preferences, PREF_BASE_URL);
        StoredValue storedApiKey = readString(preferences, PREF_API_KEY);

        String previousUrl = null;
        if (storedUrl.present && storedUrl.value != null) {
            try {
                previousUrl = normalizeBaseUrl(storedUrl.value);
            } catch (IllegalArgumentException invalidStoredUrl) {
                previousUrl = null;
            }
        }

        boolean hadBlob = storedApiKey.present && storedApiKey.value != null && !storedApiKey.value.isEmpty();
        String effectiveKey = "";
        String blobToStore = null;
        if (!normalizedApiKey.isEmpty()) {
            effectiveKey = normalizedApiKey;
            blobToStore = encryptApiKey(normalizedApiKey, normalizedBaseUrl);
        } else if (hadBlob && normalizedBaseUrl.equals(previousUrl)) {
            try {
                effectiveKey = decryptApiKey(storedApiKey.value, normalizedBaseUrl);
                blobToStore = storedApiKey.value;
            } catch (CorruptDataException corrupted) {
                effectiveKey = "";
                blobToStore = null;
            }
        }

        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(PREF_BASE_URL, normalizedBaseUrl);
        editor.putString(PREF_MODEL, normalizedModel);
        if (blobToStore != null) {
            editor.putString(PREF_API_KEY, blobToStore);
        } else {
            editor.remove(PREF_API_KEY);
        }
        if (!editor.commit()) {
            throw new IOException("无法保存设置");
        }
        if (blobToStore == null && storedApiKey.present) {
            deleteKeyAliasQuietly();
        }
        return new AppSettings(normalizedBaseUrl, normalizedModel, effectiveKey);
    }

    public static synchronized void clearApiKey(Context context) throws Exception {
        requireContext(context);
        SharedPreferences preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!preferences.edit().remove(PREF_API_KEY).commit()) {
            throw new IOException("无法清除密钥");
        }
        deleteKeyAlias();
    }

    public static synchronized void reset(Context context) throws Exception {
        requireContext(context);
        SharedPreferences preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!preferences.edit().clear().commit()) {
            throw new IOException("无法重置设置");
        }
        deleteKeyAlias();
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("服务地址不能为空");
        }
        rejectDangerousControls(raw, "服务地址不能包含控制字符");
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("服务地址不能为空");
        }
        if (trimmed.length() > MAX_BASE_URL_LENGTH) {
            throw new IllegalArgumentException("服务地址过长");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new IllegalArgumentException("服务地址只能包含可见 ASCII 字符，不能包含空白或控制字符");
            }
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException invalidUri) {
            throw new IllegalArgumentException("服务地址格式无效");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("服务地址必须使用 https://");
        }
        if (uri.isOpaque() || uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException("服务地址格式无效");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("服务地址不能包含用户名或密码");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("服务地址不能包含查询参数或片段");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw new IllegalArgumentException("服务地址端口无效");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String rawPath = uri.getRawPath() == null ? "" : uri.getRawPath();
        StringBuilder normalized = new StringBuilder(trimmed.length());
        normalized.append("https://").append(host);
        if (port != -1 && port != 443) {
            normalized.append(':').append(port);
        }
        normalized.append(rawPath);
        return normalized.toString();
    }

    public static String normalizeModel(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("模型不能为空");
        }
        rejectDangerousControls(raw, "模型名称不能包含控制字符");
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("模型不能为空");
        }
        if (trimmed.length() > MAX_MODEL_LENGTH) {
            throw new IllegalArgumentException("模型名称过长");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c <= 0x20 || c == 0x7F || Character.isISOControl(c)
                    || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                throw new IllegalArgumentException("模型名称不能包含空白或控制字符");
            }
        }
        return trimmed;
    }

    public static String normalizeApiKey(String raw) {
        if (raw == null) {
            return "";
        }
        rejectDangerousControls(raw, "API 密钥不能包含控制字符");
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.length() > MAX_API_KEY_LENGTH) {
            throw new IllegalArgumentException("API 密钥过长");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new IllegalArgumentException("API 密钥只能包含可见 ASCII 字符，不能包含空格或控制字符");
            }
        }
        return trimmed;
    }

    private static void requireContext(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context 不能为空");
        }
    }

    private static void rejectDangerousControls(String raw, String message) {
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean trimmableWhitespace = c == ' ' || c == '\t' || c == '\n' || c == '\r';
            if ((c < 0x20 && !trimmableWhitespace) || c == 0x7F) {
                throw new IllegalArgumentException(message);
            }
        }
    }

    private static StoredValue readString(SharedPreferences preferences, String key) {
        if (!preferences.contains(key)) {
            return new StoredValue(false, null);
        }
        try {
            return new StoredValue(true, preferences.getString(key, null));
        } catch (ClassCastException wrongType) {
            return new StoredValue(true, null);
        }
    }

    private static String encryptApiKey(String apiKey, String baseUrl) throws GeneralSecurityException, IOException {
        KeyStore keyStore = openKeyStore();
        SecretKey key = readKey(keyStore);
        if (key == null) {
            key = createKey();
        }
        Cipher cipher;
        try {
            cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
        } catch (InvalidKeyException invalidKey) {
            keyStore.deleteEntry(KEY_ALIAS);
            key = createKey();
            cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
        }
        cipher.updateAAD(baseUrl.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length < MIN_GCM_IV_BYTES || iv.length > MAX_GCM_IV_BYTES) {
            throw new GeneralSecurityException("GCM IV length is out of range");
        }
        byte[] ciphertext = cipher.doFinal(apiKey.getBytes(StandardCharsets.UTF_8));
        byte[] packed = new byte[2 + iv.length + ciphertext.length];
        packed[0] = (byte) BLOB_VERSION;
        packed[1] = (byte) iv.length;
        System.arraycopy(iv, 0, packed, 2, iv.length);
        System.arraycopy(ciphertext, 0, packed, 2 + iv.length, ciphertext.length);
        return Base64.encodeToString(packed, Base64.NO_WRAP);
    }

    private static String decryptApiKey(String blob, String baseUrl) throws Exception {
        byte[] packed;
        try {
            packed = Base64.decode(blob, Base64.NO_WRAP);
        } catch (IllegalArgumentException invalidBase64) {
            throw new CorruptDataException();
        }
        if (packed == null || packed.length < 2 + MIN_GCM_IV_BYTES + GCM_TAG_BYTES + 1) {
            throw new CorruptDataException();
        }
        if ((packed[0] & 0xFF) != BLOB_VERSION) {
            throw new CorruptDataException();
        }
        int ivLength = packed[1] & 0xFF;
        if (ivLength < MIN_GCM_IV_BYTES || ivLength > MAX_GCM_IV_BYTES) {
            throw new CorruptDataException();
        }
        if (packed.length < 2 + ivLength + GCM_TAG_BYTES + 1) {
            throw new CorruptDataException();
        }
        byte[] iv = Arrays.copyOfRange(packed, 2, 2 + ivLength);
        byte[] ciphertext = Arrays.copyOfRange(packed, 2 + ivLength, packed.length);
        KeyStore keyStore = openKeyStore();
        SecretKey key = readKey(keyStore);
        if (key == null) {
            throw new CorruptDataException();
        }
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(baseUrl.getBytes(StandardCharsets.UTF_8));
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (InvalidKeyException | InvalidAlgorithmParameterException | BadPaddingException
                 | IllegalBlockSizeException | IllegalArgumentException corruptCiphertext) {
            throw new CorruptDataException();
        }
    }

    private static KeyStore openKeyStore() throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER);
        keyStore.load(null);
        return keyStore;
    }

    private static SecretKey readKey(KeyStore keyStore) throws GeneralSecurityException {
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            return null;
        }
        Key key;
        try {
            key = keyStore.getKey(KEY_ALIAS, null);
        } catch (UnrecoverableKeyException unrecoverable) {
            keyStore.deleteEntry(KEY_ALIAS);
            return null;
        }
        if (key instanceof SecretKey && "AES".equalsIgnoreCase(key.getAlgorithm())) {
            return (SecretKey) key;
        }
        keyStore.deleteEntry(KEY_ALIAS);
        return null;
    }

    private static SecretKey createKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private static void deleteKeyAlias() throws GeneralSecurityException, IOException {
        KeyStore keyStore = openKeyStore();
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS);
        }
    }

    private static void deleteKeyAliasQuietly() {
        try {
            deleteKeyAlias();
        } catch (Exception ignored) {
        }
    }

    private static final class StoredValue {
        final boolean present;
        final String value;

        StoredValue(boolean present, String value) {
            this.present = present;
            this.value = value;
        }
    }

    private static final class CorruptDataException extends Exception {
        CorruptDataException() {
            super();
        }
    }
}
