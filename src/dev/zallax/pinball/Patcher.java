package dev.zallax.pinball;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Puts the two screens in an APK of the game as its maker releases it: our
 * classes and library added, our activity started instead of the game's own,
 * signed with this copy's key. Nothing in the game's own code is changed.
 * Used by the game for its updates, and by build.py on a computer.
 */
public final class Patcher {
    /** What is added, by name: classes.dex, arm64-v8a.so, x86_64.so, key.p8, cert.der,
     *  lineage.bin (that this key follows an older one, so that Android takes it over that; empty if there is none). */
    public interface Parts {
        byte[] get(String name) throws IOException;
    }

    private static final String THEIRS = "dev.zallax.pinball.PinballActivity", OURS = "dev.zallax.pinball.PinballDualview";
    static final String[] PARTS = {"classes.dex", "arm64-v8a.so", "x86_64.so", "key.p8", "cert.der", "lineage.bin"};

    /** only: the one processor it is for, or null for all of the release's. */
    public static void patch(File release, Parts parts, String only, File work, File out) throws Exception {
        try (ZipFile in = new ZipFile(release); ZipOutputStream zip = new ZipOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(work), 1 << 20))) {
            zip.setLevel(6);
            int dex = 1;
            boolean manifest = false;
            List<String> abis = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> all = in.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                String n = e.getName();
                if (n.startsWith("META-INF/") || n.startsWith("assets/dual/") || n.endsWith("/libdual.so") || e.isDirectory()) continue;
                if (n.startsWith("lib/") && only != null && !n.startsWith("lib/" + only + "/")) continue;
                if (n.matches("classes\\d*\\.dex")) dex++;
                if (n.endsWith("/libmain.so")) abis.add(n.split("/")[1]);
                if (n.equals("AndroidManifest.xml")) {
                    byte[] changed;
                    try (InputStream s = in.getInputStream(e)) {
                        changed = ours(all(s));
                    }
                    put(zip, n, changed, e.getMethod() == ZipEntry.STORED);
                    manifest = true;
                    continue;
                }
                ZipEntry to = new ZipEntry(n);
                to.setTime(0);
                to.setMethod(e.getMethod());
                if (e.getMethod() == ZipEntry.STORED) {
                    to.setSize(e.getSize());
                    to.setCompressedSize(e.getSize());
                    to.setCrc(e.getCrc());
                }
                zip.putNextEntry(to);
                try (InputStream s = in.getInputStream(e)) {
                    copy(s, zip);
                }
                zip.closeEntry();
            }
            if (!manifest || abis.isEmpty()) throw new IOException("not the game");
            put(zip, dex == 1 ? "classes.dex" : "classes" + dex + ".dex", parts.get("classes.dex"), false);
            for (String abi : abis) if (abi.equals("arm64-v8a") || abi.equals("x86_64")) put(zip, "lib/" + abi + "/libdual.so", parts.get(abi + ".so"), true);
            for (String p : PARTS) put(zip, "assets/dual/" + p, parts.get(p), false);     // for the update after this one
        }
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(parts.get("key.p8")));
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(parts.get("cert.der")));
        ApkSigner.SignerConfig who = new ApkSigner.SignerConfig.Builder("dual", key, Collections.singletonList(cert)).build();
        ApkSigner.Builder signer = new ApkSigner.Builder(Collections.singletonList(who)).setInputApk(work).setOutputApk(out).setMinSdkVersion(28)
                .setV1SigningEnabled(false).setV2SigningEnabled(false).setV3SigningEnabled(true).setV4SigningEnabled(false)
                .setLibraryPageAlignmentBytes(16384);
        byte[] lineage = parts.get("lineage.bin");
        if (lineage.length > 0) signer.setMinSdkVersionForRotation(28).setSigningCertificateLineage(com.android.apksig.SigningCertificateLineage.readFromDataSource(
                com.android.apksig.util.DataSources.asDataSource(java.nio.ByteBuffer.wrap(lineage))));
        out.delete();
        signer.build().sign();
    }

    /** The manifest with our activity's name, which is as long, in place of the game's. */
    private static byte[] ours(byte[] xml) throws IOException {
        int found = 0;
        for (Charset c : new Charset[] {StandardCharsets.UTF_8, StandardCharsets.UTF_16LE}) {
            byte[] a = THEIRS.getBytes(c), b = OURS.getBytes(c);
            for (int i = 0; i + a.length <= xml.length; i++) {
                int k = 0;
                while (k < a.length && xml[i + k] == a[k]) k++;
                if (k < a.length) continue;
                System.arraycopy(b, 0, xml, i, b.length);
                found++;
            }
        }
        if (found != 1) throw new IOException("the game's activity is named " + found + " times");
        return xml;
    }

    private static void put(ZipOutputStream zip, String name, byte[] data, boolean stored) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(0);
        if (stored) {
            CRC32 crc = new CRC32();
            crc.update(data);
            e.setMethod(ZipEntry.STORED);
            e.setSize(data.length);
            e.setCompressedSize(data.length);
            e.setCrc(crc.getValue());
        }
        zip.putNextEntry(e);
        zip.write(data);
        zip.closeEntry();
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] block = new byte[1 << 17];
        for (int n; (n = in.read(block)) > 0; ) out.write(block, 0, n);
    }

    static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copy(in, o);
        return o.toByteArray();
    }

    static String sha256(File f) throws Exception {
        MessageDigest sum = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] block = new byte[1 << 17];
            for (int n; (n = in.read(block)) > 0; ) sum.update(block, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sum.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    /** build.py: the release's APK, the folder with the parts, the APK to make, and for which processor (all). */
    public static void main(String[] a) throws Exception {
        File work = new File(a[2] + ".tmp");
        patch(new File(a[0]), name -> { try (InputStream in = new FileInputStream(new File(a[1], name))) { return all(in); } }, a.length > 3 ? a[3] : null, work, new File(a[2]));
        work.delete();
    }

    private Patcher() {
    }
}
