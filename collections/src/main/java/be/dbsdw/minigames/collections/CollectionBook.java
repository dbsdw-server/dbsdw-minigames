package be.dbsdw.minigames.collections;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every entry by id and by category (in file order), and each category's bonus for discovering all of it. */
final class CollectionBook {
    record Category(String key, String icon, long completeMoney) {}

    private final Map<String, Entry> byId = new LinkedHashMap<>();
    private final Map<String, List<Entry>> byCategory = new LinkedHashMap<>();
    private final Map<String, Category> categories = new LinkedHashMap<>();
    private final Map<String, List<Entry>> bySubject = new LinkedHashMap<>();

    CollectionBook(Collection<Category> categories, Collection<Entry> entries) {
        for (Category category : categories) {
            this.categories.put(category.key(), category);
            byCategory.put(category.key(), new ArrayList<>());
        }
        for (Entry entry : entries) {
            if (byId.putIfAbsent(entry.id(), entry) != null) {
                throw new IllegalArgumentException("entry id " + entry.id() + " is used twice");
            }
            List<Entry> list = byCategory.get(entry.category());
            if (list == null) {
                throw new IllegalArgumentException(entry.id() + ": unknown category " + entry.category());
            }
            list.add(entry);
            if (entry.kind() == Entry.Kind.ITEM) {
                bySubject.computeIfAbsent(entry.subject(), k -> new ArrayList<>()).add(entry);
            }
        }
    }

    Collection<Entry> all() {
        return byId.values();
    }

    Entry entry(String id) {
        return byId.get(id);
    }

    List<Category> categories() {
        return List.copyOf(categories.values());
    }

    List<Entry> category(String key) {
        return List.copyOf(byCategory.getOrDefault(key, List.of()));
    }

    /** The item entries for a material name (usually one). */
    List<Entry> forItem(String material) {
        return bySubject.getOrDefault(material, List.of());
    }
}
