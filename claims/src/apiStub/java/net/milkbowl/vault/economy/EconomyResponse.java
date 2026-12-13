package net.milkbowl.vault.economy;

/** Stub of Vault's EconomyResponse (VaultUnlocked 2.20.3). Never packaged. */
public class EconomyResponse {
    public final double amount;
    public final double balance;
    public final String errorMessage;
    private final boolean ok;

    public EconomyResponse(double amount, double balance, boolean ok, String errorMessage) {
        this.amount = amount;
        this.balance = balance;
        this.ok = ok;
        this.errorMessage = errorMessage;
    }

    public boolean transactionSuccess() {
        return ok;
    }
}
