package dev.falloutforecast.mc.core.net;

import dev.falloutforecast.mc.core.json.Json;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One Open Protocol Full-tier connection over WebSocket (ws/wss) or raw length-prefixed TCP.
 *
 * <p>Network I/O runs on background threads. Everything received is queued as {@link Inbound} and
 * drained by the game thread with {@link #poll()}, so game state is only touched on one thread.
 */
public final class Connection {
    public enum Enc { JSON, BIN }

    /** Something that arrived from the server (or a local transport event). */
    public sealed interface Inbound permits Control, RpcIn, Closed {}

    /** A JSON control message: welcome, error, pong, … */
    public record Control(Map<String, Object> msg) implements Inbound {
        public String type() { return String.valueOf(msg.get("t")); }
    }

    public record RpcIn(Rpc rpc) implements Inbound {}

    public record Closed(String reason) implements Inbound {}

    private final String endpoint;
    private final Enc enc;
    private final String joinCode;
    private final String clientName;
    private final ConcurrentLinkedQueue<Inbound> inbox = new ConcurrentLinkedQueue<>();
    private final BlockingQueue<Object> outbox = new LinkedBlockingQueue<>();
    private volatile boolean closed;
    private volatile String closeReason;
    private Transport transport;
    private Thread sender;
    /** Counters for diagnostics. */
    public volatile long bytesIn, bytesOut, framesIn, framesOut;

    /**
     * @param endpoint {@code ws://host:port/}, {@code wss://host/} or {@code tcp://host:port}
     */
    public Connection(String endpoint, Enc enc, String joinCode, String clientName) {
        this.endpoint = endpoint.trim();
        this.enc = enc;
        this.joinCode = joinCode == null ? "" : joinCode;
        this.clientName = clientName;
    }

    public Enc encoding() {
        return enc;
    }

    public String endpoint() {
        return endpoint;
    }

    /** Opens the transport and sends {@code hello} (non-blocking; failures arrive as {@link Closed}). */
    public void open() {
        Thread t = new Thread(() -> {
            try {
                if (endpoint.startsWith("tcp://")) transport = new TcpTransport(endpoint.substring(6));
                else transport = new WsTransport(endpoint);
                transport.connect();
                Map<String, Object> hello = new LinkedHashMap<>();
                hello.put("t", "hello");
                hello.put("v", 1L);
                hello.put("tier", "full");
                hello.put("enc", enc == Enc.BIN ? "bin" : "json");
                hello.put("client", clientName);
                if (!joinCode.isEmpty()) hello.put("code", joinCode);
                transport.sendText(Json.write(hello));
                sender = new Thread(this::sendLoop, "ffmc-net-send");
                sender.setDaemon(true);
                sender.start();
            } catch (Exception e) {
                fail("Could not connect: " + describe(e));
            }
        }, "ffmc-net-connect");
        t.setDaemon(true);
        t.start();
    }

    private static String describe(Throwable e) {
        Throwable c = e;
        while (c.getCause() != null && c.getMessage() == null) c = c.getCause();
        String m = c.getMessage();
        return c.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    public Inbound poll() {
        return inbox.poll();
    }

    public boolean isClosed() {
        return closed;
    }

    public void send(Rpc rpc) {
        if (closed) return;
        outbox.add(rpc);
    }

    public void sendControl(Map<String, Object> msg) {
        if (closed) return;
        outbox.add(Json.write(msg));
    }

    public void ping(long ms) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", "ping");
        m.put("ms", ms);
        sendControl(m);
    }

    /** Sends {@code leave} and closes shortly after. */
    public void leave() {
        if (closed) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", "leave");
        outbox.add(Json.write(m));
        outbox.add(CLOSE_MARK);
    }

    public void close() {
        if (closed) return;
        closed = true;
        outbox.add(CLOSE_MARK);
        Transport tr = transport;
        if (tr != null) tr.close();
    }

    private static final Object CLOSE_MARK = new Object();

    private void sendLoop() {
        try {
            while (true) {
                Object o = outbox.poll(1, TimeUnit.SECONDS);
                if (o == null) {
                    if (closed) return;
                    continue;
                }
                if (o == CLOSE_MARK) {
                    Thread.sleep(150);
                    fail("Left session");
                    return;
                }
                if (o instanceof String s) {
                    transport.sendText(s);
                } else if (o instanceof Rpc r) {
                    if (enc == Enc.BIN) transport.sendBinary(r.toBinary());
                    else transport.sendText(r.toJson());
                }
                framesOut++;
            }
        } catch (Exception e) {
            fail("Connection lost: " + describe(e));
        }
    }

    private void fail(String reason) {
        if (closeReason == null) closeReason = reason;
        boolean was = closed;
        closed = true;
        Transport tr = transport;
        if (tr != null) tr.close();
        if (!was || inbox.stream().noneMatch(i -> i instanceof Closed)) inbox.add(new Closed(closeReason));
    }

    // ------------------------------------------------------------ inbound

    private void onText(String text) {
        framesIn++;
        bytesIn += text.length();
        try {
            Map<String, Object> msg = Json.parseObject(text);
            if ("rpc".equals(msg.get("t"))) inbox.add(new RpcIn(Rpc.fromJson(msg)));
            else if ("raw".equals(msg.get("t"))) {
                // unused by the game
            } else inbox.add(new Control(msg));
        } catch (RuntimeException e) {
            inbox.add(new Control(Map.of("t", "local_error", "msg", "Bad JSON from server: " + e.getMessage())));
        }
    }

    private void onBinary(byte[] data) {
        framesIn++;
        bytesIn += data.length;
        if (data.length == 0) return;
        int tag = data[0] & 0xFF;
        if (tag == 0x03) {
            try {
                inbox.add(new RpcIn(Rpc.fromBinary(data)));
            } catch (RuntimeException e) {
                inbox.add(new Control(Map.of("t", "local_error", "msg", "Bad binary RPC: " + e.getMessage())));
            }
        }
        // 0x04 raw frames are unused by the game; others are reserved.
    }

    // ------------------------------------------------------------ transports

    private interface Transport {
        void connect() throws Exception;

        void sendText(String s) throws Exception;

        void sendBinary(byte[] b) throws Exception;

        void close();
    }

    private final class WsTransport implements Transport, WebSocket.Listener {
        private final String url;
        private WebSocket ws;
        private final StringBuilder textBuf = new StringBuilder();
        private java.io.ByteArrayOutputStream binBuf = new java.io.ByteArrayOutputStream();

        WsTransport(String url) {
            this.url = url;
        }

        @Override public void connect() throws Exception {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
            ws = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8))
                    .buildAsync(URI.create(url), this).get(10, TimeUnit.SECONDS);
        }

        @Override public void sendText(String s) throws Exception {
            bytesOut += s.length();
            ws.sendText(s, true).get(10, TimeUnit.SECONDS);
        }

        @Override public void sendBinary(byte[] b) throws Exception {
            bytesOut += b.length;
            ws.sendBinary(ByteBuffer.wrap(b), true).get(10, TimeUnit.SECONDS);
        }

        @Override public void close() {
            WebSocket w = ws;
            if (w != null) {
                try {
                    w.sendClose(WebSocket.NORMAL_CLOSURE, "").orTimeout(1, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
                w.abort();
            }
        }

        @Override public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            textBuf.append(data);
            if (last) {
                String s = textBuf.toString();
                textBuf.setLength(0);
                Connection.this.onText(s);
            }
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binBuf.write(chunk, 0, chunk.length);
            if (last) {
                byte[] all = binBuf.toByteArray();
                binBuf = new java.io.ByteArrayOutputStream();
                Connection.this.onBinary(all);
            }
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            fail(reason == null || reason.isEmpty() ? "Server closed the connection (" + statusCode + ")" : reason);
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable error) {
            fail("Connection lost: " + describe(error));
        }
    }

    private final class TcpTransport implements Transport {
        private final String hostPort;
        private Socket socket;
        private OutputStream out;

        TcpTransport(String hostPort) {
            this.hostPort = hostPort.endsWith("/") ? hostPort.substring(0, hostPort.length() - 1) : hostPort;
        }

        @Override public void connect() throws Exception {
            int colon = hostPort.lastIndexOf(':');
            String host = colon > 0 ? hostPort.substring(0, colon) : hostPort;
            int port = colon > 0 ? Integer.parseInt(hostPort.substring(colon + 1)) : 7781;
            socket = new Socket();
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), 8000);
            out = socket.getOutputStream();
            Thread reader = new Thread(this::readLoop, "ffmc-net-tcp-read");
            reader.setDaemon(true);
            reader.start();
        }

        private void readLoop() {
            try (InputStream in = socket.getInputStream()) {
                DataInputStream din = new DataInputStream(in);
                byte[] hdr = new byte[4];
                while (!closed) {
                    din.readFully(hdr);
                    int len = (hdr[0] & 0xFF) | (hdr[1] & 0xFF) << 8 | (hdr[2] & 0xFF) << 16 | (hdr[3] & 0xFF) << 24;
                    if (len <= 0 || len > 524_284) throw new IOException("bad frame length " + len);
                    byte[] payload = new byte[len];
                    din.readFully(payload);
                    int first = payload[0] & 0xFF;
                    if (first <= 0x08) onBinary(payload);
                    else onText(new String(payload, StandardCharsets.UTF_8));
                }
            } catch (EOFException e) {
                fail("Server closed the connection");
            } catch (Exception e) {
                if (!closed) fail("Connection lost: " + describe(e));
            }
        }

        private synchronized void frame(byte[] payload) throws IOException {
            if (payload.length == 0 || payload.length > 65_536) throw new IOException("frame too large");
            int n = payload.length;
            byte[] hdr = {(byte) n, (byte) (n >> 8), (byte) (n >> 16), (byte) (n >> 24)};
            out.write(hdr);
            out.write(payload);
            out.flush();
            bytesOut += n + 4;
        }

        @Override public void sendText(String s) throws Exception {
            frame(s.getBytes(StandardCharsets.UTF_8));
        }

        @Override public void sendBinary(byte[] b) throws Exception {
            frame(b);
        }

        @Override public void close() {
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
