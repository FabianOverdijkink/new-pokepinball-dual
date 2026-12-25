import java.io.InputStream;
import java.nio.file.*;
import java.security.KeyStore;

/** The key and certificate in a keystore as the two files that Patcher reads: MakeKey keystore password folder */
public class MakeKey {
    public static void main(String[] a) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(a[0]))) {
            store.load(in, a[1].toCharArray());
        }
        Files.write(Path.of(a[2], "key.p8"), store.getKey("dual", a[1].toCharArray()).getEncoded());
        Files.write(Path.of(a[2], "cert.der"), store.getCertificate("dual").getEncoded());
    }
}
