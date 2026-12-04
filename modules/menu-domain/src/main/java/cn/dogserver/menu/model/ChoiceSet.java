package cn.dogserver.menu.model;

import java.util.ArrayList;
import java.util.List;

/** Ordered shared selection model; presentation values remain owned by adapters.
 * Duplicate keys select the first entry, while rendering still visits every entry.
 * Payload identity and live action lists are retained for the existing menu API.
 */
public final class ChoiceSet<T> {
    public record Entry<T>(int key, T value) { }
    private final List<Entry<T>> entries;

    public ChoiceSet(List<Entry<T>> entries) {
        this.entries = List.copyOf(entries);
    }

    public T byKey(int key) {
        for (Entry<T> entry : entries) if (entry.key() == key) return entry.value();
        return null;
    }

    public T byIndex(int index) {
        return index >= 0 && index < entries.size() ? entries.get(index).value() : null;
    }

    public List<T> values() {
        List<T> values = new ArrayList<>(entries.size());
        for (Entry<T> entry : entries) values.add(entry.value());
        return values;
    }

    /** Right-click precedence is the existing Java adapter contract. */
    public static List<String> actions(boolean right, boolean left,
                                       List<String> primary, List<String> secondary) {
        return right ? secondary : left ? primary : List.of();
    }
}
