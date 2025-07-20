package chatserver;

import java.io.*;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicLong;

public class ClientHandler implements Runnable {
    private final Socket clientSocket;
    private final String clientId;
    private String username;
    private String status = "available";
    private BufferedReader reader;
    private PrintWriter writer;
    private final String clientAddress;
    private final ChatServer server;
    private final AtomicLong lastPongTime;

    private boolean isReceivingImage = false;
    private final StringBuilder imageData = new StringBuilder();

    public ClientHandler(Socket socket, String clientId, ChatServer server) {
        this.clientSocket = socket;
        this.clientId = clientId;
        this.server = server;
        this.clientAddress = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
        this.lastPongTime = new AtomicLong(System.currentTimeMillis());

        try {
            socket.setKeepAlive(true);
            socket.setTcpNoDelay(true);

            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
        } catch (IOException e) {
            server.logMessage("Error setting up client handler: " + e.getMessage());
        }
    }
        
    @Override
    public void run() {
        try {
            // --- ADDED: Set a 5-second timeout for the initial username handshake ---
            clientSocket.setSoTimeout(5000); // 5000 milliseconds

            sendMessage("(Your ID: " + clientId + ")");
            setupUsername();

            // If setupUsername failed (e.g., timed out), the username will be null.
            if (username == null) {
                // The cleanup() will be called in the finally block, no need to call it here.
                return;
            }

            // --- ADDED: Disable the timeout for normal, long-running operation ---
            clientSocket.setSoTimeout(0); // 0 means infinite timeout

            String message;
            while ((message = reader.readLine()) != null) {
                // (The rest of your run method's while loop is exactly the same as our previous version)
                lastPongTime.set(System.currentTimeMillis());

                if (isReceivingImage) {
                    if (message.startsWith("/img_data ")) {
                        imageData.append(message.substring(10));
                    } else if (message.equals("/img_end")) {
                        isReceivingImage = false;
                        String finalImageMessage = "/img " + this.username + " " + imageData.toString();
                        server.broadcastMessage(finalImageMessage, this.clientId);
                        server.logMessage("[" + username + " (" + clientId + ")]: [IMAGE SENT]");
                        imageData.setLength(0);
                    }
                    continue;
                }
                if (message.startsWith("/")) {
                    handleCommand(message);
                } else {
                    String broadcastMessage = "[" + username + "]: " + message;
                    String logMsg = message.length() > 50 ? message.substring(0, 50) + "..." : message;
                    server.logMessage("[" + username + " (" + clientId + ")]: " + logMsg);
                    server.broadcastMessage(broadcastMessage, clientId);
                }
            }
        } catch (SocketTimeoutException e) {
            // This is not an error. It's an expected outcome for a probe or inactive client.
            // We simply let the method end, and the finally block will handle cleanup silently.
            server.logMessage("A connection [ID:" + clientId + "] timed out before providing a username. Likely a network probe.");

        } catch (SocketException e) {
            // Only log if the user was legitimate (not "Unknown")
            if (this.username != null) {
                server.logMessage("Client " + getUsername() + " [ID:" + clientId + "] connection closed/reset.");
            }
        } catch (IOException e) {
            if (this.username != null) {
                server.logMessage("Client " + getUsername() + " [ID:" + clientId + "] disconnected unexpectedly");
            }
        } finally {
            cleanup();
        }
    }


    private void handleCommand(String message) {
        // --- ADDED: Handle the start of an image transfer ---
        if (message.equals("/img_start")) {
            this.isReceivingImage = true;
            this.imageData.setLength(0); // Ensure the builder is clear.
            server.logMessage("[" + username + " (" + clientId + ")]: [IMAGE START]");
            return; // Exit as this is the only action needed.
        }
        // ----------------------------------------------------

        // This is your previous command handling, with pong moved inside and the old /img removed.
        if (message.equalsIgnoreCase("/pong")) {
            // It's just a pong, lastPongTime is already updated, do nothing.
        } else if (message.startsWith("/nick ") || message.startsWith("/name ")) {
            String newNickname = message.substring(6).trim();
            handleNicknameChange(newNickname);
        } else if (message.startsWith("/setstatus ")) {
            String newStatus = message.substring("/setstatus ".length()).trim();
            if (newStatus.equals("busy") || newStatus.equals("available")) {
                this.setStatus(newStatus);
                String statusUpdateMessage = "/statusupdate " + this.getClientId() + " " + newStatus;
                server.broadcastToAll(statusUpdateMessage);
                server.logMessage("User " + username + " status changed to: " + newStatus);
            }
        } else if (message.equalsIgnoreCase("/listusers")) {
            server.logMessage("User " + username + " requested the user list.");
            String userListJson = server.getUserListAsJson();
            sendMessage("/userlist " + userListJson);
        } else if (message.equalsIgnoreCase("/pingtest")) {
            sendMessage("/pongtest");
        } else if (message.startsWith("/id")) {
            sendMessage("id -> " + clientId);
        }
    }
    public long getLastPongTime() {
        return lastPongTime.get();
    }
    public void sendPing() {
        sendMessage("/ping");
    }
    public String getStatus() {
        return status;
    }
    public void setStatus(String newStatus) {
        this.status = newStatus;
    }
    private void setupUsername() throws IOException {
        String proposedUsername;
        while ((proposedUsername = reader.readLine()) != null) {
            proposedUsername = proposedUsername.trim();
            if (proposedUsername.startsWith("/nick ") || proposedUsername.startsWith("/name ") || proposedUsername.startsWith("/user ")) {
                proposedUsername = proposedUsername.substring(6).trim();
            }
            while (proposedUsername.startsWith("/")) {
                proposedUsername = proposedUsername.substring(1).trim();
            }
            if (proposedUsername.isEmpty() || proposedUsername.length() > 20 || !proposedUsername.matches("^[a-zA-Z0-9\\s\u0600-\u06FF_-]+$")) {
                writer.println("Invalid username. Must be 1-20 chars and can contain letters (incl. Arabic), numbers, spaces, _, -.");
                continue;
            }
            if (server.isUsernameAvailable(proposedUsername)) {
                claimUsername(proposedUsername);
                break;
            } else {
                ClientHandler oldClient = server.getClientByUsername(proposedUsername);
                if (oldClient != null) {
                    server.logMessage("Kicking confirmed ghost session for '" + proposedUsername + "' to allow reconnect.");
                    oldClient.cleanup();
                    try { Thread.sleep(250); } catch (InterruptedException ignored) {}
                    claimUsername(proposedUsername);
                    break;
                } else {
                    writer.println("Username '" + proposedUsername + "' is already taken. Please choose another:");
                }
            }
        }
    }
    public Socket getSocket() {
        return this.clientSocket;
    }
    private void claimUsername(String nameToClaim) {
        this.username = nameToClaim;
        server.addUsername(this.username);
        writer.println("Username successfully set to " + this.username);
        server.logMessage("Username set: " + this.username + " [ID:" + this.clientId + "]");
        String joinMessage = "*** " + this.username + " (ID:" + this.clientId + ") has joined the chat ***\n";
        server.broadcastMessage(joinMessage, this.clientId);
    }
    private void handleNicknameChange(String newNickname) {
        if (newNickname.isEmpty() || newNickname.length() > 20 || !newNickname.matches("^[a-zA-Z0-9\\s\u0600-\u06FF_-]+$")) {
            sendMessage("Invalid new username.");
            return;
        }
        if (newNickname.equals(username)) {
            sendMessage("You are already using that nickname.");
            return;
        }
        if (!server.isUsernameAvailable(newNickname)) {
            sendMessage("Username '" + newNickname + "' is already taken.");
            return;
        }
        String oldUsername = this.username;
        server.removeUsername(oldUsername);
        this.username = newNickname;
        server.addUsername(newNickname);
        String changeMessage = "* " + oldUsername + " CHANGED NAME TO -> " + newNickname + " *";
        server.broadcastToAll(changeMessage);
        server.logMessage("Nickname changed: " + oldUsername + " -> " + newNickname + " [ID:" + clientId + "]");
    }
    public void sendMessage(String message) {
        if (writer != null) {
            writer.println(message);
        }
    }
    public void cleanup() {
        try {
            server.removeClient(clientId);
            if (clientSocket != null && !clientSocket.isClosed()) {
                clientSocket.close();
            }
        } catch (IOException e) {
            server.logMessage("Error during cleanup for client " + clientId + ": " + e.getMessage());
        }
    }
    public String getUsername() {
        return username != null ? username : "Unknown";
    }
    public String getClientAddress() { return clientAddress; }
    public String getClientId() { return clientId; }
}