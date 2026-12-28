package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Feed keys in the store, each encrypted with AES-256-GCM under the {@link MasterKey}, with a fresh random nonce
 * per write. The feed's own record key is bound in as associated data, so a sealed key copied to another feed's
 * place does not open. Each value also carries a fingerprint of the master key, so a store opened with the wrong
 * one says so instead of reporting damage.
 *
 * <pre>
 * version u8 (1), master key fingerprint (8 bytes), nonce (12 bytes), ciphertext and 16-byte tag
 * </pre>
 */
public final class SealedFeedKeys implements FeedKeys {

    private static final byte VERSION = 1;
    private static final int FINGERPRINT = 8;
    private static final int NONCE = 12;
    private static final int TAG_BITS = 128;

    private final Sediment engine;
    private final MasterKey master;
    private final SecureRandom random = new SecureRandom();

    public SealedFeedKeys(Sediment engine, MasterKey master) {
        this.engine = engine;
        this.master = master;
    }

    @Override
    public Optional<Secret> get(String feedId) throws IOException {
        byte[] value = engine.get(Keys.feedKey(feedId));
        if (value == null) {
            return Optional.empty();
        }
        if (value.length < 1 + FINGERPRINT + NONCE + TAG_BITS / 8 || value[0] != VERSION) {
            throw new IOException("the stored key of feed " + feedId + " is in a form this version cannot read");
        }
        byte[] fingerprint = Arrays.copyOfRange(value, 1, 1 + FINGERPRINT);
        if (!MessageDigest.isEqual(fingerprint, master.fingerprint())) {
            throw new IOException("the feed keys in this store were sealed with another master key; start the "
                    + "server with the " + MasterKey.VARIABLE + " they were sealed with");
        }
        byte[] plain = null;
        try {
            Cipher cipher = cipher(Cipher.DECRYPT_MODE, feedId, Arrays.copyOfRange(value, 1 + FINGERPRINT,
                    1 + FINGERPRINT + NONCE));
            plain = cipher.doFinal(value, 1 + FINGERPRINT + NONCE, value.length - 1 - FINGERPRINT - NONCE);
            return Optional.of(Secret.of(new String(plain, StandardCharsets.UTF_8)));
        } catch (AEADBadTagException e) {
            throw new IOException("the stored key of feed " + feedId + " was changed or damaged; edit the feed to "
                    + "give its key again");
        } catch (GeneralSecurityException e) {
            throw new IOException("the stored key of feed " + feedId + " cannot be opened", e);
        } finally {
            if (plain != null) {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    @Override
    public void put(String feedId, Secret key) throws IOException {
        byte[] nonce = new byte[NONCE];
        random.nextBytes(nonce);
        byte[] plain = key.reveal().getBytes(StandardCharsets.UTF_8);
        try {
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, feedId, nonce).doFinal(plain);
            engine.put(Keys.feedKey(feedId), ByteBuffer.allocate(1 + FINGERPRINT + NONCE + sealed.length)
                    .put(VERSION).put(master.fingerprint()).put(nonce).put(sealed).array());
            engine.sync();
        } catch (GeneralSecurityException e) {
            throw new IOException("the key of feed " + feedId + " could not be sealed", e);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    @Override
    public void remove(String feedId) throws IOException {
        engine.delete(Keys.feedKey(feedId));
        engine.sync();
    }

    private Cipher cipher(int mode, String feedId, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, master.aes(), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(Keys.feedKey(feedId));
        return cipher;
    }
}
