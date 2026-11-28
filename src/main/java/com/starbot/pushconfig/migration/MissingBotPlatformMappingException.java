package com.starbot.pushconfig.migration;

import java.util.List;

/**
 * Thrown when a StarBot 2.0 configuration contains multiple active bots that require explicit QQ -> platform mappings.
 */
public class MissingBotPlatformMappingException extends IllegalArgumentException {
    private final List<String> missingBots;
    private final int totalActiveBots;

    public MissingBotPlatformMappingException(String message, List<String> missingBots, int totalActiveBots) {
        super(message);
        this.missingBots = List.copyOf(missingBots);
        this.totalActiveBots = totalActiveBots;
    }

    public List<String> getMissingBots() {
        return this.missingBots;
    }

    public int getTotalActiveBots() {
        return this.totalActiveBots;
    }
}
