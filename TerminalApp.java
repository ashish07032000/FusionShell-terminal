import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.CharacterIterator;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Java Terminal - A desktop terminal emulator application
 * Double-click the JAR file to run
 * Double-click the JAR file to run_test
 */
public class TerminalApp extends JFrame {

    private static final String VERSION = "1.5.1";
    private JTextPane outputArea;
    private JTextField inputField;
    private StyledDocument doc;
    private String currentDirectory;
    private List<String> commandHistory;
    private int historyIndex;
    private List<String> tabCompletionMatches;
    private int tabCompletionIndex;
    private String tabCompletionPrefix;

    // Process control
    private volatile Process currentProcess;

    // Color scheme
    private static final Color BG_COLOR = new Color(12, 12, 12);
    private static final Color TEXT_COLOR = new Color(0, 255, 0);
    private static final Color INPUT_BG = new Color(20, 20, 20);
    private static final Color ERROR_COLOR = new Color(255, 85, 85);
    private static final Color INFO_COLOR = new Color(100, 200, 255);
    private static final Color SUGGESTION_COLOR = new Color(255, 255, 100);
    private static final Color HISTORY_COLOR = new Color(150, 150, 150);

    public TerminalApp() {
        super("Java Terminal v" + VERSION);

        currentDirectory = System.getProperty("user.dir");
        commandHistory = new ArrayList<>();
        historyIndex = 0;
        tabCompletionMatches = new ArrayList<>();
        tabCompletionIndex = 0;

        initializeUI();
        printWelcome();
        printPrompt();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                SwingUtilities.invokeLater(() -> {
                    inputField.requestFocusInWindow();
                    inputField.setFocusable(true);
                });
            }
        });
    }

    private void initializeUI() {
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(950, 650);
        setLocationRelativeTo(null);

        JPanel mainPanel = new JPanel(new BorderLayout(0, 0));
        mainPanel.setBackground(BG_COLOR);

        outputArea = new JTextPane();
        outputArea.setBackground(BG_COLOR);
        outputArea.setForeground(TEXT_COLOR);
        outputArea.setFont(new Font("Consolas", Font.PLAIN, 14));
        outputArea.setEditable(false);
        outputArea.setCaretColor(TEXT_COLOR);
        doc = outputArea.getStyledDocument();

        outputArea.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                inputField.requestFocusInWindow();
            }
        });

        JScrollPane scrollPane = new JScrollPane(outputArea);
        scrollPane.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        scrollPane.setBackground(BG_COLOR);

        JPanel inputPanel = new JPanel(new BorderLayout(5, 0));
        inputPanel.setBackground(INPUT_BG);
        inputPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JLabel promptLabel = new JLabel(">");
        promptLabel.setForeground(TEXT_COLOR);
        promptLabel.setFont(new Font("Consolas", Font.BOLD, 14));

        inputField = new JTextField();
        inputField.setBackground(INPUT_BG);
        inputField.setForeground(TEXT_COLOR);
        inputField.setFont(new Font("Consolas", Font.PLAIN, 14));
        inputField.setCaretColor(TEXT_COLOR);
        inputField.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        inputField.setFocusable(true);
        inputField.setFocusTraversalKeysEnabled(false); // CRITICAL FIX: Allows TAB to be captured

        inputPanel.add(promptLabel, BorderLayout.WEST);
        inputPanel.add(inputField, BorderLayout.CENTER);

        mainPanel.add(scrollPane, BorderLayout.CENTER);
        mainPanel.add(inputPanel, BorderLayout.SOUTH);

        add(mainPanel);

        inputField.addActionListener(e -> processCommand());

        inputField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                // Ctrl+C (Interrupt)
                if (e.getKeyCode() == KeyEvent.VK_C && (e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                    if (currentProcess != null && currentProcess.isAlive()) {
                        currentProcess.destroy();
                        appendText("^C\n", ERROR_COLOR);
                        e.consume();
                        return;
                    }
                }

                // Ctrl+L (Clear Screen)
                if (e.getKeyCode() == KeyEvent.VK_L && (e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                    clearScreen();
                    e.consume();
                    return;
                }

                // Ctrl+D (Exit)
                if (e.getKeyCode() == KeyEvent.VK_D && (e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                    System.exit(0);
                    return;
                }

                if (e.getKeyCode() == KeyEvent.VK_UP) {
                    navigateHistory(-1);
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DOWN) {
                    navigateHistory(1);
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_TAB) {
                    performTabCompletion();
                    e.consume();
                } else {
                    tabCompletionMatches.clear();
                    tabCompletionIndex = 0;
                }
            }
        });
    }

    private void printWelcome() {
        appendText("==========================================================\n", INFO_COLOR);
        appendText("         Java Terminal Emulator v" + VERSION + "\n", INFO_COLOR);
        appendText("         Ctrl+L: Clear | Ctrl+D: Exit | Ctrl+C: Cancel\n", INFO_COLOR);
        appendText("         Supports: ls -lrth, mkdir 'name', etc.\n", INFO_COLOR);
        appendText("==========================================================\n\n", INFO_COLOR);
    }

    private void printPrompt() {
        appendText(currentDirectory + "> ", TEXT_COLOR);
    }

    // --- PARSING HELPER ---
    private List<String> parseTokens(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inDoubleQuote = false;
        boolean inSingleQuote = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote;
            } else if (c == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote;
            } else if (c == ' ' && !inDoubleQuote && !inSingleQuote) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    // --- TAB COMPLETION ---
    private void performTabCompletion() {
        String currentText = inputField.getText();

        if (tabCompletionMatches.isEmpty()) {
            tabCompletionPrefix = currentText; // Save state

            // 1. Extract the partial token to complete
            int lastSpaceIndex = -1;
            boolean inQuote = false;
            char quoteChar = 0;

            for (int i = 0; i < currentText.length(); i++) {
                char c = currentText.charAt(i);
                if ((c == '"' || c == '\'') && !inQuote) {
                    inQuote = true;
                    quoteChar = c;
                } else if (c == quoteChar && inQuote) {
                    inQuote = false;
                } else if (c == ' ' && !inQuote) {
                    lastSpaceIndex = i;
                }
            }

            String tokenToComplete = currentText.substring(lastSpaceIndex + 1);
            String rawPrefix = tokenToComplete;

            // Strip leading quote for matching
            String cleanPrefix = rawPrefix;
            if (cleanPrefix.startsWith("\"") || cleanPrefix.startsWith("'")) {
                cleanPrefix = cleanPrefix.substring(1);
            }

            // 2. Separate into Directory + Filename part
            File searchDir = new File(currentDirectory);
            String filePart = cleanPrefix;
            String dirPart = "";

            int lastSep = Math.max(cleanPrefix.lastIndexOf('/'), cleanPrefix.lastIndexOf('\\'));

            if (lastSep != -1) {
                dirPart = cleanPrefix.substring(0, lastSep + 1);
                filePart = cleanPrefix.substring(lastSep + 1);

                File potentialDir = new File(currentDirectory, dirPart);
                if (potentialDir.exists() && potentialDir.isDirectory()) {
                    searchDir = potentialDir;
                } else {
                    return; // Invalid path
                }
            }

            // 3. Find matches
            File[] files = searchDir.listFiles();
            if (files == null)
                return;

            for (File f : files) {
                if (f.getName().toLowerCase().startsWith(filePart.toLowerCase())) {
                    String completion = dirPart + f.getName();
                    if (f.isDirectory())
                        completion += File.separator;
                    tabCompletionMatches.add(completion);
                }
            }
            Collections.sort(tabCompletionMatches);

            if (tabCompletionMatches.isEmpty())
                return;

            if (tabCompletionMatches.size() > 1) {
                appendText("\n", TEXT_COLOR);
                appendText("Suggestions:\n", SUGGESTION_COLOR);
                for (String m : tabCompletionMatches) {
                    appendText("  " + m + "\n", SUGGESTION_COLOR);
                }
                printPrompt();
                appendText(currentText, TEXT_COLOR);
            }
        }

        if (!tabCompletionMatches.isEmpty()) {
            String match = tabCompletionMatches.get(tabCompletionIndex);

            int lastSpaceIndex = -1;
            boolean inQuote = false;
            char quoteChar = 0;

            for (int i = 0; i < tabCompletionPrefix.length(); i++) {
                char c = tabCompletionPrefix.charAt(i);
                if ((c == '"' || c == '\'') && !inQuote) {
                    inQuote = true;
                    quoteChar = c;
                } else if (c == quoteChar && inQuote) {
                    inQuote = false;
                } else if (c == ' ' && !inQuote) {
                    lastSpaceIndex = i;
                }
            }

            String baseToKeep = tabCompletionPrefix.substring(0, lastSpaceIndex + 1);

            String finalToken = match;
            if (finalToken.contains(" ")) {
                finalToken = "\"" + finalToken + "\"";
            }

            inputField.setText(baseToKeep + finalToken);
            tabCompletionIndex = (tabCompletionIndex + 1) % tabCompletionMatches.size();
        }
    }

    private void processCommand() {
        String command = inputField.getText().trim();
        inputField.setText("");

        tabCompletionMatches.clear();
        tabCompletionIndex = 0;

        if (command.isEmpty()) {
            printPrompt();
            return;
        }

        appendText(command + "\n", TEXT_COLOR);
        commandHistory.add(command);
        historyIndex = commandHistory.size();

        // --- COMMAND PROCESSING ---
        List<String> tokens = parseTokens(command);
        if (tokens.isEmpty())
            return;
        String cmdName = tokens.get(0).toLowerCase();

        if (cmdName.equals("exit") || cmdName.equals("quit")) {
            appendText("Goodbye!\n", INFO_COLOR);
            System.exit(0);
            return;
        }

        if (handleBuiltInCommand(tokens, command)) {
            printPrompt();
            return;
        }

        executeCommand(command);
    }

    private boolean handleBuiltInCommand(List<String> parts, String rawCommand) {
        String cmd = parts.get(0).toLowerCase();

        switch (cmd) {
            case "help":
                printHelp();
                return true;
            case "clear":
            case "cls":
                clearScreen();
                return true;
            case "cd":
                changeDirectory(parts);
                return true;
            case "pwd":
                appendText(currentDirectory + "\n", TEXT_COLOR);
                return true;
            case "history":
                printHistory();
                return true;
            case "version":
                appendText("Java Terminal Emulator v" + VERSION + "\n", INFO_COLOR);
                appendText("Java Version: " + System.getProperty("java.version") + "\n", TEXT_COLOR);
                return true;
            case "echo":
                if (rawCommand.length() > 5)
                    appendText(rawCommand.substring(5) + "\n", TEXT_COLOR);
                else
                    appendText("\n", TEXT_COLOR);
                return true;
            default:
                return false;
        }
    }

    private void executeCommand(String command) {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            if (processInternalLinuxCommands(command))
                return;
            command = translateToWindows(command);
        }

        final String finalCommand = command;

        SwingWorker<Void, String> worker = new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                try {
                    ProcessBuilder processBuilder;
                    if (os.contains("win")) {
                        processBuilder = new ProcessBuilder("cmd.exe", "/c", finalCommand);
                    } else {
                        processBuilder = new ProcessBuilder("sh", "-c", finalCommand);
                    }

                    processBuilder.directory(new File(currentDirectory));
                    processBuilder.redirectErrorStream(true);

                    Process process = processBuilder.start();
                    currentProcess = process;

                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(process.getInputStream()));

                    String line;
                    while ((line = reader.readLine()) != null) {
                        publish(line);
                    }

                    int exitCode = process.waitFor();
                    currentProcess = null;
                } catch (IOException e) {
                    publish("Error executing command: " + e.getMessage());
                } catch (InterruptedException e) {
                    publish("Command interrupted.");
                    Thread.currentThread().interrupt();
                }
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String line : chunks) {
                    appendText(line + "\n", TEXT_COLOR);
                }
            }

            @Override
            protected void done() {
                currentProcess = null;
                printPrompt();
                inputField.requestFocusInWindow();
            }
        };

        worker.execute();
    }

    private String translateToWindows(String cmd) {
        List<String> tokens = parseTokens(cmd);
        if (tokens.isEmpty())
            return cmd;
        String base = tokens.get(0).toLowerCase();

        switch (base) {
            case "grep":
                return cmd.replace("grep", "findstr");
            case "nano":
            case "vi":
            case "vim":
                return cmd.replace(base, "notepad");
            case "reboot":
                return "shutdown /r /t 0";
            case "shutdown":
                if (cmd.contains("now"))
                    return "shutdown /s /t 0";
                return "shutdown /s";
            case "ifconfig":
            case "ip":
                return "ipconfig";
            case "whoami":
                return "whoami";
            default:
                return cmd;
        }
    }

    private boolean processInternalLinuxCommands(String cmd) {
        List<String> parts = parseTokens(cmd);
        if (parts.isEmpty())
            return false;
        String base = parts.get(0).toLowerCase();

        try {
            switch (base) {
                case "ls":
                    handleLs(parts);
                    return true;
                case "touch":
                    handleTouch(parts);
                    return true;
                case "rm":
                    handleRm(parts);
                    return true;
                case "cat":
                    handleCat(parts);
                    return true;
                case "mkdir":
                    handleMkdir(parts);
                    return true;
                case "cp":
                    handleCp(parts);
                    return true;
                case "mv":
                    handleMv(parts);
                    return true;
                case "apt":
                case "chmod":
                case "chown":
                case "systemctl":
                    appendText("Command '" + base + "' is Linux-specific (not available on Windows).\n", INFO_COLOR);
                    return true;
            }
        } catch (Exception e) {
            appendText("Error: " + e.getMessage() + "\n", ERROR_COLOR);
            return true;
        }
        return false;
    }

    // --- ENHANCED LS COMMAND ---
    private void handleLs(List<String> parts) {
        File dir = new File(currentDirectory);
        File[] files = dir.listFiles();
        if (files == null)
            return;

        // Parse flags properly
        boolean longFormat = false; // -l
        boolean reverse = false; // -r
        boolean timeSort = false; // -t
        boolean human = false; // -h
        boolean all = false; // -a

        for (String part : parts) {
            if (part.startsWith("-")) {
                if (part.contains("l"))
                    longFormat = true;
                if (part.contains("r"))
                    reverse = true;
                if (part.contains("t"))
                    timeSort = true;
                if (part.contains("h"))
                    human = true;
                if (part.contains("a"))
                    all = true;
            }
        }

        List<File> fileList = new ArrayList<>(Arrays.asList(files));

        // Sorting
        if (timeSort) {
            fileList.sort((f1, f2) -> Long.compare(f2.lastModified(), f1.lastModified())); // Newest first
        } else {
            fileList.sort(Comparator.comparing(File::getName));
        }

        if (reverse) {
            Collections.reverse(fileList);
        }

        SimpleDateFormat sdf = new SimpleDateFormat("MMM dd HH:mm");

        if (longFormat) {
            appendText("Mode     Size      Modified         Name\n", INFO_COLOR);
            appendText("----     ----      --------         ----\n", INFO_COLOR);
        }

        for (File f : fileList) {
            if (f.isHidden() && !all)
                continue;

            String name = f.getName();
            if (f.isDirectory())
                name += "/";

            if (longFormat) {
                String mode = f.isDirectory() ? "drw-r--" : "-rw-r--";
                String sizeStr;
                if (human) {
                    sizeStr = humanReadableByteCountBin(f.length());
                } else {
                    sizeStr = String.valueOf(f.length());
                }

                String dateStr = sdf.format(new Date(f.lastModified()));

                String line = String.format("%s  %-9s %s    %s", mode, sizeStr, dateStr, name);

                Color col = f.isDirectory() ? SUGGESTION_COLOR : TEXT_COLOR;
                appendText(line + "\n", col);
            } else {
                Color col = f.isDirectory() ? SUGGESTION_COLOR : TEXT_COLOR;
                appendText(name + "  ", col);
            }
        }
        if (!longFormat)
            appendText("\n", TEXT_COLOR);
    }

    // Helper for human readable size
    private static String humanReadableByteCountBin(long bytes) {
        long absB = bytes == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(bytes);
        if (absB < 1024) {
            return bytes + " B";
        }
        long value = absB;
        CharacterIterator ci = new java.text.StringCharacterIterator("KMGTPE");
        for (int i = 40; i >= 0 && absB > 0xfffccccccccccccL >> i; i -= 10) {
            value >>= 10;
            ci.next();
        }
        value *= Long.signum(bytes);
        return String.format("%.1f %ciB", value / 1024.0, ci.current());
    }

    private void handleTouch(List<String> parts) throws IOException {
        if (parts.size() < 2) {
            appendText("usage: touch <filename>\n", ERROR_COLOR);
            return;
        }
        // Support multiple files? Just first for now
        File f = new File(currentDirectory, parts.get(1));
        if (f.createNewFile())
            appendText("Created file: " + parts.get(1) + "\n", TEXT_COLOR);
        else {
            f.setLastModified(System.currentTimeMillis());
            appendText("Updated timestamp: " + parts.get(1) + "\n", TEXT_COLOR);
        }
    }

    private void handleRm(List<String> parts) {
        if (parts.size() < 2) {
            appendText("usage: rm [-rf] <filename>\n", ERROR_COLOR);
            return;
        }
        // Detect flags vs file
        // Simple heuristic: last arg is file? Or scan
        String target = parts.get(parts.size() - 1);
        boolean recursive = parts.contains("-r") || parts.contains("-rf");

        File f = new File(currentDirectory, target);
        // Handle quotes (parsed tokens already removed them, so clean)

        if (!f.exists()) {
            appendText("rm: " + target + ": No such file\n", ERROR_COLOR);
            return;
        }

        if (f.isDirectory()) {
            if (recursive) {
                deleteDir(f);
                appendText("Removed directory: " + target + "\n", TEXT_COLOR);
            } else {
                appendText("rm: " + target + ": Is a directory (use -r)\n", ERROR_COLOR);
            }
        } else {
            if (f.delete())
                appendText("Removed file: " + target + "\n", TEXT_COLOR);
            else
                appendText("rm: Failed to delete " + target + "\n", ERROR_COLOR);
        }
    }

    private void deleteDir(File dir) {
        File[] files = dir.listFiles();
        if (files != null)
            for (File f : files)
                deleteDir(f);
        dir.delete();
    }

    private void handleCat(List<String> parts) {
        if (parts.size() < 2) {
            appendText("usage: cat <filename>\n", ERROR_COLOR);
            return;
        }
        File f = new File(currentDirectory, parts.get(1));
        if (!f.exists() || f.isDirectory()) {
            appendText("cat: No such file\n", ERROR_COLOR);
            return;
        }

        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null)
                appendText(line + "\n", TEXT_COLOR);
        } catch (IOException e) {
            appendText("Error: " + e.getMessage() + "\n", ERROR_COLOR);
        }
    }

    private void handleMkdir(List<String> parts) {
        if (parts.size() < 2)
            return;
        String name = parts.get(parts.size() - 1);
        if (new File(currentDirectory, name).mkdirs())
            appendText("Created directory: " + name + "\n", TEXT_COLOR);
    }

    private void handleCp(List<String> parts) throws IOException {
        if (parts.size() < 3)
            return;
        java.nio.file.Files.copy(new File(currentDirectory, parts.get(1)).toPath(),
                new File(currentDirectory, parts.get(2)).toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        appendText("Copied " + parts.get(1) + " to " + parts.get(2) + "\n", TEXT_COLOR);
    }

    private void handleMv(List<String> parts) throws IOException {
        if (parts.size() < 3)
            return;
        java.nio.file.Files.move(new File(currentDirectory, parts.get(1)).toPath(),
                new File(currentDirectory, parts.get(2)).toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        appendText("Moved " + parts.get(1) + " to " + parts.get(2) + "\n", TEXT_COLOR);
    }

    private void printHelp() {
        appendText("\n==========================================================\n", INFO_COLOR);
        appendText("                  Built-in Commands\n", INFO_COLOR);
        appendText("==========================================================\n", INFO_COLOR);
        appendText("  ls -lrth  - List files (Long, Reverse, Time, Human)\n", TEXT_COLOR);
        appendText("  touch     - Create file\n", TEXT_COLOR);
        appendText("  rm        - Remove file/directory\n", TEXT_COLOR);
        appendText("  cat       - Read file\n", TEXT_COLOR);
        appendText("  grep      - Search text\n", TEXT_COLOR);
        appendText("  Ctrl+L    - Clear Screen\n", TEXT_COLOR);
        appendText("  Ctrl+C    - Interrupt Process\n", TEXT_COLOR);
        appendText("==========================================================\n\n", INFO_COLOR);
    }

    private void clearScreen() {
        outputArea.setText("");
        printWelcome();
    }

    private void changeDirectory(List<String> parts) {
        if (parts.size() < 2)
            return;

        String newDir;
        if (parts.size() > 2) {
            // Heuristic: If multiple parts but no quotes detected initially (via
            // parseTokens),
            // it means user typed: cd my folder name
            // AND they were split.
            // We can try to join them to be friendly for 'cd' specific behavior.
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < parts.size(); i++) {
                sb.append(parts.get(i));
                if (i < parts.size() - 1)
                    sb.append(" ");
            }
            newDir = sb.toString();
        } else {
            newDir = parts.get(1);
        }

        if (newDir.equals("~"))
            newDir = System.getProperty("user.home");

        File targetDir;
        if (new File(newDir).isAbsolute())
            targetDir = new File(newDir);
        else
            targetDir = new File(currentDirectory, newDir);

        try {
            targetDir = targetDir.getCanonicalFile();
            if (targetDir.exists() && targetDir.isDirectory()) {
                currentDirectory = targetDir.getAbsolutePath();
            } else {
                appendText("cd: No such directory: " + newDir + "\n", ERROR_COLOR);
            }
        } catch (IOException e) {
            appendText("Error: " + e.getMessage() + "\n", ERROR_COLOR);
        }
    }

    private void printHistory() {
        appendText("\nCommand History:\n", INFO_COLOR);
        for (int i = 0; i < commandHistory.size(); i++) {
            appendText(String.format("%4d  %s\n", i + 1, commandHistory.get(i)), TEXT_COLOR);
        }
        appendText("\n", TEXT_COLOR);
    }

    private void navigateHistory(int direction) {
        if (commandHistory.isEmpty())
            return;
        historyIndex += direction;
        if (historyIndex < 0)
            historyIndex = 0;
        if (historyIndex >= commandHistory.size()) {
            historyIndex = commandHistory.size();
            inputField.setText("");
            return;
        }
        String cmd = commandHistory.get(historyIndex);
        inputField.setText(cmd);
    }

    private void appendText(String text, Color color) {
        SwingUtilities.invokeLater(() -> {
            try {
                SimpleAttributeSet attrs = new SimpleAttributeSet();
                StyleConstants.setForeground(attrs, color);
                doc.insertString(doc.getLength(), text, attrs);
                outputArea.setCaretPosition(doc.getLength());
            } catch (BadLocationException e) {
                e.printStackTrace();
            }
        });
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
        }
        SwingUtilities.invokeLater(() -> {
            TerminalApp terminal = new TerminalApp();
            terminal.setVisible(true);
        });
    }
}
