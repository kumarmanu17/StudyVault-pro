# StudyVault Pro

**StudyVault Pro – Smart LAN-Based Academic Resource Sharing and Resumable File Transfer System**

A command-line Java Computer Networks application built using pure TCP/IP socket programming (`ServerSocket`, `Socket`, `DataInputStream`, `DataOutputStream`, `RandomAccessFile`, and `MessageDigest`). Runs entirely in Windows CMD or VS Code terminal with no GUI, web server, database, or external libraries.

## Folder Structure

```text
StudyVault-pro/
├── Server.java             # Multithreaded TCP server (port 5003)
├── ClientHandler.java      # Per-client worker Runnable (LIST, SEARCH, DOWNLOAD, EXIT)
├── Client.java             # Terminal client with menu, progress bar, resume, SHA-256, history
├── ServerFiles/            # Academic resource files served read-only by the server
├── DownloadHistory.txt     # Local log of verified successful downloads
├── DEVELOPMENT_REPORT.md   # Full project report, architecture, protocol, and test logs
└── README.md               # Quick compile and run guide
```

*(Downloaded files and `.part` resume files are saved automatically in your Windows Downloads folder: `%USERPROFILE%\Downloads`, e.g., `C:\Users\MANOJ KUMAR A\Downloads`.)*

## Features

- Terminal-only menu (`1` View files, `2` Search files, `3` Download file, `4` View history, `5` Exit)
- Case-insensitive filename search and sorted file listing
- Binary-safe chunked file transfer (`.txt`, `.pdf`, etc.) with path-traversal protection
- Multithreaded server (`ExecutorService` fixed pool of 10 threads) for simultaneous clients
- Live single-line terminal download progress bar (`0%`–`100%`)
- Resumable downloads (`.part` + `.part.meta` + `RandomAccessFile`) with version mismatch protection
- Full-file SHA-256 integrity verification (`MessageDigest`)
- Persistent local download history (`DownloadHistory.txt`) for verified downloads only

## How to Compile and Run (Windows CMD)

### 1. Compile (Terminal 1)
```cmd
cd /d "C:\Users\MANOJ KUMAR A\OneDrive\Desktop\StudyVault-pro"
javac Server.java ClientHandler.java Client.java
```

### 2. Start the Server (Terminal 1)
```cmd
java Server
```
*(Press `Ctrl + C` in Terminal 1 to stop the server.)*

### 3. Start One or More Clients (Terminal 2, Terminal 3, ...)
```cmd
cd /d "C:\Users\MANOJ KUMAR A\OneDrive\Desktop\StudyVault-pro"
java Client
```
When prompted:
- Press **Enter** to connect to `127.0.0.1` (or type the server's LAN IP shown by `java Server` when running across devices on the same Wi-Fi/LAN).
- Press **Enter** for default port `5003`.
- Choose options `1` through `5` from the menu.
