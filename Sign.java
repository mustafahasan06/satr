import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.List;

/** Signs an APK and checks the result: java -cp apksig.jar Sign.java in.apk out.apk key.p12 password.txt */
@SuppressWarnings("deprecation")
class Sign {
    public static void main(String[] a) throws Exception {
        char[] password = Files.readString(Path.of(a[3])).trim().toCharArray();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(a[2])) { keys.load(in, password); }
        PrivateKey key = (PrivateKey) keys.getKey("satr", password);
        var signer = new ApkSigner.SignerConfig.Builder("satr", key, List.of((X509Certificate) keys.getCertificate("satr"))).build();
        new ApkSigner.Builder(List.of(signer)).setInputApk(new File(a[0])).setOutputApk(new File(a[1])).build().sign();
        var result = new ApkVerifier.Builder(new File(a[1])).build().verify();
        if (!result.isVerified()) throw new IllegalStateException(result.getAllErrors().toString());
        System.out.println("signature ok, v2 " + result.isVerifiedUsingV2Scheme() + ", v3 " + result.isVerifiedUsingV3Scheme());
    }
}
