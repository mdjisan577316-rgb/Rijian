package cn.rijian.daily;

import java.io.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

final class ReleaseChecks {
    static void bytes(File file, long size, String expected) throws Exception {
        if (size < 1 || file.length() != size)
            throw new IOException("size");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder();
        for (byte b : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", b));
        if (!result.toString().equals(expected))
            throw new IOException("digest");
    }
    static void identity(String name, String installedName, long code, long installedCode, long expectedCode,
            String version, String expectedVersion, byte[] signer, byte[] installedSigner)
            throws IOException {
        if (!installedName.equals(name) || code <= installedCode || code != expectedCode
                || !expectedVersion.equals(version) || signer == null || installedSigner == null
                || !Arrays.equals(signer, installedSigner))
            throw new IOException("identity");
    }
}
