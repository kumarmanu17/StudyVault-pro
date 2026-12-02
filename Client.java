import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Scanner;

/**
 * StudyVault Pro - Stage 9: TCP File Client with Download History
 * Preserves Stage 1-8 menu, protocol, live progress bar, .part resume support,
 * and SHA-256 verification while logging successful downloads to DownloadHistory.txt.
 */
public class Client {

    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 5003;
    private static final String HISTORY_FILE = "DownloadHistory.txt";
    private static final int BUFFER_SIZE = 4096;
    private static final int PROGRESS_BAR_WIDTH = 20;
    private static final DateTimeFormatter HISTORY_DATE_FORMAT = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    public static void main(String[] args) {
        System.out.println("====================================================");
        System.out.println("   StudyVault Pro - TCP File Client (Stage 9)       ");
        System.out.println("====================================================");

        // Save all downloaded files in the actual Windows user Downloads folder
        Path downloadsRoot = Paths.get(System.getProperty("user.home"), "Downloads")
                .toAbsolutePath()
                .normalize();
        Path historyFilePath = resolveApplicationBaseDir().resolve(HISTORY_FILE).normalize();
        try {
            if (!Files.exists(downloadsRoot)) {
                Files.createDirectories(downloadsRoot);
            }
        } catch (IOException e) {
            System.err.println("[CLIENT ERROR] Unable to access or create Downloads folder ("
                    + downloadsRoot + "): " + e.getMessage());
            return;
        }
        System.out.println("[CLIENT] Download folder: " + downloadsRoot);

        try (Scanner scanner = new Scanner(System.in)) {
            System.out.print("Enter server IP address (press Enter for " + DEFAULT_HOST + "): ");
            if (!scanner.hasNextLine()) {
                return;
            }
            String serverIp = scanner.nextLine().trim();
            if (serverIp.isEmpty()) {
                serverIp = DEFAULT_HOST;
            }

            int port = readPort(scanner);

            System.out.println("[CLIENT] Connecting to " + serverIp + ":" + port + "...");

            try (
                Socket socket = new Socket(serverIp, port);
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                DataInputStream in = new DataInputStream(socket.getInputStream())
            ) {
                System.out.println("[CLIENT] Connected to server successfully!");
                runMenuLoop(scanner, out, in, downloadsRoot, historyFilePath);
                System.out.println("[CLIENT] Closing connection...");
            } catch (UnknownHostException e) {
                System.err.println("[CLIENT ERROR] Could not resolve host: " + serverIp);
            } catch (EOFException e) {
                System.err.println("[CLIENT ERROR] Connection closed unexpectedly by server: " + e.getMessage());
            } catch (IOException e) {
                System.err.println("[CLIENT ERROR] Connection or I/O error: " + e.getMessage());
            }
        }

        System.out.println("[CLIENT] Client exited.");
    }

    /**
     * Displays the terminal menu and executes user actions over the open TCP connection.
     */
    private static void runMenuLoop(
            Scanner scanner,
            DataOutputStream out,
            DataInputStream in,
            Path downloadsRoot,
            Path historyFilePath) throws IOException {

        boolean running = true;
        while (running) {
            System.out.println("\n===== STUDYVAULT PRO =====\n");
            System.out.println("1. View available files");
            System.out.println("2. Search files");
            System.out.println("3. Download a file");
            System.out.println("4. View download history");
            System.out.println("5. Exit");
            System.out.print("\nEnter your choice: ");

            if (!scanner.hasNextLine()) {
                break;
            }
            String choice = scanner.nextLine().trim();

            switch (choice) {
                case "1":
                    requestFileList(out, in);
                    break;
                case "2":
                    requestFileSearch(scanner, out, in);
                    break;
                case "3":
                    requestFileDownload(scanner, out, in, downloadsRoot, historyFilePath);
                    break;
                case "4":
                    viewDownloadHistory(historyFilePath);
                    break;
                case "5":
                    out.writeUTF("EXIT");
                    out.flush();
                    String bye = in.readUTF();
                    System.out.println("[CLIENT] Server says: " + bye);
                    running = false;
                    break;
                default:
                    System.out.println("[CLIENT ERROR] Invalid choice \"" + choice
                            + "\". Please enter 1, 2, 3, 4, or 5.");
                    break;
            }
        }
    }

    /**
     * Option 1: Sends LIST and displays all available files on the server.
     */
    private static void requestFileList(DataOutputStream out, DataInputStream in) throws IOException {
        out.writeUTF("LIST");
        out.flush();

        int count = in.readInt();
        System.out.println("\n--- Available Files in ServerFiles (" + count + ") ---");
        if (count <= 0) {
            System.out.println("No files are currently available on the server.");
            return;
        }

        for (int i = 1; i <= count; i++) {
            String filename = in.readUTF();
            long size = in.readLong();
            System.out.println(i + ". " + filename + " (" + size + " bytes)");
        }
    }

    /**
     * Option 2: Prompts for a keyword, sends SEARCH, and displays matching filenames.
     */
    private static void requestFileSearch(
            Scanner scanner,
            DataOutputStream out,
            DataInputStream in) throws IOException {

        System.out.print("Enter search keyword: ");
        if (!scanner.hasNextLine()) {
            return;
        }
        String keyword = scanner.nextLine().trim();
        if (keyword.isEmpty()) {
            System.out.println("[CLIENT ERROR] Search keyword cannot be empty.");
            return;
        }

        out.writeUTF("SEARCH");
        out.writeUTF(keyword);
        out.flush();

        int count = in.readInt();
        System.out.println("\n--- Search Results for \"" + keyword + "\" (" + count + ") ---");
        if (count <= 0) {
            System.out.println("No matching files found for \"" + keyword + "\".");
            return;
        }

        for (int i = 1; i <= count; i++) {
            String filename = in.readUTF();
            long size = in.readLong();
            System.out.println(i + ". " + filename + " (" + size + " bytes)");
        }
    }

    /**
     * Option 3: Checks overwrite confirmation and existing .part files, sends DOWNLOAD
     * with resume offset + version token, and handles fresh or resumed transfers.
     */
    private static void requestFileDownload(
            Scanner scanner,
            DataOutputStream out,
            DataInputStream in,
            Path downloadsRoot,
            Path historyFilePath) throws IOException {

        System.out.print("Enter exact filename to download (e.g., CN_Notes.txt): ");
        if (!scanner.hasNextLine()) {
            return;
        }
        String filename = scanner.nextLine().trim();
        if (filename.isEmpty()) {
            System.out.println("[CLIENT ERROR] Filename cannot be empty.");
            return;
        }

        boolean safeLocalName = isSimpleFilename(filename);
        Path finalFilePath = null;
        Path partFilePath = null;
        Path metaFilePath = null;
        long resumeOffset = 0;
        String expectedVersion = "";

        if (safeLocalName) {
            finalFilePath = downloadsRoot.resolve(filename).normalize();
            partFilePath = downloadsRoot.resolve(filename + ".part").normalize();
            metaFilePath = downloadsRoot.resolve(filename + ".part.meta").normalize();

            // Do not overwrite an existing completed file without user confirmation
            if (Files.exists(finalFilePath)) {
                System.out.print("File \"" + filename + "\" already exists in "
                        + downloadsRoot + ". Overwrite it? (y/n): ");
                if (!scanner.hasNextLine()) {
                    return;
                }
                String answer = scanner.nextLine().trim().toLowerCase(Locale.ROOT);
                if (!answer.equals("y") && !answer.equals("yes")) {
                    System.out.println("[CLIENT] Download cancelled. Existing file kept intact.");
                    return;
                }
            }

            // Check if a .part file exists from a previously interrupted download
            if (Files.isRegularFile(partFilePath)) {
                resumeOffset = Files.size(partFilePath);
                expectedVersion = readVersionMetadata(metaFilePath);
                if (resumeOffset > 0) {
                    System.out.println("[CLIENT] Found partial file \"" + partFilePath.getFileName()
                            + "\" (" + resumeOffset + " bytes). Requesting resume from server...");
                }
            }
        }

        sendDownloadRequest(out, filename, resumeOffset, expectedVersion);

        String status = in.readUTF();
        System.out.println("[CLIENT] Server response: " + status);

        switch (status) {
            case "FILE_FOUND":
            case "RESUME_OK":
                receiveAndSaveResumableFile(
                        in,
                        downloadsRoot,
                        historyFilePath,
                        filename,
                        "RESUME_OK".equals(status),
                        resumeOffset
                );
                break;

            case "VERSION_MISMATCH": {
                long newFileSize = in.readLong();
                in.readUTF(); // consume server's current version string
                System.out.println("[CLIENT WARNING] Server file changed since the partial download ("
                        + resumeOffset + " bytes; server file is now " + newFileSize + " bytes).");
                System.out.println("[CLIENT WARNING] Discarding stale partial file to avoid data corruption.");
                deletePartialFiles(partFilePath, metaFilePath);

                System.out.print("Restart a fresh download from byte 0? (y/n): ");
                if (!scanner.hasNextLine()) {
                    return;
                }
                String restartAnswer = scanner.nextLine().trim().toLowerCase(Locale.ROOT);
                if (restartAnswer.equals("y") || restartAnswer.equals("yes")) {
                    sendDownloadRequest(out, filename, 0L, "");
                    String retryStatus = in.readUTF();
                    System.out.println("[CLIENT] Server response: " + retryStatus);
                    if ("FILE_FOUND".equals(retryStatus)) {
                        receiveAndSaveResumableFile(
                                in,
                                downloadsRoot,
                                historyFilePath,
                                filename,
                                false,
                                0L
                        );
                    } else {
                        System.out.println("[CLIENT] Unable to restart download. Status: " + retryStatus);
                    }
                } else {
                    System.out.println("[CLIENT] Fresh download skipped.");
                }
                break;
            }

            case "INVALID_OFFSET": {
                long serverFileSize = in.readLong();
                System.out.println("[CLIENT ERROR] Server rejected invalid resume offset ("
                        + resumeOffset + " bytes; server size is " + serverFileSize + " bytes).");
                deletePartialFiles(partFilePath, metaFilePath);
                break;
            }

            case "FILE_NOT_FOUND":
                System.out.println("[CLIENT] Status: \"" + filename + "\" does not exist in ServerFiles.");
                break;

            case "INVALID_REQUEST":
                System.out.println("[CLIENT] Status: Request rejected by server (invalid filename or unsafe path).");
                break;

            default:
                System.out.println("[CLIENT] Status: Unrecognized response from server.");
                break;
        }
    }

    /**
     * Sends a DOWNLOAD command with filename, resume offset, and expected version token.
     */
    private static void sendDownloadRequest(
            DataOutputStream out,
            String filename,
            long resumeOffset,
            String expectedVersion) throws IOException {
        out.writeUTF("DOWNLOAD");
        out.writeUTF(filename);
        out.writeLong(resumeOffset);
        out.writeUTF(expectedVersion != null ? expectedVersion : "");
        out.flush();
    }

    /**
     * Receives fresh or remaining bytes into Downloads/<filename>.part, updates the live
     * progress bar using overall total size, verifies the final size and full-file SHA-256
     * hash against the server's expected hash, and renames .part only if verification passes.
     */
    private static void receiveAndSaveResumableFile(
            DataInputStream in,
            Path downloadsRoot,
            Path historyFilePath,
            String requestedFilename,
            boolean isResuming,
            long startOffset) throws IOException {

        long totalFileSize = in.readLong();
        String serverVersion = in.readUTF();
        String expectedSha256 = in.readUTF().trim().toLowerCase(Locale.ROOT);

        if (totalFileSize < 0) {
            throw new IOException("Server sent invalid negative file size: " + totalFileSize);
        }

        String safeFileName = Paths.get(requestedFilename).getFileName().toString();
        Path finalFilePath = downloadsRoot.resolve(safeFileName).normalize();
        Path partFilePath = downloadsRoot.resolve(safeFileName + ".part").normalize();
        Path metaFilePath = downloadsRoot.resolve(safeFileName + ".part.meta").normalize();

        // Save server version metadata alongside .part so future resumes detect file changes
        writeVersionMetadata(metaFilePath, serverVersion);

        if (isResuming) {
            System.out.println("\nResuming: " + safeFileName + " from "
                    + formatSize(startOffset) + " / " + formatSize(totalFileSize));
        } else {
            startOffset = 0L;
            System.out.println("\nDownloading: " + safeFileName);
        }

        long totalBytesOnDisk = startOffset;
        int initialPercent = (totalFileSize > 0)
                ? Math.min(99, (int) ((totalBytesOnDisk * 100L) / totalFileSize))
                : 0;
        int lastDisplayedPercent = initialPercent;
        printProgressLine(initialPercent, totalBytesOnDisk, totalFileSize);

        OpenOption[] openOptions = isResuming
                ? new OpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.APPEND}
                : new OpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING};

        boolean preserveOnInterrupt = true;
        try {
            try (BufferedOutputStream fileOut = new BufferedOutputStream(
                    Files.newOutputStream(partFilePath, openOptions))) {

                byte[] buffer = new byte[BUFFER_SIZE];
                while (totalBytesOnDisk < totalFileSize) {
                    int bytesToRead = (int) Math.min(buffer.length, totalFileSize - totalBytesOnDisk);
                    int bytesRead = in.read(buffer, 0, bytesToRead);
                    if (bytesRead == -1) {
                        System.out.println();
                        throw new EOFException(
                            "Incomplete transfer: received " + totalBytesOnDisk + " of " + totalFileSize + " bytes."
                        );
                    }
                    fileOut.write(buffer, 0, bytesRead);
                    totalBytesOnDisk += bytesRead;

                    int percent = (int) ((totalBytesOnDisk * 100L) / totalFileSize);
                    if (percent >= 100) {
                        percent = 99;
                    }
                    if (percent > lastDisplayedPercent) {
                        printProgressLine(percent, totalBytesOnDisk, totalFileSize);
                        lastDisplayedPercent = percent;
                    }
                }
                fileOut.flush();
            }

            preserveOnInterrupt = false;

            // Confirm final .part file size matches the server's total file size
            long actualPartSize = Files.size(partFilePath);
            if (actualPartSize != totalFileSize) {
                deletePartialFiles(partFilePath, metaFilePath);
                throw new IOException(
                    "Final size mismatch: expected " + totalFileSize + " bytes, got " + actualPartSize + " bytes."
                );
            }

            // Calculate SHA-256 of the entire completed .part file and verify against server hash
            System.out.println();
            System.out.println("\nTransfer received: " + safeFileName + " (verifying SHA-256...)");
            System.out.println("\nCalculating SHA-256...\n");

            String actualSha256 = computeSha256(partFilePath);
            System.out.println("Expected SHA-256: " + expectedSha256);
            System.out.println("Actual SHA-256:   " + actualSha256);

            if (!expectedSha256.equals(actualSha256)) {
                System.out.println("\nIntegrity verification: FAILED");
                System.err.println("[CLIENT ERROR] SHA-256 mismatch! File was NOT saved to prevent corruption.");
                // Recovery strategy: remove corrupted .part/.meta so future attempts start clean
                deletePartialFiles(partFilePath, metaFilePath);
                System.out.println("[CLIENT] Removed corrupted partial file. Please retry downloading \""
                        + safeFileName + "\".");
                return;
            }

            System.out.println("\nIntegrity verification: PASSED");

            // Rename .part to final filename only after SHA-256 verification succeeds
            moveWithRetry(partFilePath, finalFilePath);
            Files.deleteIfExists(metaFilePath);

            // Record SUCCESS in DownloadHistory.txt only after full save & SHA-256 pass
            appendDownloadHistory(historyFilePath, safeFileName, actualPartSize, actualSha256);

            printProgressLine(100, actualPartSize, totalFileSize);
            System.out.println();
            System.out.println("Download completed and file saved successfully!");
            System.out.println("[CLIENT] Downloaded file: " + safeFileName + " (" + actualPartSize + " bytes)");
            System.out.println("[CLIENT] Saved to: " + finalFilePath.toAbsolutePath());
        } catch (IOException e) {
            System.out.println();
            if (preserveOnInterrupt) {
                System.out.println("[CLIENT WARNING] Download interrupted at "
                        + totalBytesOnDisk + " / " + totalFileSize + " bytes.");
                System.out.println("[CLIENT] Partial file preserved for resume: " + partFilePath.toAbsolutePath());
            }
            throw e;
        }
    }

    /**
     * Option 4: Reads and displays local download records from DownloadHistory.txt.
     */
    private static void viewDownloadHistory(Path historyFilePath) {
        System.out.println("\n--- Download History ---");
        if (!Files.exists(historyFilePath)) {
            System.out.println("No download history available.");
            return;
        }

        try {
            String content = Files.readString(historyFilePath, StandardCharsets.UTF_8);
            if (content.trim().isEmpty()) {
                System.out.println("No download history available.");
                return;
            }
            System.out.print(content);
            if (!content.endsWith("\n")) {
                System.out.println();
            }
        } catch (IOException e) {
            System.err.println("[CLIENT ERROR] Unable to read download history: " + e.getMessage());
        }
    }

    /**
     * Appends a verified SUCCESS record to DownloadHistory.txt, creating the file if missing.
     */
    private static void appendDownloadHistory(
            Path historyFilePath,
            String filename,
            long fileSize,
            String sha256) {

        String timestamp = LocalDateTime.now().format(HISTORY_DATE_FORMAT);
        String entry = String.format(
                Locale.ROOT,
                "Filename: %s%nDate: %s%nSize: %d bytes%nSHA-256: %s%nStatus: SUCCESS%n--------------------------------%n",
                filename,
                timestamp,
                fileSize,
                sha256
        );

        try {
            Files.writeString(
                    historyFilePath,
                    entry,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException e) {
            System.err.println("[CLIENT WARNING] Could not write to DownloadHistory.txt: " + e.getMessage());
        }
    }

    /**
     * Computes lowercase hexadecimal SHA-256 hash over the entire local file using MessageDigest.
     */
    private static String computeSha256(Path filePath) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_SIZE];
            try (BufferedInputStream fileIn = new BufferedInputStream(Files.newInputStream(filePath))) {
                int bytesRead;
                while ((bytesRead = fileIn.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            byte[] hashBytes = digest.digest();
            StringBuilder hex = new StringBuilder(hashBytes.length * 2);
            for (byte b : hashBytes) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 algorithm unavailable.", e);
        }
    }

    /**
     * Moves a completed .part file to its final destination, retrying briefly if
     * Windows indexing/antivirus/OneDrive holds a transient lock right after close.
     */
    private static void moveWithRetry(Path source, Path target) throws IOException {
        int maxAttempts = 10;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (FileSystemException e) {
                if (attempt == maxAttempts) {
                    throw e;
                }
                try {
                    Thread.sleep(150);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /**
     * Reads saved version metadata (size:lastModified) from the .part.meta sidecar file.
     */
    private static String readVersionMetadata(Path metaFilePath) {
        if (metaFilePath == null || !Files.isRegularFile(metaFilePath)) {
            return "";
        }
        try {
            return Files.readString(metaFilePath, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Writes the server's file version token to the .part.meta sidecar file.
     */
    private static void writeVersionMetadata(Path metaFilePath, String serverVersion) throws IOException {
        Files.writeString(metaFilePath, serverVersion, StandardCharsets.UTF_8);
    }

    /**
     * Deletes partial and metadata files safely when stale or invalid.
     */
    private static void deletePartialFiles(Path partFilePath, Path metaFilePath) {
        try {
            if (partFilePath != null) {
                Files.deleteIfExists(partFilePath);
            }
            if (metaFilePath != null) {
                Files.deleteIfExists(metaFilePath);
            }
        } catch (IOException e) {
            System.err.println("[CLIENT WARNING] Could not delete partial file: " + e.getMessage());
        }
    }

    /**
     * Checks if filename is a simple single-file name without path separators.
     */
    private static boolean isSimpleFilename(String filename) {
        return !filename.contains("..")
                && !filename.contains("/")
                && !filename.contains("\\")
                && !filename.contains(":")
                && filename.indexOf('\0') < 0;
    }

    /**
     * Updates a single terminal line with a visual progress bar, percentage, and downloaded/total sizes.
     */
    private static void printProgressLine(int percent, long receivedBytes, long totalBytes) {
        int filled = (percent * PROGRESS_BAR_WIDTH) / 100;
        StringBuilder bar = new StringBuilder(PROGRESS_BAR_WIDTH);
        for (int i = 0; i < PROGRESS_BAR_WIDTH; i++) {
            bar.append(i < filled ? '#' : '-');
        }

        String line = String.format(
                Locale.ROOT,
                "\r[%s] %3d%%  Downloaded: %s / %s   ",
                bar.toString(),
                percent,
                formatSize(receivedBytes),
                formatSize(totalBytes)
        );
        System.out.print(line);
        System.out.flush();
    }

    /**
     * Formats byte counts into readable B, KB, MB, or GB strings.
     */
    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.2f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.2f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format(Locale.ROOT, "%.2f GB", gb);
    }

    /**
     * Resolves the directory containing Client.class so DownloadHistory.txt stays
     * in the project folder regardless of the caller's working directory.
     */
    private static Path resolveApplicationBaseDir() {
        try {
            Path codeLocation = Paths.get(
                    Client.class.getProtectionDomain().getCodeSource().getLocation().toURI()
            ).toAbsolutePath().normalize();
            if (Files.isRegularFile(codeLocation)) {
                return codeLocation.getParent();
            }
            return codeLocation;
        } catch (URISyntaxException | SecurityException e) {
            return Paths.get("").toAbsolutePath().normalize();
        }
    }

    /**
     * Reads and validates the TCP port number from console input.
     */
    private static int readPort(Scanner scanner) {
        System.out.print("Enter server port (press Enter for " + DEFAULT_PORT + "): ");
        String portInput = scanner.nextLine().trim();
        if (portInput.isEmpty()) {
            return DEFAULT_PORT;
        }

        try {
            int port = Integer.parseInt(portInput);
            if (port < 1 || port > 65535) {
                System.err.println("[CLIENT WARNING] Port out of range (1-65535). Using default port " + DEFAULT_PORT + ".");
                return DEFAULT_PORT;
            }
            return port;
        } catch (NumberFormatException e) {
            System.err.println("[CLIENT WARNING] Invalid port format. Using default port " + DEFAULT_PORT + ".");
            return DEFAULT_PORT;
        }
    }
}
