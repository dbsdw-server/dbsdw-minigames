package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.progress.StatSource;
import java.util.HashMap;
import java.util.Map;

/** One player's collection at one moment: amounts, what is discovered, levels and what can be claimed. */
final class View {
    private final CollectionBook book;
    private final CollectionProgress progress;
    private final Map<String, Long> amounts = new HashMap<>();

    private View(CollectionBook book, CollectionProgress progress) {
        this.book = book;
        this.progress = progress;
    }

    static View of(CollectionBook book, CollectionProgress progress, StatSource stats) {
        View view = new View(book, progress);
        for (Entry entry : book.all()) {
            view.amounts.put(entry.id(), Amounts.amount(entry, stats));
        }
        return view;
    }

    long amount(Entry entry) {
        return amounts.getOrDefault(entry.id(), 0L);
    }

    boolean discovered(Entry entry) {
        return amount(entry) > 0 || progress.discovered(entry.id());
    }

    /** The level reached; an entry seen only in the inventory is discovered but still at level 0. */
    int level(Entry entry) {
        return entry.level(amount(entry));
    }

    int claimable(Entry entry) {
        return Math.max(0, level(entry) - progress.claimed(entry.id()));
    }

    int discovered(String category) {
        return (int) book.category(category).stream().filter(this::discovered).count();
    }

    int totalDiscovered() {
        return (int) book.all().stream().filter(this::discovered).count();
    }

    int totalClaimable() {
        int sum = 0;
        for (Entry entry : book.all()) {
            sum += claimable(entry);
        }
        return sum;
    }

    boolean complete(String category) {
        return book.category(category).stream().allMatch(this::discovered);
    }
}
