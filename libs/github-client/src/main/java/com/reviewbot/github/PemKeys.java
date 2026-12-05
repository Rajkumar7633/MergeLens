package com.reviewbot.github;

import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.openssl.PEMKeyPair;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PrivateKey;

public final class PemKeys {
    private PemKeys() {
    }

    public static PrivateKey read(Path path) {
        try {
            return read(Files.readString(path));
        } catch (IOException ex) {
            throw new IllegalStateException("Could not read private key at " + path, ex);
        }
    }

    public static PrivateKey read(String pem) {
        try (PEMParser parser = new PEMParser(new StringReader(pem))) {
            Object object = parser.readObject();
            JcaPEMKeyConverter converter = new JcaPEMKeyConverter();
            if (object instanceof PEMKeyPair pair) {
                return converter.getPrivateKey(pair.getPrivateKeyInfo());
            }
            if (object instanceof PrivateKeyInfo info) {
                return converter.getPrivateKey(info);
            }
            throw new IllegalArgumentException("Unsupported PEM object: " + (object == null ? "empty" : object.getClass().getName()));
        } catch (IOException ex) {
            throw new IllegalArgumentException("Could not parse PEM private key", ex);
        }
    }
}
