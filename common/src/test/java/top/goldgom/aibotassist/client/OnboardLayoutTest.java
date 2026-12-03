package top.goldgom.aibotassist.client;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class OnboardLayoutTest {

    @Test
    void freeTierOptionAlwaysFitsInsideTheViewport() {
        for (int vh = 148; vh <= 400; vh++) {
            for (int providers : new int[]{1, 3}) {
                OnboardLayout plan = OnboardLayout.plan(vh, providers);
                String where = "vh=" + vh + " providers=" + providers + " " + plan;
                int optionBottom = plan.openCodeCard()
                    ? plan.openCodeY() + OnboardLayout.OPEN_CODE_CARD_H
                    : plan.secondaryY() + OnboardLayout.SECONDARY_ROW_H;
                assertTrue(optionBottom <= vh - 3, "the free-tier option must stay above the input bar (" + where + ")");
                if (!plan.openCodeCard()) {
                    assertTrue(plan.noteY() > 0, "the compact fallback keeps its disclosure line (" + where + ")");
                    assertTrue(plan.noteY() + OnboardLayout.NOTE_H <= vh - 3,
                        "the disclosure line must stay visible (" + where + ")");
                }
            }
        }
    }

    @Test
    void freeTierOptionIsOfferedAsSoonAsTheHeroHasRoom() {
        assertTrue(OnboardLayout.plan(160, 1).manageRow());
        OnboardLayout compact = OnboardLayout.plan(200, 1);
        assertFalse(compact.openCodeCard(), "a modest viewport uses the compact row");
        assertTrue(compact.noteY() > 0);

        OnboardLayout full = OnboardLayout.plan(280, 1);
        assertTrue(full.openCodeCard(), "a tall viewport shows the full card with its note");
        assertEquals(-1, full.noteY(), "the card carries the note, so no extra line is drawn");
    }

    @Test
    void providerManagerRowSitsBelowTheFreeTierSlot() {
        OnboardLayout full = OnboardLayout.plan(300, 1);
        assertTrue(full.manageRow());
        assertTrue(full.secondaryY() >= full.openCodeY() + OnboardLayout.OPEN_CODE_CARD_H,
            "the manager action never overlaps the free-tier card");

        OnboardLayout compact = OnboardLayout.plan(180, 1);
        assertFalse(compact.openCodeCard());
        assertEquals(compact.openCodeY(), compact.secondaryY(),
            "the compact free-tier button shares the secondary row");
    }
}
