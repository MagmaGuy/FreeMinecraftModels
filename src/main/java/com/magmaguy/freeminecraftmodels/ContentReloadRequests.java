package com.magmaguy.freeminecraftmodels;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Lets one content load run at a time. A request that arrives meanwhile is remembered, and however many arrive,
 * they lead to exactly one more reload once the running load has ended.
 */
final class ContentReloadRequests {
    private boolean running;
    private Request waiting;

    /**
     * @param full whether the whole plugin reloads, which also covers new content
     */
    record Request(boolean full, CommandSender sender) {
        private Request and(Request later) {
            boolean keepSender = sender instanceof Player || later.sender == null;
            return new Request(full || later.full, keepSender ? sender : later.sender);
        }
    }

    /**
     * @param initializing whether the plugin is still loading its content for the first time
     * @return whether the caller may load now; otherwise the request waits for {@link #end()}
     */
    synchronized boolean start(Request request, boolean initializing) {
        if (!running && !initializing) {
            running = true;
            return true;
        }
        waiting = waiting == null ? request : waiting.and(request);
        return false;
    }

    /**
     * Ends the running load.
     *
     * @return the one reload that answers every waiting request, or null. The caller must run it: it already counts
     * as the running load, so a request that arrives before it begins waits like any other.
     */
    synchronized Request end() {
        Request next = waiting;
        waiting = null;
        running = next != null;
        return next;
    }

    /** Ends the running load and forgets the waiting requests, because the plugin cannot reload any more. */
    synchronized void abandon() {
        waiting = null;
        running = false;
    }

    synchronized boolean busy() {
        return running;
    }
}
