package top.goldgom.aibotassist.client;

/**
 * Vertical layout of the unconfigured welcome hero, measured from the log
 * viewport top.
 *
 * <p>The zero-setup free-tier option always gets a slot: a full-width card when
 * the hero can afford the extra row, otherwise a button in the secondary row
 * with a disclosure line beneath it. Keeping the arithmetic here lets the
 * "the option is always offered and always fits" contract be tested without a
 * running client.
 */
record OnboardLayout(
    int logoScale,
    int logoBox,
    int cardH,
    int blockTop,
    int cardsY,
    boolean openCodeCard,
    int openCodeY,
    int secondaryY,
    int noteY,
    boolean manageRow
) {
    static final int OPEN_CODE_CARD_H = 34;
    static final int SECONDARY_ROW_H = 18;
    static final int NOTE_H = 9;
    /** Cards end to the note line: gap, secondary row, disclosure gap, note, bottom padding. */
    static final int COMPACT_TAIL_H = 6 + SECONDARY_ROW_H + 1 + NOTE_H + 5;

    static OnboardLayout plan(int viewportHeight, int providerCount) {
        int vh = Math.max(80, viewportHeight);
        int cardH = vh >= 176 ? 52 : 42;
        boolean manageRow = vh >= 158 || providerCount > 1;
        int logoScale = 1;
        for (int candidate = 3; candidate >= 2; candidate--) {
            int cardsOffset = 20 * candidate + 34;
            if (cardsOffset + cardH + COMPACT_TAIL_H + 10 <= vh) {
                logoScale = candidate;
                break;
            }
        }
        int logoBox = 20 * logoScale;
        int cardsOffset = logoBox + 34;
        int compactBlockH = cardsOffset + cardH + COMPACT_TAIL_H;
        int cardBlockH = cardsOffset + cardH + 6 + OPEN_CODE_CARD_H + 6 + (manageRow ? 24 : 0) + 5;
        boolean openCodeCard = cardBlockH <= vh - 8;
        int blockH = openCodeCard ? cardBlockH : compactBlockH;
        int blockTop = Math.max(5, (vh - blockH) / 2);
        int cardsY = blockTop + cardsOffset;
        int openCodeY = cardsY + cardH + 6;
        int secondaryY = openCodeCard ? openCodeY + OPEN_CODE_CARD_H + 6 : openCodeY;
        int noteY = openCodeCard ? -1 : secondaryY + SECONDARY_ROW_H + 1;
        return new OnboardLayout(logoScale, logoBox, cardH, blockTop, cardsY,
            openCodeCard, openCodeY, secondaryY, noteY, manageRow);
    }
}
