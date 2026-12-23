package com.watermelon0117.aicraft.client;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/** The gateway owns the private key. Minecraft forwards a sealed update only. */
final class ProviderEnvelope {
    private ProviderEnvelope() {}

    static String seal(String publicKey, String challenge, String json) throws GeneralSecurityException {
        var key = KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)));
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        var secret = generator.generateKey();
        var rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
        rsa.init(Cipher.ENCRYPT_MODE, key, new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        byte[] wrapped = rsa.doFinal(secret.getEncoded());
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        var aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, secret, new GCMParameterSpec(128, iv));
        aes.updateAAD(challenge.getBytes(StandardCharsets.US_ASCII));
        byte[] data = aes.doFinal(json.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(wrapped.length + iv.length + data.length)
                .put(wrapped).put(iv).put(data).array());
    }
}
