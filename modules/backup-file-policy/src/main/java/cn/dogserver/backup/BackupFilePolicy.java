/*
 * Decompiled with CFR 0.152.
 */
package cn.dogserver.backup;

import java.util.Locale;

final class BackupFilePolicy {
    private BackupFilePolicy() {
    }

    static boolean isRuntimeOnly(String string) {
        if (string == null) {
            return false;
        }
        String string2 = string.toLowerCase(Locale.ROOT);
        return string2.equals("session.lock") || string2.endsWith(".lck") || string2.endsWith(".lock");
    }
}
