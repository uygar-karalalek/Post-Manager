package org.uygar.postit.system;

import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Only one Post Manager runs at a time, so reminders are never notified twice.
 * The first instance listens on a loopback port written in the config folder;
 * launching the app again (from the menu, the dock, the autostart...) only sends
 * a message to it, e.g. "show" to bring its window to the front.
 */
public final class SingleInstance {

    public static final String SHOW = "show";

    private static ServerSocket server;

    private SingleInstance() {
    }

    private static Path portFile() {
        return AppPaths.configDir().resolve("instance.port");
    }

    /**
     * @return true if another instance received the message, so this one must exit
     */
    public static boolean sendToRunningInstance(String message) {
        try {
            int port = Integer.parseInt(Files.readString(portFile()).trim());
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500);
                Writer writer = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                writer.write(message + "\n");
                writer.flush();
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                return "ok".equals(reader.readLine());
            }
        } catch (Exception e) {
            return false;
        }
    }

    public static void listen(Consumer<String> onMessage) {
        try {
            server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
            Files.writeString(portFile(), Integer.toString(server.getLocalPort()));
        } catch (IOException e) {
            System.err.println("Impossibile registrare l'istanza: " + e.getMessage());
            return;
        }
        Thread thread = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(2000);
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    String message = reader.readLine();
                    Writer writer = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                    writer.write("ok\n");
                    writer.flush();
                    if (message != null) onMessage.accept(message.trim());
                } catch (IOException ignored) {
                }
            }
        }, "single-instance");
        thread.setDaemon(true);
        thread.start();
    }

    public static void release() {
        try {
            if (server != null) server.close();
            Files.deleteIfExists(portFile());
        } catch (IOException ignored) {
        }
    }

}
