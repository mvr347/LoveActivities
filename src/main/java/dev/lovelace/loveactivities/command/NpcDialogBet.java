package dev.lovelace.loveactivities.command;

import java.util.OptionalLong;

/**
 * Pure stake rules for {@code /activities npc <key> <game> [bet]}: the dialog of another plugin may already know the
 * stake, in which case the confirmation window is skipped and the game starts at once.
 */
final class NpcDialogBet {

    private NpcDialogBet() {
    }

    /** The explicit stake from the command, or empty when there is none or it is not a number (old window flow). */
    static OptionalLong parse(String[] args) {
        if (args == null || args.length < 4) return OptionalLong.empty();
        try {
            return OptionalLong.of(Math.max(0L, Long.parseLong(args[3].trim())));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    /**
     * Same clamp as the confirmation window: not above the dialog limit (when it is set) and not above the balance,
     * never negative.
     */
    static long clamp(long requested, long maxBet, long balance) {
        long bet = Math.max(0L, requested);
        if (maxBet > 0) bet = Math.min(bet, maxBet);
        return Math.min(bet, Math.max(0L, balance));
    }
}
