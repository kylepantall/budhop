package io.github.kylepantall.budhop.adb;

import android.content.Context;
import android.os.Build;
import android.sun.security.x509.AlgorithmId;
import android.sun.security.x509.CertificateAlgorithmId;
import android.sun.security.x509.CertificateExtensions;
import android.sun.security.x509.CertificateIssuerName;
import android.sun.security.x509.CertificateSerialNumber;
import android.sun.security.x509.CertificateSubjectName;
import android.sun.security.x509.CertificateValidity;
import android.sun.security.x509.CertificateVersion;
import android.sun.security.x509.CertificateX509Key;
import android.sun.security.x509.KeyIdentifier;
import android.sun.security.x509.PrivateKeyUsageExtension;
import android.sun.security.x509.SubjectKeyIdentifierExtension;
import android.sun.security.x509.X500Name;
import android.sun.security.x509.X509CertImpl;
import android.sun.security.x509.X509CertInfo;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.android.AdbMdns;

/**
 * BudHop's own connection to this phone's adb service, over Wireless
 * debugging. It is how the app starts its helper without a cable.
 *
 * The phone trusts the key made here once the user has paired with it. The
 * key stays in the app's private storage.
 */
public final class AdbLink extends AbsAdbConnectionManager {

    /** The adb service of this same phone; nothing leaves the device. */
    public static final String HOST = "127.0.0.1";

    private static final String KEY_FILE = "adb/identity.key";
    private static final String CERTIFICATE_FILE = "adb/identity.cert";
    private static final String SIGNATURE = "SHA512withRSA";
    private static final long VALID_FOR_MS = TimeUnit.DAYS.toMillis(365L * 30);

    private static AdbLink instance;

    private final PrivateKey privateKey;
    private final Certificate certificate;

    public static synchronized AdbLink get(Context context) throws Exception {
        if (instance == null) {
            instance = new AdbLink(context.getApplicationContext());
        }
        return instance;
    }

    private AdbLink(Context context) throws Exception {
        setApi(Build.VERSION.SDK_INT);
        setHostAddress(HOST);
        setTimeout(10, TimeUnit.SECONDS);

        File keyFile = new File(context.getFilesDir(), KEY_FILE);
        File certificateFile = new File(context.getFilesDir(), CERTIFICATE_FILE);
        if (keyFile.exists() && certificateFile.exists()) {
            privateKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
            certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(certificateFile.toPath())));
            return;
        }

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, new SecureRandom());
        KeyPair pair = generator.generateKeyPair();
        privateKey = pair.getPrivate();
        certificate = selfSigned(pair.getPublic(), privateKey);

        File directory = keyFile.getParentFile();
        if (directory != null && !directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("cannot create key directory");
        }
        Files.write(keyFile.toPath(), privateKey.getEncoded());
        Files.write(certificateFile.toPath(), certificate.getEncoded());
    }

    private static Certificate selfSigned(PublicKey publicKey, PrivateKey privateKey) throws Exception {
        X500Name name = new X500Name("CN=BudHop");
        Date notBefore = new Date();
        Date notAfter = new Date(notBefore.getTime() + VALID_FOR_MS);

        CertificateExtensions extensions = new CertificateExtensions();
        extensions.set("SubjectKeyIdentifier",
                new SubjectKeyIdentifierExtension(new KeyIdentifier(publicKey).getIdentifier()));
        extensions.set("PrivateKeyUsage", new PrivateKeyUsageExtension(notBefore, notAfter));

        X509CertInfo info = new X509CertInfo();
        info.set("version", new CertificateVersion(2));
        info.set("serialNumber", new CertificateSerialNumber(new SecureRandom().nextInt() & Integer.MAX_VALUE));
        info.set("algorithmID", new CertificateAlgorithmId(AlgorithmId.get(SIGNATURE)));
        info.set("subject", new CertificateSubjectName(name));
        info.set("key", new CertificateX509Key(publicKey));
        info.set("validity", new CertificateValidity(notBefore, notAfter));
        info.set("issuer", new CertificateIssuerName(name));
        info.set("extensions", extensions);

        X509CertImpl signed = new X509CertImpl(info);
        signed.sign(privateKey, SIGNATURE);
        return signed;
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return privateKey;
    }

    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @Override
    protected String getDeviceName() {
        return "BudHop";
    }

    /**
     * Waits for this phone to advertise one of its Wireless debugging
     * services and returns its port, or -1 if none appears in time.
     *
     * Any app on the phone can advertise such a service, so the port is a
     * hint and no more: whoever uses it must check what answers there.
     */
    public static int findPort(Context context, String serviceType, long timeoutMs) throws InterruptedException {
        AtomicInteger found = new AtomicInteger(-1);
        CountDownLatch done = new CountDownLatch(1);
        AdbMdns discovery = new AdbMdns(context, serviceType, (host, port) -> {
            if (port > 0) {
                found.set(port);
                done.countDown();
            }
        });
        discovery.start();
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            discovery.stop();
        }
        return found.get();
    }
}
