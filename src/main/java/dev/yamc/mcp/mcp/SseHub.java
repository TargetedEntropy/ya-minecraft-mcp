package dev.yamc.mcp.mcp;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.util.Json;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-to-client Server-Sent-Events streams (MCP Streamable HTTP "GET /mcp" stream).
 * Every JSON-RPC notification broadcast here is written to all open streams.
 */
public final class SseHub {
    private static final int MAX_STREAMS = 8;
    private static final int MAX_QUEUE = 500;

    /** One open stream. Closing it is a flag, not a frame, so a full queue can never drop the signal. */
    private static final class Stream {
        final BlockingQueue<String> queue = new ArrayBlockingQueue<>(MAX_QUEUE);
        final boolean channel;
        volatile boolean closed;

        Stream(boolean channel) {
            this.channel = channel;
        }

        /** Queues a frame, dropping the oldest when the client is not keeping up. */
        void offer(String frame) {
            while (!queue.offer(frame)) queue.poll();
        }

        void close() {
            closed = true;
            queue.offer(""); // wakes the writer; harmless if the queue is full, since it checks the flag
        }
    }

    private static final CopyOnWriteArrayList<Stream> STREAMS = new CopyOnWriteArrayList<>();
    private static final AtomicLong IDS = new AtomicLong();

    private SseHub() {}

    public static int openStreams() {
        return STREAMS.size();
    }

    /** Streams opened by the stdio bridge, i.e. clients that surface pushes as Claude Code channel messages. */
    public static int channelStreams() {
        int n = 0;
        for (Stream s : STREAMS) if (s.channel) n++;
        return n;
    }

    /** Queues a JSON-RPC notification for every connected client. Safe from any thread. */
    public static void broadcast(JsonObject notification) {
        if (STREAMS.isEmpty()) return;
        String frame = "id: " + IDS.incrementAndGet() + "\nevent: message\ndata: " + Json.GSON.toJson(notification) + "\n\n";
        for (Stream s : STREAMS) s.offer(frame);
    }

    /** Adds a stream, closing the oldest when too many are open (clients reconnect if still alive). */
    private static synchronized void open(Stream s) {
        while (STREAMS.size() >= MAX_STREAMS) STREAMS.remove(0).close();
        STREAMS.add(s);
    }

    private static synchronized void forget(Stream s) {
        STREAMS.remove(s);
    }

    /** Serves one GET stream until the client disconnects. Blocks the calling HTTP worker thread. */
    static void serve(HttpExchange ex) throws IOException {
        boolean channel = "channel-bridge".equalsIgnoreCase(ex.getRequestHeaders().getFirst("X-Yamc-Client"));
        Stream s = new Stream(channel);
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        String session = ex.getRequestHeaders().getFirst("Mcp-Session-Id");
        if (session != null) ex.getResponseHeaders().set("Mcp-Session-Id", session);
        ex.sendResponseHeaders(200, 0);
        open(s);
        YamcMcp.LOGGER.info("MCP notification stream opened ({}; {} open)", channel ? "channel bridge" : "plain HTTP client", STREAMS.size());
        try (OutputStream os = ex.getResponseBody()) {
            os.write(": yamc-mcp notification stream\n\n".getBytes(StandardCharsets.UTF_8));
            os.flush();
            while (!s.closed) {
                String frame = s.queue.poll(15, TimeUnit.SECONDS);
                if (s.closed) break; // evicted
                if (frame == null) frame = ": keepalive\n\n";
                os.write(frame.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        } catch (IOException | InterruptedException ignored) {
            // client went away
        } finally {
            forget(s);
            YamcMcp.LOGGER.info("MCP notification stream closed ({} open)", STREAMS.size());
        }
    }
}
