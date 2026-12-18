import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;

/**
 * 使用 apksig 对 APK 进行 V1 + V2 + V3 签名，并可校验签名。
 * 仅用于本项目的离线构建脚本 tools/build_apk.mjs。
 *
 * 用法：
 *   sign   <in.apk> <out.apk> <keystore> <storePass> <alias> <keyPass>
 *   verify <apk>
 */
public class ApkSignTool {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("usage: ApkSignTool sign|verify ...");
            System.exit(2);
        }
        if ("sign".equals(args[0])) {
            if (args.length < 7) {
                System.err.println("usage: sign <in> <out> <keystore> <storePass> <alias> <keyPass>");
                System.exit(2);
            }
            sign(args[1], args[2], args[3], args[4], args[5], args[6]);
        } else if ("verify".equals(args[0])) {
            verify(args[1]);
        } else {
            System.err.println("unknown command: " + args[0]);
            System.exit(2);
        }
    }

    private static void sign(String in, String out, String keystorePath, String storePass,
                             String alias, String keyPass) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(keystorePath)) {
            ks.load(fis, storePass.toCharArray());
        }
        PrivateKey key = (PrivateKey) ks.getKey(alias, keyPass.toCharArray());
        X509Certificate cert = (X509Certificate) ks.getCertificate(alias);
        if (key == null || cert == null) {
            throw new IllegalStateException("keystore 中没有找到别名: " + alias);
        }

        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder(
                "HIKARI", key, Collections.singletonList(cert)).build();
        List<ApkSigner.SignerConfig> signers = Collections.singletonList(signer);

        ApkSigner apkSigner = new ApkSigner.Builder(signers)
                .setInputApk(new File(in))
                .setOutputApk(new File(out))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setMinSdkVersion(26)
                .build();
        apkSigner.sign();
        System.out.println("[sign] 已签名: " + out);
    }

    private static void verify(String apk) throws Exception {
        ApkVerifier verifier = new ApkVerifier.Builder(new File(apk)).build();
        ApkVerifier.Result result = verifier.verify();
        System.out.println("[verify] verified=" + result.isVerified());
        System.out.println("[verify] v1=" + result.isVerifiedUsingV1Scheme()
                + " v2=" + result.isVerifiedUsingV2Scheme()
                + " v3=" + result.isVerifiedUsingV3Scheme());
        for (X509Certificate cert : result.getSignerCertificates()) {
            System.out.println("[verify] signer=" + cert.getSubjectDN());
        }
        if (!result.isVerified()) {
            for (Object issue : result.getAllErrors()) {
                System.err.println("[verify] error: " + issue);
            }
            System.exit(1);
        }
    }
}
