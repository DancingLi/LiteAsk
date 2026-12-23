package android.security.keystore;

import java.security.spec.AlgorithmParameterSpec;

public final class KeyGenParameterSpec implements AlgorithmParameterSpec {
    private final String alias;
    private final int purposes;
    private final String[] blockModes;
    private final String[] encryptionPaddings;
    private final int keySize;
    private final boolean randomizedEncryptionRequired;

    private KeyGenParameterSpec(Builder builder) {
        this.alias = builder.alias;
        this.purposes = builder.purposes;
        this.blockModes = builder.blockModes;
        this.encryptionPaddings = builder.encryptionPaddings;
        this.keySize = builder.keySize;
        this.randomizedEncryptionRequired = builder.randomizedEncryptionRequired;
    }

    public String getKeystoreAlias() {
        return alias;
    }

    public int getPurposes() {
        return purposes;
    }

    public String[] getBlockModes() {
        return blockModes == null ? null : blockModes.clone();
    }

    public String[] getEncryptionPaddings() {
        return encryptionPaddings == null ? null : encryptionPaddings.clone();
    }

    public int getKeySize() {
        return keySize;
    }

    public boolean isRandomizedEncryptionRequired() {
        return randomizedEncryptionRequired;
    }

    public static final class Builder {
        private final String alias;
        private final int purposes;
        private String[] blockModes;
        private String[] encryptionPaddings;
        private int keySize = 128;
        private boolean randomizedEncryptionRequired = true;

        public Builder(String keystoreAlias, int purposes) {
            if (keystoreAlias == null || keystoreAlias.isEmpty()) {
                throw new IllegalArgumentException("alias");
            }
            this.alias = keystoreAlias;
            this.purposes = purposes;
        }

        public Builder setBlockModes(String... blockModes) {
            this.blockModes = blockModes == null ? null : blockModes.clone();
            return this;
        }

        public Builder setEncryptionPaddings(String... encryptionPaddings) {
            this.encryptionPaddings = encryptionPaddings == null ? null : encryptionPaddings.clone();
            return this;
        }

        public Builder setKeySize(int keySize) {
            if (keySize < 0) {
                throw new IllegalArgumentException("keySize");
            }
            this.keySize = keySize;
            return this;
        }

        public Builder setRandomizedEncryptionRequired(boolean required) {
            this.randomizedEncryptionRequired = required;
            return this;
        }

        public KeyGenParameterSpec build() {
            return new KeyGenParameterSpec(this);
        }
    }
}
