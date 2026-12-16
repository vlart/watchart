import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.MGF1ParameterSpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

// Runs once under run-as dev.watchart.tv. No Android component or listening socket.
public final class ReceiveKey {
    public static void main(String[] args) {
        try {
            boolean test = args.length == 1 && "check".equals(args[0]);
            if (!test && (args.length != 1 || !"save".equals(args[0]))) return;

            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(3072);
            KeyPair pair = gen.generateKeyPair();
            System.out.println("PUBLIC " + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
            System.out.flush();
            String line = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII)).readLine();
            if (line == null || line.length() != 512) return;
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            cipher.init(Cipher.DECRYPT_MODE, pair.getPrivate(), new OAEPParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
            String key = new String(cipher.doFinal(Base64.getDecoder().decode(line)), StandardCharsets.US_ASCII);
            if (!key.matches("[!-~]{1,256}")) return;
            if (test) {
                if ("Watchart-test-&<>".equals(key)) System.out.println("CHECKED");
                return;
            }
            File dir = new File("shared_prefs");
            if (!dir.isDirectory() && !dir.mkdir()) return;
            File target = new File(dir, "catalog.xml");
            if (target.exists() || new File(dir, "catalog.xml.bak").exists()) {
                System.out.println("EXISTS");
                return;
            }
            String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<map><string name=\"key\">"
                    + key.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                    + "</string></map>\n";
            File temp = File.createTempFile(".watchart-", ".tmp", dir);
            try {
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(xml.getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
                if (temp.renameTo(target)) System.out.println("SAVED");
            } finally {
                temp.delete();
            }
        } catch (Exception ignored) {
            System.out.println("FAILED");
        }
    }
}
