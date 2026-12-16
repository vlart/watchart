import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

public final class SendKey {
    static final String APP = "dev.watchart.tv";
    static final String ADB = ".tools/sdk/platform-tools/adb";
    private final String tv;
    private final Set<String> apks;

    SendKey() throws IOException {
        Properties local = new Properties();
        Path file = Path.of(".env");
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file)) { local.load(reader); }
        }
        tv = setting(local, "WATCHART_TV");
        String hashes = setting(local, "WATCHART_APK_SHA256");
        apks = new HashSet<>(Arrays.asList(hashes.split("\\s*,\\s*", -1)));
        if (!tv.matches("[a-zA-Z0-9][a-zA-Z0-9.-]*:[0-9]{1,5}") ||
                apks.stream().anyMatch(hash -> !hash.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("Проверьте WATCHART_TV и WATCHART_APK_SHA256 в .env");
        }
    }

    private static String setting(Properties local, String name) {
        return System.getenv().getOrDefault(name, local.getProperty(name, "")).strip();
    }

    Process shell(String command) throws IOException {
        return new ProcessBuilder(ADB, "-s", tv, "shell", "-T", "-e", "none", command)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    String run(String command, byte[] bytes) throws Exception {
        Process process = shell(command);
        try {
            try (OutputStream out = process.getOutputStream()) { out.write(bytes); }
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) throw new IOException();
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        } finally { process.destroy(); }
    }

    String run(String command) throws Exception { return run(command, new byte[0]); }

    String dialog() throws Exception {
        // Capture the hidden answer in memory. Never include it in argv, env or console output.
        Process p = new ProcessBuilder("/usr/bin/osascript", "-e", """
            tell current application to activate
            set reply to display dialog "Вставьте API-ключ ПоискКино для Watchart на TCL (%s). Приложение перезапустится. Используйте только доверенную домашнюю сеть." default answer "" with hidden answer buttons {"Отмена", "Передать на TCL"} default button "Передать на TCL" cancel button "Отмена" with title "Watchart · Настройка поиска"
            return text returned of reply
            """.formatted(tv)).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] answer = p.getInputStream().readNBytes(4096);
        if (p.waitFor() != 0) return null;
        return new String(answer, StandardCharsets.UTF_8).strip();
    }

    String transfer(String jar, String mode, String key) throws Exception {
        String name = "cache/wa-" + UUID.randomUUID() + ".jar";
        String prefix = "run-as " + APP + " sh -c 'umask 077; ";
        try {
            run(prefix + "cat > " + name + " && chmod 400 " + name + "'", Files.readAllBytes(Path.of(jar)));
            String command = prefix + "CLASSPATH=$PWD/" + name + " app_process /system/bin ReceiveKey " + mode + "'";
            Process proc = shell(command);
            var timeout = new Timer(true);
            timeout.schedule(new TimerTask() { public void run() { proc.destroy(); } }, 35000);
            try (var reader = proc.inputReader(StandardCharsets.US_ASCII)) {
                String hello = reader.readLine();
                if (hello == null || !hello.startsWith("PUBLIC ")) return "NO_HANDSHAKE";
                var spec = new X509EncodedKeySpec(Base64.getDecoder().decode(hello.substring(7)));
                var publicKey = KeyFactory.getInstance("RSA").generatePublic(spec);
                var cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
                cipher.init(Cipher.ENCRYPT_MODE, publicKey, new OAEPParameterSpec(
                        "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
                byte[] payload = cipher.doFinal(key.getBytes(StandardCharsets.US_ASCII));
                try (var out = proc.getOutputStream()) {
                    out.write(Base64.getEncoder().encode(payload));
                    out.write(10);
                }
                return reader.readLine();
            } finally {
                timeout.cancel();
                proc.destroy();
            }
        } finally { run(prefix + "rm -f " + name + "'"); }
    }

    void send(String[] args) throws Exception {
        boolean test = args[1].equals("check");
        if (!test && !args[1].equals("save")) return;
        if (!run("getprop ro.product.manufacturer").equals("TCL") ||
            !apks.contains(run("sha256sum \"$(pm path " + APP + " | sed -n 's/^package://p')\"").split(" ", 2)[0])) {
            System.out.println("Телевизор или версия приложения не совпадают. Отправка отменена.");
            return;
        }
        if (!test && !run("run-as " + APP + " sh -c 'if [ -e shared_prefs/catalog.xml ] || [ -e shared_prefs/catalog.xml.bak ]; then echo present; fi'").isEmpty()) {
            System.out.println("У Watchart уже есть настройки. Перезапись отменена.");
            return;
        }
        String key = test ? "Watchart-test-&<>" : dialog();
        if (key == null) { System.out.println("Окно закрыто. Ключ не отправлен."); return; }
        if (!key.matches("[!-~]{1,256}")) {
            System.out.println("Проверьте, что вставили только ключ, без пробелов.");
            return;
        }
        if (!test) run("am force-stop " + APP);
        String result;
        try { result = transfer(args[0], args[1], key); }
        finally {
            if (!test) run("am start -W -n " + APP + "/.MainActivity");
        }
        if (test && "CHECKED".equals(result)) System.out.println("Тест шифрования прошёл. Настройки не изменены.");
        else if (!test && "SAVED".equals(result)) System.out.println("Ключ сохранён в Watchart. Попробуйте поиск на TCL.");
        else System.out.println("Не удалось подтвердить сохранение. " + ("NO_HANDSHAKE".equals(result) ? "Нет ответа от приёмника." : "Проверьте соединение."));
    }

    public static void main(String[] args) {
        try { new SendKey().send(args); }
        catch (IllegalArgumentException invalid) {
            System.out.println("Проверьте WATCHART_TV и WATCHART_APK_SHA256 в .env");
            System.exit(1);
        }
        catch (Exception ignored) { System.out.println("Ошибка подключения. Проверьте ADB и состояние Watchart на TCL."); System.exit(1); }
    }
}
