package com.brewflock.platformservice.chat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stands between the application and a server so that a test can take the server away and bring it back on the
 * same port, which stopping its container would not keep.
 */
final class TcpProxy {

    private final ServerSocket server;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private volatile boolean down;

    TcpProxy(String host, int port) {
        try {
            server = new ServerSocket(0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Thread.ofPlatform().daemon().start(() -> {
            while (!server.isClosed()) {
                try {
                    accept(server.accept(), host, port);
                } catch (IOException e) {
                    // the client went away, or the server is not up: the next one may do better
                }
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    void down() {
        down = true;
        open.forEach(TcpProxy::close);
        open.clear();
    }

    void up() {
        down = false;
    }

    private void accept(Socket client, String host, int port) throws IOException {
        if (down) {
            client.close();
            return;
        }
        Socket target = new Socket(host, port);
        open.add(client);
        open.add(target);
        pipe(client, target);
        pipe(target, client);
    }

    private static void pipe(Socket from, Socket to) {
        Thread.ofVirtual().start(() -> {
            try {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException e) {
                // closed from either side
            }
            close(from);
            close(to);
        });
    }

    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // already closed
        }
    }
}
