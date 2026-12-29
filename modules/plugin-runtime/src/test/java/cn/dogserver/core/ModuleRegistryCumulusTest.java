package cn.dogserver.core;

import java.util.ArrayList;
import java.util.List;

/** Runs with the local API dependencies on the test runtime classpath. */
public final class ModuleRegistryCumulusTest {
    private static final String CUSTOM_RESPONSE = "org.geysermc.cumulus.response.CustomFormResponse";

    public static void main(String[] args) {
        var available = new View(null);
        ModuleRegistry.requireCumulus(available);
        check(available.asked.stream().anyMatch(name -> name.endsWith(".SimpleForm")), "Core loader sees simple forms");
        check(available.asked.contains(CUSTOM_RESPONSE), "checks API shape beyond one marker class");

        verifyAbsent(new ClassNotFoundException(CUSTOM_RESPONSE));
        verifyAbsent(new UnsupportedClassVersionError("fixture ABI too new"));

        var blocked = new SecurityException("fixture class access refused");
        try {
            ModuleRegistry.requireCumulus(new View(blocked));
            throw new AssertionError("unrelated runtime failure hidden");
        } catch (SecurityException e) {
            check(e == blocked, "unrelated class loader failure survives");
        }

        // A new visibility check is performed when a deferred module is retried.
        ModuleRegistry.requireCumulus(new View(null));
        System.out.println("CUMULUS_ABI_VISIBLE MISSING_CLASS LINKAGE_ERROR UNRELATED_FAILURE RETRY OK");
    }

    private static void verifyAbsent(Throwable failure) {
        try {
            ModuleRegistry.requireCumulus(new View(failure));
            throw new AssertionError("missing ABI accepted");
        } catch (IllegalStateException e) {
            check(e.getCause() == failure && e.getMessage().contains(CUSTOM_RESPONSE), "actual ABI failure and type identified");
        }
    }

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }

    private static final class View extends ClassLoader {
        final List<String> asked = new ArrayList<>();
        final Throwable failure;

        View(Throwable failure) {
            super(ModuleRegistryCumulusTest.class.getClassLoader());
            this.failure = failure;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            asked.add(name);
            if (CUSTOM_RESPONSE.equals(name)) {
                if (failure instanceof ClassNotFoundException missing) throw missing;
                if (failure instanceof LinkageError broken) throw broken;
                if (failure instanceof RuntimeException unrelated) throw unrelated;
            }
            return super.loadClass(name, resolve);
        }
    }
}
