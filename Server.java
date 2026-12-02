import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * StudyVault Pro - Stage 5: Multithreaded TCP File Server
 * Listens on TCP port 5003, accepts incoming client connections continuously,
 * and dispatches each client to a ClientHandler inside a bounded ExecutorService thread pool.
 */
public class Server {

    private static final int PORT = 5003;
    private static final String SERVER_FILES_DIR = "ServerFiles";
    private static final int MAX_CONCURRENT_CLIENTS = 10;

    public static void main(String[] args) {
        System.out.println("====================================================");
        System.out.println("   StudyVault Pro - Multithreaded Server (Stage 9)  ");
        System.out.println("====================================================");

        Path serverFilesRoot = resolveApplicationBaseDir().resolve(SERVER_FILES_DIR).normalize();

        // Ensure ServerFiles directory exists before accepting clients
        try {
            if (!Files.exists(serverFilesRoot)) {
                Files.createDirectories(serverFilesRoot);
                System.out.println("[SERVER] Created missing directory: " + serverFilesRoot);
            }
        } catch (IOException e) {
            System.err.println("[SERVER ERROR] Unable to access or create ServerFiles directory: " + e.getMessage());
            return;
        }

        // Bounded thread pool prevents unbounded thread creation under heavy load
        ExecutorService clientPool = Executors.newFixedThreadPool(MAX_CONCURRENT_CLIENTS);
        AtomicInteger clientIdCounter = new AtomicInteger(0);
        AtomicInteger activeClients = new AtomicInteger(0);

        try (ServerSocket serverSocket = new ServerSocket(PORT)) {
            String localIp = InetAddress.getLocalHost().getHostAddress();
            System.out.println("[SERVER] Server started successfully.");
            System.out.println("[SERVER] Listening on IP: " + localIp + " | Port: " + PORT);
            System.out.println("[SERVER] Serving read-only files from: " + serverFilesRoot);
            System.out.println("[SERVER] Max concurrent worker threads: " + MAX_CONCURRENT_CLIENTS);
            System.out.println("[SERVER] Waiting for client connections (Press Ctrl+C to stop)...");

            while (true) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    int clientId = clientIdCounter.incrementAndGet();

                    // Dispatch each accepted client to a separate ClientHandler worker
                    ClientHandler handler = new ClientHandler(
                            clientSocket,
                            serverFilesRoot,
                            clientId,
                            activeClients
                    );
                    clientPool.execute(handler);
                } catch (IOException e) {
                    System.err.println("[SERVER ERROR] Failed to accept client connection: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("[SERVER ERROR] Could not start server on port " + PORT + ": " + e.getMessage());
        } finally {
            clientPool.shutdown();
        }
    }

    /**
     * Resolves the directory containing Server.class so ServerFiles/ is always found.
     */
    private static Path resolveApplicationBaseDir() {
        try {
            Path codeLocation = Paths.get(
                    Server.class.getProtectionDomain().getCodeSource().getLocation().toURI()
            ).toAbsolutePath().normalize();
            if (Files.isRegularFile(codeLocation)) {
                return codeLocation.getParent();
            }
            return codeLocation;
        } catch (URISyntaxException | SecurityException e) {
            return Paths.get("").toAbsolutePath().normalize();
        }
    }
}
