package top.goldgom.aibotassist.client;

/**
 * Marker interface for AIBotAssist screens that coordinate IME behavior via {@link InputMethodOverlay},
 * preventing {@link ClientMod}'s tick loop from overriding native OS IME focus state.
 */
public interface ImeManagedScreen {
}
