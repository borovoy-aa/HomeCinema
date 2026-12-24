package dev.hck.homecinema;

import fi.iki.elonen.NanoHTTPD;
import java.util.HashSet;
import java.util.Set;

/**
 * Bound LAN connections before authentication and before request dispatch.
 * Do not queue idle sockets or allocate a permanent pool. NanoHTTPD closes
 * idle connections via its existing socket timeout; an overloaded client can
 * retry without allocating another server thread.
 */
final class BoundedHttpRunner implements NanoHTTPD.AsyncRunner {
    private final int limit;
    private final Set<NanoHTTPD.ClientHandler> running = new HashSet<>();
    private boolean closed;

    BoundedHttpRunner(int limit) {
        if (limit < 1) throw new IllegalArgumentException("Invalid connection limit");
        this.limit = limit;
    }

    synchronized int activeCount() {
        return running.size();
    }

    @Override public void exec(NanoHTTPD.ClientHandler client) {
        synchronized (this) {
            if (!closed && running.size() < limit) {
                running.add(client);
                try {
                    Thread thread = new Thread(client, "node01-lan-client");
                    thread.setDaemon(true);
                    thread.start();
                    return;
                } catch (RuntimeException | Error failure) {
                    running.remove(client);
                    client.close();
                    throw failure;
                }
            }
        }
        client.close();
    }

    @Override public synchronized void closed(NanoHTTPD.ClientHandler client) {
        running.remove(client);
    }

    @Override public void closeAll() {
        NanoHTTPD.ClientHandler[] clients;
        synchronized (this) {
            closed = true;
            clients = running.toArray(new NanoHTTPD.ClientHandler[0]);
        }
        for (NanoHTTPD.ClientHandler client : clients) client.close();
    }
}
