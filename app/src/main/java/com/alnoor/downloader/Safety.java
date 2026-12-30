package com.alnoor.downloader;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URL;
import java.security.KeyStore;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Checks on addresses, file names and file contents, and storage for session cookies. GPL-3.0. */
final class Safety {
    private static final String KEY = "alnoor.session";
    private static final String MARK = "enc1:";

    /** Only web addresses with a host: never file:, content: or javascript:. */
    static boolean webAddress(String address) {
        if (address == null || address.length() > 8000) return false;
        for (int i = 0; i < address.length(); i++) {
            if (address.charAt(i) <= ' ') return false;
        }
        try {
            URL url = new URL(address);
            String scheme = url.getProtocol().toLowerCase(Locale.US);
            return (scheme.equals("http") || scheme.equals("https")) && url.getHost().length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** True for this phone itself or a machine on the home network. */
    static boolean local(String host) {
        try {
            InetAddress a = InetAddress.getByName(host);
            byte[] b = a.getAddress();
            return a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                    || b.length == 16 && (b[0] & 0xfe) == 0xfc;
        } catch (Exception e) {
            return false;       // unknown: the connection itself will fail
        }
    }

    /** A website must not be able to send a download on into the home network. */
    static boolean redirectAllowed(String from, String to) {
        if (!webAddress(to)) return false;
        try {
            String before = new URL(from).getHost(), after = new URL(to).getHost();
            return before.equalsIgnoreCase(after) || !local(after) || local(before);
        } catch (Exception e) {
            return false;
        }
    }

    /** A file name without folders, control characters or a leading dot. */
    static String fileName(String name) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\u202A-\\u202E\\u2066-\\u2069]", "_").trim();
        while (clean.startsWith(".")) clean = clean.substring(1);
        if (clean.length() > 90) clean = clean.substring(0, 90);
        return clean.length() == 0 ? "video" : clean;
    }

    /** Only these are saved to the phone. */
    static boolean mediaExtension(String extension) {
        return extension.matches("\\.(mp4|m4v|webm|mkv|mov|flv|ts|3gp|mp3|m4a|aac|ogg|opus|wav)");
    }

    /** Catches a web page, app or program that a server handed out under a video's name. */
    static boolean looksLikeMedia(File file) throws IOException {
        byte[] b = new byte[64];
        FileInputStream in = new FileInputStream(file);
        int n;
        try {
            n = in.read(b);
        } finally {
            in.close();
        }
        if (n <= 0) return false;
        String head = new String(b, 0, n, "ISO-8859-1");
        if (head.startsWith("\u00ef\u00bb\u00bf")) head = head.substring(3);
        String text = head.trim().toLowerCase(Locale.US);
        return !(text.startsWith("<!doctype") || text.startsWith("<html") || text.startsWith("<?xml")
                || text.startsWith("{\"") || head.startsWith("PK\u0003\u0004") || head.startsWith("\u007fELF")
                || head.startsWith("%PDF") || head.startsWith("MZ") || head.startsWith("dex\n")
                || head.startsWith("#!") || head.startsWith("#EXTM3U"));
    }

    // ------------------------------------------------------------------ session cookies

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(KEY, null);
        if (key != null) return key;
        KeyGenerator maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        maker.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return maker.generateKey();
    }

    /** Encrypted with a key that never leaves the phone's key store; empty if that is not possible. */
    static synchronized String seal(String plain) {
        if (plain.length() == 0) return "";
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            return MARK + Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(c.doFinal(plain.getBytes("UTF-8")), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";          // better to lose a cookie than to write it in the clear
        }
    }

    static synchronized String open(String stored) {
        if (!stored.startsWith(MARK)) return stored;        // saved by an older version
        try {
            String[] part = stored.substring(MARK.length()).split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(part[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(part[1], Base64.NO_WRAP)), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Cookies for yt-dlp as a cookie file limited to the site they came from. As a plain header they
     * would go to every server the download touches, and show in the process list.
     */
    static File cookieFile(File file, String address, String cookie) throws IOException {
        String host;
        try {
            host = new URL(address).getHost().toLowerCase(Locale.US);
        } catch (Exception e) {
            return null;
        }
        StringBuilder text = new StringBuilder("# Netscape HTTP Cookie File\n");
        String domain = host.replaceFirst("^(www|m)\\.", "");
        boolean numbers = domain.matches("[0-9.]+") || domain.indexOf(':') >= 0;
        for (String pair : cookie.split(";")) {
            int at = pair.indexOf('=');
            if (at <= 0 || pair.indexOf('\n') >= 0 || pair.indexOf('\t') >= 0) continue;
            text.append(numbers ? domain : "." + domain).append('\t').append(numbers ? "FALSE" : "TRUE")
                    .append("\t/\tFALSE\t2147483647\t").append(pair.substring(0, at).trim()).append('\t')
                    .append(pair.substring(at + 1).trim()).append('\n');
        }
        file.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(text.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
        return file;
    }
}
