package com.magmaguy.freeminecraftmodels;

import com.magmaguy.freeminecraftmodels.ContentReloadRequests.Request;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class ContentReloadRequestsTest {
    private final ContentReloadRequests requests = new ContentReloadRequests();

    @Test
    void manyRequestsDuringAReloadLeadToExactlyOneMore() {
        assertTrue(requests.start(imported(null), false));
        for (int i = 0; i < 5; i++) assertFalse(requests.start(imported(null), false));
        assertNotNull(requests.end(), "the waiting requests get their reload");
        assertTrue(requests.busy(), "and it counts as running from here on");
        assertNull(requests.end(), "nothing is left after it");
        assertFalse(requests.busy());
    }

    @Test
    void aReloadWithoutFurtherRequestsIsNotRepeated() {
        assertTrue(requests.start(imported(null), false));
        assertNull(requests.end());
        assertTrue(requests.start(imported(null), false), "a later request starts at once");
    }

    @Test
    void requestsDuringTheFirstStartWaitForItsEnd() {
        assertFalse(requests.start(imported(null), true));
        assertFalse(requests.start(imported(null), true));
        assertFalse(requests.busy(), "the first start is not a reload");
        assertNotNull(requests.end());
        assertNull(requests.end());
    }

    @Test
    void aRequestThatArrivesBeforeTheFollowUpBeginsWaitsForItInsteadOfRunningBesideIt() {
        requests.start(imported(null), false);
        requests.start(imported(null), false);
        assertNotNull(requests.end());
        assertFalse(requests.start(imported(null), false));
        assertNotNull(requests.end(), "it came too late for the follow-up's files, so it gets its own");
        assertNull(requests.end());
    }

    @Test
    void aFullReloadCoversNewContentInEitherOrder() {
        requests.start(imported(null), false);
        requests.start(new Request(true, null), false);
        requests.start(imported(null), false);
        assertTrue(requests.end().full());
        requests.start(imported(null), false);
        requests.start(imported(null), false);
        assertFalse(requests.end().full(), "content alone does not restart the plugin");
    }

    @Test
    void aPlayerHearsAboutTheReloadEvenWhenTheConsoleAsksLater() {
        Player player = sender(Player.class);
        CommandSender console = sender(ConsoleCommandSender.class);
        requests.start(imported(null), false);
        requests.start(imported(console), false);
        requests.start(imported(player), false);
        requests.start(imported(console), false);
        requests.start(imported(null), false);
        assertSame(player, requests.end().sender());
    }

    @Test
    void aFailedPluginForgetsWaitingRequests() {
        requests.start(imported(null), false);
        requests.start(imported(null), false);
        requests.abandon();
        assertFalse(requests.busy());
        assertNull(requests.end());
    }

    private static Request imported(CommandSender sender) {
        return new Request(false, sender);
    }

    private static <T> T sender(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            throw new UnsupportedOperationException(method.getName());
        }));
    }
}
