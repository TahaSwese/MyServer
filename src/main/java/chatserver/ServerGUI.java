package chatserver;

//this is ServerGUI.java
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import javax.swing.Timer;

public class ServerGUI extends JFrame {
    private final JButton startButton;
    private final JButton stopButton;
    private final JButton kickButton;
    private final JTextArea logArea;
    private final JList<String> userList;
    private final DefaultListModel<String> userListModel;

    private ChatServer chatServer;
    private static final int PORT = 7777;

    public ServerGUI() {
        setTitle("Java Chat Server");
        setSize(800, 600);
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLocationRelativeTo(null);

        // MENU BAR FOR THEME CHANGER
        JMenuBar menuBar = new JMenuBar();
        JMenu themeMenu = new JMenu("Theme");
        JMenuItem lightThemeItem = new JMenuItem("Light Theme");
        JMenuItem darkThemeItem = new JMenuItem("Dark Theme");
        lightThemeItem.addActionListener(e -> changeTheme(new FlatLightLaf()));
        darkThemeItem.addActionListener(e -> changeTheme(new FlatDarkLaf()));
        themeMenu.add(lightThemeItem);
        themeMenu.add(darkThemeItem);
        menuBar.add(themeMenu);
        setJMenuBar(menuBar);
        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBorder(new EmptyBorder(10, 10, 10, 10));
        setContentPane(mainPanel);

        // --- Top Control Panel ---
        JPanel controlPanel = new JPanel();
        startButton = new JButton("Start Server");
        stopButton = new JButton("Stop Server");
        stopButton.setEnabled(false);
        controlPanel.add(startButton);
        controlPanel.add(stopButton);
        mainPanel.add(controlPanel, BorderLayout.NORTH);

        // --- Center Log Area ---
        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
        JScrollPane logScrollPane = new JScrollPane(logArea);
        mainPanel.add(logScrollPane, BorderLayout.CENTER);

        // --- Right User List Panel ---
        JPanel userPanel = new JPanel(new BorderLayout(5, 5));
        userPanel.setPreferredSize(new Dimension(200, 0));
        userPanel.add(new JLabel("Connected Users:"), BorderLayout.NORTH);
        userListModel = new DefaultListModel<>();
        userList = new JList<>(userListModel);
        JScrollPane userScrollPane = new JScrollPane(userList);
        userPanel.add(userScrollPane, BorderLayout.CENTER);

        kickButton = new JButton("Kick Selected User");
        userPanel.add(kickButton, BorderLayout.SOUTH);
        kickButton.setEnabled(false); // Make sure it starts disabled

        mainPanel.add(userPanel, BorderLayout.EAST);

        // --- Action Listeners ---
        startButton.addActionListener(e -> startServerAction());
        stopButton.addActionListener(e -> stopServerAction());
        kickButton.addActionListener(e -> kickUserAction());
        setupAutoLogClearing();

        // --- Window Closing Listener ---
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                // The isRunning check in ChatServer needs to be public for this
                if (chatServer != null && chatServer.isRunning()) {
                    int confirmed = JOptionPane.showConfirmDialog(
                            ServerGUI.this,
                            "The server is still running. Are you sure you want to stop it and exit?",
                            "Exit Confirmation",
                            JOptionPane.YES_NO_OPTION);

                    if (confirmed == JOptionPane.YES_OPTION) {
                        stopServerAction();
                        dispose();
                        System.exit(0);
                    }
                } else {
                    dispose();
                    System.exit(0);
                }
            }
        });
    }

    // This new method sets up and starts the timer.
    private void setupAutoLogClearing() {
        int delay = 120 * 1000;
        Timer logClearTimer = new Timer(delay, e -> {
            logArea.setText("");
            log("Logs cleared automatically.\n");
        });

        logClearTimer.setRepeats(true);
        logClearTimer.start();
    }

    // --- NEW: METHOD TO CHANGE THE LOOK AND FEEL ---
    private void changeTheme(LookAndFeel laf) {
        try {
            UIManager.setLookAndFeel(laf);
            // Update the UI of the entire application to reflect the new theme
            SwingUtilities.updateComponentTreeUI(this);
        } catch (UnsupportedLookAndFeelException e) {
            log("Error: Theme not supported. " + e.getMessage());
        }
    }

    private void log(String message) {
        SwingUtilities.invokeLater(() -> {
            logArea.append(message + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    private void updateUserList(List<String> users) {
        SwingUtilities.invokeLater(() -> {
            userListModel.clear();
            users.forEach(userListModel::addElement);
        });
    }

    private void startServerAction() {
        chatServer = new ChatServer(PORT, this::log, this::updateUserList);
        chatServer = new ChatServer(PORT, this::log, this::updateUserList);
        chatServer.startServer();

        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        kickButton.setEnabled(true);
    }

    private void stopServerAction() {
        if (chatServer != null) {
            chatServer.stopServer();
        }
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        kickButton.setEnabled(false);
    }

    private void kickUserAction() {
        String selectedUser = userList.getSelectedValue();
        if (selectedUser == null) {
            JOptionPane.showMessageDialog(this, "Please select a user to kick.", "No User Selected", JOptionPane.WARNING_MESSAGE);
            return;
        }

        String usernameToKick = selectedUser.split(" \\[ID:")[0];

        int confirmed = JOptionPane.showConfirmDialog(
                this,
                "Are you sure you want to kick " + usernameToKick + "?",
                "Kick Confirmation",
                JOptionPane.YES_NO_OPTION);

        if (confirmed == JOptionPane.YES_OPTION && chatServer != null) {
            chatServer.kickUser(usernameToKick);
        }
    }

    public static void main(String[] args) {
        // --- MODIFIED: SET INITIAL THEME BEFORE CREATING THE GUI ---
        // This ensures the application starts with a nice, modern look.
        FlatLightLaf.setup();

        SwingUtilities.invokeLater(() -> {
            ServerGUI gui = new ServerGUI();
            gui.setVisible(true);
        });
    }
}