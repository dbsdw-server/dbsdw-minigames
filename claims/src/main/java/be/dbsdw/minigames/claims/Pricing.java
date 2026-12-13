package be.dbsdw.minigames.claims;

/**
 * Chunk prices: the first {@code freeChunks} chunks of an owner cost nothing, every chunk after that costs
 * {@code factor} times the previous one, starting at {@code start}. Prices are whole money units.
 */
public record Pricing(int freeChunks, double start, double factor) {
    public Pricing {
        if (freeChunks < 0 || start < 0 || factor < 1) {
            throw new IllegalArgumentException("bad pricing " + freeChunks + "/" + start + "/" + factor);
        }
    }

    /** The price of the chunk that becomes the owner's number {@code ownedBefore + 1}. */
    public double priceOfChunk(int ownedBefore) {
        if (ownedBefore < 0) {
            throw new IllegalArgumentException("ownedBefore < 0");
        }
        if (ownedBefore < freeChunks) {
            return 0;
        }
        double raw = start * Math.pow(factor, ownedBefore - freeChunks);
        // Past a quadrillion nobody can pay anyway; MAX_VALUE keeps every sum finite and unaffordable.
        return raw < 1e15 ? Math.floor(raw + 0.5) : Double.MAX_VALUE;
    }

    /** The price of {@code count} more chunks for an owner that has {@code ownedBefore}. */
    public double priceOf(int ownedBefore, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count < 0");
        }
        double sum = 0;
        for (int i = 0; i < count; i++) {
            double p = priceOfChunk(ownedBefore + i);
            if (p == Double.MAX_VALUE) {
                return Double.MAX_VALUE;
            }
            sum += p;
        }
        return sum;
    }
}
