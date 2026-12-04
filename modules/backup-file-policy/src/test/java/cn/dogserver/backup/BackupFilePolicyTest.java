package cn.dogserver.backup;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;

/**
 * Differential regression for the recovered BackupFilePolicy class.
 *
 * <p>Loads the original rc14 class from the untouched baseline JAR and the
 * recovered/compiled class from the Gradle output directory through two
 * isolated URLClassLoaders (parent = platform loader), then compares the
 * result of every case. Inputs run twice: once with the default locale set
 * to ROOT and once with tr-TR, so any accidental use of the default locale
 * in the old or new implementation would show up as a mismatch.
 *
 * <p>The fixed case count is 10,017 per locale (17 explicit + 10,000 seeded
 * random), i.e. 20,034 recorded old/new comparisons in total.
 */
public final class BackupFilePolicyTest {

    private static final String CLASS_NAME = "cn.dogserver.backup.BackupFilePolicy";
    private static final String EXPECTED_OLD_CLASS_SHA256 =
            "b8300201718e6b044acfccd8f7f27b89a5e79a7c42d33cb6a7c37e717058797a";

    private static final List<String> EXPLICIT = Arrays.asList(
            null, "", "level.dat", "session.lock.backup", "LOCK",
            "session.lock/child", "notes.locked",
            "session.lock", "SESSION.LOCK", "x.lck", "X.LCK", "x.lock",
            "x.LOCK", ".lock", ".lck",
            // Turkish dotted/dotless I boundary spellings: with a tr default
            // locale "İ".toLowerCase() is "i" and "I".toLowerCase() is "ı".
            "\u0130.LCK", "\u0131.lock");

    private static final int RANDOM_CASES = 10_000;
    private static final int CASES_PER_LOCALE = EXPLICIT.size() + RANDOM_CASES;
    private static final int EXPECTED_TOTAL = CASES_PER_LOCALE * 2;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: <rc14.jar> <recovered-classes-dir>");
        }
        URL oldUrl = new java.io.File(args[0]).toURI().toURL();
        URL newUrl = new java.io.File(args[1]).toURI().toURL();
        if (!new java.io.File(args[0]).isFile() || !new java.io.File(args[1]).isDirectory()) {
            throw new AssertionError("missing old jar or new classes dir: " + args[0] + " / " + args[1]);
        }

        try (URLClassLoader oldLoader = new URLClassLoader(new URL[]{oldUrl},
                ClassLoader.getPlatformClassLoader());
             URLClassLoader newLoader = new URLClassLoader(new URL[]{newUrl},
                     ClassLoader.getPlatformClassLoader())) {

            String oldHash = classSha256(oldLoader, CLASS_NAME);
            if (!EXPECTED_OLD_CLASS_SHA256.equals(oldHash)) {
                throw new AssertionError("rc14 class hash drift: " + oldHash);
            }

            Class<?> oldClass = Class.forName(CLASS_NAME, false, oldLoader);
            Class<?> newClass = Class.forName(CLASS_NAME, false, newLoader);
            if (oldClass.getClassLoader() == newClass.getClassLoader()) {
                throw new AssertionError("old and new classes were not isolated");
            }
            assertSignatureEqual(oldClass, newClass);

            var oldMethod = oldClass.getDeclaredMethod("isRuntimeOnly", String.class);
            var newMethod = newClass.getDeclaredMethod("isRuntimeOnly", String.class);
            oldMethod.setAccessible(true);
            newMethod.setAccessible(true);

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int total = 0;

            for (Locale locale : List.of(Locale.ROOT, Locale.forLanguageTag("tr-TR"))) {
                Locale.setDefault(locale);
                for (String input : EXPLICIT) {
                    compare(oldMethod, newMethod, input, locale, digest);
                    total++;
                }
                Random random = new Random(47);
                for (int i = 0; i < RANDOM_CASES; i++) {
                    String s = Long.toHexString(random.nextLong())
                            + List.of(".dat", ".LOCK", ".lCk", ".lock.bak", "").get(i % 5);
                    compare(oldMethod, newMethod, s, locale, digest);
                    total++;
                }
            }

            Locale.setDefault(Locale.ROOT);
            if (total != EXPECTED_TOTAL) {
                throw new AssertionError("case count mismatch: " + total + " != " + EXPECTED_TOTAL);
            }
            System.out.println("BACKUP_FILE_POLICY_PASS"
                    + " checks=" + total
                    + " per_locale=" + CASES_PER_LOCALE
                    + " locales=ROOT,tr-TR"
                    + " old_class_sha256=" + oldHash
                    + " digest=" + HexFormat.of().formatHex(digest.digest()));
        }
    }

    private static void compare(java.lang.reflect.Method oldMethod, java.lang.reflect.Method newMethod,
                               String input, Locale locale, MessageDigest digest) throws Exception {
        Object oldResult = oldMethod.invoke(null, input);
        Object newResult = newMethod.invoke(null, input);
        if (!Objects.equals(oldResult, newResult)) {
            throw new AssertionError("mismatch locale=" + locale.toLanguageTag()
                    + " input=" + printable(input)
                    + " old=" + oldResult + " new=" + newResult);
        }
        digest.update(locale.toLanguageTag().getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(printable(input).getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update((byte) (Boolean.TRUE.equals(oldResult) ? 1 : 0));
        digest.update((byte) (Boolean.TRUE.equals(newResult) ? 1 : 0));
    }

    private static String printable(String value) {
        return value == null ? "<null>" : value;
    }

    private static void assertSignatureEqual(Class<?> oldClass, Class<?> newClass) {
        var oldMethods = new ArrayList<String>();
        for (var m : oldClass.getDeclaredMethods()) {
            oldMethods.add(m.getName() + Arrays.toString(m.getParameterTypes())
                    + "->" + m.getReturnType().getName());
        }
        var newMethods = new ArrayList<String>();
        for (var m : newClass.getDeclaredMethods()) {
            newMethods.add(m.getName() + Arrays.toString(m.getParameterTypes())
                    + "->" + m.getReturnType().getName());
        }
        oldMethods.sort(String::compareTo);
        newMethods.sort(String::compareTo);
        if (!oldMethods.equals(newMethods)) {
            throw new AssertionError("method signature drift: old=" + oldMethods + " new=" + newMethods);
        }
        if (oldClass.getDeclaredConstructors().length != newClass.getDeclaredConstructors().length) {
            throw new AssertionError("constructor drift");
        }
    }

    private static String classSha256(ClassLoader loader, String className) throws Exception {
        String resource = className.replace('.', '/') + ".class";
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new AssertionError("missing class resource: " + resource);
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
        }
    }
}