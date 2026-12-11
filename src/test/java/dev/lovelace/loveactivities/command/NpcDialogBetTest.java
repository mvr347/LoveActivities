package dev.lovelace.loveactivities.command;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class NpcDialogBetTest {
    @Test
    void noBetArgumentKeepsTheConfirmationWindow() {
        assertTrue(NpcDialogBet.parse(new String[] {"npc", "k", "gwent"}).isEmpty());
        assertTrue(NpcDialogBet.parse(new String[] {"npc", "k", "gwent", "abc"}).isEmpty());
    }

    @Test
    void zeroIsAnExplicitFreeGame() {
        assertEquals(0L, NpcDialogBet.parse(new String[] {"npc", "k", "gwent", "0"}).getAsLong());
    }

    @Test
    void negativeBecomesZero() {
        assertEquals(0L, NpcDialogBet.parse(new String[] {"npc", "k", "gwent", "-5"}).getAsLong());
    }

    @Test
    void clampsToLimitAndBalance() {
        assertEquals(100L, NpcDialogBet.clamp(500, 100, 1000));
        assertEquals(30L, NpcDialogBet.clamp(500, 100, 30));
        assertEquals(500L, NpcDialogBet.clamp(500, 0, 1000), "zero limit means unlimited");
        assertEquals(0L, NpcDialogBet.clamp(-1, 100, 1000));
        assertEquals(0L, NpcDialogBet.clamp(50, 100, -3));
    }
}
