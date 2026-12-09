package io.github.kurofunways.lyrics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Read-only traversal; deliberately does not open or extract archives. */
final class ZipScanner {
    static final class Entry {
        final String id, name;
        final boolean directory;
        Entry(String id, String name, boolean directory) {
            this.id = id; this.name = name; this.directory = directory;
        }
    }
    interface Children { List<Entry> read(String id) throws Exception; }
    static final class Result {
        final List<String> archives = new ArrayList<>();
        final java.util.Map<String, String> documentIds = new java.util.HashMap<>();
        final java.util.Map<String, String> parentIds = new java.util.HashMap<>();
        int inaccessible;
    }
    private static final class Folder {
        final String id, prefix;
        Folder(String id, String prefix) { this.id = id; this.prefix = prefix; }
    }
    static Result scan(String root, Children children) throws Exception {
        Result result = new Result();
        ArrayDeque<Folder> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        pending.add(new Folder(root, ""));
        while (!pending.isEmpty()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            Folder folder = pending.removeFirst();
            if (!visited.add(folder.id)) continue;
            List<Entry> items;
            try { items = children.read(folder.id); }
            catch (Exception ex) {
                if (ex instanceof InterruptedException || folder.id.equals(root)) throw ex;
                result.inaccessible++;
                continue;
            }
            for (Entry entry : items) {
                if (entry.id == null || entry.name == null) continue;
                String path = folder.prefix + entry.name;
                if (entry.directory) pending.add(new Folder(entry.id, path + "/"));
                else if (entry.name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    result.archives.add(path);
                    result.documentIds.put(path, entry.id);
                    result.parentIds.put(path, folder.id);
                }
            }
        }
        result.archives.sort(String.CASE_INSENSITIVE_ORDER);
        return result;
    }
}
