import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * StudyVault Pro - Stage 8: Multithreaded Client Handler with SHA-256 Integrity Verification
 * Runs inside a worker thread from the server's bounded ExecutorService.
 * Independently handles LIST, SEARCH, resumable DOWNLOAD (RandomAccessFile + version check),
 * SHA-256 hash generation, and EXIT requests without blocking other clients.
 */
public class ClientHandler implements Runnable {

    private static final int BUFFER_SIZE = 4096;

    private final Socket clientSocket;
    private final Path serverFilesRoot;
    private final int clientId;
    private final AtomicInteger activeClients;

    public ClientHandler(
            Socket clientSocket,
            Path serverFilesRoot,
            int clientId,
            AtomicInteger activeClients) {
        this.clientSocket = clientSocket;
        this.serverFilesRoot = serverFilesRoot;
        this.clientId = clientId;
        this.activeClients = activeClients;
    }

    @Override
    public void run() {
        int currentActive = activeClients.incrementAndGet();
        String clientIp = clientSocket.getInetAddress().getHostAddress();
        String tag = "[Client #" + clientId + " | " + clientIp + ":" + clientSocket.getPort() + "]";

        System.out.println("[SERVER] " + tag + " Connected on thread "
                + Thread.currentThread().getName() + " (Active clients: " + currentActive + ")");

        try (
            Socket socket = this.clientSocket;
            DataInputStream in = new DataInputStream(socket.getInputStream());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream())
        ) {
            boolean active = true;
            while (active) {
                String command;
                try {
                    command = in.readUTF().trim().toUpperCase(Locale.ROOT);
                } catch (EOFException e) {
                    System.out.println("[SERVER] " + tag + " Disconnected.");
                    break;
                }

                System.out.println("[SERVER] " + tag + " Command: " + command);

                switch (command) {
                    case "LIST":
                        handleList(out, tag);
                        break;
                    case "SEARCH":
                        handleSearch(in, out, tag);
                        break;
                    case "DOWNLOAD":
                        handleDownload(in, out, tag);
                        break;
                    case "EXIT":
                        out.writeUTF("GOODBYE");
                        out.flush();
                        System.out.println("[SERVER] " + tag + " Requested exit.");
                        active = false;
                        break;
                    default:
                        System.out.println("[SERVER WARNING] " + tag + " Unknown command: " + command);
                        out.writeUTF("INVALID_COMMAND");
                        out.flush();
                        break;
                }
            }
        } catch (IOException e) {
            System.err.println("[SERVER] " + tag + " Connection error: " + e.getMessage());
        } finally {
            int remaining = activeClients.decrementAndGet();
            System.out.println("[SERVER] " + tag + " Session closed (Active clients: " + remaining + ")");
        }
    }

    /**
     * Sends a sorted list of regular files inside ServerFiles (read-only).
     */
    private void handleList(DataOutputStream out, String tag) throws IOException {
        List<Path> files = getAvailableFiles();
        out.writeInt(files.size());
        for (Path file : files) {
            out.writeUTF(file.getFileName().toString());
            out.writeLong(Files.size(file));
        }
        out.flush();
        System.out.println("[SERVER] " + tag + " LIST sent " + files.size() + " file(s).");
    }

    /**
     * Searches regular files inside ServerFiles case-insensitively by keyword.
     */
    private void handleSearch(DataInputStream in, DataOutputStream out, String tag) throws IOException {
        String keyword = in.readUTF().trim();
        System.out.println("[SERVER] " + tag + " SEARCH keyword: \"" + keyword + "\"");

        List<Path> matches = new ArrayList<>();
        if (!keyword.isEmpty()) {
            String lowerKeyword = keyword.toLowerCase(Locale.ROOT);
            for (Path file : getAvailableFiles()) {
                String name = file.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).contains(lowerKeyword)) {
                    matches.add(file);
                }
            }
        }

        out.writeInt(matches.size());
        for (Path match : matches) {
            out.writeUTF(match.getFileName().toString());
            out.writeLong(Files.size(match));
        }
        out.flush();
        System.out.println("[SERVER] " + tag + " SEARCH found " + matches.size() + " match(es).");
    }

    /**
     * Handles fresh and resumable DOWNLOAD requests, computing a version-consistent
     * SHA-256 hash and streaming remaining bytes via RandomAccessFile.
     */
    private void handleDownload(DataInputStream in, DataOutputStream out, String tag) throws IOException {
        String requestedFilename = in.readUTF().trim();
        long resumeOffset = in.readLong();
        String expectedVersion = in.readUTF().trim();

        System.out.println("[SERVER] " + tag + " DOWNLOAD requested: \"" + requestedFilename
                + "\" | resumeOffset=" + resumeOffset);

        if (!isSafeFilename(requestedFilename)) {
            System.out.println("[SERVER SECURITY] " + tag + " Rejected unsafe filename: \"" + requestedFilename + "\"");
            out.writeUTF("INVALID_REQUEST");
            out.flush();
            return;
        }

        Path requestedPath;
        try {
            requestedPath = serverFilesRoot.resolve(requestedFilename).normalize();
            if (!requestedPath.startsWith(serverFilesRoot) || requestedPath.equals(serverFilesRoot)) {
                System.out.println("[SERVER SECURITY] " + tag + " Path traversal blocked: \"" + requestedFilename + "\"");
                out.writeUTF("INVALID_REQUEST");
                out.flush();
                return;
            }
        } catch (InvalidPathException e) {
            System.out.println("[SERVER SECURITY] " + tag + " Invalid path characters: \"" + requestedFilename + "\"");
            out.writeUTF("INVALID_REQUEST");
            out.flush();
            return;
        }

        if (!Files.isRegularFile(requestedPath) || !Files.isReadable(requestedPath)) {
            out.writeUTF("FILE_NOT_FOUND");
            out.flush();
            System.out.println("[SERVER] " + tag + " Result: FILE_NOT_FOUND");
            return;
        }

        // Snapshot metadata and calculate SHA-256 for the exact same file version
        FileSnapshot snapshot = captureConsistentSnapshot(requestedPath);
        long fileSize = snapshot.fileSize;
        long lastModified = snapshot.lastModifiedMillis;
        String expectedSha256 = snapshot.sha256;
        String serverVersion = fileSize + ":" + lastModified + ":" + expectedSha256;

        if (resumeOffset < 0) {
            System.out.println("[SERVER] " + tag + " Invalid negative offset: " + resumeOffset);
            out.writeUTF("INVALID_OFFSET");
            out.writeLong(fileSize);
            out.flush();
            return;
        }

        if (resumeOffset > 0 && !expectedVersion.isEmpty() && !serverVersion.equals(expectedVersion)) {
            System.out.println("[SERVER] " + tag + " Version mismatch for \"" + requestedFilename + "\".");
            out.writeUTF("VERSION_MISMATCH");
            out.writeLong(fileSize);
            out.writeUTF(serverVersion);
            out.flush();
            return;
        }

        if (resumeOffset > fileSize) {
            System.out.println("[SERVER] " + tag + " Offset exceeds file size (" + resumeOffset + " > " + fileSize + ")");
            out.writeUTF("INVALID_OFFSET");
            out.writeLong(fileSize);
            out.flush();
            return;
        }

        if (resumeOffset > 0 && expectedVersion.isEmpty()) {
            System.out.println("[SERVER] " + tag + " Missing version metadata for resume request.");
            out.writeUTF("VERSION_MISMATCH");
            out.writeLong(fileSize);
            out.writeUTF(serverVersion);
            out.flush();
            return;
        }

        String status = (resumeOffset > 0) ? "RESUME_OK" : "FILE_FOUND";
        long remainingBytes = fileSize - resumeOffset;

        out.writeUTF(status);
        out.writeLong(fileSize);
        out.writeUTF(serverVersion);
        out.writeUTF(expectedSha256);
        out.flush();

        System.out.println("[SERVER] " + tag + " " + status + " \"" + requestedFilename
                + "\" (total=" + fileSize + " bytes, offset=" + resumeOffset
                + ", remaining=" + remainingBytes + " bytes, sha256=" + expectedSha256 + ")");

        long totalBytesSent = 0;
        byte[] buffer = new byte[BUFFER_SIZE];

        try (RandomAccessFile raf = new RandomAccessFile(requestedPath.toFile(), "r")) {
            raf.seek(resumeOffset);
            while (totalBytesSent < remainingBytes) {
                int toRead = (int) Math.min(buffer.length, remainingBytes - totalBytesSent);
                int bytesRead = raf.read(buffer, 0, toRead);
                if (bytesRead == -1) {
                    throw new IOException("Source file truncated during transfer.");
                }
                out.write(buffer, 0, bytesRead);
                totalBytesSent += bytesRead;
            }
            out.flush();
        }

        // Verify source file did not change mid-transfer
        long postSize = Files.size(requestedPath);
        long postMtime = Files.getLastModifiedTime(requestedPath).toMillis();
        if (postSize != fileSize || postMtime != lastModified) {
            System.err.println("[SERVER WARNING] " + tag + " Source file changed during transfer of \""
                    + requestedFilename + "\".");
        } else {
            System.out.println("[SERVER] " + tag + " Sent " + totalBytesSent + " remaining byte(s) for \""
                    + requestedFilename + "\".");
        }
    }

    /**
     * Captures file size, last-modified timestamp, and SHA-256 hash while verifying
     * the file was not modified during hashing.
     */
    private static FileSnapshot captureConsistentSnapshot(Path filePath) throws IOException {
        for (int attempt = 0; attempt < 3; attempt++) {
            long sizeBefore = Files.size(filePath);
            long mtimeBefore = Files.getLastModifiedTime(filePath).toMillis();
            String sha256 = computeSha256(filePath);
            long sizeAfter = Files.size(filePath);
            long mtimeAfter = Files.getLastModifiedTime(filePath).toMillis();

            if (sizeBefore == sizeAfter && mtimeBefore == mtimeAfter) {
                return new FileSnapshot(sizeBefore, mtimeBefore, sha256);
            }
        }
        throw new IOException("Source file is being modified concurrently; cannot obtain stable SHA-256 snapshot.");
    }

    /**
     * Computes lowercase hexadecimal SHA-256 digest of a file using Java's MessageDigest.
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
            return bytesToHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 algorithm unavailable.", e);
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return hex.toString();
    }

    private static final class FileSnapshot {
        final long fileSize;
        final long lastModifiedMillis;
        final String sha256;

        FileSnapshot(long fileSize, long lastModifiedMillis, String sha256) {
            this.fileSize = fileSize;
            this.lastModifiedMillis = lastModifiedMillis;
            this.sha256 = sha256;
        }
    }

    /**
     * Collects and sorts regular files directly inside ServerFiles.
     */
    private List<Path> getAvailableFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        if (!Files.isDirectory(serverFilesRoot)) {
            return files;
        }
        try (Stream<Path> stream = Files.list(serverFilesRoot)) {
            stream.filter(Files::isRegularFile)
                  .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                  .forEach(files::add);
        }
        return files;
    }

    /**
     * Rejects empty names, path separators, drive letters, and parent directory references.
     */
    private static boolean isSafeFilename(String filename) {
        if (filename == null || filename.isEmpty()) {
            return false;
        }
        if (filename.contains("..") || filename.contains("/") || filename.contains("\\")
                || filename.contains(":") || filename.indexOf('\0') >= 0) {
            return false;
        }
        return true;
    }
}
