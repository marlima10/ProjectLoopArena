package br.com.discstrike.realtime.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Writes the STOMP frames by hand, so that a test can also send what a correct client never would. */
final class StompTestClient implements AutoCloseable {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    record Frame(String command, Map<String, String> headers, String body) {

        static Frame parse(String text) {
            int headEnd = text.indexOf("\n\n");
            String[] head = text.substring(0, headEnd).split("\n");
            Map<String, String> headers = new TreeMap<>();
            for (int line = 1; line < head.length; line++) {
                String[] header = head[line].split(":", 2);
                headers.put(header[0], header[1]);
            }
            return new Frame(head[0], headers, text.substring(headEnd + 2, text.indexOf('\0')));
        }
    }

    private static final class Inbox implements WebSocket.Listener {

        private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private volatile boolean reading = true;

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                // A lone line break is a heartbeat.
                if (!partial.toString().isBlank()) {
                    frames.add(Frame.parse(partial.toString()));
                }
                partial.setLength(0);
            }
            if (reading) {
                socket.request(1);
            }
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            closed.complete(code);
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            closed.completeExceptionally(error);
        }
    }

    private final WebSocket socket;
    private final Inbox inbox;

    private StompTestClient(WebSocket socket, Inbox inbox) {
        this.socket = socket;
        this.inbox = inbox;
    }

    /** @param headers of the handshake, such as Cookie and Origin */
    static StompTestClient open(HttpClient http, URI address, Map<String, String> headers) {
        Inbox inbox = new Inbox();
        WebSocket.Builder builder = http.newWebSocketBuilder().connectTimeout(LIMIT).subprotocols("v12.stomp");
        headers.forEach(builder::header);
        return new StompTestClient(builder.buildAsync(address, inbox).join(), inbox);
    }

    /** Status of the answer that refused the handshake. */
    static int refusalOf(HttpClient http, URI address, Map<String, String> headers) {
        try (StompTestClient _ = open(http, address, headers)) {
            throw new AssertionError("The handshake was accepted");
        } catch (CompletionException exception) {
            if (exception.getCause() instanceof WebSocketHandshakeException refused) {
                return refused.getResponse().statusCode();
            }
            throw exception;
        }
    }

    void send(String command, Map<String, String> headers, String body) {
        StringBuilder frame = new StringBuilder(command).append('\n');
        headers.forEach((name, value) -> frame.append(name).append(':').append(value).append('\n'));
        socket.sendText(frame.append('\n').append(body).append('\0'), true).join();
    }

    void subscribe(String id, String destination) {
        send("SUBSCRIBE", Map.of("id", id, "destination", destination), "");
    }

    /** False if the socket is already closed. */
    boolean heartbeat() {
        return socket.sendText("\n", true).handle((_, failure) -> failure == null).join();
    }

    Frame receive() throws InterruptedException {
        Frame frame = inbox.frames.poll(LIMIT.toSeconds(), TimeUnit.SECONDS);
        if (frame == null) {
            throw new AssertionError("No frame arrived");
        }
        return frame;
    }

    /** From here on the client takes nothing from the network, as one whose connection is stuck. */
    void stopReading() {
        inbox.reading = false;
    }

    void resumeReading() {
        inbox.reading = true;
        socket.request(1);
    }

    boolean hasNoFrame() {
        return inbox.frames.isEmpty();
    }

    int closeCode() throws Exception {
        return closeCode(LIMIT);
    }

    int closeCode(Duration limit) throws Exception {
        return inbox.closed.get(limit.toSeconds(), TimeUnit.SECONDS);
    }

    boolean staysOpenFor(Duration time) throws Exception {
        try {
            inbox.closed.get(time.toMillis(), TimeUnit.MILLISECONDS);
            return false;
        } catch (TimeoutException exception) {
            return true;
        }
    }

    /** Closes the socket as a browser does when the tab is closed, without a DISCONNECT frame. */
    @Override
    public void close() {
        // Fails only if the server closed it first.
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").exceptionally(_ -> null).join();
    }
}
