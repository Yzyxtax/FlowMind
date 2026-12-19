package com.flowmind.ai;

import com.flowmind.common.Result.Failure;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ModelSecrets {
    private final String master;
    private final SecureRandom random = new SecureRandom();

    public ModelSecrets(@Value("${FLOWMIND_MODEL_MASTER_KEY:}") String master) {
        this.master = master;
    }

    private Cipher cipher(int mode, byte[] nonce, long id, String url) throws GeneralSecurityException {
        byte[] key = Base64.getDecoder().decode(master);
        if (key.length != 32) throw new IllegalArgumentException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("v1:" + id + ":" + url).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    String encrypt(long id, String url, String secret) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            byte[] body = cipher(Cipher.ENCRYPT_MODE, nonce, id, url).doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + body.length).put(nonce).put(body).array());
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new Failure(50301, "请配置 32 字节 Base64 主密钥 FLOWMIND_MODEL_MASTER_KEY");
        }
    }

    String decrypt(long id, String url, String encoded) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(encoded));
            byte[] nonce = new byte[12];
            buffer.get(nonce);
            byte[] body = new byte[buffer.remaining()];
            buffer.get(body);
            return new String(cipher(Cipher.DECRYPT_MODE, nonce, id, url).doFinal(body), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | RuntimeException ex) {
            throw new Failure(50301, "模型密钥无法解密，请核对主密钥");
        }
    }
}
