import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.File;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Local APK signing and verification. Arguments contain APK paths only. */
public final class Sign {
    private Sign() { }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("Set " + name + ".");
        return value;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: Sign input.apk output.apk");
        File file = new File(required("WPT_KEYSTORE"));
        String alias = required("WPT_KEY_ALIAS");
        char[] storePassword = required("WPT_STORE_PASSWORD").toCharArray();
        String optional = System.getenv("WPT_KEY_PASSWORD");
        char[] keyPassword = (optional == null || optional.isEmpty()) ? storePassword : optional.toCharArray();
        ApkSigner.SignerConfig signerConfig;
        try {
            KeyStore store = KeyStore.getInstance(file, storePassword); // Detect JKS / PKCS12.
            Key key = store.getKey(alias, keyPassword);
            Certificate[] chain = store.getCertificateChain(alias);
            if (!(key instanceof PrivateKey) || chain == null || chain.length == 0) {
                throw new IllegalStateException("No signing key and certificate chain for selected alias.");
            }
            List<X509Certificate> certificates = new ArrayList<>();
            for (Certificate cert : chain) certificates.add((X509Certificate) cert);
            signerConfig = new ApkSigner.SignerConfig.Builder("APP", (PrivateKey) key, certificates).build();
        } finally {
            Arrays.fill(storePassword, '\0');
            Arrays.fill(keyPassword, '\0');
        }
        File output = new File(args[1]);
        new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setInputApk(new File(args[0]))
                .setOutputApk(output)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setV4SigningEnabled(false)
                .build()
                .sign();
        ApkVerifier.Result result = new ApkVerifier.Builder(output).build().verify();
        if (!result.isVerified()) throw new IllegalStateException("APK signature verification failed: " + result.getErrors());
        System.out.println("Signature verified: v1=" + result.isVerifiedUsingV1Scheme()
                + " v2=" + result.isVerifiedUsingV2Scheme() + " v3=" + result.isVerifiedUsingV3Scheme());
    }
}
