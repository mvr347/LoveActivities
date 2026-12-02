package dev.lovelace.loveactivities.util;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Coins are always white (gui-gen): every amount text carries its own white, whatever colour surrounds it. */
class CurrencyWhiteTest {

    @Test
    void zeroAmountsAreWhite() {
        assertTrue(CurrencyUtil.formatCoinsShort(0).contains("<white>%img_copper_coin% 0 монет</white>"));
        assertTrue(CurrencyUtil.formatCoinsWords(0).startsWith("<white>"));
    }

    @Test
    void coinNamesAreWhiteInTheWordsForm() {
        String text = CurrencyUtil.formatCoinsWords(1_000);
        assertTrue(text.contains("<white>") && text.matches("(?s).*<white>[^<]+ x\\d+</white>.*"), text);
    }
}
