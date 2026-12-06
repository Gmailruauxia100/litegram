package app.exteraless.plugins;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

final class HookTargetCache {
    private static final int MAX_NAMES = 512;
    private volatile ConcurrentHashMap<String, List<String>> entries = new ConcurrentHashMap<>();

    private final Function<String, List<String>> resolver;

    HookTargetCache(Function<String, List<String>> resolver) {
        this.resolver = resolver;
    }

    List<String> get(String name) {
        if (name == null) {
            return Collections.emptyList();
        }
        ConcurrentHashMap<String, List<String>> current = entries;
        List<String> found = current.get(name);
        if (found != null) {
            return found;
        }
        synchronized (this) {
            current = entries;
            found = current.get(name);
            if (found != null) {
                return found;
            }
            if (current.size() >= MAX_NAMES) {
                current = new ConcurrentHashMap<>();
                entries = current;
            }
            List<String> resolved = resolver.apply(name);
            found = resolved.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(resolved));
            current.put(name, found);
            return found;
        }
    }

    void invalidate() {
        entries = new ConcurrentHashMap<>();
    }
}
