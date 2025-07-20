package chatserver;

//this is ChatServer.java
import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;


public class ChatServer implements Runnable {
    private final int port;
    private ServerSocket serverSocket;
    boolean isRunning = false;
    private final Map<String, ClientHandler> clients = new ConcurrentHashMap<>();
    private final Set<String> usedUsernames = ConcurrentHashMap.newKeySet();
    private final Set<Integer> usedIds = ConcurrentHashMap.newKeySet();

    // Consumers for updating the GUI
    private final Consumer<String> onLog;
    private final Consumer<List<String>> onUserListChange;

    // *** ADDED/MODIFIED *** Heartbeat mechanism fields
    private Thread heartbeatThread;
    private final long PING_INTERVAL_MS = 15 * 1000;
    private final long TIMEOUT_THRESHOLD_MS = 40 * 1000;

    public ChatServer(int port, Consumer<String> onLog, Consumer<List<String>> onUserListChange) {
        this.port = port;
        this.onLog = onLog;
        this.onUserListChange = onUserListChange;
    }

    public void startServer() {
        if (isRunning) {
            onLog.accept("Server is already running.");
            return;
        }
        new Thread(this).start();
        // *** ADDED/MODIFIED *** Start the heartbeat checker thread
        startHeartbeatChecker();
    }

    @Override
    public void run() {
        try {
            serverSocket = new ServerSocket(port, 200, InetAddress.getByName("0.0.0.0"));
            isRunning = true;
            String serverIP = getLocalIPAddress();
            onLog.accept("=== CHAT SERVER STARTED ===");
            onLog.accept("Server IP Address: " + serverIP);
            onLog.accept("Server Port: " + port);
            onLog.accept("Server is running and waiting for clients...\n");

            while (isRunning) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    int randomId;
                    do {
                        randomId = (int)(Math.random() * 10000);
                    } while (!usedIds.add(randomId));
                    String clientId = String.format("%04d", randomId);

                    ClientHandler clientHandler = new ClientHandler(clientSocket, clientId, this);
                    clients.put(clientId, clientHandler);
                    new Thread(clientHandler).start();
                    onLog.accept("New client connected: " + clientId + " from " + clientSocket.getInetAddress().getHostAddress());
                } catch (SocketException e) {
                    if (!isRunning) {
                        onLog.accept("Server has been stopped.");
                        break;
                    }
                    e.printStackTrace();
                }
            }
        } catch (IOException e) {
            onLog.accept("Server error: " + e.getMessage());
        } finally {
            closeServer();
        }
    }

    public void stopServer() {
        if (!isRunning) return;
        isRunning = false;
// *** ADDED/MODIFIED *** Stop the heartbeat thread gracefully
        if (heartbeatThread != null) {
            heartbeatThread.interrupt();
        }

        try {
            broadcastToAll("SERVER_SHUTDOWN: The server is shutting down.");
            onLog.accept("Shutting down server and disconnecting clients...");

            // Close all client sockets
            for (ClientHandler client : clients.values()) {
                client.cleanup();
            }
            clients.clear();
            usedUsernames.clear();
            usedIds.clear();

            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException e) {
            onLog.accept("Error while stopping the server: " + e.getMessage());
        }
        updateUserList();
    }

    private void startHeartbeatChecker() {
        heartbeatThread = new Thread(() -> {
            while (isRunning) {
                try {

                    Thread.sleep(PING_INTERVAL_MS);

                    long currentTime = System.currentTimeMillis();

                    // A safe copy to prevent issues if a client disconnects during the loop
                    List<ClientHandler> clientsToCheck = new ArrayList<>(clients.values());

                    for (ClientHandler client : clientsToCheck) {
                        // Check if the time since the last known message/pong exceeds the threshold
                        if (currentTime - client.getLastPongTime() > TIMEOUT_THRESHOLD_MS) {
                            logMessage("Client " + client.getUsername() + " [ID: " + client.getClientId() + "] timed out. Disconnecting.");
                            client.cleanup(); // This will disconnect the client and trigger removal logic
                            continue; // Go to the next client
                        }

                        // If the client is not timed out, send a ping to confirm they're still alive
                        client.sendPing();
                    }
                } catch (InterruptedException e) {
                    logMessage("Heartbeat checker thread was interrupted.");
                    Thread.currentThread().interrupt(); // Restore interrupted status
                    break;
                }
            }
        });
        heartbeatThread.setName("Heartbeat-Checker");
        heartbeatThread.setDaemon(true); // Ensures this thread doesn't prevent JVM shutdown
        heartbeatThread.start();
    }


    private void closeServer() {
        if (!clients.isEmpty()) {
            onLog.accept("Closing all client connections...");
            clients.values().forEach(ClientHandler::cleanup);
            clients.clear();
        }
        onLog.accept("=== SERVER SHUTDOWN COMPLETE ===");
    }

    public void logMessage(String message) {
        onLog.accept(message);
    }

    // IMPROVED: No longer synchronized, relies on the thread-safe collection
    public boolean isUsernameAvailable(String username) {
        // .add() is atomic. It returns true if the item was added,
        // and false if the item was already present. This is a common
        // pattern for an atomic "check-and-set" operation.
        // However, since you check separately in the handler, just a contains check is fine.
        return !usedUsernames.contains(username.toLowerCase());
    }

    public void addUsername(String username) {
        usedUsernames.add(username.toLowerCase());
        updateUserList(); // Make sure this call is GUI thread-safe! (See point C)
    }

    public void removeUsername(String username) {
        usedUsernames.remove(username.toLowerCase());
        updateUserList(); // Make sure this call is GUI thread-safe! (See point C)
    }

    public void broadcastMessage(String message, String senderId) {
        for (ClientHandler client : clients.values()) {
            if (!client.getClientId().equals(senderId)) {
                client.sendMessage(message);
            }
        }
    }

    public void broadcastToAll(String message) {
        for (ClientHandler client : clients.values()) {
            client.sendMessage(message);
        }
    }

    public void removeClient(String clientId) {
        ClientHandler client = clients.remove(clientId);
        if (client != null) {
            usedIds.remove(Integer.parseInt(clientId));
            String username = client.getUsername();
            removeUsername(username); // This will do nothing if username is "Unknown", which is fine.

            // --- MODIFIED: Only log and broadcast if the user was a real, named client ---
            if (!"Unknown".equals(username)) {
                onLog.accept("Client disconnected: " + username + " [ID:" + clientId + "]");
                broadcastToAll("*** " + username + " has left the chat ***");
            }
            // If the username is "Unknown", we now silently remove it without any log messages.
        }
        updateUserList();
    }

    public void kickUser(String username) {
        ClientHandler clientToKick = getClientByUsername(username);
        if (clientToKick != null) {
            onLog.accept("Kicking user: " + username);
            clientToKick.sendMessage("You have been kicked by the server admin.");
            clientToKick.cleanup(); // This will trigger the removeClient process
        } else {
            onLog.accept("User '" + username + "' not found.");
        }
    }

    public ClientHandler getClientByUsername(String username) {
        for (ClientHandler client : clients.values()) {
            if (client.getUsername().equalsIgnoreCase(username)) {
                return client;
            }
        }
        return null;
    }

    private void updateUserList() {
        List<String> userList = new ArrayList<>();
        for (ClientHandler client : clients.values()) {
            if (!client.getUsername().equals("Unknown")) {
                userList.add(client.getUsername() + " [ID:" + client.getClientId() + "]");
            }
        }
        onUserListChange.accept(userList);
    }

    private static String getLocalIPAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (iface.isLoopback() || !iface.isUp()) continue;
                Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            e.printStackTrace();
        }
        return "127.0.0.1";
    }

    public String getUserListAsJson() {
        StringBuilder jsonBuilder = new StringBuilder("{");
        boolean firstUser = true;

        for (ClientHandler client : clients.values()) {
            String username = client.getUsername();
            if (username != null && !username.equals("Unknown")) {
                if (!firstUser) {
                    jsonBuilder.append(",");
                }
                jsonBuilder.append("\"").append(client.getClientId()).append("\":{");
                jsonBuilder.append("\"nickname\":\"").append(username).append("\",");
                jsonBuilder.append("\"status\":\"").append(client.getStatus()).append("\"");
                jsonBuilder.append("}");
                firstUser = false;
            }
        }
        jsonBuilder.append("}");
        return jsonBuilder.toString();
    }
    public boolean isRunning() {
        return isRunning;
    }
}
