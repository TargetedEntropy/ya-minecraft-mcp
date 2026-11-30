package dev.yamc.mcp.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpHttpServerTest {
    @Test
    void localOriginsAndNonBrowserClientsAreAllowed() {
        for (String o : new String[]{null, "", "http://localhost:3000", "http://127.0.0.1", "http://[::1]:8080"})
            assertTrue(McpHttpServer.originAllowed(o), String.valueOf(o));
    }

    @Test
    void otherOriginsAreRefused() {
        for (String o : new String[]{"null", "https://example.com", "http://localhost.example.com", "file://", "not a url"})
            assertFalse(McpHttpServer.originAllowed(o), o);
    }
}
